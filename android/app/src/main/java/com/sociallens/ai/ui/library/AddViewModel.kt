package com.sociallens.ai.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sociallens.ai.AppContainer
import com.sociallens.ai.data.PostLink
import com.sociallens.ai.data.api.ApiException
import com.sociallens.ai.data.api.Platform
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AddOutcome { ADDED, DUPLICATE }

data class AddState(
    val link: String = "",
    val caption: String = "",
    val image: File? = null,
    val consent: Boolean = false,
    val preparing: Boolean = false,
    val submitting: Boolean = false,
    /** Platforms whose official API the server can import posts from. */
    val importable: Set<Platform> = emptySet(),
    val error: Exception? = null,
    val outcome: AddOutcome? = null,
) {
    val platform get() = PostLink.platformOf(link)
    val linkInvalid get() = link.isNotBlank() && platform == null
    val canSubmit
        get() = platform != null && consent && !preparing && !submitting &&
            (image != null || platform in importable)
}

/** Adds an image and the post it came from to the collection. */
class AddViewModel(private val container: AppContainer, link: String) : ViewModel() {
    private val _state = MutableStateFlow(AddState(link = link))
    val state: StateFlow<AddState> = _state.asStateFlow()
    val cameraDirectory get() = container.cameraDirectory
    val serverUrl get() = container.settings.settings.value.serverUrl
    private val directory = File(container.cacheDirectory, "add")
    private var preparation: Job? = null

    init {
        directory.deleteRecursively()
        viewModelScope.launch {
            try {
                val importable = container.api.platforms().filter { it.postImportAvailable }
                _state.update { state -> state.copy(importable = importable.mapTo(mutableSetOf()) { it.platform }) }
            } catch (_: ApiException) {
                // Only the optional import is unknown then; submitting reports real problems.
            }
        }
    }

    fun setLink(link: String) = _state.update { it.copy(link = link, error = null) }

    fun setCaption(caption: String) = _state.update { it.copy(caption = caption.take(500)) }

    fun setConsent(consent: Boolean) = _state.update { it.copy(consent = consent) }

    fun pick(source: Uri) {
        clearImage()
        _state.update { it.copy(preparing = true, error = null) }
        preparation = viewModelScope.launch {
            val target = File(directory, "${UUID.randomUUID()}.jpg")
            try {
                container.images.prepare(source, target)
                _state.update { it.copy(image = target) }
            } catch (error: IOException) {
                target.delete()
                _state.update { it.copy(error = error) }
            } finally {
                _state.update { it.copy(preparing = false) }
                File(container.cameraDirectory, "capture.jpg").delete()
            }
        }
    }

    fun clearImage() {
        preparation?.cancel()
        _state.value.image?.delete()
        _state.update { it.copy(image = null) }
    }

    fun submit() {
        val current = _state.value
        if (!current.canSubmit) return
        _state.update { it.copy(submitting = true, error = null) }
        viewModelScope.launch {
            try {
                val response = container.api.addToCollection(
                    current.image, current.link.trim(), current.caption,
                )
                val outcome = if (response.created > 0) AddOutcome.ADDED else AddOutcome.DUPLICATE
                _state.update { it.copy(submitting = false, outcome = outcome) }
            } catch (error: ApiException) {
                _state.update { it.copy(submitting = false, error = error) }
            }
        }
    }

    override fun onCleared() {
        directory.deleteRecursively()
    }
}

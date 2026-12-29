package com.sociallens.ai.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sociallens.ai.AppContainer
import com.sociallens.ai.data.AppSettings
import com.sociallens.ai.data.PostLink
import com.sociallens.ai.data.api.ApiException
import com.sociallens.ai.data.api.Platform
import com.sociallens.ai.data.api.Stats
import com.sociallens.ai.data.db.SearchEntity
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeState(
    val image: File? = null,
    /** Keywords for a live search, or the link of a post. */
    val query: String = "",
    val preparing: Boolean = false,
    val searching: Boolean = false,
    val askConsent: Boolean = false,
    val error: Exception? = null,
    /** Platforms the server searches live by keyword; empty until it has answered. */
    val livePlatforms: List<Platform> = emptyList(),
    /** Outside AIs that can turn an image into keywords. */
    val aiProviders: List<String> = emptyList(),
    val stats: Stats? = null,
    val statsError: ApiException? = null,
) {
    private val isLink get() = PostLink.looksLikeLink(query)
    val link
        get() = query.trim().takeIf { isLink }?.let { if ("://" in it) it else "https://$it" }
    val keywords get() = query.trim().takeIf { !isLink && it.isNotEmpty() }
    val linkInvalid get() = link?.let { PostLink.platformOf(it) == null } ?: false
    val canSearch
        get() = !preparing && !searching && !linkInvalid && (image != null || query.isNotBlank())
}

class HomeViewModel(private val container: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    val settings: StateFlow<AppSettings> = container.settings.settings
    val recent: StateFlow<List<SearchEntity>> = container.searches.history(RECENT_COUNT)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _finished = Channel<String>(Channel.CONFLATED)
    /** Ids of finished searches, each delivered once. */
    val finished = _finished.receiveAsFlow()

    val cameraDirectory get() = container.cameraDirectory
    private val workDirectory = File(container.cacheDirectory, "search")
    private var work: Job? = null

    init {
        workDirectory.deleteRecursively()
    }

    fun refreshStats() {
        if (!settings.value.isConfigured) {
            _state.update { it.copy(stats = null, statsError = null) }
            return
        }
        viewModelScope.launch {
            try {
                val stats = container.api.stats()
                val health = container.api.health()
                _state.update {
                    it.copy(
                        stats = stats,
                        statsError = null,
                        livePlatforms = health.livePlatforms,
                        aiProviders = health.aiProviders,
                    )
                }
            } catch (error: ApiException) {
                _state.update { it.copy(stats = null, statsError = error) }
            }
        }
    }

    fun pick(source: Uri) {
        clearImage()
        _state.update {
            it.copy(preparing = true, query = it.keywords.orEmpty(), error = null)
        }
        work = viewModelScope.launch {
            // A new name each time, so the preview never shows a cached older picture.
            val target = File(workDirectory, "${UUID.randomUUID()}.jpg")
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
        work?.cancel()
        _state.value.image?.delete()
        _state.update { it.copy(image = null, searching = false, error = null) }
    }

    /** Keywords go together with an image. A link is an alternative to it and clears it. */
    fun setQuery(query: String) {
        if (PostLink.looksLikeLink(query) && _state.value.image != null) clearImage()
        _state.update { it.copy(query = query, error = null) }
    }

    fun search() {
        val current = _state.value
        if (!current.canSearch) return
        when {
            !settings.value.isConfigured ->
                _state.update { it.copy(error = ApiException.NotConfigured()) }
            !settings.value.hasUploadConsent ||
                (settings.value.aiAssist == null && current.aiProviders.isNotEmpty()) ->
                _state.update { it.copy(askConsent = true) }
            else -> runSearch(current)
        }
    }

    fun declineConsent() = _state.update { it.copy(askConsent = false) }

    /** [withAi] is null when the server has no AI, so the question stays open for later. */
    fun acceptConsent(withAi: Boolean?) {
        declineConsent()
        container.settings.update {
            it.copy(consentedServer = it.serverUrl, aiAssist = withAi ?: it.aiAssist)
        }
        search()
    }

    private fun runSearch(current: HomeState) {
        _state.update { it.copy(searching = true, error = null) }
        work = viewModelScope.launch {
            try {
                val id = container.searches.search(
                    image = current.image,
                    postUrl = current.link,
                    keywords = current.keywords,
                )
                _finished.send(id)
            } catch (error: ApiException) {
                _state.update { it.copy(error = error) }
            } catch (error: IOException) {
                _state.update { it.copy(error = error) }
            } finally {
                _state.update { it.copy(searching = false) }
            }
        }
    }

    override fun onCleared() {
        workDirectory.deleteRecursively()
    }

    private companion object {
        const val RECENT_COUNT = 10
    }
}

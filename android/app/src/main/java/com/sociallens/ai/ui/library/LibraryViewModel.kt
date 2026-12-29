package com.sociallens.ai.ui.library

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sociallens.ai.AppContainer
import com.sociallens.ai.data.api.ApiException
import com.sociallens.ai.data.api.ImageItem
import com.sociallens.ai.data.api.Platform
import com.sociallens.ai.ui.LoadedPage
import com.sociallens.ai.ui.Pager
import com.sociallens.ai.ui.PagerState
import com.sociallens.ai.ui.results.exportCsv
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** The images on the server that searches are matched against. */
class LibraryViewModel(private val container: AppContainer) : ViewModel() {
    private val _platform = MutableStateFlow<Platform?>(null)
    val platform: StateFlow<Platform?> = _platform.asStateFlow()

    private val pager = Pager<ImageItem>(viewModelScope, { it.id }) { page, pageSize ->
        container.api.images(_platform.value, page, pageSize).let { LoadedPage(it.items, it.total) }
    }
    val images: StateFlow<PagerState<ImageItem>> = pager.state

    private val _deleted = Channel<ApiException?>(Channel.CONFLATED)
    /** Emits null after a deletion, otherwise the reason it failed. */
    val deleted = _deleted.receiveAsFlow()

    private val _exported = Channel<Exception?>(Channel.CONFLATED)
    val exported = _exported.receiveAsFlow()

    fun refresh() = pager.refresh()

    fun loadMore() = pager.loadMore()

    fun retry() = pager.retry()

    fun setPlatform(platform: Platform?) {
        if (platform == _platform.value) return
        _platform.value = platform
        pager.refresh()
    }

    fun thumbnailUrl(image: ImageItem) =
        container.settings.settings.value.serverUrl + image.thumbnailPath

    fun delete(image: ImageItem) {
        viewModelScope.launch {
            try {
                container.api.deleteImage(image.id)
                container.forgetThumbnail(thumbnailUrl(image))
                container.favorites.remove(image.id)
                pager.remove(image.id)
                _deleted.send(null)
            } catch (error: ApiException) {
                _deleted.send(error)
            }
        }
    }

    fun export(target: Uri, resolver: ContentResolver) {
        viewModelScope.launch { _exported.send(exportCsv(container, null, target, resolver)) }
    }
}

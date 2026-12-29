package com.sociallens.ai.ui.results

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sociallens.ai.AppContainer
import com.sociallens.ai.data.api.AiInsight
import com.sociallens.ai.data.api.ApiException
import com.sociallens.ai.data.api.LiveStatus
import com.sociallens.ai.data.api.MatchType
import com.sociallens.ai.data.api.Platform
import com.sociallens.ai.data.api.PlatformStatus
import com.sociallens.ai.data.api.SearchResult
import com.sociallens.ai.data.api.SortOrder
import com.sociallens.ai.data.db.FavoriteEntity
import com.sociallens.ai.ui.LoadedPage
import com.sociallens.ai.ui.Pager
import com.sociallens.ai.ui.PagerState
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ResultsFilter(
    val platform: Platform? = null,
    val match: MatchType? = null,
    val sort: SortOrder = SortOrder.MOST_SIMILAR,
)

/** Facts about the whole search, independent of the page being shown. */
data class ResultsInfo(
    val counts: Map<String, Int> = emptyMap(),
    val platforms: List<PlatformStatus> = emptyList(),
    /** Empty when no keywords were given, so no platform was searched. */
    val live: List<LiveStatus> = emptyList(),
    val ai: AiInsight? = null,
)

class ResultsViewModel(
    private val container: AppContainer,
    private val searchId: String,
) : ViewModel() {
    private val _filter = MutableStateFlow(ResultsFilter())
    val filter: StateFlow<ResultsFilter> = _filter.asStateFlow()

    private val _info = MutableStateFlow(ResultsInfo())
    val info: StateFlow<ResultsInfo> = _info.asStateFlow()

    private val pager = Pager<SearchResult>(viewModelScope, { it.image.id }) { page, pageSize ->
        val filter = _filter.value
        val response = container.api.searchResults(
            searchId, filter.platform, filter.match, filter.sort, page, pageSize,
        )
        _info.value = ResultsInfo(response.counts, response.platforms, response.live, response.ai)
        LoadedPage(response.items, response.total)
    }
    val results: StateFlow<PagerState<SearchResult>> = pager.state

    val favoriteIds: StateFlow<Set<String>> = container.favorites.observeIds()
        .map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val _exported = Channel<Exception?>(Channel.CONFLATED)
    /** Emits null after a successful export, otherwise the reason it failed. */
    val exported = _exported.receiveAsFlow()

    init {
        pager.refresh()
    }

    fun setFilter(filter: ResultsFilter) {
        if (filter == _filter.value) return
        _filter.value = filter
        pager.refresh()
    }

    fun loadMore() = pager.loadMore()

    fun retry() = pager.retry()

    fun thumbnailUrl(result: SearchResult) =
        container.settings.settings.value.serverUrl + result.image.thumbnailPath

    fun toggleFavorite(result: SearchResult) {
        viewModelScope.launch {
            if (container.favorites.remove(result.image.id) > 0) return@launch
            container.favorites.insert(
                FavoriteEntity(
                    imageId = result.image.id,
                    platform = result.image.platform,
                    sourceUrl = result.image.sourceUrl,
                    author = result.image.author,
                    postedAt = result.image.postedAt,
                    caption = result.image.caption,
                    thumbnailUrl = thumbnailUrl(result),
                    matchType = result.matchType,
                    score = result.score,
                    savedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    fun export(target: Uri, resolver: ContentResolver) {
        viewModelScope.launch { _exported.send(exportCsv(container, searchId, target, resolver)) }
    }
}

/** Returns null on success, otherwise the reason of the failure. */
suspend fun exportCsv(
    container: AppContainer,
    searchId: String?,
    target: Uri,
    resolver: ContentResolver,
): Exception? = try {
    container.api.exportCsv(searchId) {
        resolver.openOutputStream(target, "wt") ?: throw FileNotFoundException()
    }
    null
} catch (error: ApiException) {
    if (error.cause is FileNotFoundException) error.cause as IOException else error
}

package com.sociallens.ai.ui

import com.sociallens.ai.data.api.ApiException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PagerState<T>(
    val items: List<T> = emptyList(),
    val total: Int = 0,
    val loading: Boolean = true,
    /** While [items] is empty the whole screen failed; otherwise only the next page did. */
    val error: ApiException? = null,
) {
    val hasMore get() = items.size < total
}

data class LoadedPage<T>(val items: List<T>, val total: Int)

/** Loads a numbered list page by page. [key] identifies items that shift between pages. */
class Pager<T>(
    private val scope: CoroutineScope,
    private val key: (T) -> Any,
    private val load: suspend (page: Int, pageSize: Int) -> LoadedPage<T>,
) {
    private val _state = MutableStateFlow(PagerState<T>())
    val state: StateFlow<PagerState<T>> = _state.asStateFlow()

    private var job: Job? = null
    private var nextPage = 1

    /** Starts again from the first page and cancels whatever is in flight. */
    fun refresh() {
        job?.cancel()
        nextPage = 1
        _state.value = PagerState()
        loadNext()
    }

    fun loadMore() {
        val current = _state.value
        if (!current.loading && current.hasMore) loadNext()
    }

    fun retry() {
        if (!_state.value.loading) loadNext()
    }

    fun remove(itemKey: Any) = _state.update { current ->
        val left = current.items.filter { key(it) != itemKey }
        current.copy(items = left, total = current.total - (current.items.size - left.size))
    }

    private fun loadNext() {
        _state.update { it.copy(loading = true, error = null) }
        job = scope.launch {
            try {
                val page = load(nextPage, PAGE_SIZE)
                nextPage++
                _state.update {
                    val items = (it.items + page.items).distinctBy(key)
                    // An empty page ends the list, even if the total says otherwise.
                    PagerState(items, if (page.items.isEmpty()) items.size else page.total, false)
                }
            } catch (error: ApiException) {
                _state.update { it.copy(loading = false, error = error) }
            }
        }
    }

    private companion object {
        const val PAGE_SIZE = 24
    }
}

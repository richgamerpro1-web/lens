package com.sociallens.ai.data

import android.net.Uri
import com.sociallens.ai.data.api.ApiClient
import com.sociallens.ai.data.api.ApiException
import com.sociallens.ai.data.api.SearchResponse
import com.sociallens.ai.data.db.SearchDao
import com.sociallens.ai.data.db.SearchEntity
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Runs searches and keeps their local history, including small previews. */
class SearchRepository(
    private val api: ApiClient,
    private val dao: SearchDao,
    private val images: ImagePreparer,
    private val settings: StateFlow<AppSettings>,
    private val previewDirectory: File,
    private val io: CoroutineDispatcher,
) {
    /** A new preview has no database row yet, so the clean-up must not run in between. */
    private val previewLock = Mutex()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun history(limit: Int): Flow<List<SearchEntity>> =
        settings.map { it.serverUrl }.distinctUntilChanged()
            .flatMapLatest { dao.observe(it, limit) }

    /** Returns the search id. The local record is written only if the user keeps history. */
    suspend fun search(image: File?, postUrl: String?, keywords: String?): String {
        val current = settings.value
        val response = api.search(image, postUrl, keywords)
        if (current.saveHistory) remember(response, current.serverUrl, image, response.ai?.keywords ?: keywords ?: postUrl)
        return response.searchId
    }

    private suspend fun remember(
        response: SearchResponse,
        serverUrl: String,
        image: File?,
        queryText: String?,
    ) = previewLock.withLock {
        val preview = image?.let { File(previewDirectory, "${response.searchId}.jpg") }
        if (preview != null) images.prepare(Uri.fromFile(image), preview, PREVIEW_EDGE)
        dao.insert(
            SearchEntity(
                searchId = response.searchId,
                serverUrl = serverUrl,
                createdAt = System.currentTimeMillis(),
                previewFile = preview?.path,
                queryText = queryText,
                exactCount = response.counts["exact"] ?: 0,
                similarCount = response.counts["similar"] ?: 0,
                topicCount = response.counts["topic"] ?: 0,
            ),
        )
    }

    /** Local data goes at once. Returns false if the server copy still has to be deleted. */
    suspend fun delete(searchId: String): Boolean {
        dao.markDeleted(searchId)
        return finishDeletes()
    }

    suspend fun deleteAll(): Boolean {
        dao.markAllDeleted(settings.value.serverUrl)
        return finishDeletes()
    }

    /** Removes orphaned previews, and retries deletes the server has not confirmed yet. */
    suspend fun finishDeletes(): Boolean {
        previewLock.withLock {
            withContext(io) {
                val keep = dao.previewFiles().toSet()
                previewDirectory.listFiles()?.filter { it.path !in keep }?.forEach { it.delete() }
            }
        }
        return try {
            for (search in dao.pendingDeletes(settings.value.serverUrl)) {
                api.deleteSearch(search.searchId)
                dao.remove(search.searchId)
            }
            true
        } catch (_: ApiException) {
            false
        }
    }

    private companion object {
        const val PREVIEW_EDGE = 240
    }
}

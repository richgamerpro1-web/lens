package com.sociallens.ai.data.api

import com.sociallens.ai.data.AppSettings
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response

sealed class ApiException(cause: Throwable? = null) : Exception(cause) {
    class NotConfigured : ApiException()

    /** No usable answer: server off, wrong address, no network, or timeout. */
    class Unreachable(cause: IOException) : ApiException(cause)

    /** The server refused; [serverMessage] is written for the user. */
    class Rejected(val status: Int, val code: String, val serverMessage: String?) : ApiException()

    /** Something answered, but not a Social Lens server. */
    class UnexpectedAnswer : ApiException()
}

/** Adds the API key only to requests for the configured server, never to any other host. */
class ApiKeyInterceptor(private val settings: StateFlow<AppSettings>) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val current = settings.value
        val server = current.serverUrl.toHttpUrlOrNull()
        val isServer = server != null && request.url.scheme == server.scheme &&
            request.url.host == server.host && request.url.port == server.port
        if (!isServer || current.apiKey.isEmpty()) return chain.proceed(request)
        return chain.proceed(request.newBuilder().header("X-API-Key", current.apiKey).build())
    }
}

fun createHttpClient(settings: StateFlow<AppSettings>): OkHttpClient = OkHttpClient.Builder()
    .addInterceptor(ApiKeyInterceptor(settings))
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(180, TimeUnit.SECONDS) // A live search waits for the slowest platform.
    .writeTimeout(60, TimeUnit.SECONDS)
    // A redirect must not send an image or the key to another address, or from https to http.
    .followRedirects(false)
    .followSslRedirects(false)
    .build()

class ApiClient(
    private val http: OkHttpClient,
    private val settings: StateFlow<AppSettings>,
    private val io: CoroutineDispatcher,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun health(): Health = get("health")

    suspend fun stats(): Stats = get("stats")

    suspend fun platforms(): List<PlatformStatus> = get("platforms")

    /**
     * Runs a search and returns its id and counts. Keywords also search the platforms live, which
     * takes about half a minute.
     */
    suspend fun search(image: File?, postUrl: String?, keywords: String?): SearchResponse {
        val current = settings.value
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("similar_threshold", current.similarThreshold.toString())
            .addFormDataPart("exact_max_distance", current.exactMaxDistance.toString())
            .addFormDataPart("save_history", current.saveHistory.toString())
            .addFormDataPart("ai_assist", (current.aiAssist == true).toString())
            .addFormDataPart("page_size", "1")
        image?.let { body.addImage(it) }
        postUrl?.let { body.addFormDataPart("post_url", it) }
        keywords?.let { body.addFormDataPart("keywords", it) }
        return decode(Request.Builder().url(url("search")).post(body.build()))
    }

    suspend fun searchResults(
        searchId: String,
        platform: Platform?,
        match: MatchType?,
        sort: SortOrder,
        page: Int,
        pageSize: Int,
    ): SearchResponse = get("search", searchId) {
        platform?.let { addQueryParameter("platform", it.wireName) }
        match?.let { addQueryParameter("match", it.wireName) }
        addQueryParameter("sort", sort.wireName)
        addQueryParameter("page", page.toString())
        addQueryParameter("page_size", pageSize.toString())
    }

    /** Stores an image on the server. Call only after the user agreed to that. */
    suspend fun addToCollection(image: File?, sourceUrl: String, caption: String): IndexResponse {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("source_url", sourceUrl)
            .addFormDataPart("store_consent", "true")
        if (caption.isNotBlank()) body.addFormDataPart("caption", caption.trim())
        image?.let { body.addImage(it) }
        return decode(Request.Builder().url(url("images", "index")).post(body.build()))
    }

    suspend fun images(platform: Platform?, page: Int, pageSize: Int): ImagePage = get("images") {
        platform?.let { addQueryParameter("platform", it.wireName) }
        addQueryParameter("page", page.toString())
        addQueryParameter("page_size", pageSize.toString())
    }

    suspend fun deleteImage(id: String) = delete("images", id)

    suspend fun deleteSearch(id: String) = delete("history", id)

    /** Writes the results of a search, or the whole collection, as CSV. */
    suspend fun exportCsv(searchId: String?, open: () -> OutputStream) {
        val address = url("export", "csv") {
            searchId?.let { addQueryParameter("search_id", it) }
        }
        execute(Request.Builder().url(address)) { response ->
            open().use { response.body.byteStream().copyTo(it) }
        }
    }

    private fun MultipartBody.Builder.addImage(file: File) =
        addFormDataPart("file", "image.jpg", file.asRequestBody("image/jpeg".toMediaType()))

    private fun url(vararg path: String, query: HttpUrl.Builder.() -> Unit = {}): HttpUrl {
        val current = settings.value
        if (!current.isConfigured) throw ApiException.NotConfigured()
        val builder = current.serverUrl.toHttpUrl().newBuilder()
        path.forEach(builder::addPathSegment)
        return builder.apply(query).build()
    }

    private suspend inline fun <reified T> get(
        vararg path: String,
        noinline query: HttpUrl.Builder.() -> Unit = {},
    ): T = decode(Request.Builder().url(url(*path, query = query)))

    /** Succeeds too when the item is already gone, because that is what the user wanted. */
    private suspend fun delete(vararg path: String) {
        try {
            execute(Request.Builder().url(url(*path)).delete()) { }
        } catch (error: ApiException.Rejected) {
            if (error.code != "not_found") throw error
        }
    }

    private suspend inline fun <reified T> decode(request: Request.Builder): T =
        execute(request) { json.decodeFromString<T>(it.body.string()) }

    private suspend fun <T> execute(request: Request.Builder, read: (Response) -> T): T =
        withContext(io) {
            try {
                http.newCall(request.build()).await().use { response ->
                    if (!response.isSuccessful) throw rejection(response)
                    read(response)
                }
            } catch (error: IOException) {
                throw ApiException.Unreachable(error)
            } catch (_: SerializationException) {
                throw ApiException.UnexpectedAnswer()
            }
        }

    private fun rejection(response: Response): ApiException {
        val detail = try {
            json.decodeFromString<ErrorBody>(response.body.string()).error
        } catch (_: SerializationException) {
            return ApiException.UnexpectedAnswer()
        }
        return ApiException.Rejected(response.code, detail.code, detail.message)
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) =
            continuation.resume(response) { _, value, _ -> value.close() }

        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
    })
}

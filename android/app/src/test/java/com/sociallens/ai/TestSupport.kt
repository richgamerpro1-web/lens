package com.sociallens.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.sociallens.ai.data.AppSettings
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

val app: SocialLensApp get() = ApplicationProvider.getApplicationContext()

/** Answers like the real backend; response bodies were copied from it. */
class FakeServer : Dispatcher() {
    val web = MockWebServer().apply { dispatcher = this@FakeServer }
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    /** Total results; pages are cut from this list. */
    @Volatile var resultCount = 3
    @Volatile var livePlatforms = listOf("bluesky", "mastodon")
    @Volatile var aiProviders = "[]"
    @Volatile var ai = "null"
    /** The "live" part of search answers. */
    @Volatile var live = "[]"
    @Volatile var failure: MockResponse? = null
    @Volatile var deleteFailure: MockResponse? = null

    fun start() {
        web.start()
        app.container.settings.update {
            AppSettings(serverUrl = web.url("/").toString().trimEnd('/'), apiKey = "rahasia")
        }
    }

    fun requested(method: String, path: String) =
        requests.filter { it.method == method && it.url.encodedPath == path }

    override fun dispatch(request: RecordedRequest): MockResponse {
        requests += request
        failure?.let { return it }
        val path = request.url.encodedPath
        return when {
            request.method == "DELETE" -> deleteFailure ?: json("""{"deleted":1}""")
            path == "/health" -> json("""{"status":"ok","version":"1.0.0","live_platforms":${livePlatforms.map { "\"$it\"" }},
                "ai_providers":$aiProviders}""")
            path == "/stats" ->
                json("""{"indexed_images":7,"saved_searches":4,"matches_found":1234}""")
            path == "/platforms" -> json(platforms())
            path == "/images/index" -> json("""{"created":1,"items":[${image(0)}]}""")
            path == "/images" -> json("""{"items":[${image(0)},${image(1)}],"total":2}""")
            path == "/export/csv" -> MockResponse(body = "platform\nx\n")
            path.startsWith("/search") -> json(results(request))
            else -> error(404, "not_found", "Tidak ditemukan.")
        }
    }

    private fun results(request: RecordedRequest): String {
        val url = request.url
        val platform = url.queryParameter("platform")
        val match = url.queryParameter("match")
        val page = url.queryParameter("page")?.toInt() ?: 1
        val pageSize = url.queryParameter("page_size")?.toInt() ?: 1
        val all = (0 until resultCount).filter {
            (platform == null || PLATFORM_NAMES[it % 3] == platform) &&
                (match == null || kindOf(it) == match)
        }
        val items = all.drop((page - 1) * pageSize).take(pageSize).joinToString(",") {
            val kind = kindOf(it)
            val score = if (it == 0) "0.9688" else if (it == 1) "0.81" else "null"
            """{"image":${image(it)},"match_type":"$kind","score":$score,"score_kind":"-"}"""
        }
        return """{"search_id":"cari-1","created_at":"2026-12-29T00:00:00.000Z",
            "counts":{"all":$resultCount,"threads":1,"x":1,"tiktok":1,"exact":1,"similar":1,"topic":1},
            "items":[$items],"total":${all.size},"platforms":${platforms()},"live":$live,"ai":$ai}"""
    }

    private fun kindOf(index: Int) = when (index) {
        0 -> "exact"
        1 -> "similar"
        else -> "topic"
    }

    private fun platforms() = (PLATFORM_NAMES + livePlatforms).distinct().joinToString(",", "[", "]") {
        """{"platform":"$it","automatic_search_available":${it in livePlatforms},
            "automatic_search_message":"Pencarian otomatis belum tersedia.",
            "post_import_available":${it == "x"},"post_import_message":"Butuh token $it"}"""
    }

    companion object {
        private val PLATFORM_NAMES = listOf("x", "threads", "tiktok")

        fun image(index: Int) = """{"id":"gambar-$index","platform":"${PLATFORM_NAMES[index % 3]}",
            "source_url":"https://x.com/a/status/$index","caption":"Keterangan $index",
            "author":"pengguna_$index","posted_at":${if (index == 1) "null" else "\"2026-12-24T01:03:55.000Z\""},
            "indexed_at":"2026-12-28T10:00:00.000Z","thumbnail_path":"/images/gambar-$index/thumbnail"}"""

        fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code)
            .addHeader("Content-Type", "application/json").body(body).build()

        fun error(code: Int, name: String, message: String) =
            json("""{"error":{"code":"$name","message":"$message"}}""", code)
    }
}

/** A picture with a red left half and a blue right half, so rotation is visible. */
fun writePicture(
    file: File,
    width: Int,
    height: Int,
    format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG,
): File {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).apply {
        drawColor(Color.BLUE)
        drawRect(0f, 0f, width / 2f, height.toFloat(), Paint().apply { color = Color.RED })
    }
    file.parentFile?.mkdirs()
    file.outputStream().use { bitmap.compress(format, 95, it) }
    return file
}

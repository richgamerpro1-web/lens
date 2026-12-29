package com.sociallens.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import com.sociallens.ai.data.UnreadableImageException
import com.sociallens.ai.data.api.ApiException
import com.sociallens.ai.data.api.MatchType
import com.sociallens.ai.data.api.Platform
import com.sociallens.ai.data.api.SortOrder
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Image preparation, the API client and local storage, on real files, HTTP and SQLite. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DataTest {
    private val server = FakeServer()
    private val container get() = app.container
    private val picture get() = File(app.cacheDir, "test/source")
    private val prepared get() = File(app.cacheDir, "test/prepared.jpg")

    @Before fun start() = server.start()

    @After fun stop() = server.web.close()

    private fun prepare(): Bitmap {
        runBlocking { container.images.prepare(Uri.fromFile(picture), prepared) }
        return BitmapFactory.decodeFile(prepared.path)
    }

    @Test
    fun `every supported format becomes a JPEG`() {
        @Suppress("DEPRECATION")
        for (format in listOf(
            Bitmap.CompressFormat.JPEG, Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.WEBP,
        )) {
            writePicture(picture, 300, 200, format)
            val result = prepare()
            assertEquals("$format", 300 to 200, result.width to result.height)
            assertTrue(Color.red(result.getPixel(20, 100)) > 200)
            val header = prepared.readBytes().take(2)
            assertEquals(listOf(0xFF.toByte(), 0xD8.toByte()), header)
        }
    }

    @Test
    fun `a large picture is reduced before upload`() {
        writePicture(picture, 6000, 4000)
        val result = prepare()
        assertEquals(1600 to 1067, result.width to result.height)
        assertTrue(prepared.length() < 1_000_000)
    }

    @Test
    fun `camera rotation is applied and EXIF is dropped`() {
        writePicture(picture, 300, 200)
        ExifInterface(picture.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, "6")
            setAttribute(ExifInterface.TAG_MAKE, "MerekRahasia")
            saveAttributes()
        }
        val result = prepare()
        assertEquals(200 to 300, result.width to result.height)
        assertTrue("left half is on top now", Color.red(result.getPixel(100, 20)) > 200)
        assertTrue("right half is below", Color.blue(result.getPixel(100, 280)) > 200)
        assertNull(ExifInterface(prepared.path).getAttribute(ExifInterface.TAG_MAKE))
    }

    @Test
    fun `a file that is not an image is refused`() {
        picture.parentFile!!.mkdirs()
        picture.writeText("bukan gambar")
        assertThrows(UnreadableImageException::class.java) { prepare() }
    }

    @Test
    fun `a search sends the image and the settings, and is remembered with a preview`() = runBlocking {
        container.settings.update { it.copy(similarThreshold = 0.8f, exactMaxDistance = 4) }
        writePicture(prepared, 400, 300)
        assertEquals("cari-1", container.searches.search(prepared, null, null))

        val request = server.requested("POST", "/search").single()
        assertEquals("rahasia", request.headers["X-API-Key"])
        val body = request.body!!.utf8()
        assertTrue("0.8" in body && "exact_max_distance" in body && "image/jpeg" in body)

        val saved = container.searches.history(10).first().single()
        assertEquals(Triple(1, 1, 1), Triple(saved.exactCount, saved.similarCount, saved.topicCount))
        assertEquals(240, BitmapFactory.decodeFile(saved.previewFile).width)
    }

    @Test
    fun `nothing is remembered when history is off`() = runBlocking {
        container.settings.update { it.copy(saveHistory = false) }
        writePicture(prepared, 400, 300)
        container.searches.search(prepared, null, null)
        assertTrue(container.searches.history(10).first().isEmpty())
        assertTrue(File(app.filesDir, "previews").listFiles().isNullOrEmpty())
        val body = server.requested("POST", "/search").single().body!!.utf8()
        assertTrue(Regex("save_history\"\\s+false").containsMatchIn(body))
    }

    @Test
    fun `deleting history removes the preview, and retries the server later`() = runBlocking {
        writePicture(prepared, 400, 300)
        container.searches.search(prepared, null, null)
        val preview = File(container.searches.history(10).first().single().previewFile!!)
        assertTrue(preview.exists())

        server.deleteFailure = FakeServer.error(500, "internal_error", "Rusak.")
        assertFalse(container.searches.delete("cari-1"))
        assertFalse(preview.exists())
        assertTrue(container.searches.history(10).first().isEmpty())

        server.deleteFailure = null
        assertTrue(container.searches.finishDeletes())
        assertEquals(2, server.requested("DELETE", "/history/cari-1").size)
        assertTrue(container.searches.finishDeletes())
        assertEquals("nothing left to retry", 2, server.requested("DELETE", "/history/cari-1").size)
    }

    @Test
    fun `cleaning up never removes the preview of a search in progress`() = runBlocking {
        writePicture(prepared, 400, 300)
        repeat(30) {
            val cleaning = launch(Dispatchers.IO) { repeat(5) { container.searches.finishDeletes() } }
            container.searches.search(prepared, null, null)
            cleaning.join()
            assertTrue(File(container.searches.history(1).first().single().previewFile!!).exists())
        }
    }

    @Test
    fun `history belongs to the server that created it`() = runBlocking {
        container.searches.search(null, "https://x.com/a/status/1", null)
        assertEquals(1, container.searches.history(10).first().size)
        container.settings.update { it.copy(serverUrl = "http://10.0.0.9:8000") }
        assertTrue(container.searches.history(10).first().isEmpty())
    }

    @Test
    fun `filters, sorting and paging reach the server`() = runBlocking {
        container.api.searchResults(
            "cari-1", Platform.THREADS, MatchType.SIMILAR, SortOrder.LEAST_SIMILAR, 2, 24,
        )
        assertEquals(
            "platform=threads&match=similar&sort=similarity_asc&page=2&page_size=24",
            server.requested("GET", "/search/cari-1").single().url.encodedQuery,
        )
    }

    @Test
    fun `failures are told apart`() {
        fun failure(): ApiException = assertThrows(ApiException::class.java) {
            runBlocking { container.api.stats() }
        }
        server.failure = FakeServer.error(413, "file_too_large", "Terlalu besar.")
        val rejected = failure() as ApiException.Rejected
        assertEquals("file_too_large" to "Terlalu besar.", rejected.code to rejected.serverMessage)

        server.failure = MockResponse(body = "<html>router</html>")
        assertTrue(failure() is ApiException.UnexpectedAnswer)
        server.failure = MockResponse(code = 502, body = "Bad gateway")
        assertTrue(failure() is ApiException.UnexpectedAnswer)

        server.web.close()
        assertTrue(failure() is ApiException.Unreachable)

        container.settings.update { it.copy(serverUrl = "") }
        assertTrue(failure() is ApiException.NotConfigured)
    }

    @Test
    fun `the API key never goes to another host, not even through a redirect`() {
        val other = FakeServer()
        other.web.start()
        val foreign = other.web.url("/stats")
        container.http.newCall(okhttp3.Request.Builder().url(foreign).build()).execute().close()
        assertNull(other.requests.single().headers["X-API-Key"])

        server.failure = MockResponse.Builder().code(307)
            .addHeader("Location", foreign.toString()).build()
        assertThrows(ApiException::class.java) { runBlocking { container.api.stats() } }
        assertEquals(1, other.requests.size)
        other.web.close()
    }

    @Test
    fun `CSV is written as received`() = runBlocking {
        val output = ByteArrayOutputStream()
        container.api.exportCsv("cari-1") { output }
        assertEquals("platform\nx\n", output.toString())
        val request = server.requested("GET", "/export/csv").single()
        assertEquals("cari-1", request.url.queryParameter("search_id"))
    }

    @Test
    fun `settings survive a restart`() {
        container.settings.update { it.copy(similarThreshold = 0.71f, consentedServer = "a") }
        val reloaded = com.sociallens.ai.data.SettingsStore(app).settings.value
        assertEquals(container.settings.settings.value, reloaded)
        assertFalse("consent is tied to one server", reloaded.hasUploadConsent)
    }
}

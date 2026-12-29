package com.sociallens.ai

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.sociallens.ai.data.AppSettings
import com.sociallens.ai.data.ThemeMode
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Drives the whole app, from taps to HTTP, on a small 320 x 480 dp screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "in-w320dp-h480dp-hdpi")
class AppUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val server = FakeServer()
    private lateinit var activity: ActivityScenario<MainActivity>

    @Before fun start() = server.start()

    @After fun stop() {
        if (::activity.isInitialized) activity.close()
        server.web.close()
    }

    private fun launch(intent: Intent = Intent(app, MainActivity::class.java)) {
        activity = ActivityScenario.launch(intent)
    }

    private fun waitFor(matcher: SemanticsMatcher) =
        compose.waitUntil("$matcher", 10_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }

    private fun waitForText(text: String) = waitFor(hasText(text, substring = true))

    private fun screenshot(name: String) {
        val directory = File(System.getProperty("screenshots") ?: return)
        directory.mkdirs()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun giveConsent() =
        app.container.settings.update { it.copy(consentedServer = it.serverUrl) }

    private fun searchByLink() {
        launch()
        compose.onNodeWithTag("query_field").performTextInput("https://x.com/a/status/1")
        compose.onNodeWithTag("search_button").performScrollTo().performClick()
    }

    @Test
    fun `without a server the app asks to connect one`() {
        app.container.settings.update { AppSettings() }
        launch()
        compose.onNodeWithText("Buka pengaturan").performScrollTo().performClick()
        compose.onNodeWithTag("server_address").performTextInput("http://contoh.id")
        compose.onNodeWithTag("server_connect").performClick()
        waitForText("harus memakai https")
        assertEquals("", app.container.settings.settings.value.serverUrl)
    }

    @Test
    fun `connecting shows the version and platform status`() {
        val address = app.container.settings.settings.value.serverUrl
        app.container.settings.update { AppSettings() }
        launch()
        compose.onNodeWithContentDescription("Pengaturan").performClick()
        compose.onNodeWithTag("server_address").performTextInput(address)
        compose.onNodeWithTag("server_key").performTextInput("rahasia")
        compose.onNodeWithTag("server_connect").performScrollTo().performClick()
        waitForText("Terhubung ke server versi 1.0.0")
        compose.onNodeWithText("Butuh token tiktok").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `nothing is sent before the user agrees`() {
        searchByLink()
        waitForText("Kirim pencarian ke server?")
        screenshot("consent")
        compose.onNodeWithText("Batal").performClick()
        assertTrue(server.requested("POST", "/search").isEmpty())

        compose.onNodeWithTag("search_button").performScrollTo().performClick()
        compose.onNodeWithText("Setuju dan cari").performClick()
        waitForText("3 hasil")
        assertEquals(1, server.requested("POST", "/search").size)
    }

    @Test
    fun `an image shared from another app can be searched`() {
        giveConsent()
        val file = writePicture(File(app.cacheDir, "shared.jpg"), 800, 600)
        val uri = Uri.parse("content://com.example.gallery/1")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { file.inputStream() }
        launch(
            Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND)
                .setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri),
        )
        waitFor(hasTestTag("preview"))
        // Without scrolling: the button must come into view by itself.
        compose.waitUntil(5_000) {
            compose.onNodeWithTag("search_button").isDisplayed()
        }
        compose.onNodeWithTag("search_button").assertIsEnabled()
        screenshot("home_preview")
        compose.onNodeWithTag("search_button").performClick()
        waitForText("3 hasil")
    }

    @Test
    fun `keywords search the platforms live, together with an image`() {
        server.live = """[{"platform":"threads","available":true,"found":15,"error":null},
            {"platform":"x","available":true,"found":0,"error":"Kuota gratis pencarian tercapai."},
            {"platform":"tiktok","available":false,"found":0,"error":null},
            {"platform":"bluesky","available":true,"found":30,"error":null}]"""
        giveConsent()
        launch()
        waitForText("Isi kata kunci untuk mencari langsung")
        compose.onNodeWithTag("query_field").performTextInput("kartu kucing")
        activity.onActivity {
            val file = writePicture(File(app.cacheDir, "shared.jpg"), 800, 600)
            val uri = Uri.parse("content://com.example.gallery/2")
            shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { file.inputStream() }
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(
                it,
                Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri),
            )
        }
        waitFor(hasTestTag("preview"))
        compose.onNodeWithTag("search_button").performScrollTo().performClick()
        waitForText("Ditemukan langsung: Threads 15 · Bluesky 30")
        waitForText("Belum aktif di server: TikTok")
        waitForText("X: Kuota gratis pencarian tercapai.")
        screenshot("live")
        val body = server.requested("POST", "/search").single().body!!.utf8()
        assertTrue("kartu kucing" in body && "image/jpeg" in body && "post_url" !in body)

        compose.onNodeWithText("Sesuai Kata Kunci (1)").performScrollTo().performClick()
        waitForText("Keterangan 2")
        assertTrue(
            "no percentage without a score",
            compose.onAllNodesWithText("% mirip", substring = true).fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithContentDescription("Kembali").performClick()
        compose.onNodeWithText("Riwayat").performClick()
        waitForText("kartu kucing")
        waitForText("1 sesuai kata kunci")
    }

    private fun shareImage() {
        val file = writePicture(File(app.cacheDir, "shared.jpg"), 800, 600)
        val uri = Uri.parse("content://com.example.gallery/3")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { file.inputStream() }
        launch(
            Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND)
                .setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri),
        )
        waitFor(hasTestTag("preview"))
    }

    @Test
    fun `an outside AI needs its own consent and explains what it searched`() {
        server.aiProviders = """["OVHcloud"]"""
        server.ai = """{"provider":"OVHcloud","description":"Seekor kucing.",
            "keywords":"kucing belang","keywords_en":"tabby cat","error":null}"""
        server.live = """[{"platform":"threads","available":true,"found":9,"error":null,
            "broadened_to":"kucing, belang"}]"""
        giveConsent() // Agreed to the server earlier, before it had an AI.
        shareImage()
        waitForText("Isi kata kunci untuk mencari langsung")
        compose.onNodeWithTag("search_button").performScrollTo().performClick()
        waitForText("AI pihak ketiga (OVHcloud)")
        // What the AI gets must be readable next to the buttons, without scrolling.
        compose.onNodeWithText("AI pihak ketiga (OVHcloud)", substring = true).assertIsDisplayed()
        screenshot("consent_ai")
        assertTrue(server.requested("POST", "/search").isEmpty())
        compose.onNodeWithText("Pakai AI").performClick()
        waitForText("AI mencari “kucing belang / tabby cat”")
        waitForText("Seekor kucing. · OVHcloud")
        waitForText("Threads diperluas ke: kucing, belang")
        screenshot("ai")
        val body = server.requested("POST", "/search").single().body!!.utf8()
        assertTrue(Regex("ai_assist\"\\s+true").containsMatchIn(body))
    }

    @Test
    fun `refusing the AI still searches, without it`() {
        server.aiProviders = """["OVHcloud"]"""
        shareImage()
        waitForText("Isi kata kunci untuk mencari langsung")
        compose.onNodeWithTag("search_button").performScrollTo().performClick()
        compose.onNodeWithText("Tanpa AI").performClick()
        waitForText("3 hasil")
        val body = server.requested("POST", "/search").single().body!!.utf8()
        assertTrue(Regex("ai_assist\"\\s+false").containsMatchIn(body))
        assertEquals(false, app.container.settings.settings.value.aiAssist)
    }

    @Test
    fun `an unreadable image is reported within view`() {
        launch(
            Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, Uri.parse("content://com.example.gone/1")),
        )
        waitForText("Gambar tidak dapat dibaca")
        compose.waitUntil(5_000) {
            compose.onNodeWithText("Gambar tidak dapat dibaca", substring = true).isDisplayed()
        }
    }

    @Test
    fun `results can be filtered, sorted, saved and opened`() {
        giveConsent()
        searchByLink()
        waitForText("3 hasil")
        waitForText("96% mirip")
        waitForText("Hanya koleksi Anda yang dicari")
        waitForText("@pengguna_0")
        waitForText("24 Des 2026")
        screenshot("results")

        compose.onNodeWithText("TikTok (1)").performScrollTo().performClick()
        waitForText("1 hasil")
        assertEquals("tiktok", server.requests.last { it.url.encodedPath == "/search/cari-1" }
            .url.queryParameter("platform"))
        compose.onNodeWithText("All (3)").performScrollTo().performClick()
        compose.onNodeWithText("Exact Match (1)").performScrollTo().performClick()
        waitForText("1 hasil")
        compose.onNodeWithContentDescription("Urutkan").performClick()
        compose.onNodeWithText("Paling tidak mirip").performClick()
        compose.waitUntil(5_000) {
            server.requests.any { it.url.queryParameter("sort") == "similarity_asc" }
        }
        waitFor(hasContentDescription("Simpan ke favorit"))
        val grid = compose.onNode(hasScrollToIndexAction() and hasTestTag("image_grid"))
        grid.performScrollToIndex(1)
        compose.onNodeWithContentDescription("Simpan ke favorit").performClick()
        waitFor(hasContentDescription("Hapus dari favorit"))
        compose.onNodeWithText("Buka sumber").performScrollTo().performClick()
        val opened = shadowOf(app).nextStartedActivity
        assertEquals("https://x.com/a/status/0", opened.dataString)
        compose.onNodeWithText("@pengguna_0", substring = true).performClick()
        assertEquals(
            "the card itself leads to the post too",
            "https://x.com/a/status/0", shadowOf(app).nextStartedActivity?.dataString,
        )

        compose.onNodeWithContentDescription("Kembali").performClick()
        compose.onNodeWithText("Favorit").performClick()
        waitForText("Keterangan 0")
        waitForText("@pengguna_")
        screenshot("favorites")
        compose.onNodeWithContentDescription("Hapus dari favorit").performClick()
        waitForText("Belum ada favorit")
    }

    @Test
    fun `more results load while scrolling`() {
        server.resultCount = 60
        giveConsent()
        searchByLink()
        waitForText("60 hasil")
        val grid = compose.onNodeWithTag("image_grid")
        grid.performScrollToIndex(20)
        compose.waitUntil(10_000) {
            server.requests.any { it.url.queryParameter("page") == "2" }
        }
        compose.waitForIdle()
        grid.performScrollToIndex(45)
        compose.waitUntil(10_000) {
            server.requests.any { it.url.queryParameter("page") == "3" }
        }
        val pages = server.requested("GET", "/search/cari-1").map { it.url.queryParameter("page") }
        assertEquals("each page is loaded once", listOf("1", "2", "3"), pages)
    }

    @Test
    fun `no match shows an honest empty state`() {
        server.resultCount = 0
        giveConsent()
        searchByLink()
        waitForText("Tidak ada yang cocok")
        waitForText("Hanya koleksi Anda yang dicari")
        screenshot("empty")
    }

    @Test
    fun `a dead server shows an error and the app recovers`() {
        server.failure = FakeServer.error(503, "x", "Sedang rusak.")
        launch()
        waitForText("Sedang rusak.")
        compose.onNodeWithText("Koleksi").performClick()
        waitForText("Terjadi masalah")
        screenshot("error")
        server.failure = null
        compose.onNodeWithText("Coba lagi").performClick()
        waitForText("2 hasil")
    }

    @Test
    fun `an unreachable server is explained`() {
        server.web.close()
        launch()
        waitForText("Server tidak dapat dihubungi")
    }

    @Test
    fun `deleting from the collection needs confirmation`() {
        launch()
        compose.onNodeWithText("Koleksi").performClick()
        waitForText("Keterangan 0")
        compose.onAllNodes(hasContentDescription("Hapus")).onFirst().performClick()
        compose.onNodeWithText("Hapus gambar ini?").assertIsDisplayed()
        assertTrue(server.requested("DELETE", "/images/gambar-0").isEmpty())
        compose.onNodeWithText("Hapus").performClick()
        waitForText("1 hasil")
        assertEquals(1, server.requested("DELETE", "/images/gambar-0").size)
        assertTrue(compose.onAllNodesWithText("Keterangan 0").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `a shared link opens the add form, which needs consent`() {
        launch(
            Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Lihat https://x.com/a/status/9 keren"),
        )
        waitForText("https://x.com/a/status/9")
        waitForText("Gambar opsional") // The fake server has a token for X.
        compose.onNodeWithTag("add_submit").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("add_consent").performScrollTo().performClick()
        screenshot("add")
        compose.onNodeWithTag("add_submit").performScrollTo().assertIsEnabled().performClick()
        waitForText("Keterangan 0")
        assertTrue("store_consent" in server.requested("POST", "/images/index").single().body!!.utf8())
    }

    @Test
    fun `an image is required when the server cannot import from the platform`() {
        launch(
            Intent(app, MainActivity::class.java).setAction(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "https://vt.tiktok.com/ZSabc/"),
        )
        waitForText("Impor otomatis dari TikTok belum tersedia")
        compose.onNodeWithTag("add_consent").performScrollTo().performClick()
        compose.onNodeWithTag("add_submit").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun `history lists, reopens and clears searches`() {
        giveConsent()
        searchByLink()
        waitForText("3 hasil")
        compose.onNodeWithContentDescription("Kembali").performClick()
        compose.onNodeWithText("Riwayat").performClick()
        waitFor(hasTestTag("history_row"))
        screenshot("history")
        compose.onNodeWithTag("history_row").performClick()
        waitForText("3 hasil")
        compose.onNodeWithContentDescription("Kembali").performClick()
        compose.onNodeWithContentDescription("Hapus semua riwayat").performClick()
        compose.onNodeWithText("Hapus").performClick()
        waitForText("Belum ada riwayat")
        compose.waitUntil(5_000) { server.requested("DELETE", "/history/cari-1").size == 1 }
        assertTrue(compose.onAllNodesWithTag("history_row").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `dark mode changes the colours`() {
        launch()
        waitForText("1.234")
        fun corner() = compose.onRoot().captureToImage().asAndroidBitmap().getPixel(2, 300)
        app.container.settings.update { it.copy(theme = ThemeMode.LIGHT) }
        compose.waitForIdle()
        val light = corner()
        screenshot("home_light")
        app.container.settings.update { it.copy(theme = ThemeMode.DARK) }
        compose.waitForIdle()
        screenshot("home_dark")
        assertTrue(android.graphics.Color.luminance(light) > 0.8f)
        assertTrue(android.graphics.Color.luminance(corner()) < 0.1f)
    }

    @Test
    fun `an invalid link cannot be searched`() {
        launch()
        compose.onNodeWithTag("query_field").performTextInput("https://example.com/a")
        waitForText("Bukan tautan Threads, X, TikTok, Bluesky")
        compose.onNodeWithTag("search_button").performScrollTo().assertIsNotEnabled()
    }
}

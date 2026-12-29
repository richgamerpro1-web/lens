package com.sociallens.ai

import com.sociallens.ai.data.PostLink
import com.sociallens.ai.data.ServerUrl
import com.sociallens.ai.data.api.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerUrlTest {
    private fun valid(url: String) = ServerUrl.Valid(url)

    @Test
    fun `local addresses default to http and public ones to https`() {
        assertEquals(valid("http://192.168.1.10:8000"), ServerUrl.parse(" 192.168.1.10:8000 "))
        assertEquals(valid("http://10.0.2.2:8000"), ServerUrl.parse("10.0.2.2:8000/"))
        assertEquals(valid("http://localhost:8000"), ServerUrl.parse("localhost:8000"))
        assertEquals(valid("https://lens.contoh.id"), ServerUrl.parse("lens.contoh.id"))
        assertEquals(valid("https://contoh.id/lens"), ServerUrl.parse("https://contoh.id/lens/"))
    }

    @Test
    fun `plain http to a public server is refused`() {
        for (url in listOf("http://lens.contoh.id", "http://8.8.8.8:8000", "http://172.32.0.1",
            "http://10.evil.com", "http://10.0.2.28000", "http://192.168.1.1.evil.com")) {
            assertEquals(url, ServerUrl.InsecurePublic, ServerUrl.parse(url))
        }
    }

    @Test
    fun `malformed addresses are refused`() {
        for (url in listOf("", "http://", "ftp://10.0.0.1", "https://user@contoh.id", "a b",
            "https://contoh.id?x=1")) {
            assertEquals(url, ServerUrl.Malformed, ServerUrl.parse(url))
        }
    }

    @Test
    fun `post links are recognised by host`() {
        assertEquals(Platform.X, PostLink.platformOf("https://twitter.com/a/status/1"))
        assertEquals(Platform.THREADS, PostLink.platformOf("https://www.threads.com/@a/post/b"))
        assertEquals(Platform.TIKTOK, PostLink.platformOf("https://vt.tiktok.com/ZSabc/"))
        assertEquals(Platform.BLUESKY, PostLink.platformOf("https://bsky.app/profile/a/post/b"))
        assertEquals(Platform.MASTODON, PostLink.platformOf("https://mastodon.social/@a/1"))
        assertNull(PostLink.platformOf("https://notx.com/a/status/1"))
        assertNull(PostLink.platformOf("bukan tautan"))
    }

    @Test
    fun `the post link is taken out of shared text`() {
        assertEquals(
            "https://vt.tiktok.com/ZSabc/",
            PostLink.findIn("Lihat (https://example.com) ini: https://vt.tiktok.com/ZSabc/, seru!"),
        )
        assertNull(PostLink.findIn("tidak ada tautan https://example.com"))
    }
}

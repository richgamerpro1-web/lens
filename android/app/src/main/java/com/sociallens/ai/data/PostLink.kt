package com.sociallens.ai.data

import com.sociallens.ai.data.api.Platform
import java.net.URI

/** Client-side recognition of post links, for quick feedback. The server does the full check. */
object PostLink {
    private val urlPattern = Regex("""https?://[^\s"'<>]+""")

    /** Share sheets send text such as "Lihat video ini! https://vt.tiktok.com/ZS..."; take the link. */
    fun findIn(text: String): String? =
        urlPattern.findAll(text).map { it.value.trimEnd('.', ',', ')', '!') }
            .firstOrNull { platformOf(it) != null }

    fun looksLikeLink(text: String) = "://" in text || platformOf("https://${text.trim()}") != null

    fun platformOf(link: String): Platform? {
        val host = runCatching { URI(link.trim()).host }.getOrNull()?.lowercase() ?: return null
        fun isHost(domain: String) = host == domain || host.endsWith(".$domain")
        return when {
            isHost("threads.com") || isHost("threads.net") -> Platform.THREADS
            isHost("x.com") || isHost("twitter.com") -> Platform.X
            isHost("tiktok.com") -> Platform.TIKTOK
            isHost("bsky.app") -> Platform.BLUESKY
            isHost("mastodon.social") -> Platform.MASTODON
            else -> null
        }
    }
}

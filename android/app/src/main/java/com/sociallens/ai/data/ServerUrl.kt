package com.sociallens.ai.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Validates the server address typed by the user. Plain http is only allowed on private networks. */
sealed interface ServerUrl {
    data class Valid(val url: String) : ServerUrl
    data object Malformed : ServerUrl
    data object InsecurePublic : ServerUrl

    companion object {
        fun parse(input: String): ServerUrl {
            val text = input.trim()
            val url = if ("://" in text) {
                text.toHttpUrlOrNull()
            } else {
                "https://$text".toHttpUrlOrNull()?.let {
                    if (it.isPrivate()) "http://$text".toHttpUrlOrNull() else it
                }
            }
            if (url == null || url.username.isNotEmpty() || url.query != null) return Malformed
            if (!url.isHttps && !url.isPrivate()) return InsecurePublic
            return Valid(url.toString().trimEnd('/'))
        }

        private fun HttpUrl.isPrivate(): Boolean {
            if (host == "localhost" || host.endsWith(".local") || host == "::1") return true
            val parts = host.split('.').map { it.toIntOrNull() ?: return false }
            if (parts.size != 4 || parts.any { it !in 0..255 }) return false
            val (a, b) = parts
            return a == 10 || a == 127 ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) ||
                (a == 169 && b == 254) ||
                (a == 100 && b in 64..127)
        }
    }
}

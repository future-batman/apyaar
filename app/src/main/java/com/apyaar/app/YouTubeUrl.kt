package com.apyaar.app

import java.net.URI

/**
 * Finds the video id in a pasted YouTube link. Pure Kotlin (no Android classes) so it is unit tested.
 * Mirrors server/src/youtube.js: the server checks every link again, this just gives a quick answer.
 */
object YouTubeUrl {
    private val ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val HOSTS = setOf(
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com",
        "youtube-nocookie.com", "www.youtube-nocookie.com", "youtu.be", "www.youtu.be"
    )

    fun isValidId(id: String?): Boolean = id != null && ID.matches(id)

    /** Accepts a link or a bare 11-character id. Returns the id, or null if it is not a YouTube video. */
    fun parse(input: String?): String? {
        val text = input?.trim().orEmpty()
        if (text.isEmpty() || text.length > 300) return null
        if (isValidId(text)) return text
        val withScheme =
            if (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) text
            else "https://$text"
        val uri = try {
            URI(withScheme)
        } catch (e: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host?.lowercase() ?: return null
        if (host !in HOSTS) return null
        val parts = (uri.path ?: "").split("/").filter { it.isNotEmpty() }
        val first = parts.firstOrNull()
        val id: String? = when {
            host == "youtu.be" || host == "www.youtu.be" -> first
            first == "watch" -> queryParam(uri.rawQuery, "v")
            first == "shorts" || first == "live" || first == "embed" || first == "v" -> parts.getOrNull(1)
            else -> null
        }
        return if (isValidId(id)) id else null
    }

    private fun queryParam(query: String?, name: String): String? {
        if (query == null) return null
        for (pair in query.split("&")) {
            val i = pair.indexOf('=')
            if (i > 0 && pair.substring(0, i) == name) return pair.substring(i + 1)
        }
        return null
    }
}

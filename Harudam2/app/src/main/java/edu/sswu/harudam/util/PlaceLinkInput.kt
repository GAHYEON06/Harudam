package edu.sswu.harudam.util

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Extracts a supported map URL only. Never treats a place name/address as a URL or a camera as a pin. */
object PlaceLinkInput {
    private val webUrl = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val naverHosts = setOf(
        "map.naver.com", "m.map.naver.com", "place.naver.com",
        "m.place.naver.com", "pcmap.place.naver.com"
    )
    private val googleHosts = setOf("google.com", "www.google.com", "maps.google.com")

    fun extract(text: String): String? {
        if (text.length > LinkLimits.MAX_SHARED_TEXT_LENGTH) return null
        val decoded = text.replace("&amp;", "&", ignoreCase = true)
        normalize(decoded.trim())?.let { return it }
        for (match in webUrl.findAll(decoded)) {
            val candidate = match.value.trimEnd('.', ',', ';', ')', ']', '}', '。', '，')
            normalize(candidate)?.let { return it }
        }
        // Android shared intents may contain an encoded browser fallback. No Intent is executed.
        val fallback = Regex("(?:^|;)S\\.browser_fallback_url=([^;]+)")
            .find(decoded)?.groupValues?.get(1)
        return fallback?.let {
            runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull()?.let(::normalize)
        }
    }

    fun normalize(raw: String): String? {
        if (raw.length > LinkLimits.MAX_SOURCE_URL_LENGTH || raw.any { it.isWhitespace() || it.code < 32 } || '\\' in raw) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (scheme !in setOf("http", "https") || uri.rawUserInfo != null || uri.port != -1) return null
        val path = uri.rawPath.orEmpty().ifEmpty { "/" }
        val supported = when {
            host == "naver.me" -> Regex("/[A-Za-z0-9_-]+/?").matches(path)
            host in naverHosts -> isNaverPlacePath(host, path, uri.rawQuery)
            host == "maps.app.goo.gl" -> Regex("/[A-Za-z0-9_-]+/?").matches(path)
            host == "goo.gl" -> Regex("/maps/[A-Za-z0-9_-]+/?").matches(path)
            host in googleHosts -> path == "/maps" || path.startsWith("/maps/") ||
                (host == "maps.google.com" && path == "/" && !uri.rawQuery.isNullOrBlank())
            else -> false
        }
        if (!supported) return null
        val normalized = "https://$host$path" + (uri.rawQuery?.let { "?$it" } ?: "")
        // Keep the user's original link; provider redirects have a separate bound.
        return normalized.takeIf { it.length <= LinkLimits.MAX_SOURCE_URL_LENGTH }
    }

    private fun isNaverPlacePath(host: String, path: String, query: String?): Boolean {
        if (Regex("/(?:place|restaurant|cafe|accommodation)/[0-9]+(?:/|$)").containsMatchIn(path)) return true
        val parameters = query.orEmpty().split('&').mapNotNull { part ->
            val pair = part.split('=', limit = 2)
            if (pair.size == 2) pair[0] to pair[1] else null
        }.toMap()
        if (host == "m.place.naver.com" && path == "/share") {
            return parameters["id"]?.matches(Regex("[0-9]+")) == true
        }
        val legacy = (host == "m.map.naver.com" && path == "/search2/site.naver") ||
            (host == "map.naver.com" && path == "/local/siteview.nhn")
        val id = if (legacy) parameters["code"] else if (path in setOf("/", "/index.nhn")) parameters["id"] else null
        return id?.matches(Regex("[0-9]+")) == true
    }
}

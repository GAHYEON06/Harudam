package edu.sswu.harudam.util

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress
import java.net.URLDecoder
import java.util.Locale

/** Web links remain links; their title is never interpreted as an address or coordinates. */
object WebLinkInput {
    private val webUrl = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val localSuffixes = setOf(
        "localhost", "local", "localdomain", "internal", "intranet", "lan", "home",
        "home.arpa", "invalid", "test", "example", "onion"
    )

    fun extract(text: String): String? {
        if (text.length > LinkLimits.MAX_SHARED_TEXT_LENGTH) return null
        val decoded = text.replace("&amp;", "&", ignoreCase = true)
        normalize(decoded.trim())?.let { return it }
        for (match in webUrl.findAll(decoded)) {
            normalize(match.value.trimEnd('.', ',', ';', ')', ']', '}', '。', '，'))
                ?.let { return it }
        }
        val fallback = Regex("(?:^|;)S\\.browser_fallback_url=([^;]+)")
            .find(decoded)?.groupValues?.get(1)
        return fallback?.let {
            runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull()?.let(::normalize)
        }
    }

    fun normalize(raw: String): String? {
        if (raw.length > LinkLimits.MAX_SOURCE_URL_LENGTH || raw.any { it.isWhitespace() || it.code < 32 } || '\\' in raw) return null
        // HttpUrl accepts encoded credentials; reject even empty user-info before canonicalization.
        val authority = Regex("^[A-Za-z][A-Za-z0-9+.-]*://([^/?#]*)").find(raw)
            ?.groupValues?.get(1) ?: return null
        if ('@' in authority) return null
        val url = raw.toHttpUrlOrNull() ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || !isPublicHost(url.host)) return null
        if (url.port != if (url.scheme == "https") 443 else 80) return null
        return url.toString().takeIf { it.length <= LinkLimits.MAX_SOURCE_URL_LENGTH }
    }

    fun isMapLink(raw: String): Boolean = PlaceLinkInput.normalize(raw) != null

    internal fun isPublicHost(raw: String): Boolean {
        val host = raw.lowercase(Locale.ROOT).trimEnd('.')
        if (host.isBlank() || localSuffixes.any { host == it || host.endsWith(".$it") }) return false
        if (':' in host || host.all { it.isDigit() || it == '.' }) {
            if (':' !in host && !Regex("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}").matches(host)) return false
            return runCatching { isPublicAddress(InetAddress.getByName(host)) }.getOrDefault(false)
        }
        if ('.' !in host || host.length > 253) return false
        return host.split('.').all { label ->
            label.length in 1..63 && Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?").matches(label)
        }
    }

    internal fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) return false
        val bytes = address.address.map { it.toInt() and 255 }
        if (bytes.size == 4) {
            val a = bytes[0]
            val b = bytes[1]
            val c = bytes[2]
            return !(a == 0 || a == 10 || a == 127 || a >= 224 ||
                (a == 100 && b in 64..127) || (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                (a == 192 && b == 0 && c in setOf(0, 2)) ||
                (a == 192 && b == 88 && c == 99) ||
                (a == 198 && b in 18..19) || (a == 198 && b == 51 && c == 100) ||
                (a == 203 && b == 0 && c == 113))
        }
        if (bytes.size != 16) return false
        // Only global-unicast IPv6; exclude documentation and IPv4-tunneling/transition blocks.
        if ((bytes[0] and 0xe0) != 0x20) return false
        if (bytes[0] == 0x20 && bytes[1] == 0x02) return false // 6to4 can embed a private IPv4.
        if (bytes[0] == 0x20 && bytes[1] == 0x01) {
            if (bytes[2] == 0x0d && bytes[3] == 0xb8) return false
            if (bytes[2] == 0 && bytes[3] == 0) return false // Teredo.
            if (bytes[2] == 0 && bytes[3] == 2) return false // Benchmarking.
            if (bytes[2] == 0 && (bytes[3] and 0xf0) in setOf(0x10, 0x20)) return false // ORCHID.
        }
        return true
    }
}

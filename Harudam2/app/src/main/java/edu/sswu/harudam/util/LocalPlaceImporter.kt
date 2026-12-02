package edu.sswu.harudam.util

import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.repository.PlaceImportException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.Charset
import java.util.Locale
import java.util.UUID

/** Public page/URL previews only. The caller must still let the user review the result. */
object LocalPlaceImporter {
    private const val MAX_BYTES = 1024 * 1024
    private const val TOTAL_TIMEOUT_NANOS = 20_000_000_000L
    private val naverHosts = setOf(
        "naver.me", "map.naver.com", "m.map.naver.com", "place.naver.com",
        "m.place.naver.com", "pcmap.place.naver.com"
    )
    private val googleHosts = setOf("google.com", "www.google.com", "maps.google.com")
    private val redirects = setOf(301, 302, 303, 307, 308)
    private val number = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")
    private val addressLabel = Regex(
        """,|(?:특별시|광역시|특별자치도|특별자치시)|(?:시|구|군|읍|면|동|리)\s|(?:로|길)\s*\d|丁目|番地|\b(?:street|road|avenue|boulevard|lane|drive|postcode|zip)\b|\b\d+\s+.+\b(?:st|rd|ave|blvd|ln|dr)\b""",
        RegexOption.IGNORE_CASE
    )
    private val categories = buildMap {
        listOf("Restaurant", "CafeOrCoffeeShop", "Bakery", "BarOrPub", "FoodEstablishment")
            .forEach { put(it, "FOOD") }
        listOf("Hotel", "LodgingBusiness", "Motel", "Hostel", "Resort")
            .forEach { put(it, "STAY") }
        listOf("TouristAttraction", "Museum", "Park", "LandmarksOrHistoricalBuildings", "Beach")
            .forEach { put(it, "TOUR") }
        listOf("LocalBusiness", "Place", "Accommodation", "TouristDestination", "Store")
            .forEach { put(it, "OTHER") }
    }

    suspend fun importPlaces(url: String): List<PlaceDraft> = withContext(Dispatchers.IO) {
        val source = PlaceLinkInput.extract(url)
            ?: fail("지원하는 네이버 또는 Google 지도 개별 장소 링크를 입력해 주세요.")
        val deadline = System.nanoTime() + TOTAL_TIMEOUT_NANOS
        try {
            val initial = safeUri(source)
            val place = if (googleKind(initial) != null) {
                val resolved = resolveGoogle(initial, deadline)
                extractGooglePlace(resolved.toASCIIString(), source)
            } else {
                val page = readNaverPage(initial, deadline)
                try {
                    extractNaverPlace(page.html, page.url.toASCIIString(), source)
                } catch (exception: PlaceImportException) {
                    val id = Regex("/entry/place/([0-9]+)(?:/|$)")
                        .find(page.url.path.orEmpty())?.groupValues?.get(1)
                    // Desktop pages may be a JS shell; try the same public mobile place once.
                    if (exception.message != METADATA_MISSING ||
                        page.url.host != "map.naver.com" || id == null
                    ) throw exception
                    val mobile = readNaverPage(
                        safeUri("https://m.place.naver.com/place/$id/home"), deadline
                    )
                    extractNaverPlace(mobile.html, mobile.url.toASCIIString(), source)
                }
            }
            currentCoroutineContext().ensureActive()
            listOf(place)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: PlaceImportException) {
            throw withOriginalLinkFallback(source, exception)
        } catch (_: SocketTimeoutException) {
            throw withOriginalLinkFallback(source, previewUnavailable(
                "지도 응답 시간이 초과됐어요. 원본 링크를 추가하거나 직접 입력할 수 있어요."
            ))
        } catch (_: IOException) {
            throw withOriginalLinkFallback(source, previewUnavailable(
                "지도 정보를 미리 볼 수 없어요. 원본 링크를 추가하거나 직접 입력할 수 있어요."
            ))
        }
    }

    private fun safeUri(raw: String, base: URI? = null): URI {
        if (raw.length > LinkLimits.MAX_REDIRECT_URL_LENGTH || raw.any { it.code < 32 } || '\\' in raw) {
            fail("올바른 장소 링크를 입력해 주세요.")
        }
        val parsed = runCatching { base?.resolve(raw) ?: URI(raw) }.getOrNull()
            ?: fail("올바른 장소 링크를 입력해 주세요.")
        val host = parsed.host?.lowercase(Locale.ROOT)
            ?: fail("지원하는 지도 링크를 입력해 주세요.")
        if (parsed.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") ||
            parsed.rawUserInfo != null || parsed.port != -1 ||
            (host !in naverHosts && googleKind(parsed) == null)
        ) fail("지원하는 네이버 또는 Google 지도 호스트만 사용할 수 있어요.")
        val path = parsed.rawPath.orEmpty().ifEmpty { "/" }
        val normalized = "https://$host$path" + (parsed.rawQuery?.let { "?$it" } ?: "")
        val result = URI(normalized)
        if (result.toASCIIString().length > LinkLimits.MAX_REDIRECT_URL_LENGTH) {
            fail("지도 이동 주소가 너무 길어요.")
        }
        return result
    }

    private fun googleKind(uri: URI): String? {
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val path = uri.rawPath.orEmpty().ifEmpty { "/" }
        return when {
            host == "maps.app.goo.gl" && Regex("/[A-Za-z0-9_-]+/?").matches(path) -> "short"
            host == "goo.gl" && Regex("/maps/[A-Za-z0-9_-]+/?").matches(path) -> "short"
            host in googleHosts && (path == "/maps" || path.startsWith("/maps/")) -> "maps"
            host == "maps.google.com" && path == "/" -> "maps"
            else -> null
        }
    }

    private suspend fun remainingMillis(deadline: Long): Int {
        currentCoroutineContext().ensureActive()
        val left = (deadline - System.nanoTime()) / 1_000_000
        if (left <= 0) throw SocketTimeoutException("place import deadline")
        return left.coerceAtMost(8_000).toInt().coerceAtLeast(1)
    }

    private suspend fun connection(uri: URI, deadline: Long): HttpURLConnection {
        val remaining = remainingMillis(deadline)
        return (uri.toURL().openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = (remaining / 2).coerceAtLeast(1)
            readTimeout = (remaining / 2).coerceAtLeast(1)
            useCaches = false
            requestMethod = "GET"
            setRequestProperty("Accept", "text/html,application/xhtml+xml")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "Harudam-PlaceParser/1.0")
        }
    }

    private suspend fun resolveGoogle(initial: URI, deadline: Long): URI {
        var uri = initial
        repeat(5) { hop ->
            uri = safeUri(uri.toASCIIString())
            val kind = googleKind(uri)
                ?: fail("Google 지도 밖으로 이동하는 링크는 지원하지 않아요.")
            if (kind == "maps") return uri
            val connection = connection(uri, deadline)
            try {
                val status = connection.responseCode
                remainingMillis(deadline)
                when {
                    status in redirects -> {
                        val location = connection.getHeaderField("Location")
                        if (location.isNullOrBlank() || hop == 4) throw previewUnavailable("공유 링크 이동을 확인하지 못했어요.")
                        uri = safeUri(location, uri)
                        if (googleKind(uri) == null) fail("Google 지도 밖으로 이동하는 링크는 지원하지 않아요.")
                    }
                    status == 429 -> throw previewFailureForHttpStatus(status, isGoogle = true)
                    status !in 200..299 -> throw previewFailureForHttpStatus(status, isGoogle = true)
                    else -> throw previewUnavailable("짧은 링크의 미리보기를 가져오지 못했어요. 원본 링크를 추가하거나 직접 입력할 수 있어요.")
                }
                // Google page bodies and scripts are deliberately not read.
            } finally { connection.disconnect() }
        }
        throw previewUnavailable("공유 링크 이동 횟수를 초과했어요.")
    }

    private data class Page(val url: URI, val html: String)

    private suspend fun readNaverPage(initial: URI, deadline: Long): Page {
        var uri = initial
        repeat(5) { hop ->
            uri = safeUri(uri.toASCIIString())
            if (uri.host !in naverHosts) fail("네이버 지도 밖으로 이동하는 링크는 지원하지 않아요.")
            val connection = connection(uri, deadline)
            try {
                val status = connection.responseCode
                remainingMillis(deadline)
                if (status in redirects) {
                    val location = connection.getHeaderField("Location")
                    if (location.isNullOrBlank() || hop == 4) throw previewUnavailable("공유 링크 이동을 확인하지 못했어요.")
                    uri = safeUri(location, uri)
                    if (uri.host !in naverHosts) fail("네이버 지도 밖으로 이동하는 링크는 지원하지 않아요.")
                } else {
                    if (status == 429) throw previewFailureForHttpStatus(status)
                    if (status !in 200..299) throw previewFailureForHttpStatus(status)
                    val type = connection.contentType.orEmpty()
                    if (!Regex("^(text/html|application/xhtml\\+xml)\\b", RegexOption.IGNORE_CASE).containsMatchIn(type)) {
                        throw previewUnavailable("HTML 지도 페이지가 아니에요. 원본 링크를 추가하거나 직접 입력할 수 있어요.")
                    }
                    if (connection.contentLengthLong > MAX_BYTES) throw previewUnavailable("지도 페이지가 너무 커서 미리 볼 수 없어요.")
                    val output = ByteArrayOutputStream()
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(8_192)
                        while (true) {
                            connection.readTimeout = remainingMillis(deadline)
                            val count = input.read(buffer)
                            currentCoroutineContext().ensureActive()
                            if (count < 0) break
                            if (output.size() + count > MAX_BYTES) throw previewUnavailable("지도 페이지가 너무 커서 미리 볼 수 없어요.")
                            output.write(buffer, 0, count)
                        }
                    }
                    val charsetName = Regex("charset\\s*=\\s*[\"']?([^;\\s\"']+)", RegexOption.IGNORE_CASE)
                        .find(type)?.groupValues?.get(1)
                    val charset = charsetName?.let { runCatching { Charset.forName(it) }.getOrNull() }
                        ?: Charsets.UTF_8
                    return Page(uri, output.toByteArray().toString(charset))
                }
            } finally { connection.disconnect() }
        }
        throw previewUnavailable("공유 링크 이동 횟수를 초과했어요.")
    }

    /** Only api=1 search pins are coordinates; @camera, ll, center, and embedded data are ignored. */
    internal fun extractGooglePlace(rawUrl: String, sourceUrl: String = rawUrl): PlaceDraft {
        val uri = safeUri(rawUrl)
        val originalSource = checkedSource(sourceUrl)
        if (googleKind(uri) != "maps") fail("Google 지도의 긴 개별 장소 링크가 필요해요.")
        val query = parameters(uri)
        val pathLabel = Regex("^/maps/place/([^/]+)(?:/|$)")
            .find(uri.rawPath.orEmpty())?.groupValues?.get(1)?.let(::decode).orEmpty()
        val officialSearch = uri.path in setOf("/maps/search", "/maps/search/") && query["api"] == "1"
        val identity = query["query_place_id"]?.takeIf { Regex("[A-Za-z0-9_-]{5,256}").matches(it) }
            ?: query["cid"]?.takeIf { Regex("[0-9]{1,20}").matches(it) }
        val pin = if (officialSearch) parsePin(query["query"].orEmpty()) else null
        val rootTarget = uri.path in setOf("/", "/maps", "/maps/")
        if (pathLabel.isBlank() && !((officialSearch || rootTarget) && (identity != null || pin != null))) {
            fail("Google 지도의 개별 장소 링크를 사용해 주세요. 검색 결과·목록·길찾기 가져오기는 지원하지 않아요.")
        }
        val label = clean(pathLabel.ifBlank { if (identity != null) query["query"].orEmpty() else "" }, 300)
        val addressLike = addressLabel.containsMatchIn(label)
        val address = if (addressLike && (pin == null || pathLabel.isNotBlank())) label else ""
        val name = if (!addressLike) label.take(100) else ""
        val candidate = PlaceDraft(
            id = UUID.randomUUID().toString(), name = name, address = address,
            category = "OTHER", sourceUrl = originalSource,
            latitude = pin?.first, longitude = pin?.second
        )
        if (name.isBlank()) {
            throw PlaceImportException("장소 이름을 확인할 수 없어요. 이름과 주소를 직접 확인해 입력해 주세요.", candidate)
        }
        return candidate
    }

    private fun parsePin(raw: String): Pair<Double, Double>? {
        val pieces = raw.split(',')
        if (pieces.size != 2) return null
        val latitude = coordinate(pieces[0], -90.0, 90.0) ?: return null
        val longitude = coordinate(pieces[1], -180.0, 180.0) ?: return null
        return latitude to longitude
    }

    private fun parameters(uri: URI): Map<String, String> = buildMap {
        uri.rawQuery.orEmpty().split('&').forEach { part ->
            if (part.isNotEmpty()) {
                val pair = part.split('=', limit = 2)
                val key = decode(pair[0])
                // Google Maps/URLSearchParams use the first duplicate parameter, not the last.
                if (key !in this) put(key, decode(pair.getOrElse(1) { "" }))
            }
        }
    }

    private fun decode(raw: String): String = try {
        URLDecoder.decode(raw, "UTF-8").also {
            if ('\uFFFD' in it) fail("장소 링크의 문자 인코딩을 확인해 주세요.")
        }
    } catch (_: IllegalArgumentException) {
        fail("장소 링크의 문자를 확인해 주세요.")
    }

    private fun naverPlaceId(uri: URI): String? {
        if (uri.host !in naverHosts || uri.host == "naver.me") return null
        val query = parameters(uri)
        if (uri.host == "m.place.naver.com" && uri.path == "/share") {
            return query["id"]?.takeIf { Regex("[0-9]+").matches(it) }
        }
        Regex("/(?:place|restaurant|cafe|accommodation)/([0-9]+)(?:/|$)")
            .find(uri.path.orEmpty())?.groupValues?.get(1)?.let { return it }
        val legacy = (uri.host == "m.map.naver.com" && uri.path == "/search2/site.naver") ||
            (uri.host == "map.naver.com" && uri.path == "/local/siteview.nhn")
        val id = if (legacy) query["code"] else if (uri.path in setOf("/", "/index.nhn")) query["id"] else null
        return id?.takeIf { Regex("[0-9]+").matches(it) }
    }

    private const val METADATA_MISSING = "장소 정보를 확인하지 못했어요. 이름과 주소를 직접 입력해 주세요."

    internal fun extractNaverPlace(html: String, resolvedUrl: String, sourceUrl: String = resolvedUrl): PlaceDraft {
        val uri = safeUri(resolvedUrl)
        val originalSource = checkedSource(sourceUrl)
        val placeId = naverPlaceId(uri)
            ?: fail("네이버 개별 장소 링크를 사용해 주세요. 저장 목록·검색 결과 가져오기는 지원하지 않아요.")
        var entity: JSONObject? = null
        var bestScore = -1
        val scripts = Regex("""<script\b[^>]*type\s*=\s*["']application/ld\+json["'][^>]*>([\s\S]*?)</script\s*>""", RegexOption.IGNORE_CASE)
        for (match in scripts.findAll(html)) {
            val root = runCatching { JSONTokener(match.groupValues[1]).nextValue() }.getOrNull()
            val roots = if (root is JSONArray) List(root.length()) { root.opt(it) } else listOf(root)
            val nodes = roots.filterIsInstance<JSONObject>().flatMap { node ->
                val graph = node.optJSONArray("@graph")
                listOf(node) + if (graph == null) emptyList() else List(graph.length()) { graph.opt(it) }.filterIsInstance<JSONObject>()
            }
            for (node in nodes) {
                if (clean(node.opt("name"), 100).isBlank() || types(node.opt("@type")).none { it in categories }) continue
                val references = listOf(node.opt("url"), node.opt("@id")).filterIsInstance<String>()
                val identities = references.mapNotNull { ref ->
                    runCatching { naverPlaceId(uri.resolve(ref)) }.getOrNull()
                }
                val score = if (identities.any { it != placeId }) -1 else if (placeId in identities) 1 else 0
                if (score > bestScore) { entity = node; bestScore = score }
            }
        }
        var ogTitle = ""
        for (tag in Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(html)) {
            val attributes = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
                .findAll(tag.value).associate { match ->
                    match.groupValues[1].lowercase(Locale.ROOT) to
                        (match.groups[2]?.value ?: match.groups[3]?.value.orEmpty())
                }
            if ((attributes["property"] ?: attributes["name"]) == "og:title") ogTitle = attributes["content"].orEmpty()
        }
        val name = clean(entity?.opt("name"), 100).ifBlank { clean(ogTitle, 100) }
            .replace(Regex("""\s*[:|\-]\s*네이버\s*(지도|플레이스)\s*$"""), "")
        if (name.isBlank() || Regex("""^(네이버\s*(지도|플레이스)|NAVER\s*Map|로그인|접근\s*제한|서비스\s*이용.*)$""", RegexOption.IGNORE_CASE).matches(name)) {
            throw previewUnavailable(METADATA_MISSING)
        }
        val addressValue = entity?.opt("address")
        val address = when (addressValue) {
            is String -> clean(addressValue, 300)
            is JSONObject -> clean(listOf("addressRegion", "addressLocality", "streetAddress")
                .mapNotNull { addressValue.opt(it) as? String }.joinToString(" "), 300)
            else -> ""
        }
        val geo = entity?.optJSONObject("geo")
        val latitude = coordinate(geo?.opt("latitude"), -90.0, 90.0)
        val longitude = coordinate(geo?.opt("longitude"), -180.0, 180.0)
        val completeCoordinates = latitude != null && longitude != null
        val category = types(entity?.opt("@type")).mapNotNull { categories[it] }
            .firstOrNull { it != "OTHER" } ?: "OTHER"
        return PlaceDraft(
            id = UUID.randomUUID().toString(), name = name, address = address,
            category = category, sourceUrl = originalSource,
            latitude = if (completeCoordinates) latitude else null,
            longitude = if (completeCoordinates) longitude else null
        )
    }

    private fun types(raw: Any?): List<String> = when (raw) {
        is String -> listOf(raw)
        is JSONArray -> List(raw.length()) { raw.opt(it) }.filterIsInstance<String>()
        else -> emptyList()
    }.map { it.replace(Regex("^https?://schema\\.org/"), "") }

    private fun coordinate(raw: Any?, minimum: Double, maximum: Double): Double? {
        if (raw !is Number && raw !is String) return null
        val value = raw.toString().trim()
        if (!number.matches(value)) return null
        return value.toDoubleOrNull()?.takeIf { it.isFinite() && it in minimum..maximum }
    }

    private fun clean(raw: Any?, maximum: Int): String {
        if (raw !is String || '\uFFFD' in raw) return ""
        return raw.replace(Regex("&#(x[0-9a-f]+|[0-9]+);", RegexOption.IGNORE_CASE)) { match ->
            val token = match.groupValues[1]
            val code = if (token.startsWith("x", true)) token.drop(1).toIntOrNull(16) else token.toIntOrNull()
            if (code != null && code in 1..0x10ffff && code !in 0xd800..0xdfff) String(Character.toChars(code)) else ""
        }.replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            .replace(Regex("<[^>]*>"), "").replace(Regex("\\s+"), " ").trim().take(maximum)
    }

    private fun checkedSource(sourceUrl: String): String = PlaceLinkInput.normalize(sourceUrl)
        ?: fail("지원하는 지도 원본 링크를 입력해 주세요.")

    /** Distinguishes a provider preview limitation from an invalid/unsafe destination. */
    private class PreviewUnavailable : Exception()

    private fun previewUnavailable(message: String): PlaceImportException =
        PlaceImportException(message, null).apply { initCause(PreviewUnavailable()) }

    internal fun previewFailureForHttpStatus(status: Int, isGoogle: Boolean = false): PlaceImportException {
        val provider = if (isGoogle) "Google 지도" else "네이버"
        return previewUnavailable(if (status == 429) {
            "$provider 측에서 미리보기 접근을 제한했어요. 원본 링크를 추가하거나 직접 입력할 수 있어요."
        } else {
            "$provider 지도 정보를 미리 볼 수 없어요. 원본 링크를 추가하거나 직접 입력할 수 있어요."
        })
    }

    internal fun withOriginalLinkFallback(
        sourceUrl: String,
        exception: PlaceImportException
    ): PlaceImportException {
        // Never turn a malformed URL or a rejected redirect into an addable candidate.
        if (exception.candidate != null || exception.cause !is PreviewUnavailable) return exception
        val source = PlaceLinkInput.normalize(sourceUrl) ?: return exception
        val uri = runCatching { safeUri(source) }.getOrNull() ?: return exception
        val name = if (googleKind(uri) != null) "Google 지도 링크" else "네이버 지도 링크"
        val candidate = PlaceDraft(
            id = UUID.randomUUID().toString(), name = name,
            category = "OTHER", address = "", latitude = null, longitude = null,
            sourceUrl = source
        )
        return PlaceImportException(exception.message ?: "지도 미리보기를 가져오지 못했어요.", candidate)
            .apply { initCause(exception) }
    }

    private fun fail(message: String): Nothing = throw PlaceImportException(message, null)
}

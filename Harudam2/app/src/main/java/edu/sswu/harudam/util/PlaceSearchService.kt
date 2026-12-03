package edu.sswu.harudam.util

import edu.sswu.harudam.model.PlaceDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Explicit searches against Photon/OpenStreetMap. No keys, fabricated results or location access. */
class PlaceSearchService(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS).retryOnConnectionFailure(false).build(),
    private val endpoint: String = "https://photon.komoot.io/api/",
) {
    private data class Cached(val places: List<PlaceDraft>, val at: Long)
    private val cache = linkedMapOf<String, Cached>()
    private val mutex = Mutex()
    private var lastRequestAt = 0L

    suspend fun search(query: String): List<PlaceDraft> = withContext(Dispatchers.IO) {
        val normalized = query.trim().replace(Regex("\\s+"), " ")
        require(normalized.length in 2..100) { "검색어를 2~100자로 입력해 주세요." }
        mutex.withLock {
            val now = android.os.SystemClock.elapsedRealtime()
            cache[normalized]?.takeIf { now - it.at < 300_000 }?.let { return@withLock it.places }
            check(now - lastRequestAt >= 1_000) { "잠시 후 다시 검색해 주세요." }
            lastRequestAt = now
            val url = endpoint.toHttpUrl().newBuilder().addQueryParameter("q", normalized)
                .addQueryParameter("limit", "8").build()
            val request = Request.Builder().url(url)
                .header("User-Agent", "Harudam/1.0 (Android; place search)")
                .header("Accept", "application/json").build()
            val call = client.newCall(request)
            val payload = suspendCancellableCoroutine<String> { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(
                            IOException("장소 검색에 연결하지 못했어요. 인터넷 연결을 확인해 주세요.", e))
                    }
                    override fun onResponse(call: Call, response: Response) {
                        try {
                            val text = response.use {
                                check(it.code != 429) { "검색 서비스 요청이 많아요. 잠시 후 다시 검색해 주세요." }
                                check(it.isSuccessful) { "검색 서비스를 사용할 수 없어요. 잠시 후 다시 시도해 주세요." }
                                val body = checkNotNull(it.body) { "검색 결과를 받지 못했어요." }
                                check(body.contentLength() <= 524_288) { "검색 결과가 너무 커요." }
                                body.byteStream().use { input ->
                                    val output = ByteArrayOutputStream()
                                    val buffer = ByteArray(8192)
                                    while (true) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        check(output.size() + count <= 524_288) { "검색 결과가 너무 커요." }
                                        output.write(buffer, 0, count)
                                    }
                                    output.toString("UTF-8")
                                }
                            }
                            if (continuation.isActive) continuation.resume(text)
                        } catch (e: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(e)
                        }
                    }
                })
            }
            currentCoroutineContext().ensureActive()
            val places = parseResults(payload)
            cache.remove(normalized)
            cache[normalized] = Cached(places, android.os.SystemClock.elapsedRealtime())
            while (cache.size > 32) cache.remove(cache.keys.first())
            places
        }
    }

    internal fun parseResults(payload: String): List<PlaceDraft> {
        val features = JSONObject(payload).getJSONArray("features")
        return (0 until minOf(features.length(), 50)).mapNotNull { index ->
            val feature = features.optJSONObject(index) ?: return@mapNotNull null
            val properties = feature.optJSONObject("properties") ?: return@mapNotNull null
            val geometry = feature.optJSONObject("geometry") ?: return@mapNotNull null
            if (geometry.optString("type") != "Point") return@mapNotNull null
            val coordinates = geometry.optJSONArray("coordinates") ?: return@mapNotNull null
            val lng = coordinates.optDouble(0, Double.NaN)
            val lat = coordinates.optDouble(1, Double.NaN)
            if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) return@mapNotNull null
            val name = properties.optString("name").trim().take(100)
            val type = when (properties.optString("osm_type")) { "N" -> "node"; "W" -> "way"; "R" -> "relation"; else -> return@mapNotNull null }
            val id = properties.optLong("osm_id", -1)
            if (name.isBlank() || id <= 0) return@mapNotNull null
            val address = listOf("country", "state", "city", "district", "street", "housenumber")
                .map { properties.optString(it).trim() }.filter { it.isNotBlank() }.distinct().joinToString(" ").take(300)
            PlaceDraft(id = "osm:$type:$id", name = name, address = address,
                latitude = lat, longitude = lng, sourceUrl = "https://www.openstreetmap.org/$type/$id")
        }.distinctBy { it.id }.take(8)
    }
}

package edu.sswu.harudam.util

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.os.SystemClock
import android.net.Uri
import android.widget.Toast
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.TravelPlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

data class MapLocation(val latitude: Double, val longitude: Double, val fromAddress: Boolean = false)

fun PlaceDraft.asMapTravelPlace(): TravelPlace = TravelPlace(
    id = id, name = name, address = address, category = category, sourceUrl = sourceUrl,
    latitude = latitude, longitude = longitude, visitDate = null, visitOrder = null,
    note = "", visitTime = null
)

/** Coordinate/address lookup for display only; never persists inferred locations as place facts. */
object MapLocationResolver {
    private data class CacheEntry(val location: MapLocation?, val expiresAt: Long)
    private val cache = object : LinkedHashMap<String, CacheEntry>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean = size > 128
    }
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val lookupPermits = Semaphore(2)

    fun directLocation(place: TravelPlace): MapLocation? {
        coordinates(place.latitude, place.longitude)?.let { return it }
        val source = WebLinkInput.normalize(place.sourceUrl) ?: return null
        val uri = runCatching { URI(source) }.getOrNull() ?: return null
        if (uri.host !in setOf("google.com", "www.google.com", "maps.google.com") ||
            uri.path !in setOf("/maps/search", "/maps/search/")
        ) return null
        val parameters = linkedMapOf<String, String>()
        for (part in uri.rawQuery.orEmpty().split('&')) {
            val pair = part.split('=', limit = 2)
            val key = decode(pair[0]) ?: return null
            if (key !in parameters) parameters[key] = decode(pair.getOrElse(1) { "" }) ?: return null
        }
        if (parameters["api"] != "1") return null
        // A place ID takes precedence over query in Google Maps; it is not proof of query coordinates.
        if (!parameters["query_place_id"].isNullOrBlank()) return null
        val query = parameters["query"].orEmpty().split(',')
        if (query.size != 2) return null
        return coordinates(query[0].trim().toDoubleOrNull(), query[1].trim().toDoubleOrNull())
    }

    /** A city, business name, or broad neighborhood alone is not a geocodable place address. */
    fun isSpecificAddress(address: String): Boolean {
        val normalized = address.trim().replace(Regex("\\s+"), " ")
        return normalized.length in 6..300 && normalized.any { it.isDigit() } &&
            normalized.any { it.isLetter() } && '\uFFFD' !in normalized
    }

    suspend fun resolve(context: Context, place: TravelPlace): MapLocation? {
        directLocation(place)?.let { return it }
        if (!isSpecificAddress(place.address) || !Geocoder.isPresent()) return null
        val address = place.address.trim().replace(Regex("\\s+"), " ")
        val locale = Locale.getDefault()
        val key = "${locale.toLanguageTag()}:$address"
        val lock = locks.getOrPut(key) { Mutex() }
        return lock.withLock {
            val now = SystemClock.elapsedRealtime()
            synchronized(cache) { cache[key] }?.takeIf { it.expiresAt > now }
                ?.let { return@withLock it.location }
            val location = lookupPermits.withPermit {
                try {
                    withTimeoutOrNull(8_000) { geocode(context.applicationContext, locale, address) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
            val lifetime = if (location == null) 60_000L else 24 * 60 * 60 * 1_000L
            synchronized(cache) { cache[key] = CacheEntry(location, SystemClock.elapsedRealtime() + lifetime) }
            location
        }
    }

    private suspend fun geocode(context: Context, locale: Locale, address: String): MapLocation? {
        val geocoder = Geocoder(context, locale)
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine<List<Address>> { continuation ->
                geocoder.getFromLocationName(address, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        if (continuation.isActive) continuation.resume(addresses)
                    }
                    override fun onError(errorMessage: String?) {
                        if (continuation.isActive) continuation.resume(emptyList())
                    }
                })
            }
        } else {
            withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION")
                geocoder.getFromLocationName(address, 1).orEmpty()
            }
        }
        val found = result.firstOrNull { it.hasLatitude() && it.hasLongitude() } ?: return null
        return coordinates(found.latitude, found.longitude)?.copy(fromAddress = true)
    }

    fun originalUrl(place: TravelPlace): String? = WebLinkInput.normalize(place.sourceUrl)

    fun googleMapsUrl(place: TravelPlace, location: MapLocation? = directLocation(place)): String? {
        val source = originalUrl(place)
        if (source != null) {
            val host = runCatching { URI(source).host }.getOrNull()
            if (host in setOf("google.com", "www.google.com", "maps.google.com", "maps.app.goo.gl", "goo.gl") &&
                PlaceLinkInput.normalize(source) != null
            ) return source
        }
        val query = when {
            location != null -> "${location.latitude},${location.longitude}"
            place.address.isNotBlank() -> place.address.trim()
            place.name.isNotBlank() && place.name !in setOf("네이버 지도 링크", "Google 지도 링크") -> place.name.trim()
            else -> return "https://www.google.com/maps/"
        }
        return Uri.Builder().scheme("https").authority("www.google.com").path("maps/search/")
            .appendQueryParameter("api", "1").appendQueryParameter("query", query).build().toString()
    }

    fun openGoogleMaps(context: Context, place: TravelPlace, location: MapLocation? = directLocation(place)): Boolean =
        openUrl(context, googleMapsUrl(place, location))

    fun openOriginal(context: Context, place: TravelPlace): Boolean = openUrl(context, originalUrl(place))

    private fun openUrl(context: Context, url: String?): Boolean {
        val normalized = url?.let(WebLinkInput::normalize)
        if (normalized == null) {
            Toast.makeText(context, "장소 주소나 원본 링크를 먼저 확인해 주세요.", Toast.LENGTH_SHORT).show()
            return false
        }
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            true
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "지도를 열 수 있는 앱을 찾지 못했어요.", Toast.LENGTH_SHORT).show()
            false
        } catch (_: SecurityException) {
            Toast.makeText(context, "지도 링크를 열지 못했어요.", Toast.LENGTH_SHORT).show()
            false
        }
    }

    private fun coordinates(latitude: Double?, longitude: Double?): MapLocation? {
        if (latitude == null || longitude == null || !latitude.isFinite() || !longitude.isFinite() ||
            latitude !in -90.0..90.0 || longitude !in -180.0..180.0
        ) return null
        return MapLocation(latitude, longitude)
    }

    private fun decode(value: String): String? = runCatching { URLDecoder.decode(value, "UTF-8") }
        .getOrNull()?.takeUnless { '\uFFFD' in it }
}

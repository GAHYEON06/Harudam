package edu.sswu.harudam.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberMarkerState
import edu.sswu.harudam.BuildConfig
import edu.sswu.harudam.model.TravelPlace
import edu.sswu.harudam.util.MapLocation
import edu.sswu.harudam.util.MapLocationResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

private val MapIvory = Color(0xFFFBF9F4)
private val MapBrown = Color(0xFF554239)

private data class MapMarker(val place: TravelPlace, val number: Int, val location: MapLocation)

@Composable
fun TripGoogleMap(
    places: List<TravelPlace>,
    selectedPlaceId: String? = null,
    onPlaceSelected: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val externalPlace = places.firstOrNull { it.id == selectedPlaceId } ?: places.firstOrNull()

    // Do not instantiate SDK state, MapView, bitmap factories, or Geocoder without app configuration.
    if (!BuildConfig.MAPS_CONFIGURED) {
        Surface(modifier = modifier, color = MapIvory, shape = RoundedCornerShape(10.dp)) {
            Column(
                modifier = Modifier.fillMaxSize().padding(10.dp)
                    .semantics { contentDescription = "지도 설정 안내" },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("앱의 지도 설정이 필요해요", color = MapBrown, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text("Google 지도에서 장소를 확인할 수 있어요.", color = MapBrown, fontSize = 11.sp)
                externalPlace?.let { place ->
                    ExternalMapButtons(place = place, location = MapLocationResolver.directLocation(place))
                }
            }
        }
        return
    }

    var locations by remember { mutableStateOf<Map<String, MapLocation>>(emptyMap()) }
    var resolving by remember { mutableStateOf(false) }
    var tappedId by remember(places.map { it.id }) { mutableStateOf<String?>(null) }
    var mapLoaded by remember { mutableStateOf(false) }
    var loadTimedOut by remember { mutableStateOf(false) }
    val density = LocalDensity.current.density
    val selected = selectedPlaceId ?: tappedId
    val camera = rememberCameraPositionState {
        // The world overview is not a place pin and never claims an unknown place is in Seoul.
        position = CameraPosition.fromLatLngZoom(LatLng(0.0, 0.0), 1f)
    }

    LaunchedEffect(places) {
        locations = places.mapNotNull { place ->
            MapLocationResolver.directLocation(place)?.let { place.id to it }
        }.toMap()
        resolving = true
        try {
            locations = coroutineScope {
                places.map { place -> async { place.id to MapLocationResolver.resolve(context, place) } }.awaitAll()
            }.mapNotNull { (id, location) -> location?.let { id to it } }.toMap()
        } finally {
            resolving = false
        }
    }
    LaunchedEffect(mapLoaded) {
        if (!mapLoaded) {
            delay(12_000)
            loadTimedOut = true
        } else loadTimedOut = false
    }

    val markers = places.mapIndexedNotNull { index, place ->
        locations[place.id]?.let { MapMarker(place, index + 1, it) }
    }
    LaunchedEffect(mapLoaded, markers, selected) {
        if (!mapLoaded || markers.isEmpty()) return@LaunchedEffect
        try {
            val target = markers.firstOrNull { it.place.id == selected }
            val update = when {
                target != null -> CameraUpdateFactory.newLatLngZoom(
                    LatLng(target.location.latitude, target.location.longitude), 15f
                )
                markers.size == 1 -> CameraUpdateFactory.newLatLngZoom(
                    LatLng(markers[0].location.latitude, markers[0].location.longitude), 14f
                )
                else -> {
                    val bounds = LatLngBounds.builder()
                    markers.forEach { bounds.include(LatLng(it.location.latitude, it.location.longitude)) }
                    CameraUpdateFactory.newLatLngBounds(bounds.build(), 56)
                }
            }
            camera.animate(update)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            // A relayout can temporarily make bounds unavailable; the external map remains usable.
        }
    }

    Box(modifier = modifier.clip(RoundedCornerShape(10.dp)).background(MapIvory)
        .semantics { contentDescription = "여행 장소 지도" }) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = camera,
            contentPadding = PaddingValues(bottom = 60.dp),
            properties = MapProperties(isMyLocationEnabled = false),
            uiSettings = MapUiSettings(zoomControlsEnabled = false, mapToolbarEnabled = false),
            onMapLoaded = { mapLoaded = true }
        ) {
            markers.forEach { marker ->
                key(marker.place.id) {
                    val position = LatLng(marker.location.latitude, marker.location.longitude)
                    @Suppress("DEPRECATION")
                    val state = rememberMarkerState(key = marker.place.id, position = position)
                    SideEffect { state.position = position }
                    val icon = remember(marker.number, marker.place.id == selected, density) {
                        numberedMarker(marker.number, marker.place.id == selected, density)
                    }
                    Marker(
                        state = state,
                        title = "${marker.number}. ${marker.place.name}",
                        snippet = marker.place.address.takeIf { it.isNotBlank() },
                        icon = icon,
                        anchor = Offset(0.5f, 0.5f),
                        onClick = {
                            tappedId = marker.place.id
                            onPlaceSelected(marker.place.id)
                            false
                        }
                    )
                }
            }
        }
        val message = when {
            loadTimedOut -> "지도를 불러오지 못했어요. Google 지도에서 확인해 주세요."
            places.isEmpty() -> "장소를 추가하면 지도에 표시돼요."
            resolving && markers.size < places.size -> "주소로 위치를 확인하고 있어요."
            markers.size < places.size -> "위치 미확인 ${places.size - markers.size}개 · 원본 지도에서 확인해 주세요."
            markers.any { it.location.fromAddress } -> "주소 기준 위치 · 원본 지도로 확인해 주세요."
            else -> null
        }
        message?.let {
            Surface(modifier = Modifier.align(Alignment.TopCenter).padding(5.dp),
                color = MapIvory.copy(alpha = 0.94f), shape = RoundedCornerShape(6.dp)) {
                Text(it, modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                    color = MapBrown, fontSize = 10.sp)
            }
        }
        val activePlace = places.firstOrNull { it.id == selected } ?: externalPlace
        activePlace?.let { place ->
            Surface(modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
                color = MapIvory.copy(alpha = 0.95f), shape = RoundedCornerShape(8.dp)) {
                ExternalMapButtons(place, locations[place.id])
            }
        }
    }
}

@Composable
private fun ExternalMapButtons(place: TravelPlace, location: MapLocation?) {
    val context = LocalContext.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        TextButton(onClick = { MapLocationResolver.openGoogleMaps(context, place, location) }) {
            Text("Google 지도에서 열기", color = MapBrown, fontSize = 10.sp)
        }
        if (MapLocationResolver.originalUrl(place) != null) {
            TextButton(onClick = { MapLocationResolver.openOriginal(context, place) }) {
                Text("원본 링크 열기", color = MapBrown, fontSize = 10.sp)
            }
        }
    }
}

private fun numberedMarker(number: Int, selected: Boolean, density: Float): BitmapDescriptor {
    val size = (36 * density).toInt().coerceAtLeast(36)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val center = size / 2f
    paint.color = android.graphics.Color.WHITE
    canvas.drawCircle(center, center, center, paint)
    paint.color = if (selected) 0xFF554239.toInt() else 0xFFA0E8CB.toInt()
    canvas.drawCircle(center, center, center - 2 * density, paint)
    paint.color = if (selected) android.graphics.Color.WHITE else 0xFF554239.toInt()
    paint.typeface = Typeface.DEFAULT_BOLD
    paint.textAlign = Paint.Align.CENTER
    paint.textSize = 14 * density
    canvas.drawText(number.toString(), center, center - (paint.ascent() + paint.descent()) / 2f, paint)
    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

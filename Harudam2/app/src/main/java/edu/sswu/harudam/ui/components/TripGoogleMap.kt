package edu.sswu.harudam.ui.components

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.overlay.Marker
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import edu.sswu.harudam.model.TravelPlace
import edu.sswu.harudam.util.MapLocation
import edu.sswu.harudam.util.MapLocationResolver
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import androidx.compose.ui.platform.LocalInspectionMode

private val MapIvory = Color(0xFFFBF9F4)
private val MapBrown = Color(0xFF554239)

private data class MapMarker(val place: TravelPlace, val number: Int, val location: MapLocation)

@Composable
fun TripGoogleMap(
    places: List<TravelPlace>,
    selectedPlaceId: String? = null,
    onPlaceSelected: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    // ResultScreen에서만 하단 외부 링크 버튼을 숨깁니다. 다른 화면은 기존 동작을 유지합니다.
    showExternalButtons: Boolean = true
) {
    if (LocalInspectionMode.current) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(10.dp))
                .background(MapIvory),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "지도 미리보기\n실제 지도는 앱 실행 시 표시됩니다",
                color = MapBrown
            )
        }
        return
    }
    val context = LocalContext.current
    val externalPlace = places.firstOrNull { it.id == selectedPlaceId } ?: places.firstOrNull()

    var locations by remember { mutableStateOf<Map<String, MapLocation>>(emptyMap()) }
    var resolving by remember { mutableStateOf(false) }
    var tappedId by remember(places.map { it.id }) { mutableStateOf<String?>(null) }
    val density = LocalDensity.current.density
    val selected = selectedPlaceId ?: tappedId
    val currentSelection by rememberUpdatedState(onPlaceSelected)
    val map = remember(context) {
        Configuration.getInstance().apply {
            userAgentValue = "edu.sswu.harudam/1.0 (+https://github.com/GAHYEON06/Harudam)"
            osmdroidBasePath = java.io.File(context.cacheDir, "maps")
            osmdroidTileCache = java.io.File(context.cacheDir, "maps/tiles")
            expirationExtendedDuration = 7L * 24 * 60 * 60 * 1000
        }
        MapView(context).apply {
            outlineProvider = android.view.ViewOutlineProvider.BOUNDS
            clipToOutline = true
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(2.0)
            controller.setCenter(GeoPoint(0.0, 0.0))
            setOnTouchListener { view, event ->
                view.parent?.requestDisallowInterceptTouchEvent(
                    event.actionMasked != android.view.MotionEvent.ACTION_UP &&
                            event.actionMasked != android.view.MotionEvent.ACTION_CANCEL)
                false
            }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(map, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) map.onResume()
        onDispose {
            lifecycle.removeObserver(observer)
            map.onPause()
            map.onDetach()
        }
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
    val markers = places.mapIndexedNotNull { index, place ->
        locations[place.id]?.let { MapMarker(place, index + 1, it) }
    }
    DisposableEffect(map, markers, selected) {
        map.overlays.clear()
        markers.forEach { item ->
            map.overlays.add(Marker(map).apply {
                position = GeoPoint(item.location.latitude, item.location.longitude)
                title = "${item.number}. ${item.place.name}"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = android.graphics.drawable.BitmapDrawable(context.resources,
                    numberedMarker(item.number, item.place.id == selected, density))
                setOnMarkerClickListener { _, _ ->
                    tappedId = item.place.id
                    currentSelection(item.place.id)
                    true
                }
            })
        }
        val target = markers.firstOrNull { it.place.id == selected }
        // A posted task can run before measurement, especially when the IME resizes the form.
        // Never pass zero/negative available dimensions to osmdroid (logarithmic zoom).
        fun updateCamera() {
            if (map.width <= 0 || map.height <= 0) return
            if (target != null || markers.size == 1) {
                val point = target ?: markers.first()
                map.controller.setZoom(15.0)
                map.controller.setCenter(GeoPoint(point.location.latitude, point.location.longitude))
            } else if (markers.isNotEmpty()) {
                map.zoomToBoundingBox(BoundingBox.fromGeoPoints(markers.map {
                    GeoPoint(it.location.latitude, it.location.longitude)
                }), false, cameraPadding(map.width, map.height, (48 * density).toInt()), 16.0, null)
            } else {
                map.controller.setZoom(2.0)
                map.controller.setCenter(GeoPoint(0.0, 0.0))
            }
        }
        val update = Runnable { updateCamera() }
        val layoutListener = android.view.View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) {
                map.removeCallbacks(update)
                map.post(update)
            }
        }
        map.addOnLayoutChangeListener(layoutListener)
        map.post(update)
        map.invalidate()
        onDispose {
            map.removeCallbacks(update)
            map.removeOnLayoutChangeListener(layoutListener)
        }
    }

    Box(modifier = modifier.clip(RoundedCornerShape(10.dp)).background(MapIvory)
        .semantics { contentDescription = "여행 장소 지도" }) {
        Column(Modifier.fillMaxSize()) {
            AndroidView(factory = { map }, modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds())
            Surface(color = MapIvory) {
                Text("© OpenStreetMap contributors", color = MapBrown, fontSize = 10.sp,
                    modifier = Modifier.fillMaxWidth().clickable {
                        runCatching {
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://www.openstreetmap.org/copyright")))
                        }
                    }.padding(horizontal = 8.dp, vertical = 4.dp))
            }
            if (showExternalButtons) {
                (places.firstOrNull { it.id == selected } ?: externalPlace)?.let { place ->
                    ExternalMapButtons(place, locations[place.id])
                }
            }
        }
        val message = when {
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

private fun numberedMarker(number: Int, selected: Boolean, density: Float): Bitmap {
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
    return bitmap
}

// Leave a strictly positive viewport even in a short map above an open keyboard.
internal fun cameraPadding(width: Int, height: Int, requested: Int): Int =
    requested.coerceAtLeast(0).coerceAtMost((minOf(width, height).coerceAtLeast(1) - 1) / 2)

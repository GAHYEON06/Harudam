package edu.sswu.harudam.ui.screens

import android.content.Context
import android.widget.Toast
import java.io.File

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import edu.sswu.harudam.ui.share.TripShareDay
import edu.sswu.harudam.ui.share.TripShareExporter
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import edu.sswu.harudam.model.TravelTrip
import edu.sswu.harudam.model.TravelPlace
import edu.sswu.harudam.ui.components.TripGoogleMap
import edu.sswu.harudam.util.MapLocationResolver
import edu.sswu.harudam.util.PlaceLinkInput
import edu.sswu.harudam.model.dayLabel
import edu.sswu.harudam.util.externalWebLinkDetails
import edu.sswu.harudam.util.openExternalWebLink


// ========================================
// 색상 정의
// ========================================

private val ScreenBackground = Color(0xFFF9F7F3)
private val HeaderMint = Color(0xFFBFEBD9)
private val LightMint = Color(0xFFE2F6ED)
private val MarkerMint = Color(0xFFC2EEDA)

private val DarkGreen = Color(0xFF145B44)
private val DarkBrown = Color(0xFF594437)
private val BorderGray = Color(0xFFE0E0E0)
private val TextDark = Color(0xFF202520)
private val CreatePinBorder = Color(0xFFE0E8E2)

// 메모 팝업의 선택한 컬러: 흰색 + 민트 (#A0E8CB)
private val MemoMint = Color(0xFFA0E8CB)
private val MemoMintPale = Color(0xFFE9FAF3)


// ========================================
// 일정 상세 화면
// ========================================

@Composable
fun ResultScreen(
    mapPainter: Painter? = null,
    onBackClick: () -> Unit = {},
    trip: TravelTrip? = null
) {
    val currentTrip = trip ?: return
    val dates = currentTrip.dates.map { dayLabel(it) }
    val placesByDay = currentTrip.dates.map { date ->
        currentTrip.placesOn(date)
    }

    val totalDays = dates.size

    // 현재 선택된 날짜
    var selectedDayIndex by rememberSaveable(currentTrip.id) {
        mutableIntStateOf(0)
    }
    var selectedPlaceIndex by rememberSaveable(currentTrip.id, selectedDayIndex) {
        mutableIntStateOf(0)
    }

    val dailyPlaces = placesByDay
        .getOrNull(selectedDayIndex)
        .orEmpty()

    // 여행 ID + 실제 날짜별 로컬 메모. 다른 날짜·여행의 메모와 섞이지 않도록 구분합니다.
    // Preview에서는 시스템 저장소에 접근하지 않습니다.
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current
    val memoPreferences = remember(context, isPreview) {
        if (isPreview) null else context.getSharedPreferences("harudam_daily_memos", Context.MODE_PRIVATE)
    }
    val currentDateKey = currentTrip.dates.getOrNull(selectedDayIndex)?.toString().orEmpty()
    val memoStorageKey = "daily_note:${currentTrip.id.length}:${currentTrip.id}:$currentDateKey"
    var showMemoDialog by rememberSaveable(currentTrip.id) { mutableStateOf(false) }
    var showDiscardDialog by rememberSaveable(currentTrip.id) { mutableStateOf(false) }
    var memoDraft by rememberSaveable(currentTrip.id, currentDateKey) { mutableStateOf("") }

    // 공유는 기존 메모/장소 데이터를 읽기만 합니다. 저장된 정보나 지도 동작은 바꾸지 않습니다.
    val shareScope = rememberCoroutineScope()
    var showShareOptions by remember { mutableStateOf(false) }
    var showSharePreview by remember { mutableStateOf(false) }
    var shareAllDays by remember { mutableStateOf(false) }
    var includeMemos by remember { mutableStateOf(false) }
    var shareFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var previewIndex by remember { mutableIntStateOf(0) }
    var shareBusy by remember { mutableStateOf(false) }

    fun readDayMemo(index: Int): String {
        val dateKey = currentTrip.dates[index].toString()
        val key = "daily_note:${currentTrip.id.length}:${currentTrip.id}:$dateKey"
        return memoPreferences?.getString(key, "").orEmpty()
    }

    val onMemoDismissRequest = {
        val saved = memoPreferences?.getString(memoStorageKey, "").orEmpty()
        if (memoDraft != saved) showDiscardDialog = true
        else showMemoDialog = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ScreenBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier.fillMaxWidth()
        ) {

            // 상단 민트색 배경
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .background(HeaderMint)
            )

            // 전체 화면 콘텐츠
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {

                Spacer(modifier = Modifier.height(16.dp))

                // 여행 제목 및 기간
                TripScheduleHeader(
                    onBackClick = onBackClick,
                    title = currentTrip.title,
                    period = currentTrip.dateText,
                    onMemoClick = {
                        memoDraft = memoPreferences?.getString(memoStorageKey, "").orEmpty()
                        showMemoDialog = true
                    },
                    onShareClick = { showShareOptions = true }
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 날짜 표시 영역
                DaySelector(
                    dayNumber = selectedDayIndex + 1,
                    dateLabel = dates[selectedDayIndex],

                    canGoPrevious = selectedDayIndex > 0,
                    canGoNext = selectedDayIndex < totalDays - 1,

                    onPreviousClick = {
                        if (selectedDayIndex > 0) {
                            selectedDayIndex--
                        }
                    },

                    onNextClick = {
                        if (selectedDayIndex < totalDays - 1) {
                            selectedDayIndex++
                        }
                    }
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 지도 영역
                ScheduleMapArea(
                    places = dailyPlaces,
                    selectedPlaceId = dailyPlaces.getOrNull(selectedPlaceIndex)?.id,
                    onPlaceSelected = { id ->
                        val index = dailyPlaces.indexOfFirst { it.id == id }
                        if (index >= 0) selectedPlaceIndex = index
                    }
                )

                Spacer(modifier = Modifier.height(20.dp))

                // 장소 리스트

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {

                    if (dailyPlaces.isEmpty()) {

                        EmptyScheduleCard()

                    } else {

                        dailyPlaces.forEachIndexed { index, place ->

                            SchedulePlaceCard(
                                number = index + 1,
                                place = place,
                                isSelected = index == selectedPlaceIndex,
                                onClick = {
                                    selectedPlaceIndex = index
                                }
                            )
                        }
                    }
                }


                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showShareOptions) {
        TripShareOptionsDialog(
            shareAllDays = shareAllDays,
            onShareAllDaysChange = { shareAllDays = it },
            includeMemo = includeMemos,
            onIncludeMemoChange = { includeMemos = it },
            isWorking = shareBusy,
            onDismiss = { if (!shareBusy) showShareOptions = false },
            onCreatePreview = {
                if (!shareBusy) {
                    val indexes = if (shareAllDays) currentTrip.dates.indices.toList()
                    else listOf(selectedDayIndex)
                    val input = indexes.map { index ->
                        TripShareDay(
                            dayNumber = index + 1,
                            dateLabel = dates[index],
                            places = placesByDay[index],
                            memo = if (includeMemos) readDayMemo(index) else ""
                        )
                    }
                    shareScope.launch {
                        shareBusy = true
                        try {
                            val result = TripShareExporter.createImages(
                                context = context,
                                tripTitle = currentTrip.title,
                                tripPeriod = currentTrip.dateText,
                                days = input,
                                includeMemo = includeMemos
                            )
                            shareFiles = result
                            previewIndex = 0
                            showShareOptions = false
                            showSharePreview = true
                        } catch (e: Exception) {
                            Toast.makeText(context, e.message ?: "이미지 생성에 실패했어요.", Toast.LENGTH_LONG).show()
                        } finally {
                            shareBusy = false
                        }
                    }
                }
            }
        )
    }

    if (showSharePreview && shareFiles.isNotEmpty()) {
        TripSharePreviewDialog(
            files = shareFiles,
            currentIndex = previewIndex,
            onIndexChange = { previewIndex = it },
            isWorking = shareBusy,
            onDismiss = { if (!shareBusy) showSharePreview = false },
            onSave = {
                if (!shareBusy) shareScope.launch {
                    shareBusy = true
                    try {
                        val count = TripShareExporter.saveToGallery(context, shareFiles)
                        Toast.makeText(context, "갤러리에 ${count}장 저장했어요.", Toast.LENGTH_LONG).show()
                    } catch (e: Exception) {
                        Toast.makeText(context, e.message ?: "저장에 실패했어요.", Toast.LENGTH_LONG).show()
                    } finally {
                        shareBusy = false
                    }
                }
            },
            onShare = {
                try {
                    TripShareExporter.launchAndroidShare(context, shareFiles)
                } catch (e: Exception) {
                    Toast.makeText(context, "이미지를 공유할 수 없어요: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    if (showMemoDialog) {
        DayMemoDialog(
            tripTitle = currentTrip.title,
            dayNumber = selectedDayIndex + 1,
            dateLabel = dates[selectedDayIndex],
            text = memoDraft,
            onTextChange = { memoDraft = it.take(1_000) },
            onDismissRequest = onMemoDismissRequest,
            onSave = {
                memoPreferences?.edit()?.let { editor ->
                    if (memoDraft.isBlank()) editor.remove(memoStorageKey)
                    else editor.putString(memoStorageKey, memoDraft)
                    editor.apply()
                }
                showMemoDialog = false
            }
        )
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("작성한 메모를 버릴까요?") },
            text = { Text("저장하지 않은 변경사항은 사라집니다.") },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    showMemoDialog = false
                }) { Text("버리기", color = DarkGreen) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text("계속 작성", color = DarkGreen)
                }
            },
            containerColor = Color.White,
            shape = RoundedCornerShape(20.dp)
        )
    }
}

@Composable
private fun ResultBackButton(
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .width(24.dp)
            .height(40.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "‹",
            fontSize = 30.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.Bold,
            color = DarkGreen
        )
    }
}
@Composable
private fun EmptyScheduleCard() {

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(84.dp),
        shape = RoundedCornerShape(12.dp),
        color = Color.White,
        border = BorderStroke(
            1.dp,
            BorderGray
        )
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "등록된 장소가 없어요.",
                fontSize = 14.sp,
                color = Color.Gray
            )
        }
    }
}



// ========================================
// 상단 여행 정보
// ========================================

@Composable
private fun TripScheduleHeader(
    onBackClick: () -> Unit,
    title: String,
    period: String,
    onMemoClick: () -> Unit,
    onShareClick: () -> Unit
) {

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {

        ResultBackButton(onClick = onBackClick)

        Spacer(modifier = Modifier.width(8.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {

            Text(
                text = title,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = DarkGreen
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = period,
                fontSize = 13.sp,
                color = DarkGreen
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Surface(
            modifier = Modifier.size(44.dp),
            color = Color.White.copy(alpha = 0.95f),
            shape = RoundedCornerShape(13.dp),
            shadowElevation = 1.dp
        ) {
            IconButton(onClick = onMemoClick, modifier = Modifier.fillMaxSize()) {
                MemoNotebookIcon(color = DarkGreen, modifier = Modifier.size(24.dp))
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
            modifier = Modifier.size(44.dp),
            color = Color.White.copy(alpha = 0.95f),
            shape = RoundedCornerShape(13.dp),
            shadowElevation = 1.dp
        ) {
            IconButton(onClick = onShareClick, modifier = Modifier.fillMaxSize()) {
                ShareOutlineIcon(color = DarkGreen)
            }
        }
    }
}


// ========================================
// 날짜 선택 영역
// ========================================


@Composable
private fun DaySelector(
    dayNumber: Int,
    dateLabel: String,
    canGoPrevious: Boolean,
    canGoNext: Boolean,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit
) {

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        // 이전 날짜 버튼
        ScheduleArrowButton(
            symbol = "‹",
            enabled = canGoPrevious,
            onClick = onPreviousClick
        )

        // 현재 날짜
        Column(
            modifier = Modifier
                .weight(1f)
                .height(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(LightMint),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {

            Text(
                text = "${dayNumber}일차",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = TextDark
            )

            Text(
                text = dateLabel,
                fontSize = 13.sp,
                color = DarkGreen
            )
        }

        // 다음 날짜 버튼
        ScheduleArrowButton(
            symbol = "›",
            enabled = canGoNext,
            onClick = onNextClick
        )
    }
}



// ========================================
// 공통 화살표 버튼 UI
// ========================================


@Composable
private fun ScheduleArrowButton(
    symbol: String,
    enabled: Boolean,
    onClick: () -> Unit
) {

    Surface(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                onClick = onClick
            ),
        shape = CircleShape,
        color = Color.White,
        shadowElevation = 2.dp
    ) {

        Box(
            contentAlignment = Alignment.Center
        ) {

            Text(
                text = symbol,
                fontSize = 30.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.Bold,
                color = if (enabled) {
                    DarkGreen
                } else {
                    Color.LightGray
                }
            )
        }
    }
}



// ========================================
// 지도 영역
// ========================================

@Composable
private fun ScheduleMapArea(
    places: List<TravelPlace>,
    selectedPlaceId: String?,
    onPlaceSelected: (String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().height(210.dp),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFFE3E8E5),
        shadowElevation = 4.dp,
        border = BorderStroke(3.dp, Color.White)
    ) {
        if (LocalInspectionMode.current) {
            // osmdroid MapView는 Android Studio Compose Preview에서 초기화되지 않습니다.
            // 실제 앱에서는 아래 TripGoogleMap을 그대로 사용합니다.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("지도 미리보기 · 실제 지도는 앱 실행 시 표시", color = DarkGreen, fontSize = 12.sp)
            }
        } else {
            TripGoogleMap(
                places = places,
                selectedPlaceId = selectedPlaceId,
                onPlaceSelected = onPlaceSelected,
                showExternalButtons = false,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))
            )
        }
    }
}


// ========================================
// 개별 장소 카드
// ========================================

@Composable
private fun SchedulePlaceCard(
    number: Int,
    place: TravelPlace,
    isSelected: Boolean = false,
    onClick: () -> Unit = {}
) {

    val webLink = externalWebLinkDetails(place.sourceUrl)
    val context = LocalContext.current

    // 이름만 있는 테스트 장소는 Google Maps 검색 결과를 임의로 열지 않습니다.
    // 실제 지도 링크 또는 위치 정보(좌표, 구체적 주소)가 있을 때만 활성화합니다.
    val mapUrlHost = PlaceLinkInput.normalize(place.sourceUrl)?.let { link ->
        runCatching { java.net.URI(link).host }.getOrNull()
    }
    val hasGoogleMapLink = mapUrlHost in setOf(
        "google.com", "www.google.com", "maps.google.com",
        "maps.app.goo.gl", "goo.gl"
    )
    val canOpenMap = hasGoogleMapLink ||
            MapLocationResolver.directLocation(place) != null ||
            MapLocationResolver.isSpecificAddress(place.address)

    val cardBackground =
        if (isSelected) LightMint else Color.White

    val cardBorder =
        if (isSelected) DarkGreen else BorderGray

    val numberBackground =
        if (isSelected) DarkBrown else MarkerMint

    val numberColor =
        if (isSelected) Color.White else DarkGreen

    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(70.dp),
        shape = RoundedCornerShape(12.dp),
        color = cardBackground,
        border = BorderStroke(
            width = 1.dp,
            color = cardBorder
        ),
        shadowElevation = if (isSelected) 0.dp else 1.dp
    ) {

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            // 방문 순서 번호
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .background(
                        color = numberBackground,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {

                Text(
                    text = number.toString(),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = numberColor
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // 장소 이름
            if (webLink == null) {
                Text(
                    text = place.name,
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = place.name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextDark,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = webLink.domain,
                        fontSize = 11.sp,
                        color = DarkGreen,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 기존 일반 웹사이트 열기 기능은 유지합니다.
            if (webLink != null) {
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(
                    onClick = { openExternalWebLink(context, webLink.url) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("사이트 열기", fontSize = 11.sp, color = DarkGreen)
                }
            }

            // Google 지도 열기: 각 장소 카드 오른쪽의 마커핀 버튼
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                modifier = Modifier.size(40.dp),
                color = Color.White,
                shape = CircleShape,
                border = BorderStroke(1.dp, CreatePinBorder),
            ) {
                IconButton(
                    onClick = { MapLocationResolver.openGoogleMaps(context, place) },
                    enabled = canOpenMap,
                    modifier = Modifier.fillMaxSize()
                ) {
                    PlacePinIcon(color = if (canOpenMap) DarkGreen else Color.LightGray)
                }
            }
        }
    }
}


// Compose Canvas로 그리는 핀 아이콘 (material-icons-extended 의존성 불필요)
@Composable
private fun PlacePinIcon(color: Color) {
    Canvas(modifier = Modifier.size(21.dp)) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val shape = Path().apply {
            moveTo(cx, h * 0.91f)
            cubicTo(w * 0.36f, h * 0.70f, w * 0.16f, h * 0.47f, w * 0.16f, h * 0.35f)
            cubicTo(w * 0.16f, h * 0.16f, w * 0.31f, h * 0.09f, cx, h * 0.09f)
            cubicTo(w * 0.69f, h * 0.09f, w * 0.84f, h * 0.16f, w * 0.84f, h * 0.35f)
            cubicTo(w * 0.84f, h * 0.47f, w * 0.64f, h * 0.70f, cx, h * 0.91f)
            close()
        }
        drawPath(shape, color, style = Stroke(
            width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round
        ))
        drawCircle(
            color = color,
            radius = w * 0.095f,
            center = Offset(cx, h * 0.35f)
        )
    }
}



// ========================================
// 날짜별 메모 다이얼로그: 흰색 바탕 + #A0E8CB 민트 버튼
// ========================================

@Composable
private fun DayMemoDialog(
    tripTitle: String,
    dayNumber: Int,
    dateLabel: String,
    text: String,
    onTextChange: (String) -> Unit,
    onDismissRequest: () -> Unit,
    onSave: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.90f)
                .imePadding(),
            shape = RoundedCornerShape(26.dp),
            color = Color.White,
            shadowElevation = 12.dp
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 22.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = MemoMintPale
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            MemoNotebookIcon(color = DarkGreen, modifier = Modifier.size(27.dp))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "$tripTitle · ${dayNumber}일차 메모",
                            color = TextDark,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(text = dateLabel, color = Color.Gray, fontSize = 13.sp)
                    }
                    IconButton(onClick = onDismissRequest, modifier = Modifier.size(40.dp)) {
                        Text("×", color = Color.DarkGray, fontSize = 29.sp)
                    }
                }

                Spacer(Modifier.height(20.dp))
                HorizontalDivider(color = MemoMint.copy(alpha = 0.8f), thickness = 1.dp)
                Spacer(Modifier.height(16.dp))

                OutlinedTextField(
                    value = text,
                    onValueChange = { onTextChange(it.take(1_000)) },
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    placeholder = {
                        Text(
                            "이 날의 일정, 준비할 것, 참고 사항 등을\n자유롭게 작성해 보세요.",
                            color = Color.Gray,
                            fontSize = 14.sp,
                            lineHeight = 21.sp
                        )
                    },
                    textStyle = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, color = TextDark),
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MemoMint,
                        unfocusedBorderColor = MemoMint,
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                        cursorColor = DarkGreen
                    )
                )

                Text(
                    text = "${text.length} / 1,000자",
                    modifier = Modifier.padding(top = 9.dp),
                    color = Color.Gray,
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(22.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        modifier = Modifier.weight(1f).height(48.dp),
                        onClick = onDismissRequest,
                        color = MemoMintPale,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("취소", color = DarkGreen, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Surface(
                        modifier = Modifier.weight(1f).height(48.dp),
                        onClick = onSave,
                        color = MemoMint,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("저장하기", color = DarkGreen, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

// 외부 아이콘 패키지 없이 Compose Canvas로 그린 메모 아이콘
@Composable
private fun MemoNotebookIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val line = 1.8.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.16f, h * 0.20f),
            size = Size(w * 0.61f, h * 0.69f),
            style = Stroke(width = line)
        )
        for (i in 0..2) {
            val x = w * (0.29f + i * 0.17f)
            drawLine(color, Offset(x, h * 0.10f), Offset(x, h * 0.30f), strokeWidth = line)
        }
        for (i in 0..2) {
            val y = h * (0.43f + i * 0.14f)
            drawLine(color, Offset(w * 0.29f, y), Offset(w * 0.62f, y), strokeWidth = line)
        }
        drawLine(
            color, Offset(w * 0.58f, h * 0.82f), Offset(w * 0.90f, h * 0.43f),
            strokeWidth = 3.0.dp.toPx(), cap = StrokeCap.Round
        )
    }
}

// ========================================
// 여행 일정 공유: 옵션 선택 → 실제 PNG 미리보기 → 저장 또는 공유
// ========================================

@Composable
private fun ShareOutlineIcon(color: Color) {
    Canvas(modifier = Modifier.size(25.dp)) {
        val w = size.width
        val h = size.height
        val points = listOf(
            Offset(w * 0.26f, h * 0.49f),
            Offset(w * 0.75f, h * 0.20f),
            Offset(w * 0.75f, h * 0.80f)
        )
        drawLine(color, points[0], points[1], strokeWidth = 2.dp.toPx())
        drawLine(color, points[0], points[2], strokeWidth = 2.dp.toPx())
        points.forEach { point -> drawCircle(color, radius = 4.dp.toPx(), center = point) }
    }
}

@Composable
private fun TripShareOptionsDialog(
    shareAllDays: Boolean,
    onShareAllDaysChange: (Boolean) -> Unit,
    includeMemo: Boolean,
    onIncludeMemoChange: (Boolean) -> Unit,
    isWorking: Boolean,
    onDismiss: () -> Unit,
    onCreatePreview: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.90f),
            shape = RoundedCornerShape(23.dp),
            color = Color.White,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("여행 일정 공유", fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        color = TextDark, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss, enabled = !isWorking) {
                        Text("×", fontSize = 26.sp, color = Color.DarkGray)
                    }
                }
                Text("날짜별 일정 카드를 이미지로 만들어요.", fontSize = 13.sp, color = Color.Gray)
                Spacer(Modifier.height(18.dp))

                listOf(
                    Triple(false, "현재 날짜만 공유", "지금 선택한 일차만 이미지로 만들기"),
                    Triple(true, "전체 일정 공유", "1일차부터 마지막 날까지 이미지로 만들기")
                ).forEach { (all, title, subtitle) ->
                    Surface(
                        onClick = { if (!isWorking) onShareAllDaysChange(all) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        color = if (shareAllDays == all) MemoMintPale else Color.White,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (shareAllDays == all) MemoMint else BorderGray)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = shareAllDays == all,
                                onClick = { if (!isWorking) onShareAllDaysChange(all) },
                                enabled = !isWorking,
                                colors = RadioButtonDefaults.colors(selectedColor = DarkGreen)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextDark)
                                Text(subtitle, fontSize = 11.sp, color = Color.Gray)
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = includeMemo,
                        onCheckedChange = { if (!isWorking) onIncludeMemoChange(it) },
                        enabled = !isWorking,
                        colors = CheckboxDefaults.colors(checkedColor = DarkGreen)
                    )
                    Text("저장된 날짜별 메모 포함", fontSize = 13.sp, color = TextDark)
                }
                Text("이미지에는 지도를 제외하고 장소명과 확인된 주소만 표시해요.",
                    fontSize = 11.sp, color = Color.Gray)
                Spacer(Modifier.height(16.dp))
                Surface(
                    onClick = onCreatePreview,
                    enabled = !isWorking,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MemoMint
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isWorking) CircularProgressIndicator(
                            modifier = Modifier.size(24.dp), color = DarkGreen, strokeWidth = 2.dp
                        ) else Text("이미지 미리보기", color = DarkGreen,
                            fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun TripSharePreviewDialog(
    files: List<File>,
    currentIndex: Int,
    onIndexChange: (Int) -> Unit,
    isWorking: Boolean,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    val safeIndex = currentIndex.coerceIn(0, files.lastIndex)
    val preview = remember(files, safeIndex) {
        TripShareExporter.previewBitmap(files[safeIndex])
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.93f),
            shape = RoundedCornerShape(23.dp),
            color = Color.White
        ) {
            Column(modifier = Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("공유 이미지 미리보기", modifier = Modifier.weight(1f),
                        fontSize = 18.sp, color = TextDark, fontWeight = FontWeight.Bold)
                    IconButton(onClick = onDismiss, enabled = !isWorking) {
                        Text("×", color = Color.DarkGray, fontSize = 26.sp)
                    }
                }
                if (preview != null) {
                    Image(
                        bitmap = preview.asImageBitmap(),
                        contentDescription = "여행 일정 이미지 ${safeIndex + 1}번",
                        modifier = Modifier.fillMaxWidth().height(360.dp),
                        contentScale = ContentScale.Fit,
                    )
                } else {
                    Box(Modifier.fillMaxWidth().height(360.dp), contentAlignment = Alignment.Center) {
                        Text("미리보기를 불러오지 못했어요.", color = Color.Gray)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onIndexChange(safeIndex - 1) }, enabled = safeIndex > 0) {
                        Text("‹ 이전", color = DarkGreen)
                    }
                    Text("${safeIndex + 1} / ${files.size}",
                        modifier = Modifier.weight(1f), fontSize = 13.sp,
                        color = TextDark, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    TextButton(onClick = { onIndexChange(safeIndex + 1) }, enabled = safeIndex < files.lastIndex) {
                        Text("다음 ›", color = DarkGreen)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        modifier = Modifier.weight(1f).height(48.dp),
                        onClick = onSave, enabled = !isWorking,
                        color = MemoMintPale, shape = RoundedCornerShape(12.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(if (isWorking) "저장 중…" else "이미지 저장", color = DarkGreen,
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Surface(
                        modifier = Modifier.weight(1f).height(48.dp),
                        onClick = onShare, enabled = !isWorking,
                        color = MemoMint, shape = RoundedCornerShape(12.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("공유하기", color = DarkGreen, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

// ========================================
// Android Studio Preview
// ========================================

@Preview(
    showBackground = true,
    showSystemUi = true,
)
@Composable
private fun ResultScreenPreview() {
    MaterialTheme {
        ResultScreen(
            trip = TravelTrip(
                id = "preview", title = "부산여행",
                startDate = "2026-09-01", endDate = "2026-09-05",
                version = 1, placesConfirmed = false, places = emptyList()
            )
        )
    }
}

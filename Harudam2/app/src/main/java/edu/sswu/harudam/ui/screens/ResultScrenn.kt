package edu.sswu.harudam.ui.screens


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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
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
                    period = currentTrip.dateText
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
    period: String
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
        TripGoogleMap(
            places = places,
            selectedPlaceId = selectedPlaceId,
            onPlaceSelected = onPlaceSelected,
            showExternalButtons = false,
            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))
        )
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

package edu.sswu.harudam.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import edu.sswu.harudam.util.PlaceLinkInput
import edu.sswu.harudam.util.WebLinkInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.snapshots.SnapshotStateList
import org.json.JSONArray
import org.json.JSONObject
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.PlaceImportResult
import edu.sswu.harudam.model.TripDraft

private val CreateMint = Color(0xFFA0E8CB)
private val CreateMintLight = Color(0xFFC7F9E5)
private val CreateIvory = Color(0xFFFBF9F4)
private val CreateText = Color(0xFF554239)
private val CreateSubtext = Color(0xFF7D6A60)
private val CreateBorder = Color(0xFFECE5DC)

private typealias ImportedPlaceUi = PlaceDraft

private fun PlaceDraft.savedJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("name", name)
    put("category", category)
    put("latitude", latitude ?: JSONObject.NULL)
    put("longitude", longitude ?: JSONObject.NULL)
    put("address", address)
    put("sourceUrl", sourceUrl)
}

private fun JSONObject.savedPlace() = PlaceDraft(
    id = getString("id"), name = getString("name"),
    category = getString("category"),
    latitude = if (isNull("latitude")) null else getDouble("latitude"),
    longitude = if (isNull("longitude")) null else getDouble("longitude"),
    address = getString("address"), sourceUrl = getString("sourceUrl")
)

private val ImportedPlacesSaver = Saver<SnapshotStateList<PlaceDraft>, String>(
    save = { places -> JSONArray().apply { places.forEach { put(it.savedJson()) } }.toString() },
    restore = { raw ->
        val array = JSONArray(raw)
        mutableStateListOf<PlaceDraft>().apply {
            repeat(array.length()) { add(array.getJSONObject(it).savedPlace()) }
        }
    }
)

private fun TripDraft.savedJson(): String = JSONObject().apply {
    put("title", title)
    put("startDate", startDate)
    put("endDate", endDate)
    put("requestId", requestId)
    put("places", JSONArray().apply { places.forEach { put(it.savedJson()) } })
}.toString()

private fun savedTripDraft(raw: String): TripDraft {
    val json = JSONObject(raw)
    val places = json.getJSONArray("places")
    return TripDraft(
        title = json.getString("title"), startDate = json.getString("startDate"),
        endDate = json.getString("endDate"), requestId = json.getString("requestId"),
        places = List(places.length()) { places.getJSONObject(it).savedPlace() }
    )
}

/** Figma screen 2: 여행 이름과 여행 기간을 입력합니다. */
@Composable
fun TripInfoInputScreen(
    onBackClick: () -> Unit = {},
    onConfirmPlacesClick: (TripDraft) -> Unit = {},
    onAddUrlClick: (String, (List<PlaceDraft>, String?) -> Unit) -> Unit = { _, complete ->
        complete(emptyList(), "장소 가져오기가 연결되지 않았어요.")
    },
    isLoading: Boolean = false,
    importResult: PlaceImportResult? = null,
    onImportConsumed: () -> Unit = {},
    sharedLink: String? = null,
    onSharedLinkConsumed: () -> Unit = {},
    // null이면 UI 검증용 Mock 검색. 실제 연동 시 검색 콜백을 전달합니다.
    onSearchPlaces: ((String, (List<PlaceDraft>, String?) -> Unit) -> Unit)? = null,
) {
    val createRequestId = rememberSaveable { UUID.randomUUID().toString() }
    var submittedDraftJson by rememberSaveable { mutableStateOf<String?>(null) }
    val submittedDraft = remember(submittedDraftJson) {
        submittedDraftJson?.let(::savedTripDraft)
    }
    val editable = !isLoading && submittedDraft == null
    var showDateSheet by rememberSaveable { mutableStateOf(false) }
    var showManualEntry by rememberSaveable { mutableStateOf(false) }
    var manualName by rememberSaveable { mutableStateOf("") }
    var manualAddress by rememberSaveable { mutableStateOf("") }
    var manualSourceUrl by rememberSaveable { mutableStateOf("") }
    var reviewPlaceJson by rememberSaveable { mutableStateOf<String?>(null) }
    var editingPlaceId by rememberSaveable { mutableStateOf<String?>(null) }
    var importWarning by rememberSaveable { mutableStateOf<String?>(null) }
    var tripName by rememberSaveable { mutableStateOf("") }
    var startDateMillis by rememberSaveable { mutableStateOf<Long?>(null) }
    var endDateMillis by rememberSaveable { mutableStateOf<Long?>(null) }
    var placeListUrl by rememberSaveable { mutableStateOf("") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val searchResults = rememberSaveable(saver = ImportedPlacesSaver) {
        mutableStateListOf<PlaceDraft>()
    }
    var searchMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var searchGeneration by remember { mutableStateOf(0) }
    val searchScope = rememberCoroutineScope()
    val mockSearch = onSearchPlaces == null
    val importedPlaces = rememberSaveable(saver = ImportedPlacesSaver) {
        mutableStateListOf<ImportedPlaceUi>()
    }
    var deletePlaceTargetIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var placeUrlMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var isPlaceUrlError by rememberSaveable { mutableStateOf(false) }

    // 외부 공유는 입력칸만 채웁니다. 가져오기 요청은 사용자가 추가를 눌렀을 때만 실행합니다.
    LaunchedEffect(sharedLink, editable) {
        val incoming = sharedLink ?: return@LaunchedEffect
        if (editable) {
            val url = WebLinkInput.extract(incoming)
            if (url != null) {
                placeListUrl = url
                manualSourceUrl = url
                placeUrlMessage = "공유 링크를 받았어요. 공유 링크 추가를 눌러 주세요."
                isPlaceUrlError = false
            } else {
                placeUrlMessage = "공유 내용에서 사용할 수 있는 웹 URL을 찾지 못했어요."
                isPlaceUrlError = true
            }
            onSharedLinkConsumed()
        }
    }

    // 결과는 ViewModel에 보관되어 요청 중 회전해도 현재 화면에서 소비합니다.
    LaunchedEffect(importResult?.id) {
        val result = importResult ?: return@LaunchedEffect
        if (submittedDraft == null) {
            if (result.error != null) {
                placeUrlMessage = result.error
                isPlaceUrlError = true
                val candidate = result.places.firstOrNull()
                manualName = candidate?.name.orEmpty()
                manualAddress = candidate?.address.orEmpty()
                manualSourceUrl = result.url
                reviewPlaceJson = candidate?.savedJson()?.toString()
                editingPlaceId = null
                importWarning = result.error.takeIf { candidate != null }
                // 후보가 있더라도 자동 저장하지 않고, 원문 링크 보존을 사용자가 확인합니다.
                showManualEntry = candidate != null
            } else {
                importWarning = null
                val candidate = result.places.firstOrNull()
                val duplicate = candidate != null && candidate.sourceUrl.isNotBlank() &&
                        importedPlaces.any { it.sourceUrl == candidate.sourceUrl }
                if (candidate == null || duplicate) {
                    placeUrlMessage = if (duplicate) "이미 추가된 장소예요." else "확인할 장소가 없어요."
                } else {
                    reviewPlaceJson = candidate.savedJson().toString()
                    editingPlaceId = null
                    manualName = candidate.name
                    manualAddress = candidate.address
                    manualSourceUrl = candidate.sourceUrl
                    showManualEntry = true
                    placeUrlMessage = if (isWebsiteLink(candidate.sourceUrl)) {
                        "가져온 사이트 제목과 URL을 확인한 뒤 추가해 주세요."
                    } else "가져온 상호명과 주소를 확인한 뒤 추가해 주세요."
                }
                isPlaceUrlError = false
            }
        }
        onImportConsumed()
    }

    val tripInfoComplete = tripName.isNotBlank() &&
            startDateMillis != null &&
            endDateMillis != null
    val canConfirmPlaces = !isLoading && (submittedDraft != null ||
            (tripInfoComplete && importedPlaces.isNotEmpty()))

    Surface(modifier = Modifier.fillMaxSize(), color = CreateIvory) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            CreateTripHeader(onBackClick = onBackClick)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 21.dp)
                    .offset(y = (-31).dp),
            ) {
                CreateTripForm(
                    tripName = tripName,
                    onTripNameChange = { if (editable) tripName = it.take(60) },
                    startDateMillis = startDateMillis,
                    endDateMillis = endDateMillis,
                    onDateFieldClick = { if (editable) showDateSheet = true },
                    searchQuery = searchQuery,
                    onSearchQueryChange = { value ->
                        if (editable) {
                            searchQuery = value.take(100)
                            searchGeneration++
                            searching = false
                            searchResults.clear()
                            searchMessage = null
                        }
                    },
                    onSearchClick = {
                        // TEMP: 장소 검색 API 연동 전 화면 전환 테스트용 직접 추가.
                        val name = searchQuery.trim()
                        if (editable && tripInfoComplete && name.isNotEmpty()) {
                            if (importedPlaces.size >= 100) {
                                searchMessage = "장소는 최대 100개까지 추가할 수 있어요."
                            } else if (importedPlaces.any { it.name.equals(name, ignoreCase = true) }) {
                                searchMessage = "이미 추가된 장소예요."
                            } else {
                                importedPlaces.add(
                                    PlaceDraft(
                                        id = UUID.randomUUID().toString(),
                                        name = name,
                                        category = "OTHER",
                                        address = "",
                                        latitude = null,
                                        longitude = null,
                                        sourceUrl = ""
                                    )
                                )
                                searchMessage = "테스트 장소가 추가되었어요. 위치 정보는 아직 없어요."
                                searchQuery = ""
                                searchResults.clear()
                            }
                        }
                    },
                    searchResults = searchResults,
                    selectedPlaces = importedPlaces,
                    searching = searching,
                    mockSearch = mockSearch,
                    searchMessage = searchMessage,
                    onSelectPlace = { place ->
                        if (editable && importedPlaces.size < 100 && importedPlaces.none { sameSearchPlace(it, place) }) {
                            importedPlaces.add(place)
                        }
                    },
                    sharedUrl = placeListUrl,
                    onSharedUrlClick = {
                        if (editable && placeListUrl.isNotBlank()) {
                            val url = placeListUrl
                            placeListUrl = ""
                            manualSourceUrl = url
                            placeUrlMessage = "공유 링크 정보를 가져오는 중이에요."
                            isPlaceUrlError = false
                            onAddUrlClick(url) { _, _ -> }
                        }
                    },
                    placeUrlMessage = placeUrlMessage,
                    isPlaceUrlError = isPlaceUrlError,
                    placesEnabled = tripInfoComplete && editable,
                    editable = editable,
                )
                Spacer(Modifier.height(18.dp))
                CreateMapPlaceholder(places = importedPlaces)
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "여행 장소 ${importedPlaces.size}",
                    color = CreateText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(10.dp))
                if (importedPlaces.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = Color.White,
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, CreateBorder),
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "추가된 장소가 없어요",
                                color = CreateSubtext,
                                fontSize = 12.sp,
                            )
                        }
                    }
                } else {
                    importedPlaces.forEachIndexed { index, place ->
                        ImportedPlaceRow(
                            place = place,
                            onDeleteClick = { if (editable) deletePlaceTargetIndex = index },
                            onEditClick = {
                                if (editable) {
                                    importWarning = null
                                    reviewPlaceJson = place.savedJson().toString()
                                    editingPlaceId = place.id
                                    manualName = place.name
                                    manualAddress = place.address
                                    manualSourceUrl = place.sourceUrl
                                    showManualEntry = true
                                }
                            },
                            enabled = editable,
                        )
                        if (index != importedPlaces.lastIndex) {
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
                Spacer(Modifier.height(26.dp))
                if (mockSearch && importedPlaces.any { it.sourceUrl.isBlank() }) {
                    Text("테스트 장소가 포함되어 있어요. 테스트 계정에서만 저장해 주세요.",
                        fontSize = 11.sp, color = CreateSubtext)
                    Spacer(Modifier.height(6.dp))
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 34.dp)
                        .height(47.dp)
                        .clickable(
                            enabled = canConfirmPlaces,
                            onClick = {
                                if (canConfirmPlaces) {
                                    val start = startDateMillis
                                    val end = endDateMillis
                                    if (submittedDraft == null && (
                                                start == null || end == null || end < start ||
                                                        end - start > 365L * 24 * 60 * 60 * 1000 ||
                                                        importedPlaces.size > 100
                                                )) {
                                        placeUrlMessage = "여행 기간은 최대 366일, 장소는 최대 100개예요."
                                        isPlaceUrlError = true
                                    } else {
                                        val payload = submittedDraft ?: run {
                                            val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                                            TripDraft(
                                                title = tripName.trim(),
                                                startDate = formatter.format(Date(checkNotNull(start))),
                                                endDate = formatter.format(Date(checkNotNull(end))),
                                                places = importedPlaces.toList(),
                                                requestId = createRequestId
                                            ).also { submittedDraftJson = it.savedJson() }
                                        }
                                        // 응답이 불확실한 재시도도 처음 제출한 데이터와 ID를 그대로 사용합니다.
                                        onConfirmPlacesClick(payload)
                                    }
                                }
                            },
                        ),
                    color = if (canConfirmPlaces) CreateMint else Color(0xFFE7E3DC),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            if (submittedDraft != null) "저장 다시 확인" else "장소 확정하기",
                            color = if (canConfirmPlaces) CreateText else CreateSubtext,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }

        if (showManualEntry && editable) {
            val reviewingWebsite = isWebsiteLink(manualSourceUrl)
            AlertDialog(
                onDismissRequest = {
                    showManualEntry = false
                    reviewPlaceJson = null
                    editingPlaceId = null
                    importWarning = null
                },
                title = { Text(
                    if (importWarning != null) "링크 정보 확인"
                    else if (reviewingWebsite) "사이트 정보 확인"
                    else if (reviewPlaceJson != null) "장소 정보 확인" else "장소 직접 입력"
                ) },
                text = {
                    Column(
                        modifier = Modifier.heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (importWarning != null) {
                            Text("자동 정보를 가져오지 못했어요. 링크 원문을 확인하고 이름을 수정한 뒤 링크로 추가할 수 있어요.")
                            Text("가져오기 오류: $importWarning", color = Color(0xFFB3261E), fontSize = 12.sp)
                        }
                        Text(
                            if (importWarning != null) "이름은 확인된 상호명이 아닌 링크 표시용 이름이에요. 주소를 확인하지 못했다면 빈칸으로 두세요."
                            else if (reviewingWebsite) "일반 웹 링크예요. 사이트 제목과 실제 URL을 확인해 주세요. 지도 장소의 주소·좌표로 처리하지 않아요."
                            else "상호명과 주소는 서로 다른 정보예요. 지도 원문을 확인하고 수정한 뒤 추가해 주세요. 주소를 모르면 빈칸으로 둘 수 있어요."
                        )
                        if (reviewingWebsite || importWarning != null) {
                            Text("도메인: ${linkDomain(manualSourceUrl)}", fontSize = 12.sp)
                            Text(
                                "URL: $manualSourceUrl", fontSize = 11.sp,
                                maxLines = 3, overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (manualSourceUrl.isNotBlank()) {
                            val context = LocalContext.current
                            TextButton(onClick = { openPlaceLink(context, manualSourceUrl) }) {
                                Text(if (reviewingWebsite) "사이트 열기" else "지도 원문 열기")
                            }
                        }
                        OutlinedTextField(
                            value = manualName,
                            onValueChange = { manualName = it.take(100) },
                            label = { Text(if (importWarning != null) "링크 이름" else if (reviewingWebsite) "사이트 제목" else "상호명") },
                            singleLine = true
                        )
                        if (!reviewingWebsite) {
                            OutlinedTextField(
                                value = manualAddress,
                                onValueChange = { manualAddress = it.take(300) },
                                label = { Text("주소") }
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = manualName.isNotBlank(),
                        onClick = {
                            val original = reviewPlaceJson?.let { JSONObject(it).savedPlace() }
                            val confirmed = (original ?: PlaceDraft(
                                id = UUID.randomUUID().toString(),
                                name = "",
                                category = "OTHER",
                                sourceUrl = manualSourceUrl,
                                latitude = null,
                                longitude = null
                            )).copy(
                                name = manualName.trim(),
                                address = if (reviewingWebsite) "" else manualAddress.trim(),
                                category = if (reviewingWebsite) "OTHER" else original?.category ?: "OTHER",
                                latitude = if (reviewingWebsite) null else original?.latitude,
                                longitude = if (reviewingWebsite) null else original?.longitude,
                                sourceUrl = manualSourceUrl
                            )
                            val existingIndex = importedPlaces.indexOfFirst { it.id == editingPlaceId }
                            if (existingIndex >= 0) importedPlaces[existingIndex] = confirmed
                            else importedPlaces.add(confirmed)
                            reviewPlaceJson = null
                            editingPlaceId = null
                            importWarning = null
                            showManualEntry = false
                            isPlaceUrlError = false
                            placeUrlMessage = "확인한 장소 정보를 반영했어요."
                        }
                    ) { Text(if (importWarning != null) "링크로 추가" else "추가") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showManualEntry = false
                        reviewPlaceJson = null
                        editingPlaceId = null
                        importWarning = null
                    }) { Text("취소") }
                }
            )
        }

        deletePlaceTargetIndex?.let { index ->
            val place = importedPlaces.getOrNull(index)
            if (place != null && editable) {
                AlertDialog(
                    onDismissRequest = { deletePlaceTargetIndex = null },
                    title = { Text("장소를 삭제할까요?") },
                    text = { Text("${place.name} 장소를 여행 목록에서 삭제해요.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                importedPlaces.removeAt(index)
                                deletePlaceTargetIndex = null
                            },
                        ) {
                            Text("삭제")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { deletePlaceTargetIndex = null }) {
                            Text("취소")
                        }
                    },
                )
            }
        }
    }

    if (showDateSheet && editable) {
        TripDateRangeSheet(
            initialStart = startDateMillis,
            initialEnd = endDateMillis,
            onDismiss = { showDateSheet = false },
            onConfirm = { start, end ->
                startDateMillis = start
                endDateMillis = end
                showDateSheet = false
            },
        )
    }
}


/** Custom calendar bottom sheet. Does not modify place search or map behavior. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripDateRangeSheet(
    initialStart: Long?,
    initialEnd: Long?,
    onDismiss: () -> Unit,
    onConfirm: (Long, Long) -> Unit,
) {
    val brown = Color(0xFF58473D)
    val selectedRangeColor = Color(0xFFF1EAE2)
    val dateFormatter = remember { SimpleDateFormat("M월 d일 (E)", Locale.KOREA) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var start by rememberSaveable { mutableStateOf(initialStart) }
    var end by rememberSaveable { mutableStateOf(initialEnd) }
    var monthOffset by rememberSaveable { mutableStateOf(0) }

    val calendarMonth = remember(initialStart, monthOffset) {
        Calendar.getInstance().apply {
            timeInMillis = initialStart ?: System.currentTimeMillis()
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.MONTH, monthOffset)
        }
    }
    val firstDayOffset = calendarMonth.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY
    val numberOfDays = calendarMonth.getActualMaximum(Calendar.DAY_OF_MONTH)
    val nights = if (start != null && end != null) {
        // DATE values are compared at local noon to avoid DST at midnight.
        val from = Calendar.getInstance().apply {
            timeInMillis = start!!
            set(Calendar.HOUR_OF_DAY, 12)
        }
        val to = Calendar.getInstance().apply {
            timeInMillis = end!!
            set(Calendar.HOUR_OF_DAY, 12)
        }
        ((to.timeInMillis - from.timeInMillis) / 86_400_000L).toInt()
    } else null
    val validRange = nights != null && nights in 0..365

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CreateIvory,
        scrimColor = Color.Black.copy(alpha = 0.36f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 16.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .background(Color(0xFFD5D5D5), RoundedCornerShape(3.dp))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Text("여행 날짜", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = brown)
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                listOf("Leave" to start, "Arrive" to end).forEach { (label, dateMillis) ->
                    Surface(
                        modifier = Modifier.weight(1f).height(50.dp),
                        color = Color.White,
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, CreateBorder)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
                            Text(label, fontSize = 9.sp, color = CreateSubtext)
                            Text(
                                dateMillis?.let { dateFormatter.format(Date(it)) } ?: "날짜 선택",
                                fontSize = 12.sp,
                                color = brown,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = { monthOffset -= 1 }) {
                    Text("‹", color = brown, fontSize = 25.sp)
                }
                Text(
                    "${calendarMonth.get(Calendar.YEAR)}년 ${calendarMonth.get(Calendar.MONTH) + 1}월",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = brown
                )
                TextButton(onClick = { monthOffset += 1 }) {
                    Text("›", color = brown, fontSize = 25.sp)
                }
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                listOf("일", "월", "화", "수", "목", "금", "토").forEachIndexed { index, title ->
                    Box(
                        modifier = Modifier.weight(1f).height(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            title,
                            fontSize = 11.sp,
                            color = if (index == 0) Color(0xFFC77D7D) else CreateSubtext
                        )
                    }
                }
            }
            repeat((firstDayOffset + numberOfDays + 6) / 7) { week ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    repeat(7) { weekday ->
                        val day = week * 7 + weekday - firstDayOffset + 1
                        if (day !in 1..numberOfDays) {
                            Spacer(Modifier.weight(1f).height(42.dp))
                        } else {
                            val dayMillis = Calendar.getInstance().apply {
                                set(calendarMonth.get(Calendar.YEAR), calendarMonth.get(Calendar.MONTH), day, 0, 0, 0)
                                set(Calendar.MILLISECOND, 0)
                            }.timeInMillis
                            val endpoint = dayMillis == start || dayMillis == end
                            val withinRange = start != null && end != null &&
                                    dayMillis > start!! && dayMillis < end!!
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .background(
                                        if (withinRange) selectedRangeColor else Color.Transparent,
                                        RoundedCornerShape(4.dp)
                                    )
                                    .clickable {
                                        if (start == null || end != null || dayMillis < start!!) {
                                            start = dayMillis
                                            end = null
                                        } else {
                                            end = dayMillis
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(35.dp)
                                        .background(
                                            if (endpoint) brown else Color.Transparent,
                                            CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        day.toString(),
                                        fontSize = 13.sp,
                                        color = if (endpoint) Color.White else brown,
                                        fontWeight = if (endpoint) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clickable(enabled = validRange) {
                        onConfirm(start!!, end!!)
                    },
                color = if (validRange) Color(0xFFA0E8CB) else Color(0xFFC7F9E5),
                shape = RoundedCornerShape(8.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        if (validRange) "${nights}박 ${nights!! + 1}일로 떠나기"
                        else "출발일과 도착일 선택",
                        color = Color.Black,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateTripHeader(onBackClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(119.dp)
            .background(CreateMint, RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp)),
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 16.dp, top = 34.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "‹",
                modifier = Modifier.clickable(onClick = onBackClick),
                color = CreateText,
                fontSize = 27.sp,
                lineHeight = 27.sp,
            )
            Text(
                "새 여행 만들기",
                modifier = Modifier.padding(start = 9.dp),
                color = CreateText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun CreateTripForm(
    tripName: String,
    onTripNameChange: (String) -> Unit,
    startDateMillis: Long?,
    endDateMillis: Long?,
    onDateFieldClick: () -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onSearchClick: () -> Unit,
    searchResults: List<PlaceDraft>,
    selectedPlaces: List<PlaceDraft>,
    searching: Boolean,
    mockSearch: Boolean,
    searchMessage: String?,
    onSelectPlace: (PlaceDraft) -> Unit,
    sharedUrl: String,
    onSharedUrlClick: () -> Unit,
    placeUrlMessage: String?,
    isPlaceUrlError: Boolean,
    placesEnabled: Boolean,
    editable: Boolean,
) {
    val context = LocalContext.current
    val dateFormatter = remember { SimpleDateFormat("yyyy.MM.dd", Locale.KOREA) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color.White,
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, CreateBorder),
    ) {
        Column(modifier = Modifier.padding(horizontal = 17.dp, vertical = 12.dp)) {
            FormLabel("여행 이름")
            Spacer(Modifier.height(3.dp))
            OutlinedTextField(
                value = tripName,
                onValueChange = onTripNameChange,
                readOnly = !editable,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = {
                    Text("여행 이름 입력", color = CreateSubtext, fontSize = 12.sp)
                },
                textStyle = TextStyle(
                    color = CreateText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = CreateIvory,
                    unfocusedContainerColor = CreateIvory,
                    focusedBorderColor = CreateBorder,
                    unfocusedBorderColor = CreateBorder,
                    cursorColor = CreateText,
                ),
            )

            Spacer(Modifier.height(8.dp))
            FormLabel("날짜", modifier = Modifier.padding(start = 2.dp))
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                DateInputField(
                    text = startDateMillis?.let { dateFormatter.format(Date(it)) }.orEmpty(),
                    placeholder = "시작 날짜",
                    enabled = editable,
                    modifier = Modifier.width(114.dp),
                    onClick = onDateFieldClick,
                )
                Text("~", color = CreateText, fontSize = 15.sp)
                DateInputField(
                    text = endDateMillis?.let { dateFormatter.format(Date(it)) }.orEmpty(),
                    placeholder = "종료 날짜",
                    enabled = editable,
                    modifier = Modifier.width(118.dp),
                    onClick = onDateFieldClick,
                )
            }

            if (startDateMillis != null && endDateMillis == null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "종료 날짜는 시작 날짜 이후로 선택해 주세요.",
                    color = CreateSubtext,
                    fontSize = 11.sp,
                )
            }

            Spacer(Modifier.height(8.dp))
            FormLabel("여행 장소 검색", modifier = Modifier.padding(start = 2.dp))
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    enabled = placesEnabled,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = if (placesEnabled) {
                                "장소 이름 입력 후 추가"
                            } else {
                                "여행 이름과 날짜를 먼저 입력"
                            },
                            color = CreateSubtext,
                            fontSize = 12.sp,
                        )
                    },
                    textStyle = TextStyle(
                        color = CreateText,
                        fontSize = 12.sp,
                    ),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                        disabledContainerColor = Color(0xFFF1EEE8),
                        focusedBorderColor = CreateBorder,
                        unfocusedBorderColor = CreateBorder,
                        disabledBorderColor = CreateBorder,
                        focusedTextColor = CreateText,
                        unfocusedTextColor = CreateText,
                        disabledTextColor = CreateSubtext,
                        cursorColor = CreateText,
                    ),
                )

                val canSearch = placesEnabled && searchQuery.isNotBlank()
                Surface(
                    modifier = Modifier
                        .size(width = 58.dp, height = 52.dp)
                        .clickable(
                            enabled = canSearch,
                            onClick = onSearchClick,
                        ),
                    color = if (canSearch) CreateMintLight else Color(0xFFE7E3DC),
                    shape = RoundedCornerShape(9.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "추가",
                            color = if (canSearch) CreateText else CreateSubtext,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            if (mockSearch) {
                Text("테스트 모드 · 아무 장소명을 입력하고 추가할 수 있어요 (좌표 없음)", color = CreateSubtext,
                    fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
            }
            if (searchResults.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color.White,
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, CreateBorder)
                ) {
                    Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                        searchResults.forEachIndexed { index, place ->
                            val added = selectedPlaces.any { sameSearchPlace(it, place) }
                            SearchPlaceRow(place, added, placesEnabled && selectedPlaces.size < 100) {
                                onSelectPlace(place)
                            }
                            if (index != searchResults.lastIndex) {
                                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).background(CreateBorder))
                            }
                        }
                    }
                }
            }
            searchMessage?.let { message ->
                Text(message, color = CreateSubtext, fontSize = 11.sp, modifier = Modifier.padding(top = 5.dp))
            }
            if (sharedUrl.isNotBlank()) {
                TextButton(onClick = onSharedUrlClick, enabled = placesEnabled) {
                    Text("공유 링크 추가", fontSize = 12.sp)
                }
            }
            placeUrlMessage?.let { message ->
                Spacer(Modifier.height(5.dp))
                Text(
                    text = message,
                    color = if (isPlaceUrlError) Color(0xFFB3261E) else CreateSubtext,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

// UI 테스트 전용 데이터: 주소와 좌표는 예시이며 실제 검색 결과가 아닙니다.
private fun mockPlaceSearch(query: String): List<PlaceDraft> {
    fun sample(name: String, address: String, lat: Double, lng: Double) = PlaceDraft(
        id = UUID.nameUUIDFromBytes("harudam-mock:$name".toByteArray(Charsets.UTF_8)).toString(),
        name = name, address = address, latitude = lat, longitude = lng,
        category = "OTHER", sourceUrl = ""
    )
    val samples = listOf(
        sample("해운대해수욕장", "부산 해운대구 우동", 35.1587, 129.1604),
        sample("해운대 블루라인파크", "부산 해운대구 중동", 35.1592, 129.1705),
        sample("광안리해수욕장", "부산 수영구 광안동", 35.1532, 129.1187),
        sample("경복궁", "서울 종로구", 37.5796, 126.9770),
        sample("서울역", "서울 용산구", 37.5547, 126.9707)
    )
    val terms = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    return samples.filter { place -> terms.all { term ->
        "${place.name} ${place.address}".contains(term, ignoreCase = true)
    } }
}

private fun sameSearchPlace(first: PlaceDraft, second: PlaceDraft): Boolean =
    first.id == second.id ||
            (first.sourceUrl.isNotBlank() && first.sourceUrl == second.sourceUrl) ||
            (first.name == second.name && first.address.isNotBlank() && first.address == second.address)

@Composable
private fun SearchPlaceRow(
    place: PlaceDraft,
    added: Boolean,
    enabled: Boolean,
    onAdd: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("⌖", color = Color(0xFF4A8C76), fontSize = 19.sp)
        Column(Modifier.padding(start = 8.dp).weight(1f)) {
            Text(place.name, color = CreateText, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(place.address.ifBlank { "주소 정보 없음" }, color = CreateSubtext,
                fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = onAdd, enabled = enabled && !added) {
            Text(if (added) "✓" else "+", fontSize = 20.sp,
                color = if (added) CreateSubtext else Color(0xFF4A8C76))
        }
    }
}

@Composable
private fun FormLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(start = 9.dp), color = CreateSubtext, fontSize = 12.sp)
}

@Composable
private fun DateInputField(
    text: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier
            .height(43.dp)
            .clickable(enabled = enabled, onClick = onClick),
        color = CreateIvory,
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, CreateBorder),
    ) {
        Box(modifier = Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            Text(
                text = text.ifEmpty { placeholder },
                color = if (text.isEmpty()) CreateSubtext else CreateText,
                fontSize = 12.sp,
                fontWeight = if (text.isEmpty()) FontWeight.Normal else FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun CreateMapPlaceholder(places: List<ImportedPlaceUi>) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp)
            .background(Color.White, RoundedCornerShape(10.dp))
            .padding(1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = CreateIvory,
            shape = RoundedCornerShape(10.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, CreateBorder),
        ) {
            if (places.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(if (places.any { isWebsiteLink(it.sourceUrl) }) "가져온 링크 미리보기" else "장소 미리보기 · 지도 미연동", color = CreateSubtext, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    places.take(2).forEach { place ->
                        Column {
                            val website = isWebsiteLink(place.sourceUrl)
                            Text("${if (website) "사이트 제목" else "상호명"}: ${place.name}", color = CreateText, fontSize = 12.sp, maxLines = 1)
                            if (website) {
                                Text("일반 링크 · ${linkDomain(place.sourceUrl)}", color = CreateSubtext, fontSize = 11.sp)
                                Text("URL: ${place.sourceUrl}", color = CreateSubtext, fontSize = 10.sp, maxLines = 1)
                            } else {
                                Text(
                                    "주소: ${place.address.ifBlank { "확인되지 않음 · 직접 입력 가능" }}",
                                    color = CreateSubtext, fontSize = 11.sp, maxLines = 2
                                )
                                Text(
                                    if (place.latitude != null && place.longitude != null) {
                                        String.format(Locale.US, "장소 좌표: %.4f, %.4f", place.latitude, place.longitude)
                                    } else "장소 좌표: 확인되지 않음",
                                    color = CreateSubtext, fontSize = 10.sp
                                )
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxSize()
                        .padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {

                    Spacer(Modifier.height(9.dp))
                    Text(
                        text = "지도에 표시할 장소가 없어요",
                        color = CreateText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "장소를 검색하고 추가하면 표시돼요.",
                        color = CreateSubtext,
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun ImportedPlaceRow(
    place: ImportedPlaceUi,
    onDeleteClick: () -> Unit,
    onEditClick: () -> Unit,
    enabled: Boolean = true,
) {
    val context = LocalContext.current
    val website = isWebsiteLink(place.sourceUrl)
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp),
        color = Color.White,
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, CreateBorder),
    ) {
        Column(modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("♧", color = Color(0xFF8AAE9A), fontSize = 20.sp)
                Text("${if (website) "사이트 제목" else "상호명"}: ${place.name}", modifier = Modifier.padding(start = 9.dp).weight(1f), color = CreateText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = onDeleteClick, enabled = enabled, modifier = Modifier.size(36.dp)) {
                    PlaceDeleteIcon(modifier = Modifier.size(16.dp))
                }
            }
            if (website) {
                Text("도메인: ${linkDomain(place.sourceUrl)}", modifier = Modifier.padding(start = 25.dp), color = CreateSubtext, fontSize = 12.sp)
                Text("URL: ${place.sourceUrl}", modifier = Modifier.padding(start = 25.dp), color = CreateSubtext, fontSize = 11.sp)
            } else {
                Text(
                    "주소: ${place.address.ifBlank { "확인되지 않음 · 직접 입력 가능" }}",
                    modifier = Modifier.padding(start = 25.dp),
                    color = CreateSubtext, fontSize = 12.sp
                )
            }
            Row(modifier = Modifier.padding(start = 15.dp)) {
                if (WebLinkInput.normalize(place.sourceUrl) != null) {
                    TextButton(onClick = { openPlaceLink(context, place.sourceUrl) }) { Text(if (website) "사이트 열기" else "지도 열기", fontSize = 11.sp) }
                }
                TextButton(onClick = onEditClick, enabled = enabled) { Text("정보 수정", fontSize = 11.sp) }
            }
        }
    }
}

private fun isWebsiteLink(url: String): Boolean =
    url.isNotBlank() && PlaceLinkInput.normalize(url) == null

private fun linkDomain(url: String): String =
    Uri.parse(url).host.orEmpty()

private fun openPlaceLink(context: Context, url: String) {
    val supported = WebLinkInput.normalize(url) ?: return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(supported)))
    }
}

@Composable
private fun PlaceDeleteIcon(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.6.dp.toPx()
        val left = size.width * 0.24f
        val top = size.height * 0.29f
        val bodyWidth = size.width * 0.52f
        val bodyHeight = size.height * 0.57f

        drawRoundRect(
            color = CreateSubtext,
            topLeft = Offset(left, top),
            size = Size(bodyWidth, bodyHeight),
            cornerRadius = CornerRadius(1.dp.toPx()),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
        )
        drawLine(
            color = CreateSubtext,
            start = Offset(size.width * 0.17f, size.height * 0.23f),
            end = Offset(size.width * 0.83f, size.height * 0.23f),
            strokeWidth = stroke,
        )
        drawLine(
            color = CreateSubtext,
            start = Offset(size.width * 0.39f, size.height * 0.15f),
            end = Offset(size.width * 0.61f, size.height * 0.15f),
            strokeWidth = stroke,
        )
        drawLine(
            color = CreateSubtext,
            start = Offset(size.width * 0.42f, size.height * 0.39f),
            end = Offset(size.width * 0.42f, size.height * 0.73f),
            strokeWidth = stroke,
        )
        drawLine(
            color = CreateSubtext,
            start = Offset(size.width * 0.58f, size.height * 0.39f),
            end = Offset(size.width * 0.58f, size.height * 0.73f),
            strokeWidth = stroke,
        )
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun TripInfoInputScreenPreview() {
    MaterialTheme { TripInfoInputScreen() }
}

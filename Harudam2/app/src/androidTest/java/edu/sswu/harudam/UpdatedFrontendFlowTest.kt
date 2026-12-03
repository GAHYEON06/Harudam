package edu.sswu.harudam

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.sswu.harudam.local.LocalTravelStore
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.TripDraft
import edu.sswu.harudam.ui.screens.ResultScreen
import edu.sswu.harudam.ui.screens.TripInfoInputScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class UpdatedFrontendFlowTest {
    @get:Rule val compose = createComposeRule()

    @Test fun searchSelectAndCreateSendsActualResultRatherThanQueryText() {
        var submitted: TripDraft? = null
        var searches = 0
        val result = PlaceDraft("osm:way:123", "검색된 실제 장소", latitude = 37.5796,
            longitude = 126.977, address = "서울 종로구", sourceUrl = "https://www.openstreetmap.org/way/123")
        compose.setContent { MaterialTheme {
            TripInfoInputScreen(onSearchPlaces = { query, complete ->
                assertEquals("경복궁", query)
                searches++
                complete(listOf(result), null)
            }, onConfirmPlacesClick = { submitted = it })
        } }
        compose.onNodeWithText("여행 이름 입력").performTextInput("검색 여행")
        compose.onNodeWithText("시작 날짜").performClick()
        compose.onNodeWithText("1", useUnmergedTree = true).performClick()
        compose.onNodeWithText("2", useUnmergedTree = true).performClick()
        compose.onNodeWithText("1박 2일로 떠나기").performClick()
        compose.onNodeWithText("지역·장소 이름으로 검색").performTextInput("경복궁")
        compose.onNodeWithText("검색", substring = false).performClick()
        compose.onNodeWithText("검색된 실제 장소").assertExists()
        compose.onNodeWithText("+", substring = false).performClick()
        compose.onNodeWithText("장소 확정하기").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(1, searches)
            assertNotNull(submitted)
            assertEquals(listOf(result), submitted!!.places)
        }
    }

    @Test fun resultMemoSaveReloadAndSharePreviewReadTheDatabaseMemo() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "frontend-flow-${UUID.randomUUID()}.db"
        val store = LocalTravelStore.open(context, name)
        try {
            val id = store.createTrip("fixture-owner", TripDraft("프론트 연결 확인", "2026-12-03", "2026-12-04",
                listOf(PlaceDraft("p", "테스트 장소", latitude = 37.5796, longitude = 126.977)), UUID.randomUUID().toString()))
            val draft = store.getTrip("fixture-owner", id)
            store.saveSchedule("fixture-owner", draft, mapOf("2026-12-03" to draft.places.map { it.id }))
            val state = mutableStateOf(store.getTrip("fixture-owner", id))
            compose.setContent { MaterialTheme {
                ResultScreen(trip = state.value, onSaveMemo = { date, text, complete ->
                    runBlocking {
                        store.saveDailyMemo("fixture-owner", state.value, date, text)
                        state.value = store.getTrip("fixture-owner", id)
                    }
                    complete()
                })
            } }
            compose.onNodeWithContentDescription("날짜별 메모").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNode(hasSetTextAction()).performTextInput("DB에 저장한 날짜별 메모")
            compose.onNode(hasSetTextAction()).assertTextEquals("DB에 저장한 날짜별 메모")
            compose.waitForIdle()
            compose.onNodeWithText("저장하기").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.runOnIdle {
                assertEquals("DB에 저장한 날짜별 메모", state.value.dailyMemos["2026-12-03"])
            }
            compose.onNodeWithContentDescription("날짜별 메모").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNodeWithText("DB에 저장한 날짜별 메모").assertExists()
            compose.onNodeWithText("취소").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNodeWithContentDescription("여행 일정 공유").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNode(isToggleable()).performSemanticsAction(SemanticsActions.OnClick) { it() }.assertIsOn()
            compose.onNodeWithText("이미지 미리보기").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.waitUntil(20_000) { compose.onAllNodesWithText("공유 이미지 미리보기").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("여행 일정 이미지 1번").assertExists()
            assertEquals("DB에 저장한 날짜별 메모", store.getTrip("fixture-owner", id).dailyMemos["2026-12-03"])

        } finally { store.close(); context.deleteDatabase(name) }
    }
}

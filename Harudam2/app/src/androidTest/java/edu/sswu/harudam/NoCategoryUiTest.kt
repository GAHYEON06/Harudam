package edu.sswu.harudam

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.PlaceImportResult
import edu.sswu.harudam.model.TravelPlace
import edu.sswu.harudam.model.TravelTrip
import edu.sswu.harudam.ui.screens.ResultScreen
import edu.sswu.harudam.ui.screens.TripInfoInputScreen
import edu.sswu.harudam.ui.screens.TripScheduleScreen
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Category labels are legacy data only; no Google account, SDK initialization or network is needed. */
@RunWith(AndroidJUnit4::class)
class NoCategoryUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Before fun useOnlyUnconfiguredMapFallback() {
        assumeFalse("Run these UI fixtures with no Maps API key", BuildConfig.MAPS_CONFIGURED)
    }

    @Test fun resultCardsHideEveryLegacyCategoryAndUseTheRealMapEntryPoint() {
        composeRule.setContent { MaterialTheme { ResultScreen(trip = fixture()) } }
        assertNoCategories()
        listOf("첫 장소", "두 번째 장소", "세 번째 장소", "네 번째 장소").forEach {
            composeRule.onNodeWithText(it).assertExists()
        }
        composeRule.onNodeWithText("Google Maps 영역").assertDoesNotExist()
        composeRule.onNodeWithText("앱의 지도 설정이 필요해요").assertExists()
    }

    @Test fun scheduleEditorHidesLegacyCategoryChipsWithoutRemovingPlacesOrAssignments() {
        composeRule.setContent { MaterialTheme { TripScheduleScreen(trip = fixture()) } }
        assertNoCategories()
        composeRule.onNodeWithText("4 / 4개 장소").assertExists()
        listOf("첫 장소", "두 번째 장소", "세 번째 장소", "네 번째 장소").forEach {
            composeRule.onNodeWithText(it).assertExists()
        }
    }

    @Test fun creationShowsOnePlaceCardAndNoCategoryOrFakeMapMetadata() {
        val result = mutableStateOf<PlaceImportResult?>(PlaceImportResult(
            id = "category-import", url = "https://map.naver.com/p/entry/place/12345",
            error = null, places = listOf(PlaceDraft(
                id = "category-place", name = "확인한 장소", category = "TOUR",
                address = "직접 확인한 주소", sourceUrl = "https://map.naver.com/p/entry/place/12345"
            ))
        ))
        composeRule.setContent {
            MaterialTheme {
                TripInfoInputScreen(importResult = result.value,
                    onImportConsumed = { result.value = null })
            }
        }
        composeRule.onNode(hasText("추가") and hasAnyAncestor(isDialog())).performClick()
        assertNoCategories()
        composeRule.onAllNodesWithText("상호명: 확인한 장소").assertCountEquals(1)
        composeRule.onAllNodesWithText("주소: 직접 확인한 주소").assertCountEquals(1)
        composeRule.onNodeWithText("여행 장소 1").assertExists()
        composeRule.onNodeWithText("가져온 장소 미리보기").assertDoesNotExist()
        composeRule.onNodeWithText("앱의 지도 설정이 필요해요").assertExists()
    }

    private fun assertNoCategories() {
        listOf("기타", "음식·카페", "관광", "숙소", "OTHER", "FOOD", "TOUR", "STAY", "일반 링크")
            .forEach { composeRule.onNodeWithText(it).assertDoesNotExist() }
    }

    private fun fixture(): TravelTrip {
        val categories = listOf("OTHER", "FOOD", "TOUR", "STAY")
        val names = listOf("첫 장소", "두 번째 장소", "세 번째 장소", "네 번째 장소")
        return TravelTrip(
            id = "no-category-trip", title = "분류 없는 여행", startDate = "2026-12-02",
            endDate = "2026-12-02", version = 1, placesConfirmed = true,
            places = categories.mapIndexed { index, category ->
                TravelPlace(
                    id = "no-category-$index", name = names[index], address = "확인한 주소 $index",
                    category = category, sourceUrl = "", latitude = null, longitude = null,
                    visitDate = "2026-12-02", visitOrder = index + 1, note = "", visitTime = null
                )
            }
        )
    }
}

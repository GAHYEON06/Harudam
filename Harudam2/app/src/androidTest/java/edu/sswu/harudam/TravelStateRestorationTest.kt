package edu.sswu.harudam

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.PlaceImportResult
import edu.sswu.harudam.model.TravelPlace
import edu.sswu.harudam.model.TravelTrip
import edu.sswu.harudam.ui.screens.TripInfoInputScreen
import edu.sswu.harudam.ui.screens.TripScheduleScreen
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** UI-only regression tests: no Auth, Functions, Firestore, or provider requests. */
@RunWith(AndroidJUnit4::class)
class TravelStateRestorationTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun creationDraftRestoresTitleAndConsumedImportedPlaceWithNullCoordinates() {
        val restoration = StateRestorationTester(composeRule)
        // This external owner models a ViewModel result: restoring the screen must not replay it.
        val retainedImportResult = mutableStateOf<PlaceImportResult?>(null)
        val title = "복원 확인 여행"

        restoration.setContent {
            MaterialTheme {
                TripInfoInputScreen(
                    importResult = retainedImportResult.value,
                    onImportConsumed = { retainedImportResult.value = null }
                )
            }
        }

        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput(title)
        composeRule.runOnIdle {
            retainedImportResult.value = PlaceImportResult(
                id = "import-result-1",
                url = "https://map.naver.com/p/entry/place/12345",
                places = listOf(
                    PlaceDraft(
                        id = "draft-place-1",
                        name = "테스트장소",
                        category = "TOUR",
                        latitude = null,
                        longitude = null,
                        address = "서울 테스트 주소",
                        sourceUrl = "https://map.naver.com/p/entry/place/12345"
                    )
                ),
                error = null
            )
        }

        composeRule.waitForIdle()
        composeRule.runOnIdle { assertNull(retainedImportResult.value) }
        composeRule.onNodeWithText("장소 정보 확인").assertExists()
        composeRule.onNode(hasText("추가") and hasAnyAncestor(isDialog())).performClick()
        composeRule.onNode(hasSetTextAction() and hasText(title)).assertTextEquals(title)
        composeRule.onAllNodesWithText("상호명: 테스트장소").assertCountEquals(1)
        composeRule.onNode(hasSetTextAction() and hasText("테스트장소")).assertDoesNotExist()
        composeRule.onNodeWithText("여행 장소 1").assertExists()
        composeRule.onAllNodesWithText("주소: 서울 테스트 주소").assertCountEquals(1)
        composeRule.onNodeWithText("장소 좌표: 확인되지 않음").assertDoesNotExist()

        restoration.emulateSavedInstanceStateRestore()

        composeRule.runOnIdle { assertNull(retainedImportResult.value) }
        composeRule.onNode(hasSetTextAction() and hasText(title)).assertTextEquals(title)
        composeRule.onAllNodesWithText("상호명: 테스트장소").assertCountEquals(1)
        composeRule.onNode(hasSetTextAction() and hasText("테스트장소")).assertDoesNotExist()
        composeRule.onNodeWithText("여행 장소 1").assertExists()
        composeRule.onAllNodesWithText("주소: 서울 테스트 주소").assertCountEquals(1)
        composeRule.onNodeWithText("장소 좌표: 확인되지 않음").assertDoesNotExist()
    }

    @Test
    fun scheduleDraftRestoresRemovalInsteadOfReapplyingServerAssignment() {
        val restoration = StateRestorationTester(composeRule)
        // The unchanged server fixture remains assigned even after the user removes its placement.
        val serverTrip = TravelTrip(
            id = "trip-restoration-1",
            title = "일정 복원 여행",
            startDate = "2026-12-01",
            endDate = "2026-12-01",
            version = 1L,
            placesConfirmed = true,
            places = listOf(
                TravelPlace(
                    id = "place-restoration-1",
                    name = "테스트장소",
                    address = "서울 테스트 주소",
                    category = "TOUR",
                    sourceUrl = "",
                    latitude = null,
                    longitude = null,
                    visitDate = "2026-12-01",
                    visitOrder = 1,
                    note = "",
                    visitTime = null
                )
            )
        )

        restoration.setContent {
            MaterialTheme { TripScheduleScreen(trip = serverTrip) }
        }

        composeRule.onNodeWithText("1 / 1개 장소").assertExists()
        composeRule.onNodeWithText("일정 확정하기").assertIsEnabled()
        composeRule.onNodeWithContentDescription("테스트장소 배정 취소")
            .performScrollTo()
            .performClick()

        assertPlaceRemainsUnassigned()
        restoration.emulateSavedInstanceStateRestore()
        assertPlaceRemainsUnassigned()
    }

    private fun assertPlaceRemainsUnassigned() {
        composeRule.onNodeWithContentDescription("테스트장소 배정 취소")
            .assertDoesNotExist()
        composeRule.onNodeWithText("0 / 1개 장소").assertExists()
        composeRule.onNodeWithText("아직 날짜가 지정되지 않은 장소가 1개 있어요.")
            .assertExists()
        composeRule.onNodeWithText("일정 확정하기").assertIsNotEnabled()
    }
}

package edu.sswu.harudam

import android.view.View
import android.widget.DatePicker
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.PlaceImportResult
import edu.sswu.harudam.model.TripDraft
import edu.sswu.harudam.ui.screens.TripInfoInputScreen
import org.hamcrest.Matcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/** UI fixtures only: a provider error is never treated as successful metadata extraction. */
@RunWith(AndroidJUnit4::class)
class PlaceImportFallbackScreenTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun failedNaverMetadataRequiresExplicitLinkConfirmationAndPreservesLongOriginalUrl() {
        val restoration = StateRestorationTester(composeRule)
        val source = "https://map.naver.com/p/entry/place/1028859312?shared=" + "x".repeat(540)
        assertTrue(source.length > 500)
        val shared = mutableStateOf<String?>(source)
        val result = mutableStateOf<PlaceImportResult?>(null)
        val fetches = AtomicInteger()
        var submitted: TripDraft? = null
        val error = "네이버 지도에서 요청을 제한했어요. (HTTP 429)"

        restoration.setContent {
            MaterialTheme {
                TripInfoInputScreen(
                    sharedLink = shared.value,
                    onSharedLinkConsumed = { shared.value = null },
                    importResult = result.value,
                    onImportConsumed = { result.value = null },
                    onAddUrlClick = { _, _ -> fetches.incrementAndGet() },
                    onConfirmPlacesClick = { submitted = it }
                )
            }
        }
        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("링크 보존 여행")
        chooseDate("시작 날짜", 2026, 12, 2)
        chooseDate("종료 날짜", 2026, 12, 3)
        composeRule.onNode(hasSetTextAction() and hasText(source)).assertTextEquals(source)

        composeRule.runOnIdle {
            result.value = PlaceImportResult(
                id = "fallback-result-1", url = source, error = error,
                places = listOf(PlaceDraft(
                    id = "fallback-place-1", name = "네이버 지도 링크",
                    sourceUrl = source, address = "", category = "OTHER",
                    latitude = null, longitude = null
                ))
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("링크 정보 확인").assertExists()
        composeRule.onNodeWithText("링크 이름").assertExists()
        composeRule.onNodeWithText("가져오기 오류: $error").assertExists()
        composeRule.onNodeWithText("자동 정보를 가져오지 못했어요. 링크 원문을 확인하고 이름을 수정한 뒤 링크로 추가할 수 있어요.").assertExists()
        composeRule.onNodeWithText("지도 원문 열기").assertExists()
        composeRule.onNodeWithText("URL: $source").assertExists()
        composeRule.runOnIdle {
            assertNull(result.value)
            assertNull(submitted)
            assertEquals(0, fetches.get())
        }

        // Restoring while the review is open must preserve the warning and the original URL.
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("가져오기 오류: $error").assertExists()
        composeRule.onNodeWithText("URL: $source").assertExists()
        composeRule.onNode(hasSetTextAction() and hasText("네이버 지도 링크"))
            .performScrollTo()
            .performTextReplacement("내가 저장한 지도 링크")
        composeRule.onNodeWithText("링크로 추가").performClick()
        composeRule.onNodeWithText("링크 정보 확인").assertDoesNotExist()
        composeRule.onNodeWithText("여행 장소 1").assertExists()
        composeRule.onNode(hasSetTextAction() and hasText(source)).assertTextEquals(source)

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("여행 장소 1").assertExists()
        composeRule.onNode(hasSetTextAction() and hasText("링크 보존 여행"))
            .assertTextEquals("링크 보존 여행")
        composeRule.onNode(hasSetTextAction() and hasText(source)).assertTextEquals(source)
        composeRule.onNodeWithText("장소 확정하기").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertNotNull(submitted)
            val place = checkNotNull(submitted).places.single()
            assertEquals("내가 저장한 지도 링크", place.name)
            assertEquals(source, place.sourceUrl)
            assertEquals("", place.address)
            assertNull(place.latitude)
            assertNull(place.longitude)
            assertEquals(0, fetches.get())
        }
    }

    @Test
    fun officialGooglePinCandidateKeepsItsExplicitCoordinatesAfterNamingAndConfirmation() {
        val source = "https://www.google.com/maps/search/?api=1&query=35.1532%2C129.1187"
        val result = mutableStateOf<PlaceImportResult?>(null)
        val shared = mutableStateOf<String?>(source)
        var submitted: TripDraft? = null
        composeRule.setContent {
            MaterialTheme {
                TripInfoInputScreen(
                    sharedLink = shared.value,
                    onSharedLinkConsumed = { shared.value = null },
                    importResult = result.value,
                    onImportConsumed = { result.value = null },
                    onConfirmPlacesClick = { submitted = it }
                )
            }
        }
        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("공식 핀 여행")
        chooseDate("시작 날짜", 2026, 12, 2)
        chooseDate("종료 날짜", 2026, 12, 3)
        composeRule.runOnIdle {
            result.value = PlaceImportResult(
                id = "official-pin-result", url = source,
                error = "장소 이름을 확인할 수 없어요. 이름과 주소를 직접 확인해 입력해 주세요.",
                places = listOf(PlaceDraft(
                    id = "official-pin-draft", name = "", sourceUrl = source,
                    category = "OTHER", address = "",
                    // Verified official query pin coordinates, never inferred from @camera.
                    latitude = 35.1532, longitude = 129.1187
                ))
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("링크 정보 확인").assertExists()
        composeRule.onNode(hasSetTextAction() and hasText("링크 이름"))
            .performScrollTo().performTextInput("직접 확인한 핀")
        composeRule.onNodeWithText("링크로 추가").performClick()
        composeRule.onNodeWithText("장소 확정하기").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertNotNull(submitted)
            val place = checkNotNull(submitted).places.single()
            assertEquals("직접 확인한 핀", place.name)
            assertEquals(source, place.sourceUrl)
            assertEquals("", place.address)
            assertEquals(35.1532, checkNotNull(place.latitude), 0.0000001)
            assertEquals(129.1187, checkNotNull(place.longitude), 0.0000001)
        }
    }

    @Test
    fun errorWithoutCandidateKeepsManualEntryAvailableWithoutInventingOrAddingAPlace() {
        val result = mutableStateOf<PlaceImportResult?>(PlaceImportResult(
            id = "error-only", url = "https://naver.me/5X9Dpg4R",
            places = emptyList(), error = "장소 정보를 가져오지 못했어요."
        ))
        composeRule.setContent {
            MaterialTheme {
                TripInfoInputScreen(
                    importResult = result.value,
                    onImportConsumed = { result.value = null }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("링크 정보 확인").assertDoesNotExist()
        composeRule.onNodeWithText("링크로 추가").assertDoesNotExist()
        composeRule.onNodeWithText("여행 장소 0").assertExists()
        composeRule.onNodeWithText("직접 입력").assertExists()
        composeRule.runOnIdle { assertNull(result.value) }
    }

    private fun chooseDate(label: String, year: Int, month: Int, day: Int) {
        composeRule.onNodeWithText(label).performScrollTo().performClick()
        onView(isAssignableFrom(DatePicker::class.java)).perform(object : ViewAction {
            override fun getConstraints(): Matcher<View> = isAssignableFrom(DatePicker::class.java)
            override fun getDescription(): String = "select the native travel date"
            override fun perform(uiController: UiController, view: View) {
                (view as DatePicker).updateDate(year, month - 1, day)
                uiController.loopMainThreadUntilIdle()
            }
        })
        onView(withId(android.R.id.button1)).perform(click())
        composeRule.waitForIdle()
    }
}

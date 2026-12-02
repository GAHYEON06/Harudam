package edu.sswu.harudam

import android.view.View
import android.widget.DatePicker
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/** UI-only general-link regression tests. No parser, Auth, database or network calls are made. */
@RunWith(AndroidJUnit4::class)
class WebLinkScreenTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun externalShareFillsOnlyUrlConsumesOnceAndRestoresWithoutFetching() {
        val restoration = StateRestorationTester(composeRule)
        val link = "https://example.com/travel?day=1"
        val shared = mutableStateOf<String?>(link)
        val consumed = AtomicInteger()
        val fetches = AtomicInteger()

        restoration.setContent {
            MaterialTheme {
                TripInfoInputScreen(
                    sharedLink = shared.value,
                    onSharedLinkConsumed = {
                        shared.value = null
                        consumed.incrementAndGet()
                    },
                    onAddUrlClick = { _, _ -> fetches.incrementAndGet() }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText(link).assertExists()
        composeRule.runOnIdle {
            assertNull(shared.value)
            assertEquals(1, consumed.get())
            assertEquals(0, fetches.get())
        }

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText(link).assertExists()
        composeRule.runOnIdle {
            assertEquals(1, consumed.get())
            assertEquals(0, fetches.get())
        }
    }

    @Test
    fun websiteReviewSeparatesSiteFromPlaceRestoresAndClearsPlaceOnlyFieldsInSavedDraft() {
        val restoration = StateRestorationTester(composeRule)
        val link = "https://example.com/travel?day=1"
        val retainedImport = mutableStateOf<PlaceImportResult?>(null)
        val retainedShare = mutableStateOf<String?>(link)
        val fetches = AtomicInteger()
        var savedDraft: TripDraft? = null

        restoration.setContent {
            MaterialTheme {
                TripInfoInputScreen(
                    sharedLink = retainedShare.value,
                    onSharedLinkConsumed = { retainedShare.value = null },
                    importResult = retainedImport.value,
                    onImportConsumed = { retainedImport.value = null },
                    onAddUrlClick = { _, _ -> fetches.incrementAndGet() },
                    onConfirmPlacesClick = { savedDraft = it }
                )
            }
        }

        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("일반 링크 여행")
        chooseDate("시작 날짜", 2026, 12, 1)
        chooseDate("종료 날짜", 2026, 12, 2)

        composeRule.runOnIdle {
            retainedImport.value = PlaceImportResult(
                id = "website-import-1", url = link,
                places = listOf(PlaceDraft(
                    id = "website-draft-1", name = "여행 참고 사이트",
                    sourceUrl = link, category = "TOUR",
                    // Even malformed metadata must not turn a website into a map place.
                    address = "사이트에서 온 장소가 아닌 값",
                    latitude = 35.1, longitude = 129.1
                )),
                error = null
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("사이트 정보 확인").assertExists()
        composeRule.onNodeWithText("사이트 제목").assertExists()
        composeRule.onNodeWithText("도메인: example.com").assertExists()
        composeRule.onNodeWithText("URL: $link").assertExists()
        composeRule.onNodeWithText("사이트 열기").assertExists()
        composeRule.onNodeWithText("주소").assertDoesNotExist()
        composeRule.onNodeWithText("장소 정보 확인").assertDoesNotExist()
        composeRule.onNode(hasText("추가") and hasAnyAncestor(isDialog())).performClick()

        assertWebsiteCard(link)
        composeRule.runOnIdle { assertNull(retainedImport.value) }
        restoration.emulateSavedInstanceStateRestore()
        assertWebsiteCard(link)
        composeRule.onNode(hasSetTextAction() and hasText(link)).assertTextEquals(link)
        composeRule.runOnIdle {
            assertNull(retainedImport.value)
            assertEquals(0, fetches.get())
        }

        composeRule.onNodeWithText("장소 확정하기").performScrollTo().performClick()
        composeRule.runOnIdle {
            val draft = savedDraft
            assertNotNull(draft)
            val place = checkNotNull(draft).places.single()
            assertEquals(link, place.sourceUrl)
            assertEquals("여행 참고 사이트", place.name)
            assertEquals("", place.address)
            assertNull(place.latitude)
            assertNull(place.longitude)
            assertEquals("OTHER", place.category)
        }
    }

    private fun assertWebsiteCard(link: String) {
        composeRule.onAllNodesWithText("사이트 제목: 여행 참고 사이트").assertCountEquals(1)
        composeRule.onNodeWithText("일반 링크 · example.com").assertDoesNotExist()
        composeRule.onNodeWithText("도메인: example.com").assertExists()
        composeRule.onAllNodesWithText("URL: $link").assertCountEquals(1)
        composeRule.onNodeWithText("일반 링크").assertDoesNotExist()
        composeRule.onNodeWithText("사이트 열기").assertExists()
        composeRule.onNodeWithText("주소: 사이트에서 온 장소가 아닌 값").assertDoesNotExist()
        composeRule.onNodeWithText("장소 좌표: 35.1000, 129.1000").assertDoesNotExist()
        composeRule.onNodeWithText("여행 장소 1").assertExists()
    }

    private fun chooseDate(label: String, year: Int, month: Int, day: Int) {
        composeRule.onNodeWithText(label).performScrollTo().performClick()
        onView(isAssignableFrom(DatePicker::class.java)).perform(object : ViewAction {
            override fun getConstraints(): Matcher<View> = isAssignableFrom(DatePicker::class.java)
            override fun getDescription(): String = "set the native travel date picker"
            override fun perform(uiController: UiController, view: View) {
                (view as DatePicker).updateDate(year, month - 1, day)
                uiController.loopMainThreadUntilIdle()
            }
        })
        onView(withId(android.R.id.button1)).perform(click())
        composeRule.waitForIdle()
    }
}

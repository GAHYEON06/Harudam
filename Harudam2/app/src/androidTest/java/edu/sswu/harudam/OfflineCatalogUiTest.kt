package edu.sswu.harudam

import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.sswu.harudam.local.OfflinePlaceCatalog
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.ui.screens.TripInfoInputScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class OfflineCatalogUiTest {
    @get:Rule val compose = createComposeRule()

    private fun prepareSearch(query: String, results: (String) -> List<PlaceDraft>, captured: AtomicReference<Intent>) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wrapper = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                captured.set(intent)
                if (InstrumentationRegistry.getArguments().getString("openGoogle") == "true") {
                    super.startActivity(intent)
                }
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalContext provides wrapper) {
                MaterialTheme { TripInfoInputScreen(onSearchPlaces = { q, complete -> complete(results(q), null) }) }
            }
        }
        compose.onNodeWithText("여행 이름 입력").performTextInput("오프라인 지도 확인")
        compose.onNodeWithText("시작 날짜").performClick()
        compose.onNodeWithText("1", useUnmergedTree = true).performClick()
        compose.onNodeWithText("2", useUnmergedTree = true).performClick()
        compose.onNodeWithText("1박 2일로 떠나기").performClick()
        compose.onNodeWithText("지역·장소 이름으로 검색").performTextInput(query)
        compose.onNodeWithText("검색", substring = false).performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    @Test fun changingSelectedSearchResultChangesGoogleMapsCoordinatesBeforeAddingToTrip() {
        val first = PlaceDraft("fixture:1", "그릭 테스트 서울", latitude = 37.59, longitude = 127.01)
        val second = PlaceDraft("fixture:2", "그릭 테스트 부산", latitude = 35.16, longitude = 129.16)
        val captured = AtomicReference<Intent>()
        prepareSearch("그릭", { listOf(first, second) }, captured)
        compose.onNodeWithText(first.name).assertExists()
        compose.onNodeWithText(second.name).assertExists()
        compose.onAllNodesWithText("지도", substring = false)[1].performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("여행 장소 지도").assertExists()
        compose.onNodeWithText("Google 지도에서 열기").performSemanticsAction(SemanticsActions.OnClick) { it() }
        assertEquals(Intent.ACTION_VIEW, captured.get().action)
        assertEquals("www.google.com", captured.get().data!!.host)
        assertEquals("35.16,129.16", captured.get().data!!.getQueryParameter("query"))
    }

    @Test fun repeatedSearchAndAddKeepsFormResponsive() {
        val captured = AtomicReference<Intent>()
        var count = 0
        prepareSearch("첫번째", { q ->
            count++
            listOf(PlaceDraft("repeat:$count", "$q 결과", latitude = 37.59 + count * 0.001, longitude = 127.01))
        }, captured)
        repeat(5) { index ->
            compose.onNodeWithText("+", substring = false).performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNodeWithText("여행 장소 ${index + 1}").assertExists()
            compose.onNode(hasSetTextAction() and hasText(if (index == 0) "첫번째" else "검색$index"))
                .performTextReplacement("검색${index + 1}")
            compose.onNodeWithText("검색", substring = false).performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.waitForIdle()
        }
        assertEquals(6, count)
    }

    @Test fun privacyViewOpensAndClosesWithoutGivingConsent() {
        var agreed = false
        compose.setContent {
            MaterialTheme {
                edu.sswu.harudam.ui.screens.SignUpScreen(
                    uiState = edu.sswu.harudam.viewmodel.SignUpUiState(),
                    onEmailChange = {}, onPasswordChange = {}, onAgreementChange = { agreed = it })
            }
        }
        compose.onNodeWithText("보기").performClick()
        compose.onNodeWithText("개인정보 수집·이용 안내").assertIsDisplayed()
        compose.onNodeWithText("닫기").performClick()
        compose.onNodeWithText("개인정보 수집·이용 안내").assertDoesNotExist()
        assertFalse(agreed)
        compose.onNodeWithText("보기").assertIsDisplayed()
    }

    @Test fun actualCatalogSearchPreviewsBonCrepeOnMapAndOpensGoogle() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("realCatalog") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val catalog = OfflinePlaceCatalog(context)
        val captured = AtomicReference<Intent>()
        var actual = emptyList<PlaceDraft>()
        prepareSearch("본크레페", { query -> runBlocking { catalog.search(query) }.also { actual = it } }, captured)
        assertTrue(actual.isNotEmpty())
        assertTrue(compose.onAllNodes(hasText("본크레페") and !hasSetTextAction()).fetchSemanticsNodes().isNotEmpty())
        compose.onAllNodesWithText("지도", substring = false)[0].performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("여행 장소 지도").assertExists()
        if (Build.VERSION.SDK_INT >= 26) {
            val screenshot = compose.onRoot().captureToImage().asAndroidBitmap()
            File(context.filesDir, "offline-search-map.png").outputStream().use {
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.onNodeWithText("Google 지도에서 열기").performSemanticsAction(SemanticsActions.OnClick) { it() }
        assertEquals("${actual.first().latitude},${actual.first().longitude}", captured.get().data!!.getQueryParameter("query"))
        compose.onNodeWithText("+", substring = false).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("여행 장소 1").assertExists()
        compose.onNode(hasSetTextAction() and hasText("본크레페")).performTextReplacement("그릭")
        compose.onNodeWithText("검색", substring = false).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onAllNodesWithText("+", substring = false)[0].performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("여행 장소 2").assertExists()
        compose.onNode(hasSetTextAction() and hasText("그릭")).performTextReplacement("다음 장소")
        compose.onNode(hasSetTextAction() and hasText("다음 장소")).assertExists()

    }
}

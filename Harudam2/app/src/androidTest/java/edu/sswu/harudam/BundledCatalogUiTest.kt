package edu.sswu.harudam

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import edu.sswu.harudam.local.OfflinePlaceCatalog
import edu.sswu.harudam.ui.screens.TripInfoInputScreen
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.After
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class BundledCatalogUiTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val filename = "bundled-fresh-ui-test.db"
    private val database get() = File(context.filesDir, filename)
    @After fun cleanup() { database.delete() }

    @Test fun freshCatalogIsPreparedFromApkThenTwoPlacesCanBeSearchedAndAdded() {
        database.delete()
        assertFalse(database.exists())
        val catalog = OfflinePlaceCatalog(context, filename, useBundledCatalog = true)
        // Interrupted first-use preparation must leave no partial active database.
        runBlocking {
            try {
                catalog.search("본크레페") { if (it > 0) throw CancellationException("test cancellation") }
                fail("Expected cancellation")
            } catch (_: CancellationException) { }
        }
        assertFalse(database.exists())
        val progressCount = AtomicInteger()
        val completed = AtomicInteger()
        val resultCount = AtomicInteger()
        compose.setContent {
            val scope = rememberCoroutineScope()
            var summary by remember { mutableStateOf("전국 장소 검색") }
            MaterialTheme {
                TripInfoInputScreen(
                    catalogSummary = summary, onImportCatalog = {},
                    onSearchPlaces = { query, complete ->
                        scope.launch {
                            try {
                                val found = catalog.search(query) { percent ->
                                    progressCount.incrementAndGet()
                                    withContext(Dispatchers.Main) { summary = "데이터 준비 $percent%" }
                                }
                                summary = catalog.info()!!.summary
                                resultCount.set(found.size)
                                complete(found, null)
                                completed.incrementAndGet()
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (exception: Exception) { complete(emptyList(), exception.message) }
                        }
                    })
            }
        }
        compose.onNodeWithText("여행 이름 입력").performTextInput("새 설치 장소 검색")
        compose.onNodeWithText("시작 날짜").performClick()
        compose.onNodeWithText("1", useUnmergedTree = true).performClick()
        compose.onNodeWithText("2", useUnmergedTree = true).performClick()
        compose.onNodeWithText("1박 2일로 떠나기").performClick()
        compose.onNodeWithText("지역·장소 이름으로 검색").performTextInput("본크레페")
        compose.onNodeWithText("검색", substring = false).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitUntil(timeoutMillis = 240_000) { completed.get() >= 1 }
        assertTrue(database.isFile)
        assertTrue(progressCount.get() > 1)
        assertEquals(2_753_772L, runBlocking { catalog.info()!!.count })
        compose.onNodeWithText("+", substring = false).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("여행 장소 1").assertExists()
        val previousProgress = progressCount.get()
        compose.onNode(hasSetTextAction() and hasText("본크레페")).performTextReplacement("그릭")
        compose.onNodeWithText("검색", substring = false).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitUntil(timeoutMillis = 30_000) { completed.get() >= 2 }
        assertEquals(previousProgress, progressCount.get())
        compose.onAllNodesWithText("+", substring = false)[0].performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.onNodeWithText("여행 장소 2").assertExists()
        compose.onNode(hasSetTextAction() and hasText("그릭")).performTextReplacement("다음 검색")
        compose.onNode(hasSetTextAction() and hasText("다음 검색")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("다음 검색")).performTextReplacement("인천")
        compose.onNodeWithText("검색", substring = false).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitUntil(timeoutMillis = 30_000) { completed.get() >= 3 }
        assertTrue(resultCount.get() > 0)
        assertEquals(previousProgress, progressCount.get())
    }
}

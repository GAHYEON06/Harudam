package edu.sswu.harudam

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.sswu.harudam.local.LocalTravelStore
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.TripDraft
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Exercises the real private Room file; no Firebase account or network is used. */
@RunWith(AndroidJUnit4::class)
class WebLinkStorageTest {
    @Test(timeout = 60_000)
    fun confirmedWebTitlesAndOriginalUrlsSurviveDatabaseReopenWithoutInventedPlaceDetails() = runBlocking {
        withTimeout(45_000) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val databaseName = "harudam-web-links-test-${UUID.randomUUID()}.db"
            val uid = "local-web-link-owner"
            val httpsUrl = "https://example.org/travel/article?id=42&from=share#food"
            val httpUrl = "http://blog.example.com/posts/jeju?view=full&lang=ko"
            var store = LocalTravelStore.open(context, databaseName)

            try {
                val draft = TripDraft(
                    title = "공유 웹 링크 여행",
                    startDate = "2026-12-01",
                    endDate = "2026-12-02",
                    requestId = UUID.randomUUID().toString(),
                    places = listOf(
                        PlaceDraft(
                            id = "shared-https", name = "사용자가 확인한 여행 기사 제목",
                            category = "OTHER", sourceUrl = httpsUrl,
                            address = "", latitude = null, longitude = null
                        ),
                        PlaceDraft(
                            id = "shared-http", name = "직접 정한 블로그 링크 제목",
                            category = "OTHER", sourceUrl = httpUrl,
                            address = "", latitude = null, longitude = null
                        )
                    )
                )
                val id = store.createTrip(uid, draft)
                val before = store.getTrip(uid, id)
                assertEquals(2, before.places.size)
                assertEquals(draft.places.map { it.name }, before.places.map { it.name })
                assertEquals(listOf(httpsUrl, httpUrl), before.places.map { it.sourceUrl })

                store.close()
                store = LocalTravelStore.open(context, databaseName)

                val reopened = store.getTrip(uid, id)
                assertEquals(before, reopened)
                assertEquals("공유 웹 링크 여행", reopened.title)
                assertEquals(listOf(httpsUrl, httpUrl), reopened.places.map { it.sourceUrl })
                assertEquals(draft.places.map { it.name }, reopened.places.map { it.name })
                reopened.places.forEach { link ->
                    assertEquals("OTHER", link.category)
                    assertEquals("", link.address)
                    assertNull(link.latitude)
                    assertNull(link.longitude)
                    assertNull(link.visitDate)
                    assertNull(link.visitOrder)
                }
                assertEquals(listOf(id), store.listTrips(uid).map { it.id })
                assertTrue(store.listTrips("another-owner").isEmpty())
                assertTrue(context.getDatabasePath(databaseName).isFile)
            } finally {
                store.close()
                context.deleteDatabase(databaseName)
            }
        }
    }
}

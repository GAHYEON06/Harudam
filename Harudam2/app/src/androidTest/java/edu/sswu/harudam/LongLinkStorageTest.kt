package edu.sswu.harudam

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.sswu.harudam.local.LocalTravelException
import edu.sswu.harudam.local.LocalTravelStore
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.TripDraft
import edu.sswu.harudam.util.LinkLimits
import edu.sswu.harudam.util.PlaceLinkInput
import edu.sswu.harudam.util.WebLinkInput
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Real file-backed SQLite coverage. No URL is fetched and no Firebase account is used. */
@RunWith(AndroidJUnit4::class)
class LongLinkStorageTest {

    @Test(timeout = 60_000)
    fun longGoogleAndWebSourcesPersistAt8192AndReject8193WithoutTruncation() = runBlocking {
        withTimeout(45_000) {
            assertEquals(8192, LinkLimits.MAX_SOURCE_URL_LENGTH)
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val databaseName = "harudam-long-link-test-${UUID.randomUUID()}.db"
            val uid = "long-source-owner"
            val googlePrefix = "https://www.google.com/maps/place/Seoul+Station/@37.55,126.97,16z?source=share&tracking="
            val webPrefix = "https://example.org/travel/article?from=share&tracking="
            fun link(prefix: String, length: Int) = prefix + "a".repeat(length - prefix.length)

            val sources = listOf(
                link(googlePrefix, 501), link(googlePrefix, 8192),
                link(webPrefix, 501), link(webPrefix, 8192)
            )
            assertEquals(listOf(501, 8192, 501, 8192), sources.map { it.length })
            sources.take(2).forEach { assertEquals(it, PlaceLinkInput.normalize(it)) }
            sources.drop(2).forEach { assertEquals(it, WebLinkInput.normalize(it)) }

            val draft = TripDraft(
                title = "긴 원문 링크 저장 시험",
                startDate = "2026-12-02", endDate = "2026-12-03",
                requestId = UUID.randomUUID().toString(),
                places = sources.mapIndexed { index, source ->
                    PlaceDraft(
                        id = "long-draft-$index", name = "사용자가 확인한 링크 ${index + 1}",
                        category = "OTHER", sourceUrl = source,
                        address = "", latitude = null, longitude = null
                    )
                }
            )
            var store = LocalTravelStore.open(context, databaseName)
            try {
                val id = store.createTrip(uid, draft)
                val before = store.getTrip(uid, id)
                assertEquals(sources, before.places.map { it.sourceUrl })

                store.close()
                store = LocalTravelStore.open(context, databaseName)

                val reopened = store.getTrip(uid, id)
                assertEquals(before, reopened)
                assertEquals(sources, reopened.places.map { it.sourceUrl })
                assertEquals(listOf(501, 8192, 501, 8192), reopened.places.map { it.sourceUrl.length })
                assertEquals(draft.places.map { it.name }, reopened.places.map { it.name })
                reopened.places.forEach { place ->
                    assertEquals("", place.address)
                    assertNull(place.latitude)
                    assertNull(place.longitude)
                    assertNull(place.visitDate)
                    assertNull(place.visitOrder)
                }
                // Persistent create receipts must hash the complete long URL, not a truncated prefix.
                assertEquals(id, store.createTrip(uid, draft))

                val differentLongSource = sources[1].dropLast(1) + "b"
                try {
                    store.createTrip(uid, draft.copy(places = draft.places.mapIndexed { index, place ->
                        if (index == 1) place.copy(sourceUrl = differentLongSource) else place
                    }))
                    fail("Changing the last character of a long source must conflict with the persisted request receipt")
                } catch (exception: LocalTravelException) {
                    assertEquals("REQUEST_CONFLICT", exception.code)
                }

                for (prefix in listOf(googlePrefix, webPrefix)) {
                    val tooLong = link(prefix, 8193)
                    if (prefix == googlePrefix) assertNull(PlaceLinkInput.normalize(tooLong))
                    else assertNull(WebLinkInput.normalize(tooLong))
                    try {
                        store.createTrip(uid, draft.copy(
                            requestId = UUID.randomUUID().toString(),
                            places = listOf(draft.places.first().copy(sourceUrl = tooLong))
                        ))
                        fail("Room must reject an 8193-character source instead of truncating it")
                    } catch (exception: LocalTravelException) {
                        assertEquals("INVALID_ARGUMENT", exception.code)
                    }
                }
                assertEquals(before, store.getTrip(uid, id))
                assertEquals(listOf(id), store.listTrips(uid).map { it.id })
                assertTrue(store.listTrips("another-source-owner").isEmpty())
                assertTrue(context.getDatabasePath(databaseName).isFile)
            } finally {
                store.close()
                context.deleteDatabase(databaseName)
            }
        }
    }
}

package edu.sswu.harudam

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.sswu.harudam.local.LocalTravelException
import edu.sswu.harudam.local.LocalTravelStore
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.TravelTrip
import edu.sswu.harudam.model.TripDraft
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Real file-backed Room tests. Firebase login, network and Firebase emulators are never used. */
@RunWith(AndroidJUnit4::class)
class TravelBackendIntegrationTest {
    private lateinit var context: Context
    private lateinit var databaseName: String
    private lateinit var store: LocalTravelStore

    @Before
    fun createIsolatedFileDatabase() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseName = "harudam-room-test-${UUID.randomUUID()}.db"
        store = LocalTravelStore.open(context, databaseName)
    }

    @After
    fun closeAndDeleteOnlyThisTestDatabase() {
        if (::store.isInitialized) store.close()
        if (::databaseName.isInitialized) context.deleteDatabase(databaseName)
    }

    @Test(timeout = 60_000)
    fun ownersHaveSeparateListsAndCannotReadOrMutateEachOthersTrips() = runBlocking {
        withTimeout(45_000) {
            val aliceId = store.createTrip("owner-alice", draft("앨리스 여행"))
            val bobId = store.createTrip("owner-bob", draft("밥 여행"))
            val alice = store.getTrip("owner-alice", aliceId)

            assertEquals(listOf(aliceId), store.listTrips("owner-alice").map { it.id })
            assertEquals(listOf(bobId), store.listTrips("owner-bob").map { it.id })
            assertTrue(store.listTrips("owner-nobody").isEmpty())
            assertEquals(listOf(aliceId), store.observeTrips("owner-alice").first().map { it.id })
            assertEquals(listOf(bobId), store.observeTrips("owner-bob").first().map { it.id })

            expectFailure("PERMISSION_DENIED") { store.getTrip("owner-bob", aliceId) }
            expectFailure("PERMISSION_DENIED") { store.deleteTrip("owner-bob", alice) }
            expectFailure("PERMISSION_DENIED") {
                store.saveSchedule("owner-bob", alice, assigned(alice))
            }
            assertEquals(alice, store.getTrip("owner-alice", aliceId))
        }
    }

    @Test(timeout = 60_000)
    fun tripPlacesAndOrderedSchedulesSurviveClosingAndReopeningTheFile() = runBlocking {
        withTimeout(45_000) {
            val id = store.createTrip("owner-persist", draft("재실행 여행"))
            val initial = store.getTrip("owner-persist", id)
            val first = initial.places[0]
            val second = initial.places[1]
            val third = initial.places[2]
            store.saveSchedule("owner-persist", initial, mapOf(
                "2026-12-01" to listOf(second.id, first.id),
                "2026-12-02" to emptyList(),
                "2026-12-03" to listOf(third.id)
            ))
            val saved = store.getTrip("owner-persist", id)
            assertEquals(2L, saved.version)

            reopen()

            val loaded = store.getTrip("owner-persist", id)
            assertEquals(saved, loaded)
            assertEquals(listOf(second.id, first.id), loaded.placesOn("2026-12-01").map { it.id })
            assertEquals(listOf(1, 2), loaded.placesOn("2026-12-01").map { it.visitOrder })
            assertEquals(listOf(third.id), loaded.placesOn("2026-12-03").map { it.id })
            assertEquals("직접 확인한 식당 주소", loaded.places.single { it.id == first.id }.address)
            assertNull(loaded.places.single { it.id == first.id }.latitude)
            assertNull(loaded.places.single { it.id == first.id }.longitude)
            assertEquals(listOf(id), store.listTrips("owner-persist").map { it.id })
            assertTrue(context.getDatabasePath(databaseName).isFile)
        }
    }

    @Test(timeout = 60_000)
    fun creationRequestReceiptIsPersistentPayloadCheckedAndScopedToOwner() = runBlocking {
        withTimeout(45_000) {
            val request = draft("중복 방지 여행")
            val id = store.createTrip("owner-retry", request)
            assertEquals(id, store.createTrip("owner-retry", request))
            assertEquals(1, store.listTrips("owner-retry").size)

            reopen()

            assertEquals(id, store.createTrip("owner-retry", request))
            assertEquals(1, store.listTrips("owner-retry").size)
            assertEquals(1L, store.getTrip("owner-retry", id).version)
            expectFailure("REQUEST_CONFLICT") {
                store.createTrip("owner-retry", request.copy(title = "같은 ID의 다른 입력"))
            }
            assertEquals(request.title, store.getTrip("owner-retry", id).title)

            // The same requestId belongs to a different namespace for a different user.
            val otherId = store.createTrip("owner-retry-other", request)
            assertNotEquals(id, otherId)
            assertEquals(listOf(id), store.listTrips("owner-retry").map { it.id })
            assertEquals(listOf(otherId), store.listTrips("owner-retry-other").map { it.id })
        }
    }

    @Test(timeout = 60_000)
    fun invalidWholeScheduleNeverPartiallyWritesPlacesOrIncrementsVersion() = runBlocking {
        withTimeout(45_000) {
            val uid = "owner-atomic"
            val id = store.createTrip(uid, draft("원자성 여행"))
            val initial = store.getTrip(uid, id)
            val ids = initial.places.map { it.id }

            // Earlier valid entries must not survive a later invalid date.
            expectFailure("INVALID_ARGUMENT") {
                store.saveSchedule(uid, initial, mapOf(
                    "2026-12-01" to listOf(ids[0]),
                    "2026-12-04" to listOf(ids[1], ids[2])
                ))
            }
            assertEquals(initial, store.getTrip(uid, id))

            expectFailure("INVALID_ARGUMENT") {
                store.saveSchedule(uid, initial, mapOf("2026-12-01" to listOf(ids[0], ids[0], ids[1], ids[2])))
            }
            assertEquals(initial, store.getTrip(uid, id))

            expectFailure("INVALID_ARGUMENT") {
                store.saveSchedule(uid, initial, mapOf("2026-12-01" to listOf(ids[0], ids[1], "unknown-place")))
            }
            assertEquals(initial, store.getTrip(uid, id))

            expectFailure("FAILED_PRECONDITION") {
                store.saveSchedule(uid, initial, mapOf("2026-12-01" to listOf(ids[0], ids[1])))
            }
            val afterFailures = store.getTrip(uid, id)
            assertEquals(initial, afterFailures)
            assertEquals(1L, afterFailures.version)
            assertTrue(afterFailures.places.all { it.visitDate == null && it.visitOrder == null })

            // A failure must not poison the transaction or prevent a later valid save.
            store.saveSchedule(uid, afterFailures, assigned(afterFailures))
            assertEquals(2L, store.getTrip(uid, id).version)
        }
    }

    @Test(timeout = 60_000)
    fun scheduleReceiptSurvivesReopenAndOldRetriesNeverOverwriteNewerAssignments() = runBlocking {
        withTimeout(45_000) {
            val uid = "owner-schedule-retry"
            val id = store.createTrip(uid, draft("일정 재시도 여행"))
            val original = store.getTrip(uid, id)
            val firstSchedule = assigned(original)
            store.saveSchedule(uid, original, firstSchedule)
            val versionTwo = store.getTrip(uid, id)
            assertEquals(2L, versionTwo.version)

            // Same original version and same payload are an idempotent receipt replay.
            store.saveSchedule(uid, original, firstSchedule)
            assertEquals(versionTwo, store.getTrip(uid, id))
            reopen()
            store.saveSchedule(uid, original, firstSchedule)
            assertEquals(versionTwo, store.getTrip(uid, id))

            val differentSchedule = mapOf(
                "2026-12-03" to original.places.map { it.id }.reversed()
            )
            expectFailure("VERSION_CONFLICT") {
                store.saveSchedule(uid, original, differentSchedule)
            }
            assertEquals(versionTwo, store.getTrip(uid, id))

            // A later legitimate edit changes both the schedule and the version.
            store.saveSchedule(uid, versionTwo, differentSchedule)
            val versionThree = store.getTrip(uid, id)
            assertEquals(3L, versionThree.version)
            assertEquals(original.places.map { it.id }.reversed(),
                versionThree.placesOn("2026-12-03").map { it.id })
            assertTrue(versionThree.placesOn(original.startDate).isEmpty())
            reopen()

            // The old receipt acknowledges its old request without reapplying its old data.
            store.saveSchedule(uid, original, firstSchedule)
            assertEquals(versionThree, store.getTrip(uid, id))
            assertEquals(3L, store.getTrip(uid, id).version)
        }
    }

    @Test(timeout = 60_000)
    fun staleScheduleAndDeleteFailWithoutOverwritingTheLatestVersion() = runBlocking {
        withTimeout(45_000) {
            val uid = "owner-conflict"
            val id = store.createTrip(uid, draft("버전 충돌 여행"))
            val stale = store.getTrip(uid, id)
            store.saveSchedule(uid, stale, assigned(stale))
            val latest = store.getTrip(uid, id)
            assertEquals(2L, latest.version)

            expectFailure("VERSION_CONFLICT") {
                store.saveSchedule(uid, stale, mapOf("2026-12-03" to stale.places.map { it.id }.reversed()))
            }
            assertEquals(latest, store.getTrip(uid, id))
            expectFailure("VERSION_CONFLICT") { store.deleteTrip(uid, stale) }
            assertEquals(latest, store.getTrip(uid, id))
        }
    }

    @Test(timeout = 60_000)
    fun anActiveOwnerFlowEmitsCreateScheduleAndDeleteChanges() = runBlocking {
        withTimeout(45_000) {
            val uid = "owner-observe"
            assertTrue(store.observeTrips(uid).first().isEmpty())

            // Each ready handshake proves the collector saw the previous state before the write.
            // A one-shot query disguised as a Flow would never reach the next predicate.
            val createReady = CompletableDeferred<Unit>()
            val createdEmission = async(start = CoroutineStart.UNDISPATCHED) {
                store.observeTrips(uid)
                    .onEach { if (it.isEmpty()) createReady.complete(Unit) }
                    .first { it.isNotEmpty() }
            }
            createReady.await()
            val id = store.createTrip(uid, draft("Flow 관찰 여행"))
            val created = createdEmission.await().single()
            assertEquals(id, created.id)
            assertEquals(1L, created.version)

            val saveReady = CompletableDeferred<Unit>()
            val savedEmission = async(start = CoroutineStart.UNDISPATCHED) {
                store.observeTrips(uid)
                    .onEach { trips ->
                        if (trips.any { it.id == id && it.version == 1L }) saveReady.complete(Unit)
                    }
                    .first { trips -> trips.any { it.id == id && it.version == 2L } }
            }
            saveReady.await()
            store.saveSchedule(uid, created, assigned(created))
            val saved = savedEmission.await().single { it.id == id }
            assertEquals(2L, saved.version)
            assertEquals(created.places.map { it.id }, saved.placesOn(created.startDate).map { it.id })

            val deleteReady = CompletableDeferred<Unit>()
            val deletedEmission = async(start = CoroutineStart.UNDISPATCHED) {
                store.observeTrips(uid)
                    .onEach { trips ->
                        if (trips.any { it.id == id }) deleteReady.complete(Unit)
                    }
                    .first { trips -> trips.none { it.id == id } }
            }
            deleteReady.await()
            store.deleteTrip(uid, saved)
            assertTrue(deletedEmission.await().isEmpty())
            assertTrue(store.observeTrips("owner-unrelated").first().isEmpty())
        }
    }

    @Test(timeout = 60_000)
    fun deletionPersistsAfterReopenAndLeavesOtherOwnersTripsUntouched() = runBlocking {
        withTimeout(45_000) {
            val deletedRequest = draft("삭제할 여행")
            val deletedId = store.createTrip("owner-delete", deletedRequest)
            val retainedId = store.createTrip("owner-retain", draft("남길 여행"))
            val deletedSnapshot = store.getTrip("owner-delete", deletedId)
            store.deleteTrip("owner-delete", deletedSnapshot)
            // A repeated delete is harmless, but its creation receipt must never resurrect the trip.
            store.deleteTrip("owner-delete", deletedSnapshot)
            expectFailure("NOT_FOUND") { store.createTrip("owner-delete", deletedRequest) }

            assertTrue(store.listTrips("owner-delete").isEmpty())
            expectFailure("NOT_FOUND") { store.getTrip("owner-delete", deletedId) }
            reopen()
            assertTrue(store.listTrips("owner-delete").isEmpty())
            assertFalse(store.observeTrips("owner-delete").first().any { it.id == deletedId })
            expectFailure("NOT_FOUND") { store.getTrip("owner-delete", deletedId) }
            expectFailure("NOT_FOUND") { store.createTrip("owner-delete", deletedRequest) }
            store.deleteTrip("owner-delete", deletedSnapshot)
            assertTrue(store.listTrips("owner-delete").isEmpty())
            assertEquals(retainedId, store.getTrip("owner-retain", retainedId).id)
        }
    }

    private fun reopen() {
        store.close()
        store = LocalTravelStore.open(context, databaseName)
    }

    private fun draft(title: String) = TripDraft(
        title = title, startDate = "2026-12-01", endDate = "2026-12-03",
        requestId = UUID.randomUUID().toString(),
        places = listOf(
            PlaceDraft(id = "draft-food", name = "수동 입력 식당", category = "FOOD", address = "직접 확인한 식당 주소"),
            PlaceDraft(id = "draft-tour", name = "바다", category = "TOUR", latitude = 35.1532, longitude = 129.1187),
            PlaceDraft(id = "draft-stay", name = "숙소", category = "STAY")
        )
    )

    private fun assigned(trip: TravelTrip): Map<String, List<String>> =
        mapOf(trip.startDate to trip.places.map { it.id })

    private suspend fun expectFailure(code: String, action: suspend () -> Unit) {
        try {
            action()
            fail("Expected LocalTravelException($code)")
        } catch (exception: LocalTravelException) {
            assertEquals(code, exception.code)
        }
    }
}

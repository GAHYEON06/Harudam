package edu.sswu.harudam

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.sswu.harudam.local.LocalTravelException
import edu.sswu.harudam.local.LocalTravelStore
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.TripDraft
import edu.sswu.harudam.ui.share.TripShareDay
import edu.sswu.harudam.ui.share.TripShareExporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FrontendBackendTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun draft() = TripDraft("새 프론트 여행", "2026-12-03", "2026-12-04",
        listOf(PlaceDraft("candidate", "경복궁", address = "서울 종로구", latitude = 37.5796,
            longitude = 126.977, sourceUrl = "https://www.openstreetmap.org/way/123")), UUID.randomUUID().toString())

    @Test fun memosPersistAreOwnerScopedAndRejectStaleOrInvalidWrites() = runBlocking {
        val name = "memo-${UUID.randomUUID()}.db"
        var store = LocalTravelStore.open(context, name)
        try {
            val id = store.createTrip("alice", draft())
            val original = store.getTrip("alice", id)
            suspend fun rejected(code: String, action: suspend () -> Unit) {
                try { action(); fail("Expected $code") }
                catch (e: LocalTravelException) { assertEquals(code, e.code) }
            }
            rejected("PERMISSION_DENIED") { store.saveDailyMemo("bob", original, "2026-12-03", "비밀") }
            rejected("INVALID_ARGUMENT") { store.saveDailyMemo("alice", original, "2026-12-05", "기간 밖") }
            rejected("INVALID_ARGUMENT") { store.saveDailyMemo("alice", original, "2026-12-03", "가".repeat(1001)) }
            store.saveDailyMemo("alice", original, "2026-12-03", "첫날 메모\n점심 예약")
            rejected("VERSION_CONFLICT") { store.saveDailyMemo("alice", original, "2026-12-03", "오래된 변경") }
            store.close()
            store = LocalTravelStore.open(context, name)
            val saved = store.getTrip("alice", id)
            assertEquals("첫날 메모\n점심 예약", saved.dailyMemos["2026-12-03"])
            assertFalse(saved.dailyMemos.containsKey("2026-12-04"))
            assertEquals(original.version + 1, saved.version)
            store.importLegacyMemos("alice", id, mapOf("2026-12-03" to "덮어쓰기 금지", "2026-12-04" to "기존 메모"))
            assertEquals("첫날 메모\n점심 예약", store.getTrip("alice", id).dailyMemos["2026-12-03"])
            store.saveDailyMemo("alice", saved, "2026-12-03", "")
            store.importLegacyMemos("alice", id, mapOf("2026-12-03" to "삭제 후 부활 금지"))
            val cleared = store.getTrip("alice", id)
            assertEquals("", cleared.dailyMemos["2026-12-03"])
            store.deleteTrip("alice", cleared)
            assertTrue(store.listTrips("alice").isEmpty())
        } finally { store.close(); context.deleteDatabase(name) }
    }

    @Test fun versionOneDatabaseMigratesWithoutLosingTripsPlacesOrSchedules() = runBlocking {
        val name = "migration-${UUID.randomUUID()}.db"
        var store = LocalTravelStore.open(context, name)
        try {
            val id = store.createTrip("alice", draft())
            val trip = store.getTrip("alice", id)
            store.saveSchedule("alice", trip, mapOf("2026-12-03" to trip.places.map { it.id }))
            val before = store.getTrip("alice", id)
            store.close()
            // v1 has exactly these existing tables and no daily_memos table.
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.execSQL("DROP TABLE daily_memos")
                it.execSQL("DROP TABLE room_master_table")
                it.version = 1
            }
            store = LocalTravelStore.open(context, name)
            assertEquals(before, store.getTrip("alice", id))
            store.saveDailyMemo("alice", before, "2026-12-04", "업그레이드 후 저장")
            assertEquals("업그레이드 후 저장", store.getTrip("alice", id).dailyMemos["2026-12-04"])
        } finally { store.close(); context.deleteDatabase(name) }
    }

    @Test fun shareCardsSplitLongSchedulesAndIncludeOnlyRequestedMemos() = runBlocking {
        val name = "share-${UUID.randomUUID()}.db"
        val store = LocalTravelStore.open(context, name)
        var files = emptyList<java.io.File>()
        try {
            val id = store.createTrip("alice", draft())
            val trip = store.getTrip("alice", id)
            val day = TripShareDay(1, "12.03 (목)", List(8) { trip.places.first().copy(id = "p$it") }, "공유 메모")
            files = TripShareExporter.createImages(context, trip.title, trip.dateText, listOf(day), true)
            assertEquals(2, files.size)
            files.forEach { file ->
                assertTrue(file.length() > 0)
                val bitmap = TripShareExporter.previewBitmap(file)
                assertNotNull(bitmap)
                bitmap!!.recycle()
                val uri = androidx.core.content.FileProvider.getUriForFile(context,
                    "${context.packageName}.harudam_share", file)
                assertEquals("content", uri.scheme)
            }
            val without = TripShareExporter.createImages(context, trip.title, trip.dateText, listOf(day), false)
            try {
                assertEquals(2, without.size)
                assertFalse(files.last().readBytes().contentEquals(without.last().readBytes()))
            } finally { without.forEach { it.delete() }; without.first().parentFile?.delete() }
        } finally {
            files.forEach { it.delete() }; files.firstOrNull()?.parentFile?.delete()
            store.close(); context.deleteDatabase(name)
        }
    }
}

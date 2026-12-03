package edu.sswu.harudam.local

import android.content.Context
import edu.sswu.harudam.util.LinkLimits
import androidx.room.InvalidationTracker
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.TravelPlace
import edu.sswu.harudam.model.TravelTrip
import edu.sswu.harudam.model.TripDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.URI
import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Callable

class LocalTravelException(val code: String, message: String) : IllegalStateException(message)

/** All travel data is persisted in the app's private Room/SQLite database. */
class LocalTravelStore(private val database: TravelDatabase) : AutoCloseable {
    private val dao = database.travelDao()

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `daily_memos` (`tripId` TEXT NOT NULL, `date` TEXT NOT NULL, `text` TEXT NOT NULL, PRIMARY KEY(`tripId`, `date`), FOREIGN KEY(`tripId`) REFERENCES `trips`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            }
        }

        fun open(context: Context, name: String = "harudam-travel.db"): LocalTravelStore {
            val db = Room.databaseBuilder(context.applicationContext, TravelDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2)
                .build()
            return LocalTravelStore(db)
        }
    }

    fun observeTrips(uid: String): Flow<List<TravelTrip>> {
        checkUid(uid)
        return callbackFlow {
            val observer = object : InvalidationTracker.Observer("trips", "places", "daily_memos") {
                override fun onInvalidated(tables: Set<String>) {
                    trySend(Unit)
                }
            }
            database.invalidationTracker.addObserver(observer)
            trySend(Unit)
            awaitClose { database.invalidationTracker.removeObserver(observer) }
        }.conflate().map { listTrips(uid) }.distinctUntilChanged().flowOn(Dispatchers.IO)
    }

    suspend fun listTrips(uid: String): List<TravelTrip> = withContext(Dispatchers.IO) {
        checkUid(uid)
        transaction { dao.listTrips(uid).map { toModel(it, dao.listPlaces(it.id)) } }
    }

    suspend fun getTrip(uid: String, id: String): TravelTrip = withContext(Dispatchers.IO) {
        checkUid(uid)
        transaction {
            val trip = ownedTrip(uid, id)
            toModel(trip, dao.listPlaces(id))
        }
    }

    suspend fun createTrip(uid: String, draft: TripDraft): String = withContext(Dispatchers.IO) {
        checkUid(uid)
        val requestId = checkedText(draft.requestId, "요청 ID", 100)
        val title = checkedText(draft.title, "여행 이름", 60)
        val (start, end) = checkedPeriod(draft.startDate, draft.endDate)
        if (draft.places.size > 100) fail("INVALID_ARGUMENT", "여행 장소는 최대 100개까지 추가할 수 있어요.")
        val normalized = draft.places.mapIndexed { index, place -> normalizedPlace(place, index) }
        val payloadHash = createFingerprint(title, start, end, normalized)

        transaction {
            val previous = dao.findCreateRequest(uid, requestId)
            if (previous != null) {
                if (previous.payloadHash != payloadHash) {
                    fail("REQUEST_CONFLICT", "같은 요청 ID를 다른 여행 내용에 사용할 수 없어요.")
                }
                if (dao.findTrip(previous.tripId) == null) {
                    fail("NOT_FOUND", "이미 삭제한 여행이에요. 새 여행 화면에서 다시 만들어 주세요.")
                }
                ownedTrip(uid, previous.tripId)
                return@transaction previous.tripId
            }

            val id = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            val trip = TripEntity().apply {
                this.id = id
                ownerId = uid
                this.title = title
                startDate = start
                endDate = end
                version = 1
                placesConfirmed = normalized.isNotEmpty()
                createdAt = now
                updatedAt = now
            }
            normalized.forEach { it.tripId = id }
            dao.insertTrip(trip)
            if (normalized.isNotEmpty()) dao.insertPlaces(normalized)
            dao.insertCreateRequest(CreateRequestEntity().apply {
                ownerId = uid
                this.requestId = requestId
                this.payloadHash = payloadHash
                tripId = id
                createdAt = now
            })
            id
        }
    }

    suspend fun saveSchedule(uid: String, trip: TravelTrip, schedules: Map<String, List<String>>) {
        // Snapshot mutable caller containers before switching threads.
        val snapshot = schedules.mapValues { it.value.toList() }.toMap()
        val payloadHash = scheduleFingerprint(snapshot)
        withContext(Dispatchers.IO) {
            checkUid(uid)
            transaction {
                val saved = ownedTrip(uid, trip.id)
                val previous = dao.findScheduleReceipt(uid, trip.id, trip.version)
                if (previous != null) {
                    if (previous.payloadHash == payloadHash) return@transaction Unit
                    fail("VERSION_CONFLICT", "이 버전에는 다른 일정 변경이 이미 저장됐어요. 여행을 다시 열어 주세요.")
                }
                checkVersion(saved, trip.version)
                val places = dao.listPlaces(saved.id)
                if (places.isEmpty()) fail("FAILED_PRECONDITION", "장소를 한 개 이상 추가해 주세요.")
                val byId = places.associateBy { it.id }
                val seen = mutableSetOf<String>()
                val assignments = mutableListOf<Triple<PlaceEntity, String, Int>>()
                for ((date, ids) in snapshot) {
                    checkedDate(date, "방문 날짜")
                    if (date < saved.startDate || date > saved.endDate) {
                        fail("INVALID_ARGUMENT", "방문 날짜가 여행 기간을 벗어났어요.")
                    }
                    ids.forEachIndexed { index, id ->
                        val place = byId[id]
                            ?: fail("INVALID_ARGUMENT", "여행에 포함되지 않은 장소가 있어요.")
                        if (!seen.add(id)) fail("INVALID_ARGUMENT", "같은 장소를 두 번 배정할 수 없어요.")
                        assignments.add(Triple(place, date, index + 1))
                    }
                }
                if (seen.size != places.size) fail("FAILED_PRECONDITION", "모든 장소에 날짜를 지정해 주세요.")

                // Nothing is written until every assignment has passed validation.
                assignments.forEach { (place, date, order) ->
                    place.visitDate = date
                    place.visitOrder = order
                }
                dao.updatePlaces(places)
                saved.placesConfirmed = true
                saved.version += 1
                saved.updatedAt = System.currentTimeMillis()
                dao.updateTrip(saved)
                dao.insertScheduleReceipt(ScheduleReceiptEntity().apply {
                    ownerId = uid
                    tripId = saved.id
                    baseVersion = trip.version
                    this.payloadHash = payloadHash
                    resultVersion = saved.version
                })
                Unit
            }
        }
    }

    suspend fun updateTrip(
        uid: String, trip: TravelTrip, title: String, startDate: String, endDate: String
    ) = withContext(Dispatchers.IO) {
        checkUid(uid)
        val normalizedTitle = checkedText(title, "여행 이름", 60)
        val (start, end) = checkedPeriod(startDate, endDate)
        transaction {
            val saved = ownedTrip(uid, trip.id)
            checkVersion(saved, trip.version)
            if (dao.listPlaces(saved.id).any { p ->
                    p.visitDate?.let { it < start || it > end } == true
                } || dao.listMemos(saved.id).any { it.date < start || it.date > end }) {
                fail("FAILED_PRECONDITION", "새 여행 기간 밖에 일정이나 메모가 있어요. 여행 기간을 다시 확인해 주세요.")
            }
            saved.title = normalizedTitle
            saved.startDate = start
            saved.endDate = end
            saved.version += 1
            saved.updatedAt = System.currentTimeMillis()
            dao.updateTrip(saved)
            Unit
        }
    }

    suspend fun deleteTrip(uid: String, trip: TravelTrip) = withContext(Dispatchers.IO) {
        checkUid(uid)
        transaction {
            val existing = dao.findTrip(trip.id) ?: return@transaction Unit
            if (existing.ownerId != uid) fail("PERMISSION_DENIED", "이 여행에 접근할 권한이 없어요.")
            checkVersion(existing, trip.version)
            // Places cascade; create receipts remain to block resurrection on retry.
            dao.deleteTrip(uid, existing.id)
            Unit
        }
    }

    suspend fun saveDailyMemo(uid: String, trip: TravelTrip, date: String, text: String) =
        withContext(Dispatchers.IO) {
            checkUid(uid)
            checkedDate(date, "메모 날짜")
            if (text.length > 1_000) fail("INVALID_ARGUMENT", "메모는 최대 1,000자까지 입력할 수 있어요.")
            transaction {
                val saved = ownedTrip(uid, trip.id)
                checkVersion(saved, trip.version)
                if (date < saved.startDate || date > saved.endDate) {
                    fail("INVALID_ARGUMENT", "메모 날짜가 여행 기간을 벗어났어요.")
                }
                val normalized = if (text.isBlank()) "" else text
                val previous = dao.listMemos(saved.id).find { it.date == date }
                if (previous?.text == normalized) return@transaction Unit
                dao.saveMemo(DailyMemoEntity().apply {
                    tripId = saved.id
                    this.date = date
                    this.text = normalized
                })
                saved.version += 1
                saved.updatedAt = System.currentTimeMillis()
                dao.updateTrip(saved)
                Unit
            }
        }

    /** Import legacy FE preferences only after verifying that the caller owns the trip. */
    suspend fun importLegacyMemos(uid: String, tripId: String, memos: Map<String, String>) =
        withContext(Dispatchers.IO) {
            checkUid(uid)
            transaction {
                val trip = ownedTrip(uid, tripId)
                val existing = dao.listMemos(tripId).map { it.date }.toSet()
                memos.forEach { (date, text) ->
                    checkedDate(date, "메모 날짜")
                    if (date >= trip.startDate && date <= trip.endDate && date !in existing) {
                        dao.saveMemo(DailyMemoEntity().apply {
                            this.tripId = tripId
                            this.date = date
                            this.text = text.take(1_000)
                        })
                    }
                }
                Unit
            }
        }

    override fun close() = database.close()

    private fun <T> transaction(block: () -> T): T = database.runInTransaction(Callable { block() })

    private fun ownedTrip(uid: String, id: String): TripEntity {
        val trip = dao.findTrip(id) ?: fail("NOT_FOUND", "여행을 찾지 못했어요.")
        if (trip.ownerId != uid) fail("PERMISSION_DENIED", "이 여행에 접근할 권한이 없어요.")
        return trip
    }

    private fun checkVersion(trip: TripEntity, expectedVersion: Long) {
        if (expectedVersion < 1 || trip.version != expectedVersion) {
            fail("VERSION_CONFLICT", "다른 수정이 반영됐어요. 홈에서 여행을 다시 열어 주세요.")
        }
    }

    private fun checkUid(uid: String) {
        if (uid.isBlank() || uid.length > 128) fail("INVALID_ARGUMENT", "로그인 사용자 정보를 확인해 주세요.")
    }

    private fun checkedText(value: String, label: String, max: Int, optional: Boolean = false): String {
        val text = value.trim()
        if ((!optional && text.isEmpty()) || text.length > max) {
            fail("INVALID_ARGUMENT", "${label}은 ${if (optional) 0 else 1}~${max}자로 입력해 주세요.")
        }
        return text
    }

    private fun checkedDate(value: String, label: String): LocalDate {
        if (!Regex("\\d{4}-\\d{2}-\\d{2}").matches(value)) {
            fail("INVALID_ARGUMENT", "${label}은 YYYY-MM-DD 형식으로 입력해 주세요.")
        }
        return try { LocalDate.parse(value) } catch (_: Exception) {
            fail("INVALID_ARGUMENT", "${label}이 실제 날짜가 아니에요.")
        }
    }

    private fun checkedPeriod(start: String, end: String): Pair<String, String> {
        val first = checkedDate(start, "시작일")
        val last = checkedDate(end, "종료일")
        if (ChronoUnit.DAYS.between(first, last) !in 0L..365L) {
            fail("INVALID_ARGUMENT", "여행 기간은 시작일부터 최대 366일이에요.")
        }
        return start to end
    }

    private fun normalizedPlace(draft: PlaceDraft, index: Int): PlaceEntity {
        if (draft.category !in setOf("FOOD", "TOUR", "STAY", "OTHER")) {
            fail("INVALID_ARGUMENT", "장소 분류를 확인해 주세요.")
        }
        val lat = draft.latitude
        val lng = draft.longitude
        if ((lat == null) != (lng == null) ||
            (lat != null && (!lat.isFinite() || lat !in -90.0..90.0)) ||
            (lng != null && (!lng.isFinite() || lng !in -180.0..180.0))) {
            fail("INVALID_ARGUMENT", "장소 좌표를 확인해 주세요.")
        }
        val source = checkedText(draft.sourceUrl, "장소 링크", LinkLimits.MAX_SOURCE_URL_LENGTH, optional = true)
        if (source.isNotEmpty()) {
            val parsed = try { URI(source) } catch (_: Exception) { null }
            if (parsed == null || parsed.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https") ||
                parsed.host.isNullOrBlank() || parsed.rawUserInfo != null) {
                fail("INVALID_ARGUMENT", "올바른 http 또는 https 장소 링크를 입력해 주세요.")
            }
        }
        return PlaceEntity().apply {
            id = UUID.randomUUID().toString()
            sourceOrder = index
            name = checkedText(draft.name, "장소 이름", 100)
            address = checkedText(draft.address, "주소", 300, optional = true)
            category = draft.category
            sourceUrl = source
            latitude = lat
            longitude = lng
        }
    }

    private fun createFingerprint(title: String, start: String, end: String, places: List<PlaceEntity>): String {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { output ->
            fun field(value: String?) {
                output.writeBoolean(value != null)
                if (value != null) {
                    val bytes = value.toByteArray(Charsets.UTF_8)
                    output.writeInt(bytes.size)
                    output.write(bytes)
                }
            }
            field(title)
            field(start)
            field(end)
            output.writeInt(places.size)
            places.forEach { place ->
                field(place.name)
                field(place.address)
                field(place.category)
                field(place.sourceUrl)
                field(place.latitude?.let { java.lang.Double.toHexString(it) })
                field(place.longitude?.let { java.lang.Double.toHexString(it) })
            }
        }
        return MessageDigest.getInstance("SHA-256").digest(buffer.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun scheduleFingerprint(schedules: Map<String, List<String>>): String {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { output ->
            fun field(value: String) {
                val bytes = value.toByteArray(Charsets.UTF_8)
                output.writeInt(bytes.size)
                output.write(bytes)
            }
            output.writeInt(schedules.size)
            schedules.toSortedMap().forEach { (date, ids) ->
                field(date)
                output.writeInt(ids.size)
                ids.forEach { field(it) }
            }
        }
        return MessageDigest.getInstance("SHA-256").digest(buffer.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun toModel(trip: TripEntity, places: List<PlaceEntity>) = TravelTrip(
        id = trip.id, title = trip.title, startDate = trip.startDate, endDate = trip.endDate,
        version = trip.version, placesConfirmed = trip.placesConfirmed,
        dailyMemos = dao.listMemos(trip.id).associate { it.date to it.text },
        places = places.map { p ->
            TravelPlace(p.id, p.name, p.address, p.category, p.sourceUrl,
                p.latitude, p.longitude, p.visitDate, p.visitOrder, p.note, p.visitTime)
        }
    )

    private fun fail(code: String, message: String): Nothing = throw LocalTravelException(code, message)
}

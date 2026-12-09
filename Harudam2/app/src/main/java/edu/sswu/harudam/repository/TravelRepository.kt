package edu.sswu.harudam.repository

import com.google.firebase.auth.FirebaseAuth
import edu.sswu.harudam.HarudamApplication
import edu.sswu.harudam.local.LocalTravelStore
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.TravelTrip
import edu.sswu.harudam.model.TripDraft
import edu.sswu.harudam.util.LocalPlaceImporter
import edu.sswu.harudam.util.PlaceLinkInput
import edu.sswu.harudam.util.WebLinkImporter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect

fun interface TripSubscription { fun remove() }

/** Travel data stays on this device; Firebase supplies account identity only. */
class TravelRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val store: LocalTravelStore = HarudamApplication.instance.travelStore
) {
    private val placeCatalog = edu.sswu.harudam.local.OfflinePlaceCatalog(HarudamApplication.instance)
    private var sessionGeneration = 0L
    private val subscriptions = mutableSetOf<Job>()
    fun clearSession() {
        sessionGeneration += 1
        subscriptions.toList().forEach { it.cancel() }
        subscriptions.clear()
    }
    private fun uid(): String = checkNotNull(auth.currentUser?.uid) { "로그인이 필요해요." }
    private suspend fun <T> withOwner(block: suspend (String) -> T): T {
        val owner = uid()
        val generation = sessionGeneration
        val result = block(owner)
        check(auth.currentUser?.uid == owner && generation == sessionGeneration) { "로그인 계정이 변경됐어요." }
        return result
    }
    fun watchTrips(onChanged: (List<TravelTrip>) -> Unit, onError: (Exception) -> Unit): TripSubscription {
        val owner = uid()
        val job = CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                store.observeTrips(owner).collect { if (auth.currentUser?.uid == owner) onChanged(it) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (exception: Exception) { if (auth.currentUser?.uid == owner) onError(exception) }
        }
        subscriptions.add(job)
        job.invokeOnCompletion { subscriptions.remove(job) }
        return TripSubscription { job.cancel(); subscriptions.remove(job) }
    }
    suspend fun getTrip(id: String): TravelTrip = withOwner { owner ->
        val loaded = store.getTrip(owner, id)
        val preferences = HarudamApplication.instance.getSharedPreferences("harudam_daily_memos", android.content.Context.MODE_PRIVATE)
        val legacy = loaded.dates.mapNotNull { date ->
            val key = "daily_note:${id.length}:$id:$date"
            preferences.getString(key, null)?.let { date to it }
        }.toMap()
        if (legacy.isNotEmpty()) {
            store.importLegacyMemos(owner, id, legacy)
            // DB commit precedes removal; a retry never overwrites an existing DB memo.
            preferences.edit().also { editor ->
                legacy.keys.forEach { editor.remove("daily_note:${id.length}:$id:$it") }
            }.apply()
            store.getTrip(owner, id)
        } else loaded
    }
    suspend fun searchPlaces(query: String, onProgress: suspend (Int) -> Unit = {}): List<PlaceDraft> =
        withOwner { placeCatalog.search(query, onProgress) }
    suspend fun catalogInfo() = placeCatalog.info()
    suspend fun importCatalog(uri: android.net.Uri) = withOwner { placeCatalog.importFile(uri) }
    suspend fun saveDailyMemo(trip: TravelTrip, date: String, text: String): Unit =
        withOwner { store.saveDailyMemo(it, trip, date, text) }
    suspend fun createTrip(draft: TripDraft): String = withOwner { store.createTrip(it, draft) }
    suspend fun deleteTrip(trip: TravelTrip): Unit = withOwner { store.deleteTrip(it, trip) }
    suspend fun saveSchedule(trip: TravelTrip, schedules: Map<String, List<String>>): Unit =
        withOwner { store.saveSchedule(it, trip, schedules) }
    suspend fun parsePlaces(url: String): List<PlaceDraft> = withOwner {
        if (PlaceLinkInput.normalize(url) != null) LocalPlaceImporter.importPlaces(url)
        else WebLinkImporter.importLink(url)
    }
}

/** A candidate is added only after the user's confirmation. */
class PlaceImportException(message: String, val candidate: PlaceDraft?) : IllegalStateException(message)

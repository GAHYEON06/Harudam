package edu.sswu.harudam.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import edu.sswu.harudam.model.PlaceImportResult
import java.util.UUID
import edu.sswu.harudam.model.PlaceDraft
import edu.sswu.harudam.model.TravelTrip
import edu.sswu.harudam.model.TripDraft
import edu.sswu.harudam.repository.PlaceImportException
import edu.sswu.harudam.repository.TravelRepository
import edu.sswu.harudam.repository.TripSubscription
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

class TravelViewModel : ViewModel() {
    private val repository = TravelRepository()
    private var requestJob: Job? = null
    private var generation = 0L
    private var registration: TripSubscription? = null
    private var searchJob: Job? = null
    var catalogSummary by mutableStateOf("전국 장소 데이터 파일을 불러오면 API 없이 검색할 수 있어요.")
        private set
    init {
        viewModelScope.launch {
            try { repository.catalogInfo()?.let { catalogSummary = it.summary } }
            catch (_: Exception) { catalogSummary = "장소 데이터를 다시 불러와 주세요." }
        }
    }
    fun importCatalog(uri: android.net.Uri) = launchRequest {
        searchJob?.cancel()
        catalogSummary = repository.importCatalog(uri).summary
    }
    var trips by mutableStateOf<List<TravelTrip>>(emptyList())
        private set
    var trip by mutableStateOf<TravelTrip?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    var importResult by mutableStateOf<PlaceImportResult?>(null)
        private set
    fun consumeImportResult() { importResult = null }
    fun dismissError() { error = null }
    fun watchTrips() {
        stopWatching()
        try {
            registration = repository.watchTrips({ trips = it }, { error = errorText(it) })
        } catch (exception: Exception) { error = errorText(exception) }
    }
    fun stopWatching() { registration?.remove(); registration = null }
    fun clear() {
        generation += 1
        searchJob?.cancel()
        requestJob?.cancel()
        requestJob = null
        busy = false
        stopWatching()
        repository.clearSession()
        importResult = null
        trips = emptyList()
        trip = null
        error = null
    }
    fun openTrip(id: String, onSuccess: (TravelTrip) -> Unit) = launchRequest {
        val loaded = repository.getTrip(id)
        trip = loaded
        onSuccess(loaded)
    }
    fun createTrip(draft: TripDraft, onSuccess: () -> Unit) = launchRequest {
        require(draft.title.isNotBlank()) { "여행 이름을 입력해 주세요." }
        require(draft.places.isNotEmpty()) { "장소를 한 개 이상 추가해 주세요." }
        require(draft.startDate <= draft.endDate) { "여행 기간을 확인해 주세요." }
        val id = repository.createTrip(draft)
        trip = repository.getTrip(id)
        onSuccess()
    }
    fun deleteTrip(target: TravelTrip) = launchRequest {
        repository.deleteTrip(target)
        if (trip?.id == target.id) trip = null
    }
    fun saveSchedule(schedules: Map<String, List<String>>, onSuccess: () -> Unit) = launchRequest {
        val current = checkNotNull(trip) { "먼저 여행을 선택해 주세요." }
        repository.saveSchedule(current, schedules)
        trip = repository.getTrip(current.id)
        onSuccess()
    }
    fun searchPlaces(query: String, complete: (List<PlaceDraft>, String?) -> Unit) {
        searchJob?.cancel()
        val startedGeneration = generation
        searchJob = viewModelScope.launch {
            try {
                val results = repository.searchPlaces(query)
                if (startedGeneration == generation) complete(results, null)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (exception: Exception) {
                if (startedGeneration == generation) complete(emptyList(), errorText(exception))
            }
        }
    }
    fun saveDailyMemo(date: String, text: String, onSuccess: () -> Unit) = launchRequest {
        val current = checkNotNull(trip) { "먼저 여행을 선택해 주세요." }
        repository.saveDailyMemo(current, date, text)
        trip = repository.getTrip(current.id)
        onSuccess()
    }
    fun parsePlaces(url: String, complete: (List<PlaceDraft>, String?) -> Unit) {
        if (busy) return
        busy = true
        val startedGeneration = generation
        requestJob = viewModelScope.launch {
            try {
                val places = repository.parsePlaces(url)
                importResult = PlaceImportResult(UUID.randomUUID().toString(), url, places, null)
                complete(places, null)
            }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (exception: Exception) {
                val message = errorText(exception)
                val candidate = (exception as? PlaceImportException)?.candidate
                importResult = PlaceImportResult(UUID.randomUUID().toString(), url, listOfNotNull(candidate), message)
                complete(emptyList(), message)
            }
            finally { if (startedGeneration == generation) busy = false }
        }
    }
    private fun launchRequest(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        val startedGeneration = generation
        requestJob = viewModelScope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (exception: Exception) { error = errorText(exception) }
            finally { if (startedGeneration == generation) busy = false }
        }
    }
    private fun errorText(exception: Exception): String {
        return exception.message ?: "요청을 처리하지 못했어요."
    }
    override fun onCleared() { stopWatching(); super.onCleared() }
}

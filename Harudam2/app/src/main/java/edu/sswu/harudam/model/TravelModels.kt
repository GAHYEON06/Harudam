package edu.sswu.harudam.model

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

data class PlaceDraft(
    val id: String,
    val name: String,
    val category: String = "OTHER",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val address: String = "",
    val sourceUrl: String = ""
) {
    fun toPayload(): Map<String, Any?> = mapOf(
        "name" to name.trim(), "address" to address.trim(),
        "category" to category, "sourceUrl" to sourceUrl,
        "latitude" to latitude, "longitude" to longitude
    )
}

data class TripDraft(
    val title: String,
    val startDate: String,
    val endDate: String,
    val places: List<PlaceDraft>,
    val requestId: String
)

data class TravelPlace(
    val id: String, val name: String, val address: String,
    val category: String, val sourceUrl: String,
    val latitude: Double?, val longitude: Double?,
    val visitDate: String?, val visitOrder: Int?,
    val note: String, val visitTime: String?
)

data class TravelTrip(
    val id: String, val title: String,
    val startDate: String, val endDate: String,
    val version: Long, val placesConfirmed: Boolean,
    val places: List<TravelPlace>
) {
    val dates: List<String> get() {
        val start = LocalDate.parse(startDate)
        val end = LocalDate.parse(endDate)
        return generateSequence(start) { it.plusDays(1) }
            .takeWhile { !it.isAfter(end) }.map { it.toString() }.toList()
    }
    val days: Int get() = (ChronoUnit.DAYS.between(
        LocalDate.parse(startDate), LocalDate.parse(endDate)) + 1).toInt()
    val dateText: String get() = if (startDate == endDate) startDate.replace("-", ".")
        else "${startDate.replace("-", ".")} ~ ${endDate.replace("-", ".")}"
    val detailText: String get() = if (days == 1) "1일  |  장소 ${places.size}개"
        else "${days - 1}박 ${days}일  |  장소 ${places.size}개"
    val needsScheduling: Boolean get() = places.any { it.visitDate == null }
    fun placesOn(date: String) = places.filter { it.visitDate == date }
        .sortedBy { it.visitOrder ?: Int.MAX_VALUE }
}

fun categoryLabel(category: String): String = when (category) {
    "FOOD" -> "음식·카페"
    "TOUR" -> "관광"
    "STAY" -> "숙소"
    else -> "기타"
}

fun dayLabel(date: String): String = LocalDate.parse(date).format(
    DateTimeFormatter.ofPattern("MM.dd (E)", Locale.KOREAN))

fun Map<*, *>.toTravelTrip(): TravelTrip = TravelTrip(
    id = this["id"] as String,
    title = this["title"] as String,
    startDate = this["startDate"] as String,
    endDate = this["endDate"] as String,
    version = (this["version"] as Number).toLong(),
    placesConfirmed = this["placesConfirmed"] as? Boolean ?: false,
    places = (this["places"] as? List<*>).orEmpty().map { raw ->
        val p = raw as Map<*, *>
        TravelPlace(
            id = p["id"] as String, name = p["name"] as String,
            address = p["address"] as? String ?: "",
            category = p["category"] as? String ?: "OTHER",
            sourceUrl = p["sourceUrl"] as? String ?: "",
            latitude = (p["latitude"] as? Number)?.toDouble(),
            longitude = (p["longitude"] as? Number)?.toDouble(),
            visitDate = p["visitDate"] as? String,
            visitOrder = (p["visitOrder"] as? Number)?.toInt(),
            note = p["note"] as? String ?: "", visitTime = p["visitTime"] as? String
        )
    }
)

data class PlaceImportResult(
    val id: String,
    val url: String,
    val places: List<PlaceDraft>,
    val error: String?
)

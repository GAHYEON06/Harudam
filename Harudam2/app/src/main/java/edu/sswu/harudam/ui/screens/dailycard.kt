package edu.sswu.harudam.ui.screens

import androidx.compose.runtime.Composable
import edu.sswu.harudam.model.TravelTrip

/** Legacy entry point delegates to the same real itinerary and Google map screen. */
@Composable
fun TripItineraryScreen(
    trip: TravelTrip? = null,
    onBackClick: () -> Unit = {}
) {
    ResultScreen(trip = trip, onBackClick = onBackClick)
}

package com.example.nearestcirclek

/** Where [ResultsScreen] looks for places, picked on [ModeScreen]. */
sealed interface SearchMode {
    /** Ahead along the road the car is on, in the direction of travel. */
    data object AlongRoad : SearchMode

    /** Along the driving route to a destination the driver searched for. */
    data class ToDestination(val destination: Destination) : SearchMode

    /** The places nearest the car, in any direction. */
    data object Nearest : SearchMode
}

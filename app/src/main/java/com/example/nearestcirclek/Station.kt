package com.example.nearestcirclek

/**
 * A place belonging to one of the [Brand]s (a fuel station or a restaurant).
 *
 * @param distanceMeters straight-line distance from the search centre, used to pick the nearest.
 * @param driveMeters driving distance from the car, when the routing service answered.
 * @param driveSeconds driving time from the car, when the routing service answered.
 * @param nearbyFood for the combo category, the closest food place next to this station.
 * @param nearbyFoodMeters straight-line distance from this station to [nearbyFood].
 * @param detourSeconds with a destination, the extra driving time a stop here adds.
 */
data class Station(
    val id: String,
    val name: String,
    val address: String?,
    val latitude: Double,
    val longitude: Double,
    val distanceMeters: Double,
    val brand: Brand = Brand.CIRCLE_K,
    val driveMeters: Double? = null,
    val driveSeconds: Double? = null,
    val nearbyFood: Station? = null,
    val nearbyFoodMeters: Double? = null,
    val detourSeconds: Double? = null,
)

/** A place the driver searched for; places are looked up near it instead of near the car. */
data class Destination(
    val name: String,
    val description: String?,
    val latitude: Double,
    val longitude: Double,
)

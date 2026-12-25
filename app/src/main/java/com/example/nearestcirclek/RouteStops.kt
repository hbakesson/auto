package com.example.nearestcirclek

/**
 * Picks the fuel stops on the way to a destination ("Bensin" → "Mot destinationen"):
 *  1–3. the first three stations of the primary chain you pass on the route,
 *  4.   the first station of any other chosen chain you pass.
 *
 * "On the route" means: the straight-line distance from the point where you'd leave the
 * route to the station is at most the driver's max detour (Inställningar › GPS). Stations
 * further from the route are never listed. Stations whose nearest route point is the start
 * are beside or behind the car and are skipped. Pure functions, unit tested on the JVM.
 */
object RouteStops {

    data class Stop(val station: Station, val located: Corridor.Located)

    /**
     * The stops in list order: [primaryCount] primary stations in the order you pass them,
     * then [otherCount] of the other chains.
     */
    fun pick(
        route: List<LatLon>,
        primary: List<Station>,
        others: List<Station>,
        maxOffRouteMeters: Double,
        primaryCount: Int = 3,
        otherCount: Int = 1,
    ): List<Stop> = onRoute(route, primary, maxOffRouteMeters).take(primaryCount) +
        onRoute(route, others, maxOffRouteMeters).take(otherCount)

    /** [stations] on the route ahead of the car, in the order you pass them. */
    fun onRoute(route: List<LatLon>, stations: List<Station>, maxOffRouteMeters: Double): List<Stop> =
        stations.distinctBy { it.id }
            .map { Stop(it, Corridor.locate(it.latitude, it.longitude, route)) }
            .filter { it.located.offRouteMeters <= maxOffRouteMeters && it.located.progressMeters > 0.0 }
            .sortedBy { it.located.progressMeters }
}

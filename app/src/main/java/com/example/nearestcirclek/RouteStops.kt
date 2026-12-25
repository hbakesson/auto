package com.example.nearestcirclek

/**
 * Picks the stops ahead on a line, as the driver specified for "Bensin" → "Mot destinationen"
 * (the route there) and for "Längs denna vägen" (the road the car is on, ahead):
 *  1–3. the first three places of the primary (starred) chain you pass,
 *  4.   the first place of any other chosen chain you pass.
 *
 * "On the line" means: the straight-line distance from the point where you'd leave it to the
 * place is at most the driver's max detour (Inställningar › GPS). Places further away are
 * never listed. Places whose nearest point is the start are beside or behind the car and are
 * skipped. Pure functions, unit tested on the JVM.
 */
object RouteStops {

    /** [primary]: from the starred chain (or, for combos, the starred fuel and burger pair). */
    data class Stop(val station: Station, val located: Corridor.Located, val primary: Boolean = false)

    /**
     * The stops in list order: [primaryCount] primary places in the order you pass them,
     * then [otherCount] of the other chains.
     */
    fun pick(
        route: List<LatLon>,
        primary: List<Station>,
        others: List<Station>,
        maxOffRouteMeters: Double,
        primaryCount: Int = 3,
        otherCount: Int = 1,
    ): List<Stop> = onRoute(route, primary, maxOffRouteMeters).take(primaryCount).map { it.copy(primary = true) } +
        onRoute(route, others, maxOffRouteMeters).take(otherCount)

    /**
     * Combo stops ("Bensin + Hamburgare"): a station of a chosen fuel chain with a chosen
     * burger place within [Combos.MAX_PAIR_METERS]. Primary means the starred fuel chain
     * ([primaryFuel]) next to the starred burger chain ([primaryFood]); any other pairing of
     * chosen chains counts as "other".
     */
    fun pickCombos(
        route: List<LatLon>,
        stations: List<Station>,
        food: List<Station>,
        primaryFuel: Brand,
        primaryFood: Brand,
        maxOffRouteMeters: Double,
    ): List<Stop> {
        val primary = Combos.pair(stations.filter { it.brand == primaryFuel }, food.filter { it.brand == primaryFood })
        val primaryIds = primary.map { it.id }.toSet()
        val others = Combos.pair(stations.filter { it.id !in primaryIds }, food)
        return pick(route, primary, others, maxOffRouteMeters)
    }

    /** [stations] on the route ahead of the car, in the order you pass them. */
    fun onRoute(route: List<LatLon>, stations: List<Station>, maxOffRouteMeters: Double): List<Stop> =
        stations.distinctBy { it.id }
            .map { Stop(it, Corridor.locate(it.latitude, it.longitude, route)) }
            .filter { it.located.offRouteMeters <= maxOffRouteMeters && it.located.progressMeters > 0.0 }
            .sortedBy { it.located.progressMeters }
}

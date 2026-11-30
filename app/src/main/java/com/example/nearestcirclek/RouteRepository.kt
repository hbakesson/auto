package com.example.nearestcirclek

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Driving distance and time from the car to several places in one request, using the
 * public OSRM demo server (no key). Callers should treat failures as "no route info".
 */
class RouteRepository(private val endpoint: String = "https://router.project-osrm.org/table/v1/driving/") {

    data class Route(val meters: Double, val seconds: Double)

    /** One entry per destination, in order; null where OSRM found no route. */
    suspend fun fromOrigin(
        originLat: Double,
        originLon: Double,
        destinations: List<Pair<Double, Double>>,
    ): List<Route?> = withContext(Dispatchers.IO) {
        if (destinations.isEmpty()) return@withContext emptyList()
        // OSRM wants "lon,lat" pairs separated by semicolons; the origin is index 0.
        val coords = (listOf(originLat to originLon) + destinations)
            .joinToString(";") { (lat, lon) -> "$lon,$lat" }
        parse(Http.get("$endpoint$coords?sources=0&annotations=duration,distance"), destinations.size)
    }

    companion object {
        internal fun parse(json: String, destinationCount: Int): List<Route?> {
            val root = JSONObject(json)
            if (root.optString("code") != "Ok") return List(destinationCount) { null }
            val durations = root.optJSONArray("durations")?.optJSONArray(0)
            val distances = root.optJSONArray("distances")?.optJSONArray(0)
            return List(destinationCount) { i ->
                // Index 0 is the origin itself.
                val seconds = durations?.optDouble(i + 1, Double.NaN) ?: Double.NaN
                val meters = distances?.optDouble(i + 1, Double.NaN) ?: Double.NaN
                if (seconds.isNaN() || meters.isNaN()) null else Route(meters, seconds)
            }
        }
    }
}

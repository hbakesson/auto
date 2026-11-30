package com.example.nearestcirclek

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Driving routes, distances and times from the public OSRM demo server (no key).
 * Callers should treat failures as "no route info".
 */
class RouteRepository(private val baseUrl: String = "https://router.project-osrm.org") {

    data class Route(val meters: Double, val seconds: Double)

    /** The driving route between two points, with a simplified line for corridor searches. */
    data class Path(val points: List<LatLon>, val meters: Double, val seconds: Double)

    /**
     * Driving via a place on the way to the destination.
     *
     * @param toPlace from the car to the place.
     * @param detourSeconds extra time compared with driving straight to the destination.
     */
    data class Via(val toPlace: Route, val detourSeconds: Double)

    /** One entry per destination, in order; null where OSRM found no route. */
    suspend fun fromOrigin(
        originLat: Double,
        originLon: Double,
        destinations: List<Pair<Double, Double>>,
    ): List<Route?> = withContext(Dispatchers.IO) {
        if (destinations.isEmpty()) return@withContext emptyList()
        // OSRM wants "lon,lat" pairs separated by semicolons; the origin is index 0.
        val coords = coordinates(listOf(originLat to originLon) + destinations)
        parse(Http.get("$baseUrl/table/v1/driving/$coords?sources=0&annotations=duration,distance"), destinations.size)
    }

    suspend fun path(from: LatLon, to: LatLon): Path = withContext(Dispatchers.IO) {
        val coords = coordinates(listOf(from.lat to from.lon, to.lat to to.lon))
        parsePath(Http.get("$baseUrl/route/v1/driving/$coords?overview=simplified&geometries=geojson"))
    }

    /**
     * For each place, the drive from the car to it and the detour it adds on the way to
     * [destination], from one table request. One entry per place; null where OSRM found no route.
     */
    suspend fun via(car: LatLon, destination: LatLon, places: List<Pair<Double, Double>>): List<Via?> =
        withContext(Dispatchers.IO) {
            if (places.isEmpty()) return@withContext emptyList()
            // Index 0 is the car, 1 the destination, 2.. the places. Rows: car, then each place.
            // Columns: destination, then each place.
            val all = listOf(car.lat to car.lon, destination.lat to destination.lon) + places
            val placeIndexes = (2 until all.size).joinToString(";")
            val url = "$baseUrl/table/v1/driving/${coordinates(all)}" +
                "?sources=0;$placeIndexes&destinations=1;$placeIndexes&annotations=duration,distance"
            parseVia(Http.get(url), places.size)
        }

    private fun coordinates(points: List<Pair<Double, Double>>) =
        points.joinToString(";") { (lat, lon) -> "$lon,$lat" }

    companion object {
        internal fun parse(json: String, destinationCount: Int): List<Route?> {
            val root = JSONObject(json)
            if (root.optString("code") != "Ok") return List(destinationCount) { null }
            val durations = root.optJSONArray("durations")?.optJSONArray(0)
            val distances = root.optJSONArray("distances")?.optJSONArray(0)
            return List(destinationCount) { i ->
                // Index 0 is the origin itself.
                val seconds = durations.number(i + 1)
                val meters = distances.number(i + 1)
                if (seconds == null || meters == null) null else Route(meters, seconds)
            }
        }

        internal fun parsePath(json: String): Path {
            val root = JSONObject(json)
            val route = root.optJSONArray("routes")?.optJSONObject(0)
            if (root.optString("code") != "Ok" || route == null) {
                throw IOException("OSRM found no route (${root.optString("code")})")
            }
            val coords = route.getJSONObject("geometry").getJSONArray("coordinates")
            val points = List(coords.length()) { i ->
                val pair = coords.getJSONArray(i)
                LatLon(lat = pair.getDouble(1), lon = pair.getDouble(0))
            }
            return Path(points, route.getDouble("distance"), route.getDouble("duration"))
        }

        internal fun parseVia(json: String, placeCount: Int): List<Via?> {
            val root = JSONObject(json)
            if (root.optString("code") != "Ok") return List(placeCount) { null }
            val durations = root.optJSONArray("durations")
            val distances = root.optJSONArray("distances")
            val fromCar = durations?.optJSONArray(0)
            val direct = fromCar.number(0) ?: return List(placeCount) { null }
            return List(placeCount) { i ->
                val toPlaceSeconds = fromCar.number(i + 1)
                val toPlaceMeters = distances?.optJSONArray(0).number(i + 1)
                val placeToDestination = durations?.optJSONArray(i + 1).number(0)
                if (toPlaceSeconds == null || toPlaceMeters == null || placeToDestination == null) {
                    null
                } else {
                    // Never negative: rounding in OSRM can make a via route a second shorter.
                    val detour = (toPlaceSeconds + placeToDestination - direct).coerceAtLeast(0.0)
                    Via(Route(toPlaceMeters, toPlaceSeconds), detour)
                }
            }
        }

        /** OSRM writes null for unreachable pairs; optDouble maps that to NaN. */
        private fun JSONArray?.number(index: Int): Double? =
            this?.optDouble(index, Double.NaN)?.takeUnless { it.isNaN() }
    }
}

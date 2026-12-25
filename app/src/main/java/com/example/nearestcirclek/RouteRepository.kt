package com.example.nearestcirclek

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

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

    /**
     * The road ahead of the car: [path] follows the road the car is on in its direction of
     * travel. [ref] is its number as OSM writes it ("E4", "40"), [name] its street name;
     * either may be null.
     */
    data class RoadAhead(val path: Path, val ref: String?, val name: String?)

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
     * The road the car is on, followed ahead in the direction [headingDegrees]. Routes to a
     * point [AHEAD_METERS] straight ahead, starting in the direction of travel (OSRM's
     * `bearings`), then keeps the route only while it stays on the starting road. Steps on
     * another road up to [connectorMeters] long (roundabouts, slip roads) still count as the
     * same road: the driver's max detour, as they specified.
     */
    suspend fun roadAhead(
        car: LatLon,
        headingDegrees: Float,
        connectorMeters: Double = Settings.DEFAULT_MAX_DETOUR_KM * 1_000.0,
    ): RoadAhead = withContext(Dispatchers.IO) {
        val ahead = project(car, headingDegrees.toDouble(), AHEAD_METERS)
        val coords = coordinates(listOf(car.lat to car.lon, ahead.lat to ahead.lon))
        val bearing = headingDegrees.toInt().mod(360)
        parseRoadAhead(
            Http.get(
                "$baseUrl/route/v1/driving/$coords?overview=false&steps=true&geometries=geojson" +
                    "&bearings=$bearing,$BEARING_RANGE;",
            ),
            connectorMeters,
        )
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
        /** How far ahead "along this road" looks. */
        const val AHEAD_METERS = 40_000.0

        // How far OSRM may deviate from the heading when snapping the start (degrees).
        private const val BEARING_RANGE = 60

        // A driveway or slip road at the start this short isn't the road the car is on.
        private const val DRIVEWAY_METERS = 400.0

        // Points closer together than this add nothing to a corridor search.
        private const val POINT_SPACING_METERS = 100.0

        private const val EARTH_RADIUS = 6_371_000.0

        /** The point [meters] from [from] in direction [degrees] (0 = north). */
        internal fun project(from: LatLon, degrees: Double, meters: Double): LatLon {
            val d = meters / EARTH_RADIUS
            val bearing = Math.toRadians(degrees)
            val lat1 = Math.toRadians(from.lat)
            val lon1 = Math.toRadians(from.lon)
            val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(bearing))
            val lon2 = lon1 + atan2(sin(bearing) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
            return LatLon(Math.toDegrees(lat2), Math.toDegrees(lon2))
        }

        /**
         * Turns an OSRM route with steps into the stretch that stays on the starting road:
         * the road is the first step's `ref` (or its name if it has none), and steps are kept
         * until one longer than [connectorMeters] is on another road. Places beyond that are
         * not on this road and are never searched.
         */
        internal fun parseRoadAhead(json: String, connectorMeters: Double): RoadAhead {
            val root = JSONObject(json)
            val steps = root.optJSONArray("routes")?.optJSONObject(0)
                ?.optJSONArray("legs")?.optJSONObject(0)?.optJSONArray("steps")
            if (root.optString("code") != "Ok" || steps == null || steps.length() == 0) {
                throw IOException("OSRM found no road ahead (${root.optString("code")})")
            }
            val all = List(steps.length()) { steps.getJSONObject(it) }
            fun JSONObject.ref() = optString("ref").split(';').first().trim().ifEmpty { null }
            fun JSONObject.name() = optString("name").trim().ifEmpty { null }
            fun JSONObject.road() = ref() ?: name()

            // The first named step, ignoring a short driveway or slip road at the start.
            val first = all.firstOrNull { it.road() != null && it.optDouble("distance") >= DRIVEWAY_METERS }
                ?: all.firstOrNull { it.road() != null }
            val road = first?.road()
            val kept = if (road == null) {
                all
            } else {
                val start = all.indexOf(first)
                val end = (start until all.size).firstOrNull { i ->
                    val step = all[i]
                    step.road() != null && step.road() != road && step.optDouble("distance") > connectorMeters
                } ?: all.size
                // Connectors only count between stretches of the road, not after its last one.
                val last = (start until end).last { all[it].road() == road }
                all.subList(0, last + 1)
            }

            val points = mutableListOf<LatLon>()
            for (step in kept) {
                val coords = step.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                for (i in 0 until coords.length()) {
                    val pair = coords.getJSONArray(i)
                    val point = LatLon(lat = pair.getDouble(1), lon = pair.getDouble(0))
                    val prev = points.lastOrNull()
                    if (prev == null ||
                        StationRepository.haversineMeters(prev.lat, prev.lon, point.lat, point.lon) >= POINT_SPACING_METERS
                    ) {
                        points += point
                    }
                }
            }
            // Keep the true end so the detour is measured to where the road stretch ends.
            kept.last().optJSONObject("geometry")?.optJSONArray("coordinates")?.let { c ->
                if (c.length() > 0) {
                    val pair = c.getJSONArray(c.length() - 1)
                    val end = LatLon(lat = pair.getDouble(1), lon = pair.getDouble(0))
                    if (points.lastOrNull() != end) points += end
                }
            }
            if (points.size < 2) throw IOException("OSRM road ahead has no geometry")
            val path = Path(points, kept.sumOf { it.optDouble("distance") }, kept.sumOf { it.optDouble("duration") })
            return RoadAhead(path, first?.ref(), first?.name())
        }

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

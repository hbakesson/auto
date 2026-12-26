package com.example.nearestcirclek

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Finds places of a [Brand] in OpenStreetMap data, with no API key.
 *
 * The primary source is the Photon geocoder (one fast request biased towards the search
 * centre). If Photon is unreachable, [Nominatim] is asked instead (rate limited to one
 * request a second). If that still gives too few places, the public Overpass API is tried,
 * widening the radius until enough are found. Overpass is exact but its public servers
 * are often at capacity, so it is the last resort.
 */
class StationRepository(
    private val photonEndpoint: String = "https://photon.komoot.io/api/",
    private val nominatim: Nominatim = Nominatim(),
    private val overpassEndpoints: List<String> = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    ),
    private val radiiMeters: List<Int> = listOf(10_000, 30_000, 80_000),
) {

    /**
     * Up to [count] places of [brand] nearest to the given point, by straight-line distance.
     * The fallbacks are only tried if Photon fails or returns fewer than [required] places.
     */
    suspend fun nearest(
        brand: Brand,
        latitude: Double,
        longitude: Double,
        count: Int,
        required: Int = count,
    ): List<Station> =
        withContext(Dispatchers.IO) {
            val fromPhoton = try {
                parsePhoton(Http.get(photonUrl(brand, latitude, longitude, count)), latitude, longitude, brand)
            } catch (e: Exception) {
                Log.w(TAG, "Photon failed for ${brand.name}", e)
                null
            }
            if (fromPhoton != null && fromPhoton.size >= required) return@withContext fromPhoton.take(count)

            // Nominatim only when Photon is down, not merely short: its usage policy asks for restraint.
            val fromNominatim = if (fromPhoton != null) null else try {
                nominatim.places(brand, Nominatim.around(latitude, longitude, NOMINATIM_RADIUS_METERS), latitude, longitude)
            } catch (e: Exception) {
                Log.w(TAG, "Nominatim failed for ${brand.name}", e)
                null
            }
            val found = merge(fromPhoton.orEmpty(), fromNominatim.orEmpty())
            if (found.size >= required) return@withContext found.take(count)

            try {
                merge(found, nearestFromOverpass(brand, latitude, longitude, required)).take(count)
            } catch (e: IOException) {
                // Overpass is down too; fall back to what the geocoders found, if anything.
                if (found.isEmpty()) throw e
                Log.w(TAG, "Overpass failed; using ${found.size} geocoder result(s)", e)
                found.take(count)
            }
        }

    /**
     * Places of [brand] within [widthMeters] of the route [line], sorted by distance
     * from the route (stored in [Station.distanceMeters]). The route is searched in pieces,
     * one Photon request each, in parallel. A piece whose Photon request fails is searched
     * with [Nominatim] instead (slower: one request a second). There is no Overpass
     * fallback here: its public servers are too slow for several requests at once.
     */
    suspend fun alongRoute(
        brand: Brand,
        line: List<LatLon>,
        widthMeters: Double = Corridor.DEFAULT_WIDTH_METERS,
    ): List<Station> = withContext(Dispatchers.IO) {
        val pieces = Corridor.pieces(line, Corridor.segmentCount(line)).map { piece ->
            async {
                runCatching {
                    photonAlong(brand, piece, widthMeters, MAX_SPLITS)
                }.recoverCatching { photonError ->
                    Log.w(TAG, "Photon failed for a route piece; trying Nominatim", photonError)
                    val segment = Corridor.box(piece, widthMeters)
                    val box = Nominatim.Box(segment.minLat, segment.minLon, segment.maxLat, segment.maxLon)
                    nominatim.places(brand, box, segment.midLat, segment.midLon)
                }
            }
        }.awaitAll()
        if (pieces.all { it.isFailure }) throw pieces.first().exceptionOrNull()!!
        pieces.forEach { r -> r.exceptionOrNull()?.let { Log.w(TAG, "Both geocoders failed for a route piece", it) } }

        pieces.flatMap { it.getOrDefault(emptyList()) }
            .distinctBy { it.id }
            .map { it.copy(distanceMeters = Corridor.distanceToLineMeters(it.latitude, it.longitude, line)) }
            .filter { it.distanceMeters <= widthMeters }
            .sortedBy { it.distanceMeters }
    }

    /**
     * Photon's places of [brand] in the box around [piece]. Photon returns at most
     * [PHOTON_MAX_LIMIT] places, nearest the box centre first. In a town the box can hold more
     * (Stockholm has some 30 McDonald's), and the cut-off ones may be the ones beside the road.
     * So a full answer splits the piece in two and searches each half too, up to [splits] times.
     * Burger places are dense in towns, so this matters most for them.
     */
    private suspend fun photonAlong(brand: Brand, piece: List<LatLon>, widthMeters: Double, splits: Int): List<Station> {
        val box = Corridor.box(piece, widthMeters)
        val json = Http.get(
            photonUrl(brand, box.midLat, box.midLon, PHOTON_MAX_LIMIT) +
                "&bbox=${box.minLon},${box.minLat},${box.maxLon},${box.maxLat}",
        )
        val found = parsePhoton(json, box.midLat, box.midLon, brand)
        val full = JSONObject(json).optJSONArray("features")?.length() ?: 0
        if (full < PHOTON_MAX_LIMIT || splits == 0 || piece.size < 3) return found
        Log.i(TAG, "Photon full for ${brand.name} along a route piece; splitting it")
        val halves = coroutineScope {
            Corridor.pieces(piece, 2).map { half ->
                async { runCatching { photonAlong(brand, half, widthMeters, splits - 1) } }
            }.awaitAll()
        }
        // A half that fails still has the first answer to fall back on.
        return merge(found, halves.flatMap { it.getOrDefault(emptyList()) })
    }

    private fun nearestFromOverpass(brand: Brand, latitude: Double, longitude: Double, count: Int): List<Station> {
        var result = emptyList<Station>()
        for (radius in radiiMeters) {
            val json = fetchOverpass(buildQuery(brand, latitude, longitude, radius))
            result = parse(json, latitude, longitude, brand)
            if (result.size >= count) break
        }
        return result
    }

    private fun fetchOverpass(query: String): String {
        var lastError: IOException? = null
        for (endpoint in overpassEndpoints) {
            try {
                return Http.post(endpoint, "data=${URLEncoder.encode(query, "UTF-8")}")
            } catch (e: IOException) {
                Log.w(TAG, "Overpass $endpoint failed: $e")
                lastError = e
            }
        }
        throw lastError ?: IOException("No Overpass endpoints configured")
    }

    private fun photonUrl(brand: Brand, lat: Double, lon: Double, count: Int): String =
        "$photonEndpoint?q=${URLEncoder.encode(brand.photonQuery, "UTF-8")}" +
            "&lat=$lat&lon=$lon&limit=${maxOf(PHOTON_LIMIT, count)}" +
            // Several include filters are OR'ed by Photon.
            brand.amenities.joinToString("") { "&osm_tag=amenity:$it" }

    companion object {
        private const val TAG = "NearbyStations"
        private const val PHOTON_LIMIT = 30
        // Photon's own cap on results per request.
        private const val PHOTON_MAX_LIMIT = 50
        // A full piece is halved at most twice: 20 km pieces down to 5 km.
        private const val MAX_SPLITS = 2
        private const val NOMINATIM_RADIUS_METERS = 15_000.0

        internal fun buildQuery(brand: Brand, lat: Double, lon: Double, radius: Int): String {
            val around = "around:$radius,$lat,$lon"
            val filter = "[\"amenity\"~\"^(${brand.amenities.joinToString("|")})$\"]"
            // Most places carry a brand tag; some older entries only have the chain in the name.
            return """
                [out:json][timeout:25];
                (
                  nwr$filter["brand"~"${brand.overpassRegex}",i]($around);
                  nwr$filter["name"~"${brand.overpassRegex}",i]($around);
                );
                out center tags;
            """.trimIndent()
        }

        /** Parses an Overpass JSON response into places sorted by distance from the origin. */
        internal fun parse(
            json: String,
            originLat: Double,
            originLon: Double,
            brand: Brand = Brand.CIRCLE_K,
        ): List<Station> {
            val elements = JSONObject(json).optJSONArray("elements") ?: return emptyList()
            val stations = mutableListOf<Station>()
            for (i in 0 until elements.length()) {
                val el = elements.getJSONObject(i)
                // Nodes have lat/lon directly; ways/relations have a "center" from `out center`.
                val point = if (el.has("lat")) el else el.optJSONObject("center") ?: continue
                val lat = point.getDouble("lat")
                val lon = point.getDouble("lon")
                val tags = el.optJSONObject("tags") ?: JSONObject()
                stations += Station(
                    id = "${el.optString("type")}/${el.optLong("id")}",
                    name = tags.optString("name").ifBlank { brand.displayName },
                    address = formatAddress(
                        tags.optString("addr:street"),
                        tags.optString("addr:housenumber"),
                        tags.optString("addr:city"),
                    ),
                    latitude = lat,
                    longitude = lon,
                    distanceMeters = haversineMeters(originLat, originLon, lat, lon),
                    brand = brand,
                )
            }
            return stations.distinctBy { it.id }.sortedBy { it.distanceMeters }
        }

        /**
         * Parses a Photon GeoJSON response into places of [brand] sorted by distance.
         * Photon matches fuzzily, so results whose name doesn't match the brand are dropped.
         */
        internal fun parsePhoton(
            json: String,
            originLat: Double,
            originLon: Double,
            brand: Brand = Brand.CIRCLE_K,
        ): List<Station> {
            val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
            val stations = mutableListOf<Station>()
            for (i in 0 until features.length()) {
                val feature = features.getJSONObject(i)
                val props = feature.optJSONObject("properties") ?: continue
                val name = props.optString("name")
                if (!brand.nameMatch.containsMatchIn(name)) continue
                val coords = feature.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                if (coords.length() < 2) continue
                val lon = coords.getDouble(0) // GeoJSON order is [lon, lat]
                val lat = coords.getDouble(1)
                stations += Station(
                    id = "${photonOsmType(props.optString("osm_type"))}/${props.optLong("osm_id")}",
                    name = name,
                    address = formatAddress(
                        props.optString("street"),
                        props.optString("housenumber"),
                        props.optString("city"),
                    ),
                    latitude = lat,
                    longitude = lon,
                    distanceMeters = haversineMeters(originLat, originLon, lat, lon),
                    brand = brand,
                )
            }
            return stations.distinctBy { it.id }.sortedBy { it.distanceMeters }
        }

        internal fun photonOsmType(code: String): String = when (code) {
            "N" -> "node"
            "W" -> "way"
            "R" -> "relation"
            else -> "unknown"
        }

        /** Combines results from both sources, dropping duplicates by OSM id. */
        internal fun merge(a: List<Station>, b: List<Station>): List<Station> =
            (a + b).distinctBy { it.id }.sortedBy { it.distanceMeters }

        internal fun formatAddress(street: String, houseNumber: String, city: String): String? {
            val streetPart = listOf(street, houseNumber).filter { it.isNotBlank() }.joinToString(" ")
            return listOf(streetPart, city).filter { it.isNotBlank() }.joinToString(", ").ifBlank { null }
        }

        internal fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return 2 * r * asin(sqrt(a))
        }
    }
}

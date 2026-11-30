package com.example.nearestcirclek

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Finds Circle K fuel stations in OpenStreetMap data, with no API key.
 *
 * The primary source is the Photon geocoder (one fast request biased towards the car's
 * position). If Photon fails or finds too few stations, the public Overpass API is tried,
 * widening the radius until enough stations are found. Overpass is exact but its public
 * servers are often at capacity, so it is only the fallback.
 */
class StationRepository(
    private val photonEndpoint: String = "https://photon.komoot.io/api/",
    private val overpassEndpoints: List<String> = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    ),
    private val radiiMeters: List<Int> = listOf(10_000, 30_000, 80_000),
) {

    suspend fun nearest(latitude: Double, longitude: Double, count: Int = 3): List<Station> =
        withContext(Dispatchers.IO) {
            val fromPhoton = try {
                parsePhoton(get(photonUrl(latitude, longitude)), latitude, longitude)
            } catch (e: Exception) {
                Log.w(TAG, "Photon failed", e)
                null
            }
            if (fromPhoton != null && fromPhoton.size >= count) return@withContext fromPhoton.take(count)

            try {
                merge(fromPhoton.orEmpty(), nearestFromOverpass(latitude, longitude, count)).take(count)
            } catch (e: IOException) {
                // Overpass is down too; fall back to what Photon found, if anything.
                if (fromPhoton.isNullOrEmpty()) throw e
                Log.w(TAG, "Overpass failed; using ${fromPhoton.size} Photon result(s)", e)
                fromPhoton.take(count)
            }
        }

    private fun nearestFromOverpass(latitude: Double, longitude: Double, count: Int): List<Station> {
        var result = emptyList<Station>()
        for (radius in radiiMeters) {
            result = parse(fetchOverpass(buildQuery(latitude, longitude, radius)), latitude, longitude)
            if (result.size >= count) break
        }
        return result
    }

    private fun fetchOverpass(query: String): String {
        var lastError: IOException? = null
        for (endpoint in overpassEndpoints) {
            try {
                return post(endpoint, "data=${URLEncoder.encode(query, "UTF-8")}")
            } catch (e: IOException) {
                Log.w(TAG, "Overpass $endpoint failed: $e")
                lastError = e
            }
        }
        throw lastError ?: IOException("No Overpass endpoints configured")
    }

    private fun photonUrl(lat: Double, lon: Double): String =
        "$photonEndpoint?q=${URLEncoder.encode("circle k", "UTF-8")}" +
            "&lat=$lat&lon=$lon&limit=$PHOTON_LIMIT&osm_tag=amenity:fuel"

    private fun get(url: String): String = request(url) { it.requestMethod = "GET" }

    private fun post(url: String, body: String): String = request(url) { conn ->
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write(body.toByteArray()) }
    }

    private fun request(url: String, configure: (HttpURLConnection) -> Unit): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", USER_AGENT)
            configure(conn)
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode} from $url")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val TAG = "NearbyStations"
        private const val USER_AGENT = "NearestCircleK-AAOS/0.1"
        private const val PHOTON_LIMIT = 30

        internal fun buildQuery(lat: Double, lon: Double, radius: Int): String {
            val around = "around:$radius,$lat,$lon"
            // Most stations carry brand=Circle K; some older entries only have it in the name.
            return """
                [out:json][timeout:25];
                (
                  nwr["amenity"="fuel"]["brand"~"circle k",i]($around);
                  nwr["amenity"="fuel"]["name"~"circle k",i]($around);
                );
                out center tags;
            """.trimIndent()
        }

        /** Parses an Overpass JSON response into stations sorted by distance from the origin. */
        internal fun parse(json: String, originLat: Double, originLon: Double): List<Station> {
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
                    name = tags.optString("name").ifBlank { "Circle K" },
                    address = formatAddress(
                        tags.optString("addr:street"),
                        tags.optString("addr:housenumber"),
                        tags.optString("addr:city"),
                    ),
                    latitude = lat,
                    longitude = lon,
                    distanceMeters = haversineMeters(originLat, originLon, lat, lon),
                )
            }
            return stations.distinctBy { it.id }.sortedBy { it.distanceMeters }
        }

        /**
         * Parses a Photon GeoJSON response into Circle K stations sorted by distance.
         * Photon matches fuzzily, so results whose name doesn't contain "Circle K" are dropped.
         */
        internal fun parsePhoton(json: String, originLat: Double, originLon: Double): List<Station> {
            val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
            val stations = mutableListOf<Station>()
            for (i in 0 until features.length()) {
                val feature = features.getJSONObject(i)
                val props = feature.optJSONObject("properties") ?: continue
                val name = props.optString("name")
                if (!name.contains("circle k", ignoreCase = true)) continue
                val coords = feature.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                if (coords.length() < 2) continue
                val lon = coords.getDouble(0) // GeoJSON order is [lon, lat]
                val lat = coords.getDouble(1)
                val type = when (props.optString("osm_type")) {
                    "N" -> "node"
                    "W" -> "way"
                    "R" -> "relation"
                    else -> "unknown"
                }
                stations += Station(
                    id = "$type/${props.optLong("osm_id")}",
                    name = name,
                    address = formatAddress(
                        props.optString("street"),
                        props.optString("housenumber"),
                        props.optString("city"),
                    ),
                    latitude = lat,
                    longitude = lon,
                    distanceMeters = haversineMeters(originLat, originLon, lat, lon),
                )
            }
            return stations.distinctBy { it.id }.sortedBy { it.distanceMeters }
        }

        /** Combines results from both sources, dropping duplicates by OSM id. */
        internal fun merge(a: List<Station>, b: List<Station>): List<Station> =
            (a + b).distinctBy { it.id }.sortedBy { it.distanceMeters }

        private fun formatAddress(street: String, houseNumber: String, city: String): String? {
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

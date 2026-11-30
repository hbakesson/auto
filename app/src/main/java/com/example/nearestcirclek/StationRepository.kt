package com.example.nearestcirclek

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
 * Finds Circle K fuel stations using OpenStreetMap data via the public Overpass API
 * (no API key). Searches progressively wider radii until enough stations are found.
 */
class StationRepository(
    // The public Overpass servers are often at capacity; try each in turn.
    private val endpoints: List<String> = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    ),
    private val radiiMeters: List<Int> = listOf(10_000, 30_000, 80_000),
) {

    suspend fun nearest(latitude: Double, longitude: Double, count: Int = 3): List<Station> =
        withContext(Dispatchers.IO) {
            var result = emptyList<Station>()
            for (radius in radiiMeters) {
                result = parse(fetch(buildQuery(latitude, longitude, radius)), latitude, longitude)
                if (result.size >= count) break
            }
            result.take(count)
        }

    private fun fetch(query: String): String {
        var lastError: IOException? = null
        for (endpoint in endpoints) {
            try {
                return fetchFrom(endpoint, query)
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError ?: IOException("No Overpass endpoints configured")
    }

    private fun fetchFrom(endpoint: String, query: String): String {
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "NearestCircleK-AAOS/0.1")
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.outputStream.use { it.write("data=${URLEncoder.encode(query, "UTF-8")}".toByteArray()) }
            if (conn.responseCode !in 200..299) throw IOException("Overpass HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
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
                    address = formatAddress(tags),
                    latitude = lat,
                    longitude = lon,
                    distanceMeters = haversineMeters(originLat, originLon, lat, lon),
                )
            }
            return stations.distinctBy { it.id }.sortedBy { it.distanceMeters }
        }

        private fun formatAddress(tags: JSONObject): String? {
            val street = listOf(tags.optString("addr:street"), tags.optString("addr:housenumber"))
                .filter { it.isNotBlank() }.joinToString(" ")
            return listOf(street, tags.optString("addr:city"))
                .filter { it.isNotBlank() }.joinToString(", ").ifBlank { null }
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

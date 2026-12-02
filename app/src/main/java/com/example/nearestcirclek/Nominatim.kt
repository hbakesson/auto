package com.example.nearestcirclek

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.cos

/**
 * OpenStreetMap's own geocoder, used only as a fallback when Photon is unreachable.
 *
 * Its usage policy allows at most one request per second (enforced in [Http]) and forbids
 * search-as-you-type, so destination search only falls back to it on an explicit submit.
 * Blocking calls; use from Dispatchers.IO.
 */
class Nominatim(private val endpoint: String = "https://nominatim.openstreetmap.org/search") {

    /** A lat/lon box, as used for Nominatim's `viewbox`. */
    data class Box(val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double)

    /** Places of [brand] inside [box], sorted by straight-line distance from the origin. */
    fun places(brand: Brand, box: Box, originLat: Double, originLon: Double): List<Station> {
        val url = "$endpoint?format=jsonv2&addressdetails=1&limit=$LIMIT&bounded=1" +
            "&q=${URLEncoder.encode(brand.displayName, "UTF-8")}" +
            "&viewbox=${box.minLon},${box.maxLat},${box.maxLon},${box.minLat}"
        return parsePlaces(Http.get(url), originLat, originLon, brand)
    }

    /** Free-text destination search, preferring results near the bias point if given. */
    fun destinations(query: String, biasLat: Double?, biasLon: Double?): List<Destination> {
        // An unbounded viewbox only ranks nearby results higher; it doesn't exclude others.
        val bias = if (biasLat != null && biasLon != null) {
            val b = around(biasLat, biasLon, DESTINATION_BIAS_METERS)
            "&viewbox=${b.minLon},${b.maxLat},${b.maxLon},${b.minLat}"
        } else {
            ""
        }
        val url = "$endpoint?format=jsonv2&addressdetails=1&limit=6" +
            "&q=${URLEncoder.encode(query, "UTF-8")}$bias"
        return parseDestinations(Http.get(url))
    }

    companion object {
        private const val LIMIT = 40
        private const val DESTINATION_BIAS_METERS = 100_000.0

        /** A square box of half-width [radiusMeters] around a point. */
        fun around(lat: Double, lon: Double, radiusMeters: Double): Box {
            val dLat = Math.toDegrees(radiusMeters / 6_371_000.0)
            val dLon = dLat / cos(Math.toRadians(lat))
            return Box(lat - dLat, lon - dLon, lat + dLat, lon + dLon)
        }

        internal fun parsePlaces(json: String, originLat: Double, originLon: Double, brand: Brand): List<Station> {
            val results = JSONArray(json)
            val stations = mutableListOf<Station>()
            for (i in 0 until results.length()) {
                val r = results.getJSONObject(i)
                // Nominatim matches any object with the name; keep only the chain's amenity.
                if (r.optString("category") != "amenity" || r.optString("type") !in brand.amenities) continue
                val name = r.optString("name")
                if (!brand.nameMatch.containsMatchIn(name)) continue
                val lat = r.optString("lat").toDoubleOrNull() ?: continue
                val lon = r.optString("lon").toDoubleOrNull() ?: continue
                val address = r.optJSONObject("address") ?: JSONObject()
                stations += Station(
                    id = "${r.optString("osm_type")}/${r.optLong("osm_id")}",
                    name = name,
                    address = StationRepository.formatAddress(
                        address.optString("road"),
                        address.optString("house_number"),
                        city(address),
                    ),
                    latitude = lat,
                    longitude = lon,
                    distanceMeters = StationRepository.haversineMeters(originLat, originLon, lat, lon),
                    brand = brand,
                )
            }
            return stations.distinctBy { it.id }.sortedBy { it.distanceMeters }
        }

        internal fun parseDestinations(json: String): List<Destination> {
            val results = JSONArray(json)
            val destinations = mutableListOf<Destination>()
            for (i in 0 until results.length()) {
                val r = results.getJSONObject(i)
                val lat = r.optString("lat").toDoubleOrNull() ?: continue
                val lon = r.optString("lon").toDoubleOrNull() ?: continue
                val address = r.optJSONObject("address") ?: JSONObject()
                val street = StationRepository.formatAddress(
                    address.optString("road"), address.optString("house_number"), "",
                )
                val name = r.optString("name").takeIf { it.isNotBlank() } ?: street ?: continue
                val description = listOf(
                    street.takeIf { it != name },
                    city(address).takeIf { it.isNotBlank() && it != name },
                    address.optString("country").takeIf { it.isNotBlank() },
                ).filterNotNull().joinToString(", ").ifBlank { null }
                destinations += Destination(name, description, lat, lon)
            }
            return destinations.distinctBy { listOf(it.name, it.description) }
        }

        /** Nominatim puts the locality under different keys depending on its size. */
        private fun city(address: JSONObject): String =
            listOf("city", "town", "village", "hamlet", "municipality")
                .map { address.optString(it) }
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
    }
}

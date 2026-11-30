package com.example.nearestcirclek

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

/** Free-text place search (addresses, towns, landmarks) through the Photon geocoder. */
class DestinationSearch(
    private val endpoint: String = "https://photon.komoot.io/api/",
    private val nominatim: Nominatim = Nominatim(),
) {

    /**
     * Results are biased towards the given point, typically the car's position.
     *
     * @param allowFallback whether to ask [Nominatim] if Photon is unreachable. Pass true only
     *   for an explicit submit: Nominatim's usage policy forbids search-as-you-type.
     */
    suspend fun search(query: String, biasLat: Double?, biasLon: Double?, allowFallback: Boolean): List<Destination> =
        withContext(Dispatchers.IO) {
            val bias = if (biasLat != null && biasLon != null) "&lat=$biasLat&lon=$biasLon" else ""
            val url = "$endpoint?q=${URLEncoder.encode(query, "UTF-8")}&limit=$LIMIT$bias"
            try {
                parse(Http.get(url))
            } catch (e: Exception) {
                if (!allowFallback) throw e
                Log.w(TAG, "Photon failed for destination search; trying Nominatim", e)
                nominatim.destinations(query, biasLat, biasLon)
            }
        }

    companion object {
        private const val TAG = "NearbyStations"
        private const val LIMIT = 6

        internal fun parse(json: String): List<Destination> {
            val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
            val results = mutableListOf<Destination>()
            for (i in 0 until features.length()) {
                val feature = features.getJSONObject(i)
                val props = feature.optJSONObject("properties") ?: continue
                val coords = feature.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                if (coords.length() < 2) continue
                val street = StationRepository.formatAddress(
                    props.optString("street"), props.optString("housenumber"), "",
                )
                val name = props.optString("name").takeIf { it.isNotBlank() } ?: street ?: continue
                val description = listOf(
                    street.takeIf { it != name },
                    props.optString("city").takeIf { it.isNotBlank() && it != name },
                    props.optString("country").takeIf { it.isNotBlank() },
                ).filterNotNull().joinToString(", ").ifBlank { null }
                results += Destination(name, description, latitude = coords.getDouble(1), longitude = coords.getDouble(0))
            }
            // Photon can return the same place as several OSM objects (e.g. node and area).
            return results.distinctBy { listOf(it.name, it.description) }
        }
    }
}

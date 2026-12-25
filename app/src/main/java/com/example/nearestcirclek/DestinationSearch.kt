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
     * Places anywhere in Sweden, with no preference for places near the car. Falls back to
     * [Nominatim] if Photon is unreachable. Call only for an explicit submit, never while the
     * driver types: Nominatim's usage policy forbids search-as-you-type.
     */
    suspend fun search(query: String): List<Destination> =
        withContext(Dispatchers.IO) {
            // The bbox keeps Photon to Sweden (and border strips of its neighbours, which the
            // country filter in parse drops).
            val url = "$endpoint?q=${URLEncoder.encode(query, "UTF-8")}&limit=$LIMIT&bbox=$SWEDEN_BBOX"
            try {
                parse(Http.get(url), onlyCountry = COUNTRY)
            } catch (e: Exception) {
                Log.w(TAG, "Photon failed for destination search; trying Nominatim", e)
                nominatim.destinations(query)
            }
        }

    companion object {
        private const val TAG = "NearbyStations"
        private const val LIMIT = 8
        private const val COUNTRY = "SE"

        // minLon,minLat,maxLon,maxLat around Sweden.
        private const val SWEDEN_BBOX = "10.5,55.0,24.2,69.1"

        /** [onlyCountry] drops results with another ISO country code (results without one stay). */
        internal fun parse(json: String, onlyCountry: String? = null): List<Destination> {
            val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
            val results = mutableListOf<Destination>()
            for (i in 0 until features.length()) {
                val feature = features.getJSONObject(i)
                val props = feature.optJSONObject("properties") ?: continue
                val country = props.optString("countrycode")
                if (onlyCountry != null && country.isNotBlank() && !country.equals(onlyCountry, ignoreCase = true)) continue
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

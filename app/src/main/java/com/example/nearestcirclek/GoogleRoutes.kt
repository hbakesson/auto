package com.example.nearestcirclek

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest

/**
 * Driving routes from Google's Routes API, with the key from `local.properties`
 * (`GOOGLE_MAPS_API_KEY`, built into [BuildConfig]). The key can be restricted to this app:
 * every request sends the package name and signing certificate Google checks for that.
 */
class GoogleRoutes(private val context: Context, private val apiKey: String = BuildConfig.GOOGLE_MAPS_API_KEY) {

    val available get() = apiKey.isNotBlank()

    /** The driving route between two points, using current traffic. */
    suspend fun route(from: LatLon, to: LatLon): RouteRepository.Path = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("origin", waypoint(from))
            .put("destination", waypoint(to))
            .put("travelMode", "DRIVE")
            .put("routingPreference", "TRAFFIC_AWARE")
        parseRoute(
            Http.postJson(
                "$BASE/directions/v2:computeRoutes", body.toString(),
                headers("routes.distanceMeters,routes.duration,routes.polyline.encodedPolyline"),
            ),
        )
    }

    /** Driving distance and time from [origin] to each place, in order; null where Google found none. */
    suspend fun fromOrigin(origin: LatLon, places: List<LatLon>): List<RouteRepository.Route?> =
        withContext(Dispatchers.IO) {
            if (places.isEmpty()) return@withContext emptyList()
            val body = JSONObject()
                .put("origins", JSONArray().put(JSONObject().put("waypoint", waypoint(origin))))
                .put("destinations", JSONArray().apply { places.forEach { put(JSONObject().put("waypoint", waypoint(it))) } })
                .put("travelMode", "DRIVE")
                .put("routingPreference", "TRAFFIC_AWARE")
            parseMatrix(
                Http.postJson(
                    "$BASE/distanceMatrix/v2:computeRouteMatrix", body.toString(),
                    headers("destinationIndex,distanceMeters,duration,condition"),
                ),
                places.size,
            )
        }

    private fun headers(fieldMask: String) = mapOf(
        "X-Goog-Api-Key" to apiKey,
        "X-Goog-FieldMask" to fieldMask,
        "X-Android-Package" to context.packageName,
        "X-Android-Cert" to signingCertSha1(),
    )

    /** SHA-1 of the app's signing certificate, as hex without colons (Google's key restriction). */
    private fun signingCertSha1(): String = runCatching {
        val cert = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            .signingInfo?.apkContentsSigners?.firstOrNull()
            ?: return@runCatching ""
        MessageDigest.getInstance("SHA-1").digest(cert.toByteArray()).joinToString("") { "%02X".format(it) }
    }.getOrDefault("")

    private fun waypoint(p: LatLon) = JSONObject().put(
        "location",
        JSONObject().put("latLng", JSONObject().put("latitude", p.lat).put("longitude", p.lon)),
    )

    companion object {
        private const val BASE = "https://routes.googleapis.com"

        internal fun parseRoute(json: String): RouteRepository.Path {
            val route = JSONObject(json).optJSONArray("routes")?.optJSONObject(0)
                ?: throw IOException("Google found no route")
            val encoded = route.optJSONObject("polyline")?.optString("encodedPolyline").orEmpty()
            val points = decodePolyline(encoded)
            if (points.size < 2) throw IOException("Google route has no line")
            return RouteRepository.Path(points, route.optDouble("distanceMeters", 0.0), seconds(route.optString("duration")))
        }

        /** The matrix answer is a JSON array of elements, one per destination, in any order. */
        internal fun parseMatrix(json: String, count: Int): List<RouteRepository.Route?> {
            val result = arrayOfNulls<RouteRepository.Route>(count)
            val elements = JSONArray(json)
            for (i in 0 until elements.length()) {
                val e = elements.getJSONObject(i)
                val index = e.optInt("destinationIndex", -1)
                if (index !in 0 until count || e.optString("condition") != "ROUTE_EXISTS") continue
                result[index] = RouteRepository.Route(e.optDouble("distanceMeters", 0.0), seconds(e.optString("duration")))
            }
            return result.toList()
        }

        /** Google writes durations as "123s". */
        internal fun seconds(duration: String): Double = duration.removeSuffix("s").toDoubleOrNull() ?: 0.0

        /** Decodes Google's encoded polyline format (precision 5). */
        internal fun decodePolyline(encoded: String): List<LatLon> {
            val points = mutableListOf<LatLon>()
            var index = 0
            var lat = 0
            var lon = 0
            fun next(): Int {
                var result = 0
                var shift = 0
                var b: Int
                do {
                    b = encoded[index++].code - 63
                    result = result or ((b and 0x1f) shl shift)
                    shift += 5
                } while (b >= 0x20)
                return if (result and 1 != 0) (result shr 1).inv() else result shr 1
            }
            while (index < encoded.length) {
                lat += next()
                lon += next()
                points += LatLon(lat / 1e5, lon / 1e5)
            }
            return points
        }
    }
}

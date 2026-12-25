package com.example.nearestcirclek

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore

/** Minimal blocking HTTP helpers shared by the repositories. Call from Dispatchers.IO. */
internal object Http {
    private const val USER_AGENT = "NearestCircleK-AAOS/0.2"

    /**
     * At most this many requests in flight per host. The free services (Photon, OSRM,
     * Overpass) block clients that burst; a route search alone can queue 20+ requests.
     */
    private const val MAX_PER_HOST = 2

    /** Hosts whose usage policy also requires a minimum gap between requests. */
    private val minIntervalMs = mapOf("nominatim.openstreetmap.org" to 1_100L)

    private val hostLimits = ConcurrentHashMap<String, Semaphore>()
    private val lastStart = ConcurrentHashMap<String, Long>()

    fun get(url: String): String = request(url) { it.requestMethod = "GET" }

    fun post(url: String, formBody: String): String = request(url) { conn ->
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write(formBody.toByteArray()) }
    }

    fun postJson(url: String, json: String, headers: Map<String, String>): String = request(url) { conn ->
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        headers.forEach { (name, value) -> conn.setRequestProperty(name, value) }
        conn.outputStream.use { it.write(json.toByteArray()) }
    }

    private fun request(url: String, configure: (HttpURLConnection) -> Unit): String {
        val parsed = URL(url)
        val host = parsed.host
        val interval = minIntervalMs[host]
        // Rate-limited hosts get one request at a time, spaced by the interval.
        val limit = hostLimits.getOrPut(host) { Semaphore(if (interval != null) 1 else MAX_PER_HOST, true) }
        limit.acquire()
        try {
            if (interval != null) {
                val wait = (lastStart[host] ?: 0L) + interval - System.currentTimeMillis()
                if (wait > 0) Thread.sleep(wait)
                lastStart[host] = System.currentTimeMillis()
            }
            val conn = parsed.openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 8_000
                conn.readTimeout = 15_000
                conn.setRequestProperty("User-Agent", USER_AGENT)
                configure(conn)
                if (conn.responseCode !in 200..299) {
                    // The body says why (e.g. Google's "API key not valid"); keep it short.
                    val reason = conn.errorStream?.bufferedReader()?.use { it.readText() }?.take(300).orEmpty()
                    throw IOException("HTTP ${conn.responseCode} from ${parsed.host}${parsed.path}: $reason")
                }
                return conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }
        } finally {
            limit.release()
        }
    }
}

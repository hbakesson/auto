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
    private val hostLimits = ConcurrentHashMap<String, Semaphore>()

    fun get(url: String): String = request(url) { it.requestMethod = "GET" }

    fun post(url: String, formBody: String): String = request(url) { conn ->
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write(formBody.toByteArray()) }
    }

    private fun request(url: String, configure: (HttpURLConnection) -> Unit): String {
        val parsed = URL(url)
        val limit = hostLimits.getOrPut(parsed.host) { Semaphore(MAX_PER_HOST, true) }
        limit.acquire()
        try {
            val conn = parsed.openConnection() as HttpURLConnection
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
        } finally {
            limit.release()
        }
    }
}

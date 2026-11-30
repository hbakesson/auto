package com.example.nearestcirclek

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Minimal blocking HTTP helpers shared by the repositories. Call from Dispatchers.IO. */
internal object Http {
    private const val USER_AGENT = "NearestCircleK-AAOS/0.2"

    fun get(url: String): String = request(url) { it.requestMethod = "GET" }

    fun post(url: String, formBody: String): String = request(url) { conn ->
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write(formBody.toByteArray()) }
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
}

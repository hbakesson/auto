package com.example.nearestcirclek

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

/**
 * Geometry for "along the way" searches: the strip of land either side of the driving route
 * from the car to the destination. Pure functions, unit tested on the JVM.
 */
object Corridor {
    /**
     * Default for how far from the route a place may be (straight line) to count as along
     * the way. The driver can change it; see [Settings.maxDetourKm].
     */
    const val DEFAULT_WIDTH_METERS = Settings.DEFAULT_MAX_DETOUR_KM * 1_000.0

    /** Route length covered by one place search; long routes are split into pieces. */
    private const val SEGMENT_METERS = 20_000.0
    // Each piece is one Photon request per chain; keep the total modest (see Http.MAX_PER_HOST).
    private const val MAX_SEGMENTS = 6

    private const val EARTH_RADIUS = 6_371_000.0

    /** A piece of the route: its bounding box padded by the corridor width, and its centre. */
    data class Segment(
        val minLat: Double,
        val minLon: Double,
        val maxLat: Double,
        val maxLon: Double,
    ) {
        val midLat get() = (minLat + maxLat) / 2
        val midLon get() = (minLon + maxLon) / 2
    }

    fun lengthMeters(line: List<LatLon>): Double =
        line.zipWithNext { a, b -> StationRepository.haversineMeters(a.lat, a.lon, b.lat, b.lon) }.sum()

    /** How many pieces to search a route of this length in. */
    fun segmentCount(line: List<LatLon>): Int =
        ceil(lengthMeters(line) / SEGMENT_METERS).toInt().coerceIn(1, MAX_SEGMENTS)

    /**
     * Splits [line] into [count] pieces of roughly equal length, each as a bounding box
     * padded by [padMeters] so places just beside the road at a piece's edge are included.
     */
    fun segments(line: List<LatLon>, count: Int, padMeters: Double = DEFAULT_WIDTH_METERS): List<Segment> {
        require(line.isNotEmpty())
        val total = lengthMeters(line)
        val chunks = List(count) { mutableListOf<LatLon>() }
        var travelled = 0.0
        line.forEachIndexed { i, point ->
            if (i > 0) {
                val prev = line[i - 1]
                travelled += StationRepository.haversineMeters(prev.lat, prev.lon, point.lat, point.lon)
            }
            val index = if (total == 0.0) 0 else ((travelled / total) * count).toInt().coerceIn(0, count - 1)
            // Start each piece with the previous point so the pieces join up without gaps.
            if (chunks[index].isEmpty() && i > 0) chunks[index] += line[i - 1]
            chunks[index] += point
        }
        return chunks.filter { it.isNotEmpty() }.map { chunk ->
            val minLat = chunk.minOf { it.lat }
            val maxLat = chunk.maxOf { it.lat }
            val latPad = Math.toDegrees(padMeters / EARTH_RADIUS)
            val lonPad = latPad / cos(Math.toRadians((minLat + maxLat) / 2))
            Segment(
                minLat = minLat - latPad,
                minLon = chunk.minOf { it.lon } - lonPad,
                maxLat = maxLat + latPad,
                maxLon = chunk.maxOf { it.lon } + lonPad,
            )
        }
    }

    /** Shortest straight-line distance from a point to the polyline, in metres. */
    fun distanceToLineMeters(lat: Double, lon: Double, line: List<LatLon>): Double {
        if (line.size == 1) return StationRepository.haversineMeters(lat, lon, line[0].lat, line[0].lon)
        // Project onto a flat plane around the point; accurate enough at corridor scale.
        val kx = Math.toRadians(1.0) * EARTH_RADIUS * cos(Math.toRadians(lat))
        val ky = Math.toRadians(1.0) * EARTH_RADIUS
        return line.zipWithNext { a, b ->
            val ax = (a.lon - lon) * kx
            val ay = (a.lat - lat) * ky
            val bx = (b.lon - lon) * kx
            val by = (b.lat - lat) * ky
            val dx = bx - ax
            val dy = by - ay
            val lengthSq = dx * dx + dy * dy
            val t = if (lengthSq == 0.0) 0.0 else (-(ax * dx + ay * dy) / lengthSq).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            sqrt(px * px + py * py)
        }.min()
    }
}

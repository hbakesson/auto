package com.example.nearestcirclek

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlongRouteTest {

    // A straight east-west road through Stockholm, about 11.4 km long.
    private val road = listOf(LatLon(59.33, 18.00), LatLon(59.33, 18.10), LatLon(59.33, 18.20))

    @Test
    fun distanceToLine_measuresPerpendicularAndEndDistance() {
        // 0.01° north of the road is ~1.11 km.
        assertEquals(1_112.0, Corridor.distanceToLineMeters(59.34, 18.05, road), 10.0)
        // Beyond the east end, distance is to the end point.
        val pastEnd = StationRepository.haversineMeters(59.33, 18.21, 59.33, 18.20)
        assertEquals(pastEnd, Corridor.distanceToLineMeters(59.33, 18.21, road), 5.0)
        assertEquals(0.0, Corridor.distanceToLineMeters(59.33, 18.15, road), 1.0)
    }

    @Test
    fun segments_coverWholeRouteWithPadding() {
        val segments = Corridor.segments(road, count = 2, padMeters = 2_000.0)
        assertEquals(2, segments.size)
        // Every road point lies inside some padded segment.
        for (p in road) {
            assertTrue(segments.any { p.lat in it.minLat..it.maxLat && p.lon in it.minLon..it.maxLon })
        }
        // Padding of 2 km is ~0.018° of latitude.
        assertEquals(59.33 - 0.018, segments[0].minLat, 0.001)
        // The pieces join up: the second starts where the first ends.
        assertTrue(segments[1].minLon <= 18.10)
    }

    @Test
    fun segmentCount_isClamped() {
        assertEquals(1, Corridor.segmentCount(road))
        val long = List(50) { LatLon(55.0 + it * 0.2, 13.0) } // ~1 100 km
        assertEquals(6, Corridor.segmentCount(long))
    }

    @Test
    fun parsePath_readsGeometryAsLatLon() {
        val json = """{"code":"Ok","routes":[{"distance":70233.8,"duration":3814.1,
            "geometry":{"coordinates":[[18.07,59.33],[17.64,59.86]]}}]}"""
        val path = RouteRepository.parsePath(json)
        assertEquals(listOf(LatLon(59.33, 18.07), LatLon(59.86, 17.64)), path.points)
        assertEquals(3814.1, path.seconds, 1e-9)
    }

    @Test
    fun parseVia_computesDetourAndClampsAtZero() {
        // Rows: car, place A, place B. Columns: destination, place A, place B.
        val json = """{"code":"Ok",
            "durations":[[3600,600,1200],[3100,0,0],[2390,0,0]],
            "distances":[[70000,9000,15000],[0,0,0],[0,0,0]]}"""
        val via = RouteRepository.parseVia(json, 2)
        assertEquals(100.0, via[0]!!.detourSeconds, 1e-9) // 600 + 3100 - 3600
        assertEquals(9000.0, via[0]!!.toPlace.meters, 1e-9)
        assertEquals(0.0, via[1]!!.detourSeconds, 1e-9) // 1200 + 2390 - 3600 = -10, clamped
    }

    @Test
    fun parseVia_nullWhenUnreachable() {
        val json = """{"code":"Ok","durations":[[3600,null],[null,0]],"distances":[[70000,null],[0,0]]}"""
        assertNull(RouteRepository.parseVia(json, 1)[0])
    }
}

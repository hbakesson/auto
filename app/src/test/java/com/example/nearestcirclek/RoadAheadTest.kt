package com.example.nearestcirclek

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadAheadTest {

    @Test
    fun project_movesAlongTheHeading() {
        val start = LatLon(59.33, 18.0)
        val north = RouteRepository.project(start, 0.0, 10_000.0)
        assertEquals(10_000.0, StationRepository.haversineMeters(start.lat, start.lon, north.lat, north.lon), 1.0)
        assertEquals(18.0, north.lon, 1e-9)
        assertTrue(RouteRepository.project(start, 90.0, 10_000.0).lon > 18.0)
    }

    private fun step(ref: String, name: String, meters: Double, vararg lonLat: Pair<Double, Double>): String {
        val coords = lonLat.joinToString(",") { "[${it.first},${it.second}]" }
        return """{"ref":"$ref","name":"$name","distance":$meters,"duration":${meters / 20},""" +
            """"geometry":{"coordinates":[$coords]}}"""
    }

    private fun route(vararg steps: String) =
        """{"code":"Ok","routes":[{"legs":[{"steps":[${steps.joinToString(",")}]}]}]}"""

    @Test
    fun parseRoadAhead_keepsTheStartingRoadPastShortConnectors() {
        val road = RouteRepository.parseRoadAhead(
            route(
                step("", "Uppfart", 100.0, 18.000 to 59.33, 18.002 to 59.33),
                step("E 4;E 20", "", 5_000.0, 18.002 to 59.33, 18.05 to 59.33, 18.09 to 59.33),
                step("", "Rondell", 200.0, 18.09 to 59.33, 18.093 to 59.33),
                step("E 4", "", 4_000.0, 18.093 to 59.33, 18.16 to 59.33),
                step("73", "", 6_000.0, 18.16 to 59.33, 18.27 to 59.33),
            ),
        )
        assertEquals("E 4", road.ref)
        assertEquals(9_300.0, road.path.meters, 1e-9) // stops before road 73
        assertEquals(LatLon(59.33, 18.16), road.path.points.last())
    }

    @Test
    fun parseRoadAhead_usesTheWholeRouteWhenTheRoadIsShort() {
        val road = RouteRepository.parseRoadAhead(
            route(
                step("", "Storgatan", 1_000.0, 18.00 to 59.33, 18.02 to 59.33),
                step("40", "", 8_000.0, 18.02 to 59.33, 18.15 to 59.33),
            ),
        )
        assertEquals("Storgatan", road.name)
        assertNull(road.ref)
        assertEquals(9_000.0, road.path.meters, 1e-9)
    }

    @Test
    fun roadLabel_showsTheSignpostedNumber() {
        assertEquals("E4", ModeScreen.roadLabel("E 4", null))
        assertEquals("40", ModeScreen.roadLabel("40", "Kungsgatan"))
        assertEquals("Kungsgatan", ModeScreen.roadLabel(null, "Kungsgatan"))
        assertNull(ModeScreen.roadLabel(" ", ""))
    }
}

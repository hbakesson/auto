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
    fun parseRoadAhead_keepsTheStartingRoadPastConnectorsUpToTheMaxDetour() {
        val road = RouteRepository.parseRoadAhead(
            route(
                step("", "Uppfart", 100.0, 18.000 to 59.33, 18.002 to 59.33),
                step("E 4;E 20", "", 5_000.0, 18.002 to 59.33, 18.05 to 59.33, 18.09 to 59.33),
                step("", "Rondell", 200.0, 18.09 to 59.33, 18.093 to 59.33),
                step("", "Avfart", 2_500.0, 18.093 to 59.33, 18.13 to 59.33), // within 3 km
                step("E 4", "", 4_000.0, 18.13 to 59.33, 18.20 to 59.33),
                step("", "Ramp", 1_000.0, 18.20 to 59.33, 18.22 to 59.33), // after the road's last stretch
                step("73", "", 6_000.0, 18.22 to 59.33, 18.33 to 59.33),
            ),
            connectorMeters = 3_000.0,
        )
        assertEquals("E 4", road.ref)
        assertEquals(11_800.0, road.path.meters, 1e-9) // stops where E4 ends, before the ramp to 73
        assertEquals(LatLon(59.33, 18.20), road.path.points.last())
    }

    @Test
    fun parseRoadAhead_endsWhereTheRoadChanges() {
        val road = RouteRepository.parseRoadAhead(
            route(
                step("", "Storgatan", 1_000.0, 18.00 to 59.33, 18.02 to 59.33),
                step("40", "", 8_000.0, 18.02 to 59.33, 18.15 to 59.33),
            ),
            connectorMeters = 3_000.0,
        )
        assertEquals("Storgatan", road.name)
        assertNull(road.ref)
        assertEquals(1_000.0, road.path.meters, 1e-9) // no fallback to the whole route
    }

    @Test
    fun prefix_cutsTheRouteAfterTheGivenLength() {
        // About 5.7 km between points along the parallel.
        val line = listOf(LatLon(59.33, 18.0), LatLon(59.33, 18.1), LatLon(59.33, 18.2), LatLon(59.33, 18.3))
        assertEquals(line.take(3), Corridor.prefix(line, 8_000.0))
        assertEquals(line, Corridor.prefix(line, 100_000.0))
    }

    @Test
    fun progress_isZeroBehindTheStartAndGrowsAlongTheRoute() {
        // A road heading east from the car at 18.0.
        val line = listOf(LatLon(59.33, 18.0), LatLon(59.33, 18.1), LatLon(59.33, 18.2))
        assertEquals(0.0, Corridor.locate(59.33, 17.95, line).progressMeters, 1e-9) // behind
        assertEquals(0.0, Corridor.locate(59.30, 17.99, line).progressMeters, 1e-9) // beside and back
        val near = Corridor.locate(59.34, 18.05, line).progressMeters
        val far = Corridor.locate(59.32, 18.15, line).progressMeters
        assertEquals(2_840.0, near, 30.0) // half of the first 5.7 km piece
        assertTrue(far > near)
    }

    @Test
    fun destinationParse_dropsOtherCountries() {
        val json = """{"features":[
            {"properties":{"name":"Halden","countrycode":"NO"},"geometry":{"coordinates":[11.39,59.12]}},
            {"properties":{"name":"Strömstad","countrycode":"SE"},"geometry":{"coordinates":[11.17,58.94]}}]}"""
        assertEquals(listOf("Strömstad"), DestinationSearch.parse(json, onlyCountry = "SE").map { it.name })
        assertEquals(2, DestinationSearch.parse(json).size)
    }

    @Test
    fun roadLabel_showsTheSignpostedNumber() {
        assertEquals("E4", ModeScreen.roadLabel("E 4", null))
        assertEquals("40", ModeScreen.roadLabel("40", "Kungsgatan"))
        assertEquals("Kungsgatan", ModeScreen.roadLabel(null, "Kungsgatan"))
        assertNull(ModeScreen.roadLabel(" ", ""))
    }
}

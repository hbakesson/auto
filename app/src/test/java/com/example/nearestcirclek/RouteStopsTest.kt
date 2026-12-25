package com.example.nearestcirclek

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteStopsTest {

    // A road heading east from the car (18.0) for about 34 km; 0.1° of longitude ≈ 5.7 km.
    private val route = (0..6).map { LatLon(59.33, 18.0 + it * 0.1) }

    private fun station(id: String, lat: Double, lon: Double, brand: Brand = Brand.CIRCLE_K) =
        Station(id, id, null, lat, lon, distanceMeters = 0.0, brand = brand)

    @Test
    fun pick_firstThreePrimaryInRouteOrderThenFirstOther() {
        val primary = listOf(
            station("far", 59.33, 18.55),
            station("first", 59.331, 18.05),
            station("third", 59.329, 18.35),
            station("second", 59.33, 18.2),
        )
        val others = listOf(
            station("okq8-late", 59.33, 18.4, Brand.OKQ8),
            station("preem-early", 59.332, 18.1, Brand.PREEM),
        )
        val stops = RouteStops.pick(route, primary, others, maxOffRouteMeters = 3_000.0)
        assertEquals(listOf("first", "second", "third", "preem-early"), stops.map { it.station.id })
    }

    @Test
    fun pick_dropsStationsTooFarFromTheRouteAndBehindTheCar() {
        val primary = listOf(
            // ~4.4 km north of the road: further than the 3 km max detour.
            station("too-far", 59.37, 18.1),
            // Behind the car, though within 3 km of the start.
            station("behind", 59.33, 17.97),
            station("ok", 59.35, 18.2), // ~2.2 km off the road
        )
        val stops = RouteStops.pick(route, primary, emptyList(), maxOffRouteMeters = 3_000.0)
        assertEquals(listOf("ok"), stops.map { it.station.id })
        assertEquals(2_224.0, stops.single().located.offRouteMeters, 30.0)
    }

    @Test
    fun pickCombos_primaryPairsFirstThenAnyOtherPairing() {
        val stations = listOf(
            station("ck-max", 59.33, 18.1),
            station("ck-mcd", 59.33, 18.2), // primary fuel, but next to the other burger chain
            station("ingo-max", 59.33, 18.3, Brand.INGO),
            station("ck-alone", 59.33, 18.15),
            station("ck-max-2", 59.33, 18.4),
        )
        val food = listOf(
            station("max-1", 59.331, 18.1, Brand.MAX),
            station("mcd-1", 59.331, 18.2, Brand.MCDONALDS),
            station("max-2", 59.331, 18.3, Brand.MAX),
            station("max-3", 59.331, 18.4, Brand.MAX),
        )
        val stops = RouteStops.pickCombos(route, stations, food, Brand.CIRCLE_K, Brand.MAX, 3_000.0)
        assertEquals(listOf("ck-max", "ck-max-2", "ck-mcd"), stops.map { it.station.id })
        assertEquals(listOf(true, true, false), stops.map { it.primary })
    }

    @Test
    fun locate_measuresFromWhereYouLeaveTheRoute() {
        val located = Corridor.locate(59.34, 18.25, route)
        assertEquals(1_112.0, located.offRouteMeters, 15.0)
        assertEquals(14_200.0, located.progressMeters, 100.0) // 2.5 pieces of ~5.68 km
    }

    @Test
    fun googlePolyline_decodes() {
        // Google's documented example.
        val points = GoogleRoutes.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(listOf(LatLon(38.5, -120.2), LatLon(40.7, -120.95), LatLon(43.252, -126.453)), points)
    }

    @Test
    fun googleMatrix_mapsElementsByDestinationIndex() {
        val json = """[
            {"destinationIndex":1,"distanceMeters":8100,"duration":"960s","condition":"ROUTE_EXISTS"},
            {"destinationIndex":0,"distanceMeters":6300,"duration":"780s","condition":"ROUTE_EXISTS"},
            {"destinationIndex":2,"condition":"ROUTE_NOT_FOUND"}]"""
        val routes = GoogleRoutes.parseMatrix(json, 3)
        assertEquals(6_300.0, routes[0]!!.meters, 1e-9)
        assertEquals(960.0, routes[1]!!.seconds, 1e-9)
        assertTrue(routes[2] == null)
    }
}

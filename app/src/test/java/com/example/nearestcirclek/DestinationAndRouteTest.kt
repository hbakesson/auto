package com.example.nearestcirclek

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DestinationAndRouteTest {

    @Test
    fun brandNameMatch_maxDoesNotMatchMaxi() {
        assertTrue(Brand.MAX.nameMatch.containsMatchIn("Max"))
        assertTrue(Brand.MAX.nameMatch.containsMatchIn("MAX Burgers"))
        assertFalse(Brand.MAX.nameMatch.containsMatchIn("Maxi ICA"))
        assertTrue(Brand.MCDONALDS.nameMatch.containsMatchIn("McDonald's"))
        assertTrue(Brand.CIRCLE_K.nameMatch.containsMatchIn("Circle K Express"))
    }

    @Test
    fun brandNameMatch_newChainsMatchTheirNamesOnly() {
        assertTrue(Brand.ST1.nameMatch.containsMatchIn("St1 Kungens Kurva"))
        assertTrue(Brand.ST1.nameMatch.containsMatchIn("ST 1"))
        assertFalse(Brand.ST1.nameMatch.containsMatchIn("Stadshuset"))
        assertTrue(Brand.INGO.nameMatch.containsMatchIn("Ingo Bromma"))
        assertFalse(Brand.INGO.nameMatch.containsMatchIn("Bingo"))
        assertTrue(Brand.OKQ8.nameMatch.containsMatchIn("OKQ8 Arninge"))
        assertTrue(Brand.DIN_X.nameMatch.containsMatchIn("Din-X"))
        assertTrue(Brand.BASTARD_BURGERS.nameMatch.containsMatchIn("Bastard Burgers Södermalm"))
        assertTrue(Brand.BURGER_KING.nameMatch.containsMatchIn("Burger King"))
        assertFalse(Brand.SHELL.nameMatch.containsMatchIn("Shellac"))
    }

    @Test
    fun brandKinds_tenFuelAndFiveBurgerChains() {
        assertEquals(10, Brand.of(Brand.Kind.FUEL).size)
        assertEquals(5, Brand.of(Brand.Kind.BURGER).size)
        assertEquals(Brand.CIRCLE_K, Brand.of(Brand.Kind.FUEL).first())
    }

    @Test
    fun parsePhoton_forBurgerBrand_setsBrandAndFallsBackOnName() {
        val json = """{"features":[
            {"properties":{"osm_type":"N","osm_id":1,"name":"Max"},"geometry":{"coordinates":[18.07,59.33]}},
            {"properties":{"osm_type":"N","osm_id":2,"name":"Maxi Mat"},"geometry":{"coordinates":[18.07,59.33]}}
        ]}"""
        val places = StationRepository.parsePhoton(json, 59.33, 18.07, Brand.MAX)
        assertEquals(listOf("node/1"), places.map { it.id })
        assertEquals(Brand.MAX, places[0].brand)
    }

    @Test
    fun destinationParse_buildsNameAndDescription_dedupes() {
        val json = """{"features":[
            {"properties":{"name":"Uppsala","city":"Uppsala","country":"Sverige"},
             "geometry":{"coordinates":[17.64,59.86]}},
            {"properties":{"name":"Uppsala","city":"Uppsala","country":"Sverige"},
             "geometry":{"coordinates":[17.65,59.85]}},
            {"properties":{"street":"Drottninggatan","housenumber":"1","city":"Stockholm","country":"Sverige"},
             "geometry":{"coordinates":[18.06,59.33]}},
            {"properties":{"country":"Sverige"},"geometry":{"coordinates":[18.0,59.0]}}
        ]}"""
        val results = DestinationSearch.parse(json)
        assertEquals(2, results.size)
        assertEquals("Uppsala", results[0].name)
        assertEquals("Sverige", results[0].description)
        assertEquals(59.86, results[0].latitude, 1e-9)
        assertEquals("Drottninggatan 1", results[1].name)
        assertEquals("Stockholm, Sverige", results[1].description)
    }

    @Test
    fun combosPair_keepsStationsWithFoodNextDoor_andPicksClosest() {
        fun place(id: String, lat: Double, lon: Double, brand: Brand) =
            Station(id, brand.displayName, null, lat, lon, distanceMeters = 0.0, brand = brand)

        val near = place("node/1", 59.3300, 18.0700, Brand.CIRCLE_K)
        val lonely = place("node/2", 59.4000, 18.2000, Brand.CIRCLE_K)
        val maxClose = place("node/10", 59.3301, 18.0700, Brand.MAX) // ~11 m from near
        val mcdFurther = place("node/11", 59.3320, 18.0700, Brand.MCDONALDS) // ~220 m
        val maxFar = place("node/12", 59.3500, 18.0700, Brand.MAX) // ~2.2 km

        val paired = Combos.pair(listOf(near, lonely), listOf(mcdFurther, maxFar, maxClose))

        assertEquals(listOf("node/1"), paired.map { it.id })
        assertEquals("node/10", paired[0].nearbyFood?.id)
        assertEquals(11.0, paired[0].nearbyFoodMeters!!, 1.0)
    }

    @Test
    fun routeParse_skipsOriginAndHandlesNull() {
        val json = """{"code":"Ok","durations":[[0,300.5,null]],"distances":[[0,2308,null]]}"""
        val routes = RouteRepository.parse(json, 2)
        assertEquals(2308.0, routes[0]!!.meters, 1e-9)
        assertEquals(300.5, routes[0]!!.seconds, 1e-9)
        assertNull(routes[1])
    }

    @Test
    fun routeParse_errorCodeGivesNoRoutes() {
        assertEquals(listOf(null, null), RouteRepository.parse("""{"code":"NoRoute"}""", 2))
    }
}

package com.example.nearestcirclek

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NominatimTest {

    @Test
    fun parsePlaces_keepsOnlyTheChainsAmenity_sortedByDistance() {
        val json = """[
            {"osm_type":"way","osm_id":2,"lat":"59.3500","lon":"18.0700","category":"amenity","type":"fast_food",
             "name":"Max","address":{"road":"Kungsgatan","house_number":"3","town":"Solna"}},
            {"osm_type":"node","osm_id":1,"lat":"59.3300","lon":"18.0700","category":"amenity","type":"fast_food",
             "name":"Max","address":{}},
            {"osm_type":"way","osm_id":3,"lat":"59.3300","lon":"18.0700","category":"highway","type":"unclassified",
             "name":"Max Gatan"},
            {"osm_type":"node","osm_id":4,"lat":"59.3300","lon":"18.0700","category":"amenity","type":"fast_food",
             "name":"Maxi Grill"}
        ]"""
        val places = Nominatim.parsePlaces(json, 59.33, 18.07, Brand.MAX)
        assertEquals(listOf("node/1", "way/2"), places.map { it.id })
        assertEquals("Kungsgatan 3, Solna", places[1].address) // "town" used when there's no "city"
        assertNull(places[0].address)
        assertEquals(Brand.MAX, places[0].brand)
    }

    @Test
    fun parseDestinations_buildsNameAndDescription() {
        val json = """[
            {"lat":"59.8586","lon":"17.6387","name":"Uppsala","address":{"city":"Uppsala","country":"Sverige"}},
            {"lat":"59.3300","lon":"18.0600","name":"",
             "address":{"road":"Drottninggatan","house_number":"1","city":"Stockholm","country":"Sverige"}}
        ]"""
        val results = Nominatim.parseDestinations(json)
        assertEquals("Uppsala", results[0].name)
        assertEquals("Sverige", results[0].description)
        assertEquals("Drottninggatan 1", results[1].name)
        assertEquals("Stockholm, Sverige", results[1].description)
        assertEquals(17.6387, results[0].longitude, 1e-9)
    }

    @Test
    fun around_makesASquareBoxOfTheRadius() {
        val box = Nominatim.around(59.33, 18.07, 15_000.0)
        val northSouth = StationRepository.haversineMeters(box.minLat, 18.07, box.maxLat, 18.07)
        val eastWest = StationRepository.haversineMeters(59.33, box.minLon, 59.33, box.maxLon)
        assertEquals(30_000.0, northSouth, 100.0)
        assertTrue(kotlin.math.abs(eastWest - 30_000.0) < 300.0)
    }
}

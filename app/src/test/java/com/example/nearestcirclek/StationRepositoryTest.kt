package com.example.nearestcirclek

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StationRepositoryTest {

    private val originLat = 59.3293
    private val originLon = 18.0686

    @Test
    fun parse_handlesNodesAndWays_sortedByDistance() {
        val json = """
            {"elements":[
              {"type":"way","id":2,"center":{"lat":59.40,"lon":18.10},
               "tags":{"name":"Circle K Far","addr:street":"Vägen","addr:housenumber":"1","addr:city":"Täby"}},
              {"type":"node","id":1,"lat":59.33,"lon":18.07,"tags":{"brand":"Circle K"}},
              {"type":"relation","id":3,"tags":{"name":"No position"}}
            ]}
        """.trimIndent()

        val stations = StationRepository.parse(json, originLat, originLon)

        assertEquals(listOf("node/1", "way/2"), stations.map { it.id })
        assertEquals("Circle K", stations[0].name) // falls back when name tag is missing
        assertNull(stations[0].address)
        assertEquals("Vägen 1, Täby", stations[1].address)
    }

    @Test
    fun parse_deduplicatesElementsMatchedByBothQueries() {
        val json = """{"elements":[
            {"type":"node","id":7,"lat":59.33,"lon":18.07,"tags":{}},
            {"type":"node","id":7,"lat":59.33,"lon":18.07,"tags":{}}
        ]}"""
        assertEquals(1, StationRepository.parse(json, originLat, originLon).size)
    }

    @Test
    fun haversine_knownDistance() {
        // Stockholm -> Gothenburg is ~398 km great-circle.
        val d = StationRepository.haversineMeters(59.3293, 18.0686, 57.7089, 11.9746)
        assertEquals(398_000.0, d, 3_000.0)
    }
}

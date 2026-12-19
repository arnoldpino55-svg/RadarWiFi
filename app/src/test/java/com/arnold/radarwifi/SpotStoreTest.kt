package com.arnold.radarwifi

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SpotStoreTest {
    @Test fun roundTripsJsonPersistenceAndHandlesCorruption() {
        val items = listOf(
            SpotMeasurement("1", "Pegado al router", "Casa_2.4", -48, "2,4 GHz", 6, 72, 1000L),
            SpotMeasurement("2", "Cama", "Casa_2.4", -74, "2,4 GHz", 6, 39, 2000L)
        )
        val tmp = File.createTempFile("spots_test", ".json")
        try {
            SpotStore.save(tmp, items)
            val loaded = SpotStore.load(tmp)
            assertEquals(2, loaded.size)
            assertEquals("Pegado al router", loaded[0].spotName)
            assertEquals(-74, loaded[1].rssi)
            assertEquals(emptyList<SpotMeasurement>(), SpotStore.fromJson("{broken json"))
        } finally {
            tmp.delete()
        }
    }

    @Test fun calculatesRouterDeltaAndSortsCorrectly() {
        val routerOld = SpotMeasurement("r1", "Pegado al router", "Red", -52, "2,4 GHz", 6, 72, 1000L)
        val routerNew = SpotMeasurement("r2", "Pegado al router", "Red", -48, "2,4 GHz", 6, 72, 3000L)
        val bed = SpotMeasurement("b1", "Cama", "Red", -74, "2,4 GHz", 6, 26, 2000L)
        val desk = SpotMeasurement("d1", "Escritorio", "Red", -66, "2,4 GHz", 6, 52, 4000L)
        val all = listOf(routerOld, routerNew, bed, desk)

        assertNull(SpotStore.routerDelta(routerNew, all))
        assertEquals(-26, SpotStore.routerDelta(bed, all))  // -74 - (-48)
        assertEquals(-18, SpotStore.routerDelta(desk, all)) // -66 - (-48)

        val byStrength = SpotStore.sortSpots(listOf(bed, routerNew, desk), strongestFirst = true)
        assertEquals(listOf("r2", "d1", "b1"), byStrength.map { it.id })

        val byRecent = SpotStore.sortSpots(listOf(bed, routerNew, desk), strongestFirst = false)
        assertEquals(listOf("d1", "r2", "b1"), byRecent.map { it.id })
    }
}

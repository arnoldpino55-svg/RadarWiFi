package com.arnold.radarwifi

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ChecklistStoreTest {
    @Test fun defaultsCoverPasos0Through4AndPersist() {
        val defaults = ChecklistStore.defaultSteps()
        assertEquals(18, defaults.size)
        assertTrue(defaults.any { it.section.contains("Paso 0") })
        assertTrue(defaults.any { it.section.contains("Paso 1") })
        assertTrue(defaults.any { it.section.contains("Paso 2") })
        assertTrue(defaults.any { it.section.contains("Paso 3") })
        assertTrue(defaults.any { it.section.contains("Paso 4") })

        val updated = defaults.map { if (it.id == "p0_1" || it.id == "p1_1") it.copy(done = true) else it }
        val tmp = File.createTempFile("checklist_test", ".json")
        try {
            ChecklistStore.save(tmp, updated)
            val loaded = ChecklistStore.load(tmp)
            assertEquals(18, loaded.size)
            assertTrue(loaded.first { it.id == "p0_1" }.done)
            assertTrue(loaded.first { it.id == "p1_1" }.done)
            assertFalse(loaded.first { it.id == "p1_2" }.done)

            // Corrupted JSON falls back cleanly to unchecked defaults
            val fallback = ChecklistStore.fromJson("not-json")
            assertEquals(18, fallback.size)
            assertTrue(fallback.none { it.done })
        } finally {
            tmp.delete()
        }
    }
}

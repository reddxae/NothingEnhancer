package com.nothing.enhancer.hooks

import org.junit.Assert.*
import org.junit.Test

class PreferenceMigrationTest {
    @Test fun existingSettingsAlwaysWin() {
        val current = mapOf("enabled" to false, "level" to 0, "text" to "", "marker" to true)
        val legacy = mapOf("enabled" to true, "level" to 80, "text" to "old", "extra" to "keep")
        assertEquals(mapOf("extra" to "keep"), PreferenceMigration.missingValues(legacy, current))
        assertEquals(false, current["enabled"])
        assertEquals("old", legacy["text"])
    }

    @Test fun allSupportedTypesArePreservedWithoutStringCoercion() {
        val legacy = mapOf("bool" to true, "int" to 3, "long" to 4L, "float" to 1.5f,
            "string" to "value", "set" to setOf("a", "b"))
        assertEquals(legacy, PreferenceMigration.missingValues(legacy, emptyMap<String, Any>()))
    }

    @Test fun retryIsIdempotentAndNeverClearsTarget() {
        val legacy = mapOf("old" to true)
        val current = mapOf("new" to "preserve")
        val merged = current + PreferenceMigration.missingValues(legacy, current)
        assertEquals(mapOf("new" to "preserve", "old" to true), merged)
        assertTrue(PreferenceMigration.missingValues(legacy, merged).isEmpty())
        assertTrue(PreferenceMigration.missingValues(emptyMap<String, Any>(), merged).isEmpty())
    }

    @Test fun unsupportedValuesDoNotBreakMigration() {
        val legacy = mapOf("null" to null, "badSet" to setOf(1, 2), "double" to 2.0, "valid" to 1)
        assertEquals(mapOf("valid" to 1), PreferenceMigration.missingValues(legacy, emptyMap<String, Any>()))
    }
}

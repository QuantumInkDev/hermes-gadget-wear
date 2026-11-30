package dev.quantumink.hermesgadget.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayDefaultsTest {
    private class MemoryStore : RelayDefaultsStore {
        override var seeded = false
        override var known: Set<String> = emptySet()
        override var defaulted: Set<String> = emptySet()
    }

    @Test fun seededKeysNeverDefaultOn() {
        val defaults = RelayDefaults(MemoryStore())
        defaults.seedIfNeeded(listOf("a", "b"))
        assertFalse(defaults.shouldDefaultOn("a"))
        assertFalse(defaults.shouldDefaultOn("b"))
    }

    @Test fun newKeyDefaultsOnOnce() {
        val defaults = RelayDefaults(MemoryStore())
        defaults.seedIfNeeded(listOf("a"))
        assertTrue(defaults.shouldDefaultOn("new"))
        defaults.markDefaulted("new")
        assertFalse(defaults.shouldDefaultOn("new"))
    }

    @Test fun seedOnlyOnce() {
        val store = MemoryStore()
        val defaults = RelayDefaults(store)
        defaults.seedIfNeeded(listOf("a"))
        defaults.seedIfNeeded(listOf("a", "b"))
        assertEquals(setOf("a"), store.known)
        assertTrue(defaults.shouldDefaultOn("b"))
    }

    @Test fun freshInstallDefaultsAll() {
        val defaults = RelayDefaults(MemoryStore())
        defaults.seedIfNeeded(emptySet())
        assertTrue(defaults.shouldDefaultOn("anything"))
    }

    @Test fun seedWaitsForStoredCatalog() {
        val store = MemoryStore()
        val defaults = RelayDefaults(store)
        defaults.seedIfNeeded(null)
        assertFalse(store.seeded)
        assertFalse(defaults.shouldDefaultOn("anything"))
        defaults.seedIfNeeded(listOf("a"))
        assertTrue(store.seeded)
    }
}

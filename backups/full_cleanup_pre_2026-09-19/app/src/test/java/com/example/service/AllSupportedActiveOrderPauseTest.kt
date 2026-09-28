package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Pure state-model tests for the ALL_SUPPORTED active-order manual pause. No Android bits: the
// store dependency is a trivial in-memory fake, so these run as plain JUnit.
class AllSupportedActiveOrderPauseTest {

    private class MemoryStore(initial: AllSupportedPauseState = AllSupportedPauseState()) :
        AllSupportedPauseStore {
        var saved: AllSupportedPauseState = initial
        override fun load(): AllSupportedPauseState = saved
        override fun save(state: AllSupportedPauseState) {
            saved = state
        }

        override fun clear() {
            saved = AllSupportedPauseState()
        }
    }

    @Test
    fun `starts inactive and never blocks any selection`() {
        val pause = AllSupportedActiveOrderPause(MemoryStore())
        assertFalse(pause.isActive)
        assertNull(pause.sourceTaxi)
        assertFalse(pause.isPaused(TaxiApp.ALL_SUPPORTED))
        assertFalse(pause.isPaused(TaxiApp.JEENY))
        assertFalse(pause.isPaused(TaxiApp.PETRA_RIDE))
    }

    @Test
    fun `enter activates only after a real provider source`() {
        val pause = AllSupportedActiveOrderPause(MemoryStore())
        pause.enter(TaxiApp.JEENY)
        assertTrue(pause.isActive)
        assertEquals(TaxiApp.JEENY, pause.sourceTaxi)
    }

    @Test
    fun `ALL_SUPPORTED itself is never recorded as the pause provider`() {
        val pause = AllSupportedActiveOrderPause(MemoryStore())
        pause.enter(TaxiApp.ALL_SUPPORTED)
        assertFalse("ALL_SUPPORTED is a mode, not an order source", pause.isActive)
        assertNull(pause.sourceTaxi)
    }

    @Test
    fun `pause blocks ONLY the ALL_SUPPORTED selection - single app modes stay unaffected`() {
        val pause = AllSupportedActiveOrderPause(MemoryStore())
        pause.enter(TaxiApp.JEENY)
        assertTrue(pause.isPaused(TaxiApp.ALL_SUPPORTED))
        assertFalse("Jeeny-only selection must keep scanning", pause.isPaused(TaxiApp.JEENY))
        assertFalse("Petra-only selection must keep scanning", pause.isPaused(TaxiApp.PETRA_RIDE))
    }

    @Test
    fun `enter under a paired provider also blocks only ALL_SUPPORTED`() {
        val pause = AllSupportedActiveOrderPause(MemoryStore())
        pause.enter(TaxiApp.PETRA_RIDE)
        assertTrue(pause.isPaused(TaxiApp.ALL_SUPPORTED))
        assertFalse(pause.isPaused(TaxiApp.JEENY))
        assertFalse(pause.isPaused(TaxiApp.PETRA_RIDE))
    }

    @Test
    fun `clear deactivates and unblocks everything`() {
        val pause = AllSupportedActiveOrderPause(MemoryStore())
        pause.enter(TaxiApp.JEENY)
        pause.clear()
        assertFalse(pause.isActive)
        assertNull(pause.sourceTaxi)
        assertFalse(pause.isPaused(TaxiApp.ALL_SUPPORTED))
    }

    @Test
    fun `repeated enter keeps the first provider and is idempotent`() {
        val pause = AllSupportedActiveOrderPause(MemoryStore())
        pause.enter(TaxiApp.JEENY)
        pause.enter(TaxiApp.PETRA_RIDE)
        pause.enter(TaxiApp.JEENY)
        assertEquals("first accepted provider wins", TaxiApp.JEENY, pause.sourceTaxi)
        assertTrue(pause.isActive)
    }

    @Test
    fun `state survives a new manager instance via the store roundtrip`() {
        val store = MemoryStore()
        AllSupportedActiveOrderPause(store).enter(TaxiApp.PETRA_RIDE)
        val restored = AllSupportedActiveOrderPause(store)
        assertTrue("persisted pause must restore across instances", restored.isActive)
        assertEquals(TaxiApp.PETRA_RIDE, restored.sourceTaxi)
    }

    @Test
    fun `clear persists an inactive state for the next instance`() {
        val store = MemoryStore()
        val pause = AllSupportedActiveOrderPause(store)
        pause.enter(TaxiApp.JEENY)
        pause.clear()
        val restored = AllSupportedActiveOrderPause(store)
        assertFalse(restored.isActive)
        assertFalse(restored.isPaused(TaxiApp.ALL_SUPPORTED))
    }
}
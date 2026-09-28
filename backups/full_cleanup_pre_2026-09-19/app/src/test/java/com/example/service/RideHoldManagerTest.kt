package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideHoldManagerTest {
    private class MemoryStore(initial: RideHoldState = RideHoldState()) : RideHoldStore {
        var saved = initial
        override fun load(): RideHoldState = saved
        override fun save(state: RideHoldState) { saved = state }
        override fun clear() { saved = RideHoldState() }
    }

    @Test
    fun `successful Jeeny Petra and Petra TEST accepts start persisted hold`() {
        for (pkg in listOf(
            "me.com.easytaxista",
            TaxiAppPolicy.PETRA_RIDE_PACKAGE,
            TaxiAppPolicy.PETRA_TEST_PACKAGE
        )) {
            val store = MemoryStore()
            val manager = RideHoldManager(store) { 1234L }
            manager.onAcceptResult(success = true, sourcePackage = pkg)
            assertTrue(manager.state.isOnHold)
            assertEquals(1234L, manager.state.acceptedAt)
            assertTrue(store.saved.isOnHold)
        }
    }

    @Test
    fun `failed accept reject and non-match do not start hold`() {
        val manager = RideHoldManager(MemoryStore()) { 1234L }
        manager.onAcceptResult(success = false, sourcePackage = "me.com.easytaxista")
        manager.onNonAcceptActionResult(success = true)
        manager.onNoMatchingOrder()
        assertFalse(manager.state.isOnHold)
    }

    @Test
    fun `persisted hold is restored and complete clears all state`() {
        val stored = RideHoldState(true, TaxiApp.PETRA_RIDE, TaxiAppPolicy.PETRA_TEST_PACKAGE, 99L)
        val store = MemoryStore(stored)
        val recreated = RideHoldManager(store) { 100L }
        assertEquals(stored, recreated.state)
        recreated.completeRide()
        assertFalse(recreated.state.isOnHold)
        assertNull(recreated.state.sourceTaxi)
        assertNull(recreated.state.sourcePackage)
        assertNull(recreated.state.acceptedAt)
        assertEquals(RideHoldState(), store.saved)
    }
}

package com.example.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SingleAppAcceptSoundTest {
    private class MemoryStore : RideHoldStore {
        private var state = RideHoldState()
        override fun load() = state
        override fun save(state: RideHoldState) { this.state = state }
        override fun clear() { state = RideHoldState() }
    }

    @Test
    fun `production single modes each accept two orders with two delayed sounds`() = runTest {
      for (mode in listOf(TaxiApp.JEENY, TaxiApp.PETRA_RIDE)) {
        val hold = RideHoldManager(MemoryStore())
        val safety = TaxiActionSafety(hold)
        var sounds = 0
        val scheduler = AcceptSoundScheduler(this) { sounds++ }

        repeat(2) { order ->
            assertTrue(safety.tryAcquire(true, mode, mode.canonicalPackage, false))
            val result = safety.finishAccept(true, mode.canonicalPackage, mode)
            assertTrue(result.accepted)
            assertFalse(result.persistentHoldActivated)
            assertTrue(scheduler.schedule("order-$order", result.accepted, true))
            runCurrent()
            advanceTimeBy(1_999L)
            runCurrent()
            assertEquals(order, sounds)
            advanceTimeBy(1L)
            runCurrent()
        }

        assertFalse(hold.isOnHold)
        assertEquals(2, sounds)
      }
    }
}

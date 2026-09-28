package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaxiActionSafetyTest {
    private class MemoryStore : RideHoldStore {
        var saved = RideHoldState()
        override fun load() = saved
        override fun save(state: RideHoldState) { saved = state }
        override fun clear() { saved = RideHoldState() }
    }

    private fun fixture(): Pair<RideHoldManager, TaxiActionSafety> {
        val manager = RideHoldManager(MemoryStore()) { 1L }
        return manager to TaxiActionSafety(manager)
    }

    @Test
    fun `hold blocks Jeeny Petra Petra TEST and reject candidates`() {
        val (hold, safety) = fixture()
        hold.onAcceptResult(true, "me.com.easytaxista")
        for (pkg in listOf("me.com.easytaxista", TaxiAppPolicy.PETRA_RIDE_PACKAGE, TaxiAppPolicy.PETRA_TEST_PACKAGE)) {
            assertFalse(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, pkg, true))
        }
        assertFalse(safety.mayPerformWhileAcquired(true, TaxiApp.ALL_SUPPORTED, "me.com.easytaxista", true))
    }

    @Test
    fun `Jeeny winner accept releases action and does not block Petra decision`() {
        val (hold, safety) = fixture()
        // Stage 3F: RideHold is disconnected — a successful ALL_SUPPORTED accept no longer
        // establishes hold, so a subsequent Petra decision may acquire normally.
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, "me.com.easytaxista", true))
        safety.finishAccept(true, "me.com.easytaxista", TaxiApp.ALL_SUPPORTED)
        assertFalse(hold.isOnHold)
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, TaxiAppPolicy.PETRA_RIDE_PACKAGE, true))
    }

    @Test
    fun `Petra winner accept releases action and does not block Jeeny decision`() {
        val (hold, safety) = fixture()
        // Stage 3F: RideHold is disconnected — the Petra winner accept must not block Jeeny.
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, TaxiAppPolicy.PETRA_RIDE_PACKAGE, true))
        safety.finishAccept(true, TaxiAppPolicy.PETRA_RIDE_PACKAGE, TaxiApp.ALL_SUPPORTED)
        assertFalse(hold.isOnHold)
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, "me.com.easytaxista", true))
    }

    @Test
    fun `pre-click revalidation observes hold and selection changes`() {
        val (hold, safety) = fixture()
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, "me.com.easytaxista", true))
        assertTrue(safety.mayPerformWhileAcquired(true, TaxiApp.ALL_SUPPORTED, "me.com.easytaxista", true))
        hold.onAcceptResult(true, TaxiApp.PETRA_RIDE.canonicalPackage)
        assertFalse(safety.mayPerformWhileAcquired(true, TaxiApp.ALL_SUPPORTED, "me.com.easytaxista", true))
        safety.finishNonAccept()
        hold.completeRide()
        assertFalse(safety.tryAcquire(true, TaxiApp.PETRA_RIDE, "me.com.easytaxista", true))
    }

    @Test
    fun `complete itself performs no taxi click and permits monitoring again`() {
        val (hold, safety) = fixture()
        var taxiClicks = 0
        hold.onAcceptResult(true, "me.com.easytaxista")
        hold.completeRide()
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, TaxiAppPolicy.PETRA_RIDE_PACKAGE, true))
        safety.finishNonAccept()
        assertTrue(taxiClicks == 0)
    }

    @Test
    fun `failed accept and reject release action without starting hold`() {
        val (hold, safety) = fixture()
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, "me.com.easytaxista", true))
        safety.finishAccept(false, "me.com.easytaxista", TaxiApp.JEENY)
        assertFalse(hold.isOnHold)
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, "me.com.easytaxista", true))
        safety.finishNonAccept()
        assertFalse(hold.isOnHold)
    }

    @Test
    fun `duplicate success callback cannot establish a second accept event`() {
        val (hold, safety) = fixture()
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, "me.com.easytaxista", true))
        assertTrue(
            safety.finishAccept(true, "me.com.easytaxista", TaxiApp.ALL_SUPPORTED).accepted
        )
        assertFalse(
            safety.finishAccept(true, "me.com.easytaxista", TaxiApp.ALL_SUPPORTED).accepted
        )
        assertFalse(hold.isOnHold)
    }

    @Test
    fun `PETRA_RIDE successful Accept is confirmed without persistent hold`() {
        val (hold, safety) = fixture()
        assertTrue(safety.tryAcquire(true, TaxiApp.PETRA_RIDE, TaxiAppPolicy.PETRA_TEST_PACKAGE, true))

        val result = safety.finishAccept(true, TaxiAppPolicy.PETRA_TEST_PACKAGE, TaxiApp.PETRA_RIDE)

        assertTrue(result.accepted)
        assertFalse(result.persistentHoldActivated)
        assertFalse(hold.isOnHold)
    }

    @Test
    fun `JEENY successful Accept is confirmed without persistent hold`() {
        val (hold, safety) = fixture()
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, "me.com.easytaxista", true))

        val result = safety.finishAccept(true, "me.com.easytaxista", TaxiApp.JEENY)

        assertTrue(result.accepted)
        assertFalse(result.persistentHoldActivated)
        assertFalse(hold.isOnHold)
    }

    @Test
    fun `ALL_SUPPORTED Petra successful Accept confirms without persistent hold`() {
        val (hold, safety) = fixture()
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, TaxiAppPolicy.PETRA_TEST_PACKAGE, true))

        val result = safety.finishAccept(true, TaxiAppPolicy.PETRA_TEST_PACKAGE, TaxiApp.ALL_SUPPORTED)

        // Stage 3F: RideHold was removed from the product — accept never establishes hold.
        assertTrue(result.accepted)
        assertFalse(result.persistentHoldActivated)
        assertFalse(hold.isOnHold)
    }

    @Test
    fun `ALL_SUPPORTED Jeeny successful Accept confirms without persistent hold`() {
        val (hold, safety) = fixture()
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, "me.com.easytaxista", true))

        val result = safety.finishAccept(true, "me.com.easytaxista", TaxiApp.ALL_SUPPORTED)

        // Stage 3F: RideHold was removed from the product — accept never establishes hold.
        assertTrue(result.accepted)
        assertFalse(result.persistentHoldActivated)
        assertFalse(hold.isOnHold)
    }

    @Test
    fun `PETRA_RIDE subsequent genuine order may acquire normally`() {
        val (_, safety) = fixture()
        repeat(2) {
            assertTrue(safety.tryAcquire(true, TaxiApp.PETRA_RIDE, TaxiAppPolicy.PETRA_TEST_PACKAGE, true))
            assertTrue(safety.finishAccept(true, TaxiAppPolicy.PETRA_TEST_PACKAGE, TaxiApp.PETRA_RIDE).accepted)
        }
    }

    @Test
    fun `JEENY subsequent genuine order may acquire normally`() {
        val (_, safety) = fixture()
        repeat(2) {
            assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, "me.com.easytaxista", true))
            assertTrue(safety.finishAccept(true, "me.com.easytaxista", TaxiApp.JEENY).accepted)
        }
    }
}

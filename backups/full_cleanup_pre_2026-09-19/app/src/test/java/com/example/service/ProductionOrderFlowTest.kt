package com.example.service

import org.junit.Assert.*
import org.junit.Test

class ProductionOrderFlowTest {
    private val jeeny = "me.com.easytaxista"
    private val petra = "com.PetraRide_Captain"
    private class Store : RideHoldStore {
        var value = RideHoldState()
        override fun load() = value
        override fun save(state: RideHoldState) { value = state }
        override fun clear() { value = RideHoldState() }
    }

    @Test fun `production package matrix excludes debug and unsupported packages`() {
        for (mode in TaxiApp.entries) {
            assertEquals(mode != TaxiApp.PETRA_RIDE, TaxiAppPolicy.mayReachScanner(mode, jeeny, false))
            assertEquals(mode != TaxiApp.JEENY, TaxiAppPolicy.mayReachScanner(mode, petra, false))
            for (pkg in listOf("unsupported.taxi", TaxiAppPolicy.PETRA_TEST_PACKAGE, TaxiAppPolicy.TEST_TAXI_PACKAGE)) {
                assertFalse(TaxiAppPolicy.mayReachScanner(mode, pkg, false))
            }
        }
    }

    @Test fun `persisted all hold does not disable either single mode and remains for all`() {
        val hold = RideHoldManager(Store())
        hold.onAcceptResult(true, petra)
        val safety = TaxiActionSafety(hold)
        for (mode in listOf(TaxiApp.JEENY, TaxiApp.PETRA_RIDE)) {
            assertFalse(hold.blocksActions(mode))
            assertTrue(safety.tryAcquire(true, mode, mode.canonicalPackage, false))
            assertTrue(safety.finishAccept(true, mode.canonicalPackage, mode).accepted)
        }
        assertTrue(hold.blocksActions(TaxiApp.ALL_SUPPORTED))
        assertFalse(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, jeeny, false))
        assertFalse(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, petra, false))
        hold.completeRide()
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, jeeny, false))
    }

    @Test fun `real package sequences accept two orders and isolate duplicate state`() {
        for (pkg in listOf(jeeny, petra)) {
            val guard = AcceptedOrderGuard()
            val hold = RideHoldManager(Store())
            val safety = TaxiActionSafety(hold)
            val mode = TaxiAppPolicy.sourceTaxiForPackage(pkg)!!
            guard.observeForegroundPackage(pkg)
            for (order in listOf("A", "B")) {
                assertTrue(guard.mayProcess(pkg, order))
                assertTrue(safety.tryAcquire(true, mode, pkg, false))
                assertTrue(safety.finishAccept(true, pkg, mode).accepted)
                guard.markAccepted(pkg, order)
                assertFalse(guard.mayProcess(pkg, order))
                assertFalse(guard.mayProcess(pkg, order))
                assertTrue(guard.mayProcess(if (pkg == jeeny) petra else jeeny, order))
                assertFalse(hold.isOnHold)
            }
            guard.onNoActionableOrder(pkg)
            assertFalse(
                "handled fingerprint stays blocked after a no-actionable scan (redraw-gap safety)",
                guard.mayProcess(pkg, "B")
            )
            assertTrue("a genuinely new order passes", guard.mayProcess(pkg, "C"))
        }
    }

    @Test fun `foreground departure ends stale visibility without a simulator waiting screen`() {
        for (pkg in listOf(jeeny, petra)) {
            val guard = AcceptedOrderGuard()
            guard.observeForegroundPackage(pkg)
            guard.markAccepted(pkg, "same-layout")
            guard.observeForegroundPackage(null)
            assertFalse(guard.mayProcess(pkg, "same-layout"))
            guard.observeForegroundPackage("other.foreground.app")
            guard.observeForegroundPackage(pkg)
            assertTrue(guard.mayProcess(pkg, "same-layout"))
        }
    }

    @Test fun `both production accepts never create hold`() {
        // Stage 3F: RideHold was removed from the product. A successful Accept in ALL_SUPPORTED
        // mode must NOT establish hold, so the scanner keeps running on both sources.
        for (pkg in listOf(jeeny, petra)) for (mode in listOf(TaxiAppPolicy.sourceTaxiForPackage(pkg)!!, TaxiApp.ALL_SUPPORTED)) {
            val hold = RideHoldManager(Store())
            val safety = TaxiActionSafety(hold)
            assertTrue(safety.tryAcquire(true, mode, pkg, false))
            assertTrue(safety.finishAccept(true, pkg, mode).accepted)
            assertFalse(hold.isOnHold)
        }
    }

    @Test fun `all production accept keeps both packages acquirable without hold`() {
        // Stage 3F: after an ALL_SUPPORTED accept no hold is established, so subsequent decision
        // attempts on either source remain possible (duplicate prevention is AcceptedOrderGuard).
        val hold = RideHoldManager(Store())
        val safety = TaxiActionSafety(hold)
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, petra, false))
        assertTrue(safety.finishAccept(true, petra, TaxiApp.ALL_SUPPORTED).accepted)
        assertFalse(safety.finishAccept(true, petra, TaxiApp.ALL_SUPPORTED).persistentHoldActivated)
        for (pkg in listOf(jeeny, petra)) {
            assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, pkg, false))
            safety.finishNonAccept()
        }
    }

    @Test fun `preclick recheck denies a different package or changed exclusive mode`() {
        val safety = TaxiActionSafety(RideHoldManager(Store()))
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, jeeny, false))
        assertFalse(safety.mayPerformWhileAcquired(true, TaxiApp.PETRA_RIDE, jeeny, false))
        assertFalse(safety.mayPerformWhileAcquired(true, TaxiApp.JEENY, petra, false))
        assertFalse(safety.mayPerformWhileAcquired(true, TaxiApp.ALL_SUPPORTED, "unknown", false))
        safety.finishNonAccept()
    }
}

package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class ProductionOrderFlowTest {
    private val jeeny = "me.com.easytaxista"
    private val petra = "com.PetraRide_Captain"

    @Test
    fun `production package matrix excludes debug and unsupported packages`() {
        for (mode in TaxiApp.entries) {
            assertEquals(mode != TaxiApp.PETRA_RIDE, TaxiAppPolicy.mayReachScanner(mode, jeeny, false))
            assertEquals(mode != TaxiApp.JEENY, TaxiAppPolicy.mayReachScanner(mode, petra, false))
            for (pkg in listOf(
                "unsupported.taxi",
                TaxiAppPolicy.PETRA_TEST_PACKAGE,
                TaxiAppPolicy.TEST_TAXI_PACKAGE
            )) {
                assertFalse(TaxiAppPolicy.mayReachScanner(mode, pkg, false))
            }
        }
    }

    @Test
    fun `real package sequences accept two orders and isolate duplicate state`() {
        for (pkg in listOf(jeeny, petra)) {
            val guard = AcceptedOrderGuard()
            val safety = TaxiActionSafety()
            val mode = TaxiAppPolicy.sourceTaxiForPackage(pkg)!!
            guard.observeForegroundPackage(pkg)

            for (order in listOf("A", "B")) {
                assertTrue(guard.mayProcess(pkg, order))
                assertTrue(safety.tryAcquire(true, mode, pkg, false))
                assertTrue(safety.finishAccept(true, pkg, mode).accepted)
                guard.markAccepted(pkg, order)
                assertFalse(guard.mayProcess(pkg, order))
                assertTrue(guard.mayProcess(if (pkg == jeeny) petra else jeeny, order))
            }

            guard.onNoActionableOrder(pkg)
            assertFalse(
                "handled fingerprint stays blocked through a redraw gap",
                guard.mayProcess(pkg, "B")
            )
            assertTrue("a genuinely new order passes", guard.mayProcess(pkg, "C"))
        }
    }

    @Test
    fun `foreground departure ends stale visibility without a simulator waiting screen`() {
        for (pkg in listOf(jeeny, petra)) {
            val guard = AcceptedOrderGuard()
            guard.observeForegroundPackage(pkg)
            guard.markAccepted(pkg, "same-layout")
            // null now represents the rebuilt engine's STABLE unsupported-foreground signal
            // (two consecutive recovery misses), not one transient missing root.
            guard.observeForegroundPackage(null)
            assertTrue(guard.mayProcess(pkg, "same-layout"))
            guard.observeForegroundPackage(pkg)
            assertTrue(guard.mayProcess(pkg, "same-layout"))
        }
    }

    @Test
    fun `all supported mode releases the action lock after a successful accept`() {
        val safety = TaxiActionSafety()

        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, jeeny, false))
        assertTrue(safety.finishAccept(true, jeeny, TaxiApp.ALL_SUPPORTED).accepted)

        assertTrue(
            "Petra must remain acquirable after Jeeny completes; pause state is owned elsewhere",
            safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, petra, false)
        )
        safety.finishNonAccept()
    }

    @Test
    fun `preclick recheck denies a different package or changed exclusive mode`() {
        val safety = TaxiActionSafety()
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, jeeny, false))
        assertFalse(safety.mayPerformWhileAcquired(true, TaxiApp.PETRA_RIDE, jeeny, false))
        assertFalse(safety.mayPerformWhileAcquired(true, TaxiApp.JEENY, petra, false))
        assertFalse(safety.mayPerformWhileAcquired(true, TaxiApp.ALL_SUPPORTED, "unknown", false))
        safety.finishNonAccept()
    }

    @Test
    fun `action lock serializes Jeeny and Petra decisions`() {
        val safety = TaxiActionSafety()
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, jeeny, false))
        assertFalse(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, petra, false))
        safety.finishNonAccept()
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, petra, false))
    }
}

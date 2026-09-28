package com.example.service

import org.junit.Assert.*
import org.junit.Test

class TaxiActionAuditTest {
    private val packages = listOf("me.com.easytaxista", "com.PetraRide_Captain")
    private class Store : RideHoldStore {
        var state = RideHoldState()
        override fun load() = state
        override fun save(state: RideHoldState) { this.state = state }
        override fun clear() { state = RideHoldState() }
    }

    @Test fun `accept or reject winner prevents either action repeating for the same real order`() {
        for (pkg in packages) for (acceptWins in listOf(true, false)) {
            val guard = AcceptedOrderGuard()
            val hold = RideHoldManager(Store())
            val safety = TaxiActionSafety(hold)
            val mode = TaxiAppPolicy.sourceTaxiForPackage(pkg)!!
            var clicks = 0
            fun act(accept: Boolean) {
                if (!guard.mayProcess(pkg, "A") || !safety.tryAcquire(true, mode, pkg, false)) return
                clicks++
                if (accept) safety.finishAccept(true, pkg, mode) else safety.finishNonAccept()
                guard.markHandled(pkg, "A")
            }
            act(acceptWins)
            act(!acceptWins)
            act(acceptWins)
            assertEquals(1, clicks)
            guard.onNoActionableOrder(pkg)
            assertTrue(guard.mayProcess(pkg, "B"))
        }
    }

    @Test fun `incomplete required data waits rather than becoming reject`() {
        assertFalse(OrderActionChecks.fieldsReady(true, true, null, 3))
        assertFalse(OrderActionChecks.fieldsReady(true, true, 5, null))
        assertTrue(OrderActionChecks.fieldsReady(true, false, 5, null))
        assertFalse(OrderActionChecks.fieldsReady(false, false, null, null))
    }

    @Test fun `old queued identity cannot act on new fingerprint mode or package`() {
        for (pkg in packages) {
            val mode = TaxiAppPolicy.sourceTaxiForPackage(pkg)!!
            assertTrue(OrderActionChecks.sameOrder(mode, mode, pkg, pkg, "A", "A"))
            assertFalse(OrderActionChecks.sameOrder(mode, TaxiApp.ALL_SUPPORTED, pkg, pkg, "A", "A"))
            assertFalse(OrderActionChecks.sameOrder(mode, mode, pkg, "other", "A", "A"))
            assertFalse(OrderActionChecks.sameOrder(mode, mode, pkg, pkg, "A", "B"))
        }
    }

    @Test fun `pending gesture owns gate and stale completion cannot release later action`() {
        val safety = TaxiActionSafety(RideHoldManager(Store()))
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, packages[0], false))
        val first = safety.attemptToken
        assertFalse(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, packages[1], false))
        safety.forceRelease()
        assertTrue(safety.tryAcquire(true, TaxiApp.ALL_SUPPORTED, packages[1], false))
        assertFalse(safety.isCurrentAttempt(first))
        assertTrue(safety.isCurrentAttempt(safety.attemptToken))
        assertFalse(safety.mayPerformWhileAcquired(true, TaxiApp.ALL_SUPPORTED, packages[0], false))
    }
}

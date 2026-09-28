package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcceptedOrderGuardTest {
    @Test fun `duplicate AccessibilityEvent for accepted fingerprint is blocked`() {
        val guard = AcceptedOrderGuard()
        assertTrue(guard.mayProcess("petra", "order-a"))
        guard.markAccepted("petra", "order-a")
        assertFalse(guard.mayProcess("petra", "order-a"))
    }

    @Test fun `event and fallback scanners cannot process same accepted fingerprint twice`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("petra", "order-a")
        assertFalse(guard.mayProcess("petra", "order-a"))
        assertFalse(guard.mayProcess("petra", "order-a"))
    }

    @Test fun `incomplete scan does not clear handled fingerprint (redraw-gap safety)`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("petra", "order-a")
        guard.onNoActionableOrder("petra")
        assertFalse(guard.mayProcess("petra", "order-a"))
    }

    @Test fun `different genuine order may be processed without a timed hold`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("petra", "order-a")
        assertTrue(guard.mayProcess("petra", "order-b"))
    }

    @Test fun `accepted identities stay package scoped`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("petra", "order-a")
        assertTrue(guard.mayProcess("jeeny", "order-a"))
    }

    @Test fun `transient different fingerprint does not erase old handled fingerprint`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("jeeny", "order-A")
        assertTrue(guard.mayProcess("jeeny", "order-B"))
        assertFalse(guard.mayProcess("jeeny", "order-A"))
    }

    @Test fun `confirmed null foreground departure clears handled fingerprint`() {
        val guard = AcceptedOrderGuard()
        guard.observeForegroundPackage("jeeny")
        guard.markAccepted("jeeny", "order-A")
        guard.observeForegroundPackage(null)
        assertTrue(guard.mayProcess("jeeny", "order-A"))
    }

    @Test fun `provider to provider foreground transition clears previous fingerprint`() {
        val guard = AcceptedOrderGuard()
        guard.observeForegroundPackage("jeeny")
        guard.markAccepted("jeeny", "order-A")
        guard.observeForegroundPackage("petra")
        guard.observeForegroundPackage("jeeny")
        assertTrue(guard.mayProcess("jeeny", "order-A"))
    }

    @Test fun `markHandled overwrites old fingerprint`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("jeeny", "order-A")
        guard.markHandled("jeeny", "order-B")
        assertFalse(guard.mayProcess("jeeny", "order-B"))
        assertTrue(guard.mayProcess("jeeny", "order-A"))
    }

    @Test fun `clear resets all state`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("jeeny", "order-A")
        guard.clear()
        assertTrue(guard.mayProcess("jeeny", "order-A"))
    }
}

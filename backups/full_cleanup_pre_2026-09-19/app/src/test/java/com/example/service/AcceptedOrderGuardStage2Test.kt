package com.example.service

import org.junit.Assert.*
import org.junit.Test

class AcceptedOrderGuardStage2Test {

    // Test 1: Same handled order blocks even after onNoActionableOrder
    @Test
    fun `handled order blocked after incomplete scan - redraw gap safety`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("jeeny", "order-A")
        guard.onNoActionableOrder("jeeny")
        assertFalse("incomplete scan must not clear handled fingerprint", guard.mayProcess("jeeny", "order-A"))
    }

    // Test 2: Different new legitimate order allowed even while old is still handled
    @Test
    fun `new legitimate order allowed while old is still handled`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("jeeny", "order-A")
        assertTrue("different fingerprint should pass", guard.mayProcess("jeeny", "order-B"))
    }

    // Test 3: Transient different-fingerprint does NOT erase old protection
    @Test
    fun `transient different fingerprint does not erase old handled fingerprint`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("jeeny", "order-A")
        // Call mayProcess with a different fingerprint — must NOT erase order-A
        assertTrue(guard.mayProcess("jeeny", "order-B"))
        // The original handled fingerprint must still be protected
        assertFalse("old handled fingerprint must survive transient different-fp scan", guard.mayProcess("jeeny", "order-A"))
    }

    // Test: foreground departure still clears (existing behavior preserved)
    @Test
    fun `foreground departure clears handled fingerprint`() {
        val guard = AcceptedOrderGuard()
        guard.observeForegroundPackage("jeeny")
        guard.markAccepted("jeeny", "order-A")
        guard.observeForegroundPackage(null)
        // null departure should NOT clear (existing behavior: null is ignored)
        guard.observeForegroundPackage("other.app")
        guard.observeForegroundPackage("jeeny")
        assertTrue("same order should be processable after full departure cycle", guard.mayProcess("jeeny", "order-A"))
    }

    // Test: markHandled overwrites (existing behavior preserved)
    @Test
    fun `markHandled overwrites old fingerprint`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("jeeny", "order-A")
        guard.markHandled("jeeny", "order-B")
        assertFalse("new fingerprint should block", guard.mayProcess("jeeny", "order-B"))
        assertTrue("old fingerprint should pass after overwrite", guard.mayProcess("jeeny", "order-A"))
    }

    // Test: clear() resets everything (existing behavior preserved)
    @Test
    fun `clear resets all state`() {
        val guard = AcceptedOrderGuard()
        guard.markAccepted("jeeny", "order-A")
        guard.clear()
        assertTrue(guard.mayProcess("jeeny", "order-A"))
    }
}

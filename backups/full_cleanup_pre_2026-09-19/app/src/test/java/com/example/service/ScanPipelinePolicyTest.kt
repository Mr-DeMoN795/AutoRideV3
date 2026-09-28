package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanPipelinePolicyTest {

    @Test
    fun `no recognizable order is NO_ORDER`() {
        assertEquals(
            ScanResultState.NO_ORDER,
            ScanResultClassifier.classify(false, false, false, true)
        )
    }

    @Test
    fun `partially rendered order is INCOMPLETE`() {
        assertEquals(
            ScanResultState.INCOMPLETE,
            ScanResultClassifier.classify(false, true, false, false)
        )
        assertEquals(
            ScanResultState.INCOMPLETE,
            ScanResultClassifier.classify(false, false, true, false)
        )
        assertEquals(
            ScanResultState.INCOMPLETE,
            ScanResultClassifier.classify(false, true, true, false)
        )
    }

    @Test
    fun `ready order is COMPLETE regardless of later condition outcome`() {
        assertEquals(
            ScanResultState.COMPLETE,
            ScanResultClassifier.classify(false, true, true, true)
        )
    }

    @Test
    fun `main settings guard is never an order`() {
        assertEquals(
            ScanResultState.NO_ORDER,
            ScanResultClassifier.classify(true, true, true, true)
        )
    }

    @Test
    fun `sufficient event source avoids root and incomplete source requires root`() {
        assertFalse(ScanSourcePolicy.requiresFullRoot(ScanResultState.COMPLETE))
        assertTrue(ScanSourcePolicy.requiresFullRoot(ScanResultState.INCOMPLETE))
        assertTrue(ScanSourcePolicy.requiresFullRoot(ScanResultState.NO_ORDER))
        assertFalse(
            "a throttle-suppressed scan never saw the tree, so it must not demand a fresh root",
            ScanSourcePolicy.requiresFullRoot(ScanResultState.SUPPRESSED)
        )
    }

    @Test
    fun `event source must be visible and belong to event package`() {
        assertTrue(ScanSourcePolicy.isUsable("taxi", "taxi", true))
        assertFalse(ScanSourcePolicy.isUsable("taxi", "other", true))
        assertFalse(ScanSourcePolicy.isUsable("taxi", "taxi", false))
        assertFalse(ScanSourcePolicy.isUsable("taxi", null, true))
        assertFalse(ScanSourcePolicy.isUsable("taxi", "taxi", true, hasParent = false))
    }

    @Test
    fun `incomplete scan relies on events and two millisecond fallback with no burst`() {
        assertTrue(IncompleteRetryPolicy.USES_EVENT_OR_FALLBACK)
        assertEquals(2L, IncompleteRetryPolicy.FALLBACK_DELAY_MS)
        assertTrue(IncompleteRetryPolicy.BURST_DELAYS_MS.isEmpty())
    }

    @Test
    fun `complete scan has no scheduled retry`() {
        assertEquals(EventScanFollowUp.NONE, EventScanPolicy.afterSource(ScanResultState.COMPLETE))
    }

    @Test
    fun `throttle suppressed scan is never re-promoted to a fresh root scan`() {
        // A genuine INCOMPLETE event-subtree scan promotes to FRESH_ROOT_NOW. A SUPPRESSED scan is
        // the throttle's "never examined the tree" signal: promoting it would defeat the 2 ms
        // rapid-fire CPU guard by re-birthing every suppressed event as an unthrottled full-root
        // walk. The retry belongs to the next event or the 2 ms fallback loop.
        assertEquals(EventScanFollowUp.NONE, EventScanPolicy.afterSource(ScanResultState.SUPPRESSED))
        assertFalse(ScanSourcePolicy.requiresFullRoot(ScanResultState.SUPPRESSED))
    }

    @Test
    fun `coalescer permits one running scan and preserves one meaningful later request`() {
        val gate = ScanRequestCoalescer()
        assertTrue(gate.request("jeeny"))
        assertFalse(gate.request("jeeny"))
        assertTrue(gate.isRunning)
        assertEquals("jeeny", gate.finishAndNext())
        assertTrue(gate.isRunning)
        assertNull(gate.finishAndNext())
        assertFalse(gate.isRunning)
    }

    @Test
    fun `newer package replaces stale pending request`() {
        val gate = ScanRequestCoalescer()
        assertTrue(gate.request("jeeny"))
        assertFalse(gate.request("jeeny"))
        assertFalse(gate.request("petra"))
        assertEquals("petra", gate.finishAndNext())
    }
}

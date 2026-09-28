package com.example.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleStateMonitorTest {

    @Test
    fun `defaults to no expectation and no hide reason`() {
        val monitor = BubbleStateMonitor()
        assertFalse(monitor.isExpected)
        assertEquals(BubbleStateMonitor.HideReason.NONE, monitor.currentHideReason)
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(true))
    }

    @Test
    fun `expectBubble arms the monitor and clears the hide reason`() {
        val monitor = BubbleStateMonitor()
        monitor.suppressFor(BubbleStateMonitor.HideReason.LOGOUT)
        monitor.expectBubble()
        assertTrue(monitor.isExpected)
        assertEquals(BubbleStateMonitor.HideReason.NONE, monitor.currentHideReason)
    }

    @Test
    fun `attached bubble never triggers recreate and resets the miss counter`() {
        val monitor = BubbleStateMonitor(maxMissingObservations = 2)
        monitor.expectBubble()
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(true))
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(true))
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(true))
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.RECREATE, monitor.reportObserved(false))
    }

    @Test
    fun `single transient miss is tolerated`() {
        val monitor = BubbleStateMonitor(maxMissingObservations = 2)
        monitor.expectBubble()
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertTrue(monitor.isExpected)
    }

    @Test
    fun `two consecutive misses trigger recreate and stay expected`() {
        val monitor = BubbleStateMonitor(maxMissingObservations = 2)
        monitor.expectBubble()
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.RECREATE, monitor.reportObserved(false))
        assertTrue(monitor.isExpected)
    }

    @Test
    fun `missing counter is reset by an attached observation`() {
        val monitor = BubbleStateMonitor(maxMissingObservations = 2)
        monitor.expectBubble()
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(true))
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.RECREATE, monitor.reportObserved(false))
    }

    @Test
    fun `recreate fires repeatedly while the bubble stays missing`() {
        val monitor = BubbleStateMonitor(maxMissingObservations = 2)
        monitor.expectBubble()
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.RECREATE, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.RECREATE, monitor.reportObserved(false))
    }

    @Test
    fun `suppressed bubble is never repaired regardless of misses`() {
        val monitor = BubbleStateMonitor(maxMissingObservations = 1)
        monitor.expectBubble()
        monitor.suppressFor(BubbleStateMonitor.HideReason.MANUAL)
        assertFalse(monitor.isExpected)
        assertEquals(BubbleStateMonitor.HideReason.MANUAL, monitor.currentHideReason)
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(true))
    }

    @Test
    fun `logout kill switch and service stopped reasons all suppress repairs`() {
        for (reason in listOf(
            BubbleStateMonitor.HideReason.LOGOUT,
            BubbleStateMonitor.HideReason.KILL_SWITCH,
            BubbleStateMonitor.HideReason.SUBSCRIPTION_EXPIRED,
            BubbleStateMonitor.HideReason.PERMISSION_REVOKED,
            BubbleStateMonitor.HideReason.SERVICE_STOPPED
        )) {
            val monitor = BubbleStateMonitor(maxMissingObservations = 1)
            monitor.expectBubble()
            monitor.suppressFor(reason)
            assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
            assertEquals(reason, monitor.currentHideReason)
        }
    }

    @Test
    fun `suppress then re-arm recovers expected behavior`() {
        val monitor = BubbleStateMonitor(maxMissingObservations = 1)
        monitor.expectBubble()
        monitor.suppressFor(BubbleStateMonitor.HideReason.LOGOUT)
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        monitor.expectBubble()
        assertEquals(BubbleStateMonitor.WatchdogDecision.RECREATE, monitor.reportObserved(false))
        assertTrue(monitor.isExpected)
    }

    @Test
    fun `recreate repeats after recovery then suppression halts it permanently`() {
        val monitor = BubbleStateMonitor(maxMissingObservations = 1)
        monitor.expectBubble()
        assertEquals(BubbleStateMonitor.WatchdogDecision.RECREATE, monitor.reportObserved(false))
        monitor.expectBubble()
        assertEquals(BubbleStateMonitor.WatchdogDecision.RECREATE, monitor.reportObserved(false))
        monitor.suppressFor(BubbleStateMonitor.HideReason.MANUAL)
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportObserved(false))
    }

    @Test
    fun `hold expects hold popup and never repairs normal bubble`() {
        val monitor = BubbleStateMonitor(maxMissingObservations = 1)
        monitor.expectHold()
        assertEquals(BubbleStateMonitor.ExpectedOverlay.HOLD, monitor.expectedOverlay)
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportBubbleObserved(false))
        assertEquals(BubbleStateMonitor.WatchdogDecision.RECREATE, monitor.reportHoldObserved(false))
    }

    @Test
    fun `complete returns expectation to normal bubble and automation off expects neither`() {
        val monitor = BubbleStateMonitor(maxMissingObservations = 1)
        monitor.expectHold()
        monitor.expectBubble()
        assertEquals(BubbleStateMonitor.ExpectedOverlay.NORMAL, monitor.expectedOverlay)
        assertEquals(BubbleStateMonitor.WatchdogDecision.RECREATE, monitor.reportBubbleObserved(false))
        monitor.suppressFor(BubbleStateMonitor.HideReason.MANUAL)
        assertEquals(BubbleStateMonitor.ExpectedOverlay.NONE, monitor.expectedOverlay)
        assertEquals(BubbleStateMonitor.WatchdogDecision.NO_ACTION, monitor.reportHoldObserved(false))
    }
}

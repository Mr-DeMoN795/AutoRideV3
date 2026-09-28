package com.example.location

import com.example.location.BlockedOrderWarnTracker.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedOrderWarnTrackerTest {

    // D — one temporary missing scan must NOT clear the warned order state.
    @Test
    fun `one temporary non-blocked scan preserves warned state`() {
        val tracker = BlockedOrderWarnTracker(graceMs = 5_000, absentScanLimit = 4)
        assertEquals(Outcome.SHOWN, tracker.onBlockedOrderSeen(1000L, "fp-A"))
        assertEquals("fp-A", tracker.fingerprint)

        assertEquals(Outcome.ORDER_TEMPORARILY_NOT_VISIBLE, tracker.onNonBlockedScan())
        assertEquals("fp-A", tracker.fingerprint)

        // Same blocked order seen again -> still silent (already shown).
        assertEquals(Outcome.ALREADY_SHOWN, tracker.onBlockedOrderSeen(1001L, "fp-A"))
        assertEquals("fp-A", tracker.fingerprint)
    }

    // D/E — several consecutive missing scans (still under grace) clear by scan count.
    @Test
    fun `several consecutive non-blocked scans clear warned state`() {
        val tracker = BlockedOrderWarnTracker(graceMs = 60_000, absentScanLimit = 4)
        tracker.onBlockedOrderSeen(1000L, "fp-A")

        assertEquals(Outcome.ORDER_TEMPORARILY_NOT_VISIBLE, tracker.onNonBlockedScan())
        assertEquals(Outcome.ORDER_TEMPORARILY_NOT_VISIBLE, tracker.onNonBlockedScan())
        assertEquals(Outcome.ORDER_TEMPORARILY_NOT_VISIBLE, tracker.onNonBlockedScan())
        // Fourth consecutive miss hits the limit -> ended.
        assertEquals(Outcome.ORDER_ENDED, tracker.onNonBlockedScan())
        assertNull(tracker.fingerprint)
    }

    // E — expiry by grace period: order absent long enough is forgotten.
    @Test
    fun `expiry by grace period clears warned state`() {
        val tracker = BlockedOrderWarnTracker(graceMs = 5_000, absentScanLimit = 500)
        tracker.onBlockedOrderSeen(1000L, "fp-A")
        assertEquals("fp-A", tracker.fingerprint)

        // Under grace -> preserved.
        assertNotEquals(Outcome.ORDER_ENDED, tracker.expireIfAbsent(1001L))

        // Past grace -> ended.
        assertEquals(Outcome.ORDER_ENDED, tracker.expireIfAbsent(6_001L))
        assertNull(tracker.fingerprint)
    }

    // E — once cleared, the same location can warn again (previously a false-silent case).
    @Test
    fun `cleared state allows previously-warned same location to warn again`() {
        val tracker = BlockedOrderWarnTracker(graceMs = 5_000, absentScanLimit = 4)
        assertEquals(Outcome.SHOWN, tracker.onBlockedOrderSeen(1000L, "fp-A"))
        repeat(4) { tracker.onNonBlockedScan() } // clears by scan limit
        assertNull(tracker.fingerprint)

        assertEquals(Outcome.SHOWN, tracker.onBlockedOrderSeen(9000L, "fp-A"))
        assertEquals("fp-A", tracker.fingerprint)
    }

    // F — a different new blocked order warns immediately (no waiting).
    @Test
    fun `different new blocked order warns immediately`() {
        val tracker = BlockedOrderWarnTracker(graceMs = 60_000, absentScanLimit = 500)
        assertEquals(Outcome.SHOWN, tracker.onBlockedOrderSeen(1000L, "fp-A"))

        val freshStart = System.currentTimeMillis()
        assertEquals(Outcome.NEW_BLOCKED_ORDER, tracker.onBlockedOrderSeen(freshStart, "fp-B"))
        assertEquals("fp-B", tracker.fingerprint)
    }

    // 4 — the same order re-warned repeatedly (and with a few transient missing scans) stays silent.
    @Test
    fun `same order stays silent across long window with transient gaps`() {
        val tracker = BlockedOrderWarnTracker(graceMs = 5_000, absentScanLimit = 40)
        tracker.onBlockedOrderSeen(1000L, "fp-A")

        var t = 1001L
        repeat(10) {
            assertEquals(Outcome.ALREADY_SHOWN, tracker.onBlockedOrderSeen(t, "fp-A"))
            t += 500L
            // One transient missing scan interspersed must not clear it.
            if (it % 3 == 0) {
                assertEquals(Outcome.ORDER_TEMPORARILY_NOT_VISIBLE, tracker.onNonBlockedScan())
            }
        }
        assertEquals("fp-A", tracker.fingerprint)
    }

    // 4 — expiry must NOT fire while the same order is continuously seen, even past 30s.
    @Test
    fun `expiry does not fire while same order keeps being seen`() {
        val tracker = BlockedOrderWarnTracker(graceMs = 5_000, absentScanLimit = 500)
        tracker.onBlockedOrderSeen(1000L, "fp-A")

        var t = 2000L
        while (t < 40_000L) {
            tracker.onBlockedOrderSeen(t, "fp-A") // refreshes last-seen every scan
            t += 1_000L
        }
        assertEquals("fp-A", tracker.fingerprint)

        // Order present throughout -> expiry sees a fresh timestamp, so no ORDER_ENDED.
        assertEquals(Outcome.ALREADY_SHOWN, tracker.expireIfAbsent(t))
    }
}

package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stage 3 — Fallback acquisition budget.
 *
 * The 2 ms fallback loop must keep acquiring the active window at 2 ms pace ONLY while a supported
 * taxi package is (or may be) foreground. An unsupported foreground currently acquires a huge
 * unrelated accessibility root every 2 ms and then discards it — pure waste. `shouldAcquire`
 * gates that acquisition: supported/unknown stays at the 2 ms floor, unsupported rechecks on a
 * slow interval. The 2 ms pacing constants and the event path are untouched.
 */
class FallbackAcquisitionPolicyTest {

    @Test
    fun `supported foreground keeps fast two millisecond acquisition`() {
        assertTrue(
            "supported foreground must stay at the 2 ms acquisition pace",
            FallbackAcquisitionPolicy.shouldAcquire(
                lastPackageSupported = true,
                lastAcquireElapsedRealtime = 0L,
                nowElapsedRealtime = FallbackAcquisitionPolicy.FAST_ACQUIRE_INTERVAL_MS
            )
        )
    }

    @Test
    fun `supported foreground never acquires faster than the two millisecond floor`() {
        assertFalse(FallbackAcquisitionPolicy.shouldAcquire(true, 0L, 0L))
        assertFalse(FallbackAcquisitionPolicy.shouldAcquire(true, 0L, 1L))
        assertFalse(FallbackAcquisitionPolicy.shouldAcquire(true, 100L, 100L))
    }

    @Test
    fun `unsupported foreground does not reacquire at the two millisecond pace`() {
        assertFalse(
            "an unsupported foreground must never reacquire its huge root every 2 ms",
            FallbackAcquisitionPolicy.shouldAcquire(false, 0L, FallbackAcquisitionPolicy.FAST_ACQUIRE_INTERVAL_MS)
        )
    }

    @Test
    fun `unsupported foreground rechecks at the slow interval so the package is re-learned`() {
        assertTrue(
            "an unsupported foreground must still be re-checked periodically",
            FallbackAcquisitionPolicy.shouldAcquire(false, 0L, FallbackAcquisitionPolicy.SLOW_RECHECK_INTERVAL_MS)
        )
    }

    @Test
    fun `unknown support state keeps fast acquisition until the environment is learned`() {
        assertTrue(FallbackAcquisitionPolicy.shouldAcquire(null, 0L, 0L))
        assertTrue(FallbackAcquisitionPolicy.shouldAcquire(null, 1000L, 1001L))
    }

    @Test
    fun `transition to unsupported never spins an extra acquisition inside the slow window`() {
        assertFalse(
            FallbackAcquisitionPolicy.shouldAcquire(false, 0L, FallbackAcquisitionPolicy.SLOW_RECHECK_INTERVAL_MS - 1L)
        )
    }

    @Test
    fun `fast constant equals the documented two millisecond fallback pacing`() {
        assertEquals(2L, FallbackAcquisitionPolicy.FAST_ACQUIRE_INTERVAL_MS)
        assertEquals(AutoClickerService.FALLBACK_POLL_DELAY_MS, FallbackAcquisitionPolicy.FAST_ACQUIRE_INTERVAL_MS)
    }

    @Test
    fun `slow recheck interval is far above the two millisecond floor and bounded`() {
        assertTrue("slow recheck must be slower than the 2 ms busy-spin floor", FallbackAcquisitionPolicy.SLOW_RECHECK_INTERVAL_MS >= 100L)
        assertTrue("slow recheck must stay responsive", FallbackAcquisitionPolicy.SLOW_RECHECK_INTERVAL_MS <= 5_000L)
    }

    @Test
    fun `the two millisecond pacing constants are never lowered`() {
        assertEquals(2L, AutoClickerService.SCAN_THROTTLE_MS)
        assertEquals(2L, AutoClickerService.FALLBACK_POLL_DELAY_MS)
    }

    @Test
    fun `identical timestamps still respect the configured budget`() {
        assertFalse(FallbackAcquisitionPolicy.shouldAcquire(true, 100L, 100L))
        assertFalse(FallbackAcquisitionPolicy.shouldAcquire(false, 100L, 100L))
    }
}
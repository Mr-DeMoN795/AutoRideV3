package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Regression test for the periodic fallback polling delay constant.
 *
 * Purpose: ensure the fallback poll interval in startPeriodicScanner() stays at the
 * configured value of 2 ms when the loop uses the named constant.
 * The immediate Accessibility-event scan path remains unchanged.
 *
 * The constant is deliberately placed in the companion object so it is testable
 * without instantiating AccessibilityService (which requires an Android context).
 */
class AutoClickerServicePollDelayTest {

    @Test
    fun `fallback poll delay is 2ms`() {
        assertEquals(
            "Fallback polling delay must use the configured 2 ms pacing",
            2L,
            AutoClickerService.FALLBACK_POLL_DELAY_MS
        )
    }

    @Test
    fun `scan throttle remains 2ms`() {
        // Scan throttle inside scanAndAcceptOrder() must NOT change —
        // it is a separate constant protecting against rapid-fire scans
        // from immediate Accessibility events.  We verify it stays at 2 ms
        // by checking the documented value in the companion object.
        assertEquals(
            "Scan throttle must stay at 2 ms for immediate event scans",
            2L,
            AutoClickerService.SCAN_THROTTLE_MS
        )
    }
}

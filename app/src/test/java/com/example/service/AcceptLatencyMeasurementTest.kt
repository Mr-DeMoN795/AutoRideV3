package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AcceptLatencyMeasurementTest {
    @Test
    fun `completed accept uses one correlated order and exact monotonic stages`() {
        val tracker = AcceptLatencyTracker()
        tracker.markOrderDetectable("candidate-a", 1_000_000L)
        tracker.markFieldsReady("candidate-a", 3_000_000L)
        tracker.bindAction("candidate-a", "action-a")
        tracker.markDecisionAccept("action-a", 5_000_000L)
        tracker.markLiveTarget("action-a", 8_000_000L)
        tracker.markClickRequested("action-a", 9_000_000L)
        tracker.markClickReturned("action-a", 11_000_000L)

        val result = tracker.completeAccepted("action-a")
        requireNotNull(result)
        assertEquals(2_000_000L, result.t0ToT1Nanos)
        assertEquals(2_000_000L, result.t1ToT2Nanos)
        assertEquals(3_000_000L, result.t2ToT3Nanos)
        assertEquals(1_000_000L, result.t3ToT4Nanos)
        assertEquals(2_000_000L, result.t4ToT5Nanos)
        assertEquals(10_000_000L, result.totalNanos)
        assertTrue(result.toLogLine().startsWith("ACCEPT_LATENCY provider=JEENY"))
        assertTrue(result.toLogLine().contains("total_ms=10.000"))
    }

    @Test
    fun `different candidate cannot inherit the previous orders timestamps`() {
        val tracker = AcceptLatencyTracker()
        tracker.markOrderDetectable("candidate-a", 1L)
        tracker.markFieldsReady("candidate-a", 2L)
        tracker.markOrderDetectable("candidate-b", 10L)
        tracker.markFieldsReady("candidate-b", 20L)
        tracker.bindAction("candidate-b", "action-b")
        tracker.markDecisionAccept("action-b", 30L)
        tracker.markLiveTarget("action-b", 40L)
        tracker.markClickRequested("action-b", 50L)
        tracker.markClickReturned("action-b", 60L)
        assertEquals(50L, tracker.completeAccepted("action-b")?.totalNanos)
    }

    @Test
    fun `reused candidate region cannot combine two order fingerprints`() {
        val tracker = AcceptLatencyTracker()
        tracker.markOrderDetectable("same-region", 1L)
        tracker.markFieldsReady("same-region", 2L)
        tracker.bindAction("same-region", "order-a")
        tracker.bindAction("same-region", "order-b")
        tracker.markDecisionAccept("order-b", 3L)
        tracker.markLiveTarget("order-b", 4L)
        tracker.markClickRequested("order-b", 5L)
        tracker.markClickReturned("order-b", 6L)
        assertNull(tracker.completeAccepted("order-b"))

        tracker.markOrderDetectable("same-region", 10L)
        tracker.markFieldsReady("same-region", 20L)
        tracker.bindAction("same-region", "order-b")
        tracker.markDecisionAccept("order-b", 30L)
        tracker.markLiveTarget("order-b", 40L)
        tracker.markClickRequested("order-b", 50L)
        tracker.markClickReturned("order-b", 60L)
        assertEquals(50L, tracker.completeAccepted("order-b")?.totalNanos)
    }

    @Test
    fun `incomplete failed or mismatched accepts never emit a sample`() {
        val tracker = AcceptLatencyTracker()
        tracker.markOrderDetectable("candidate", 1L)
        tracker.markFieldsReady("candidate", 2L)
        tracker.bindAction("candidate", "action")
        tracker.markDecisionAccept("action", 3L)
        assertNull(tracker.completeAccepted("other"))
        assertNull(tracker.completeAccepted("action"))
        assertNull(tracker.completeAccepted("action"))
    }

    @Test
    fun `navigation measurement is separate and records target through click return`() {
        val tracker = NavigationLatencyTracker()
        tracker.arm("nav-a", 100L)
        tracker.markTargetFound("nav-a", 200L)
        tracker.markClickRequested("nav-a", 230L)
        tracker.markClickReturned("nav-a", 260L)
        val result = tracker.complete("nav-a")
        requireNotNull(result)
        assertEquals(100L, result.n0ToN1Nanos)
        assertEquals(30L, result.n1ToN2Nanos)
        assertEquals(30L, result.n2ToN3Nanos)
        assertEquals(160L, result.totalNanos)
        assertTrue(result.toLogLine().startsWith("NAVIGATION_LATENCY provider=JEENY"))
    }

    @Test
    fun `navigation retry preserves first target time but final click attempt`() {
        val tracker = NavigationLatencyTracker()
        tracker.arm("nav", 0L)
        tracker.markTargetFound("nav", 100L)
        tracker.markClickRequested("nav", 110L)
        tracker.markClickReturned("nav", 120L)
        tracker.markTargetFound("nav", 200L)
        tracker.markClickRequested("nav", 210L)
        tracker.markClickReturned("nav", 220L)
        val result = tracker.complete("nav")
        requireNotNull(result)
        assertEquals(100L, result.n0ToN1Nanos)
        assertEquals(110L, result.n1ToN2Nanos)
        assertEquals(10L, result.n2ToN3Nanos)
        assertEquals(220L, result.totalNanos)
    }
}

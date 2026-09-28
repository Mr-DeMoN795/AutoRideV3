package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LatencyMeasurementWiringTest {
    private val engine =
        File("src/main/java/com/example/rebuild/automation/RebuildAutomationEngine.kt").readText()
    private val acceptExecutor =
        File("src/main/java/com/example/rebuild/automation/RebuildAcceptExecutor.kt").readText()
    private val clickExecutor =
        File("src/main/java/com/example/rebuild/automation/click/RebuildClickExecutor.kt").readText()
    private val latencyAdapter =
        File("src/main/java/com/example/service/ServiceRebuildLatency.kt").readText()
    private val tracker =
        File("src/main/java/com/example/service/LatencyMeasurement.kt").readText()
    private val confirmation =
        File("src/main/java/com/example/service/AcceptConfirmationCoordinator.kt").readText()
    private val navigation =
        File("src/main/java/com/example/service/PostAcceptNavigationExecutor.kt").readText()
    private val recovery =
        File("src/main/java/com/example/rebuild/automation/RebuildRecoveryPolicy.kt").readText()

    @Test
    fun `measurement uses monotonic nanos and aggregate lines contain no order identity`() {
        assertTrue(latencyAdapter.contains("SystemClock.elapsedRealtimeNanos()"))
        assertTrue(confirmation.contains("SystemClock.elapsedRealtimeNanos()"))
        assertTrue(navigation.contains("SystemClock.elapsedRealtimeNanos()"))
        assertFalse(tracker.contains("System.currentTimeMillis"))
        assertTrue(tracker.contains("ACCEPT_LATENCY provider=JEENY"))
        assertTrue(tracker.contains("NAVIGATION_LATENCY provider=JEENY"))
        for (privateField in listOf("phone", "address", "coordinate", "customer", "passenger")) {
            assertFalse(tracker.lowercase().contains(privateField))
        }
    }

    @Test
    fun `accept stages stay connected across rebuilt scanner click and confirmation`() {
        val t0 = engine.indexOf("latency.markOrderDetectable")
        val t1 = engine.indexOf("latency.markFieldsReady")
        val bind = engine.indexOf("latency.bindAction")
        val t2 = engine.indexOf("latency.markDecisionAccept")
        assertTrue(t0 >= 0 && t0 < t1 && t1 < bind && bind < t2)

        assertTrue(acceptExecutor.contains("latency.markLiveTarget(fingerprint)"))
        assertTrue(clickExecutor.contains("latency.markClickRequested"))
        assertTrue(clickExecutor.contains("TaxiClickTargetSafety.clickNative"))
        assertTrue(clickExecutor.contains("latency.markClickReturned"))
        assertTrue(
            clickExecutor.indexOf("latency.markClickRequested") <
                clickExecutor.indexOf("TaxiClickTargetSafety.clickNative")
        )
        assertTrue(
            clickExecutor.indexOf("TaxiClickTargetSafety.clickNative") <
                clickExecutor.indexOf("latency.markClickReturned")
        )
        assertTrue(confirmation.contains("acceptLatencyTracker.completeAccepted(acceptedEventId)"))
    }

    @Test
    fun `navigation latency stages remain ordered in extracted executor`() {
        val n1 = navigation.indexOf("navigationLatencyTracker.markTargetFound")
        val n2 = navigation.indexOf("navigationLatencyTracker.markClickRequested")
        val action = navigation.indexOf(
            "nativeTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)"
        )
        val n3 = navigation.indexOf("navigationLatencyTracker.markClickReturned")
        assertTrue(n1 >= 0 && n1 < n2 && n2 < action && action < n3)
        assertTrue(navigation.contains("Diagnostics.logNavigationLatency"))
    }

    @Test
    fun `scanner pacing is bounded by rebuild recovery policy`() {
        assertTrue(recovery.contains("BURST_DELAYS_MS = longArrayOf(2L, 8L, 16L, 32L)"))
        assertTrue(recovery.contains("SUPPORTED_RECOVERY_MS = 100L"))
        assertTrue(recovery.contains("UNSUPPORTED_RECOVERY_MS = 500L"))
        assertFalse(tracker.contains("delay("))
        assertFalse(tracker.contains("Thread.sleep"))
    }
}

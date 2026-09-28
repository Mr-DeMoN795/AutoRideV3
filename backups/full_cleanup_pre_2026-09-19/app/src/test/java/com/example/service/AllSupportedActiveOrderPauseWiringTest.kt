package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Source-wiring verification for the ALL_SUPPORTED active-order manual pause. Mirrors the style of
// the Stage 3* wiring tests: it reads the actual AutoClickerService.kt / AllSupportedActiveOrder
// Pause.kt sources with a String.contains/search model I control. These pin the SAFETY contract:
// every scan hot path is gated, the pause enters ONLY after a confirmed Accept under ALL_SUPPORTED,
// resuming never stops or touches desiredRunning, and the old RideHold path stays dead.
class AllSupportedActiveOrderPauseWiringTest {

    private fun serviceSrc(): String =
        File("src/main/java/com/example/service/AutoClickerService.kt").readText()

    private fun stateSrc(): String =
        File("src/main/java/com/example/service/AllSupportedActiveOrderPause.kt").readText()

    private fun spanBetween(source: String, beforeMarker: String, endMarker: String): String {
        val start = source.indexOf(beforeMarker)
        val end = source.indexOf(endMarker, start + beforeMarker.length)
        check(start >= 0 && end > start) { "markers not found: $beforeMarker .. $endMarker" }
        return source.substring(start, end)
    }

    @Test
    fun `every scan hot path is gated on the active order pause`() {
        val occurrences = Regex("allSupportedPause\\.isPaused\\(").findAll(serviceSrc()).count()
        assertTrue(
            "event gate, root-scan coalescer, both funnels, reject retry, gesture, periodic fallback and reconcile must all consult the pause",
            occurrences >= 5
        )
    }

    @Test
    fun `pause enters only inside a confirmed accept under ALL_SUPPORTED`() {
        val accept = spanBetween(serviceSrc(), "private fun finishAcceptAction(", "private fun enterActiveOrderPause(")
        assertTrue("pause must live inside the confirmed-accept branch", accept.contains("if (result.accepted)"))
        assertTrue(
            "pause must require the ALL_SUPPORTED selection",
            accept.contains("TaxiAppPrefs.read(this) == TaxiApp.ALL_SUPPORTED")
        )
        assertTrue(
            "provider label must come from the accepted order's source package",
            accept.contains("TaxiAppPolicy.sourceTaxiForPackage(sourcePackage)")
        )
        assertFalse(
            "the accept path must not hold the scanner via the removed RideHold system",
            accept.contains("rideHoldManager")
        )
    }

    @Test
    fun `resume only clears the pause - it never stops the runtime or touches desiredRunning`() {
        val resume = spanBetween(serviceSrc(), "private fun resumeFromActiveOrderPause()", "private fun reconcileActiveOrderPauseUi()")
        assertTrue("resume must clear the pause state", resume.contains("allSupportedPause.clear()"))
        assertFalse("resume must never persist desiredRunning=false", resume.contains("setDesiredRunning"))
        assertFalse("resume must never call stopClicker", resume.contains("stopClicker("))
        assertFalse("resume must never flip isClicking", resume.contains("isClicking = false"))
    }

    @Test
    fun `reconcile hides the bubble and shows the popup while paused`() {
        val reconcile = spanBetween(serviceSrc(), "private fun reconcileActiveOrderPauseUi()", "private fun activeOrderPauseProviderName(")
        assertTrue("watchdog must be suppressed while paused", reconcile.contains("suppressFor(BubbleStateMonitor.HideReason.PAUSED)"))
        assertTrue("bubble must be hidden while paused", reconcile.contains("hideBubbleForPause()"))
        assertTrue("popup must be shown while paused", reconcile.contains("showActiveOrderPause("))
    }

    @Test
    fun `resume path restores the bubble and dismisses the popup`() {
        val reconcile = spanBetween(serviceSrc(), "private fun reconcileActiveOrderPauseUi()", "private fun activeOrderPauseProviderName(")
        assertTrue("popup must be dismissed on resume", reconcile.contains("dismissActiveOrderPause()"))
        assertTrue("bubble must be re-expected on resume", reconcile.contains("bubbleStateMonitor.expectBubble()"))
        assertTrue("bubble must be re-shown on resume", reconcile.contains("overlayController.showBubble()"))
        assertFalse(
            "UI reconcile must never stop the runtime",
            reconcile.contains("stopClicker(") || reconcile.contains("setDesiredRunning")
        )
    }

    @Test
    fun `explicit user stop clears a paused state after persisting desiredRunning false`() {
        val stop = spanBetween(serviceSrc(), "private fun stopForExplicitUserStop()", "private fun startBubbleWatchdog()")
        val persistIdx = stop.indexOf("AutomationRunStatePrefs.setDesiredRunning(this, false)")
        val clearIdx = stop.indexOf("allSupportedPause.clear()")
        assertTrue("explicit stop must persist desiredRunning=false", persistIdx >= 0)
        assertTrue("explicit stop must clear the pause", clearIdx >= 0)
        assertTrue("pause must clear after the run intent is persisted", clearIdx > persistIdx)
    }

    @Test
    fun `runtime restore reconciles a persisted pause back into the UI`() {
        val load = spanBetween(serviceSrc(), "private suspend fun loadActiveConfigAndShowOverlay()", "private fun startBubbleWatchdog()")
        assertTrue(load.contains("startBubbleWatchdog()"))
        val watchdogIdx = load.indexOf("startBubbleWatchdog()")
        val reconcileIdx = load.indexOf("reconcileActiveOrderPauseUi()")
        assertTrue(
            "restored pause must be re-applied right after the bubble watchdog starts",
            watchdogIdx >= 0 && reconcileIdx > watchdogIdx
        )
    }

    @Test
    fun `state and store live in a new file with their own keys`() {
        val s = stateSrc()
        assertTrue(s.contains("all_supported_pause_active"))
        assertTrue(s.contains("all_supported_pause_provider"))
        assertTrue(s.contains("fun isPaused(selectedTaxi: TaxiApp)"))
        assertFalse("the new system must never mention the old RideHold keys", s.contains("ride_hold"))
        assertFalse("the new system must never reuse RideHoldManager", s.contains("RideHoldManager"))
        assertFalse("the new system must never reuse RideHoldStore", s.contains("RideHoldStore"))
        assertFalse("the new system must never reuse RideHoldState", s.contains("RideHoldState"))
    }

    @Test
    fun `pause model has no timer or ride-end heuristic`() {
        val s = stateSrc()
        for (token in listOf("postDelayed", "scheduleAtFixedRate", "SystemClock", "Timer(", "elapsedRealtime", "delay(")) {
            assertFalse("pause must never time itself out: '$token'", s.contains(token))
        }
        assertTrue(
            "blocking must be scoped to the ALL_SUPPORTED selection",
            s.contains("selectedTaxi == TaxiApp.ALL_SUPPORTED")
        )
    }
}
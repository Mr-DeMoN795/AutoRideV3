package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RuntimeRestoreWiringTest {
    private val base = File(if (File("src/main").exists()) "." else "app")
    private fun source(path: String) = File(base, "src/main/java/com/example/$path").readText()
    private fun compact(text: String) = text.replace(Regex("\\s+"), " ")

    private val service = source("service/AutoClickerService.kt")
    private val serviceC = compact(service)
    private val watchdog = source("service/BubbleWatchdogController.kt")
    private val eligibility = source("service/AutomationEligibilityGate.kt")

    private fun bodyBetween(before: String, after: String): String {
        val start = serviceC.indexOf(before)
        val end = serviceC.indexOf(after, start + before.length)
        assertTrue("marker missing: $before", start >= 0)
        assertTrue("closing marker missing: $after", end > start)
        return serviceC.substring(start, end)
    }

    @Test
    fun `manual run persists desired state only after kill switch and subscription gates`() {
        val span = bodyBetween("ACTION_START_OVERLAY -> {", "ACTION_STOP_OVERLAY -> {")
        val gate = span.indexOf("AutomationEligibilityGate.canStartFromVerifiedRuntime(this, scannerPrefs)")
        val persist = span.indexOf("AutomationRunStatePrefs.setDesiredRunning(this, true)")
        assertTrue(gate >= 0 && persist > gate)
        assertTrue(span.contains("loadActiveConfigAndShowOverlay()"))
        assertTrue(eligibility.contains("RemoteKillSwitch.isAppDisabled(context)"))
        assertTrue(eligibility.contains("SubscriptionRuntimeState.current("))
        assertTrue(eligibility.contains("SubscriptionUiPolicy.canUseProtectedAutomation("))
    }

    @Test
    fun `explicit stop clears desired state before stopping runtime`() {
        val span = bodyBetween("private fun stopForExplicitUserStop()", "private fun startClicker()")
        val persist = span.indexOf("AutomationRunStatePrefs.setDesiredRunning(this, false)")
        val stop = span.indexOf("stopClicker()")
        val remove = span.indexOf("removeOverlay()")
        assertTrue(persist >= 0 && stop > persist && remove > stop)
    }

    @Test
    fun `service remains sticky and restores on null intent and service connection`() {
        val start = bodyBetween("override fun onStartCommand(", "override fun onServiceConnected()")
        assertTrue(start.contains("if (intent == null)"))
        assertTrue(start.contains("attemptRestoreDesiredAutomation()"))
        assertTrue(start.contains("return START_STICKY"))

        val connected = bodyBetween(
            "override fun onServiceConnected()",
            "private fun configureAccessibilityServiceScope()"
        )
        assertTrue(connected.contains("attemptRestoreDesiredAutomation()"))
    }

    @Test
    fun `restore reuses persisted subscription and all service side gates`() {
        val span = bodyBetween(
            "private fun attemptRestoreDesiredAutomation()",
            "private fun stopForExplicitUserStop()"
        )
        assertTrue(span.contains("AutomationRunStatePrefs.isDesiredRunning(this)"))
        assertTrue(span.contains("AutomationEligibilityGate.restoreDecision("))
        assertTrue(span.contains("loadActiveConfigAndShowOverlay()"))
        assertTrue(eligibility.contains("RestoreEligibility.decide("))
        assertTrue(eligibility.contains("SubscriptionStateStore.load("))
        assertTrue(eligibility.contains("Settings.canDrawOverlays(context)"))
        assertFalse(
            eligibility.substringAfter("fun restoreDecision").contains("SubscriptionRuntimeState.current(")
        )
    }

    @Test
    fun `shared start path rechecks gates then starts notification scanner bubble and watchdog`() {
        val span = bodyBetween(
            "private suspend fun loadActiveConfigAndShowOverlay()",
            "private fun attemptRestoreDesiredAutomation()"
        )
        val gate = span.indexOf("AutomationEligibilityGate.canEnterRunningState(")
        val notification = span.indexOf("showServiceNotification()")
        assertTrue(gate >= 0 && notification > gate)
        assertTrue(eligibility.contains("AutomationRunStatePrefs.isDesiredRunning(context)"))
        assertTrue(eligibility.contains("SubscriptionStateStore.load("))
        assertTrue(eligibility.contains("Settings.canDrawOverlays(context)"))
        assertTrue(span.contains("startClicker()"))
        assertTrue(span.contains("overlayController.showBubble()"))
        assertTrue(span.contains("bubbleWatchdogController.start()"))
    }

    @Test
    fun `watchdog implementation is outside service and stops with automation`() {
        assertFalse(service.contains("fun startBubbleWatchdog"))
        assertTrue(watchdog.contains("while (isActive && automationActive())"))
        assertTrue(watchdog.contains("overlay.showBubble()"))
        assertFalse(watchdog.contains("setDesiredRunning"))
    }

    @Test
    fun `onDestroy does not erase the persisted user run intent`() {
        val span = bodyBetween("override fun onDestroy()", "private fun showServiceNotification()")
        assertFalse(span.contains("setDesiredRunning"))
    }
}

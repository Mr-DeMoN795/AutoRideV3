package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Stage 3D — Runtime bubble/app restoration: source wiring verification.
 *
 * Pure behavior is verified by AutomationRunStatePrefsTest and RestoreEligibilityTest. This file
 * verifies the AutoClickerService INTEGRATION wiring: manual RUN persists desiredRunning=true only
 * after the start gates pass, the ONLY explicit-stop paths persist desiredRunning=false, no
 * interior cleanup path (onDestroy / stopClicker / ACTION_RELOAD_CONFIG / removeOverlay) clears the
 * intent, START_STICKY is retained, and both restore triggers (onServiceConnected + null-intent
 * onStartCommand) route through the single idempotent coordinator that reuses the shared
 * loadActiveConfigAndShowOverlay -> (startForeground + bubble + watchdog) start path.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Stage3DRuntimeRestoreWiringTest {

    private fun src(path: String): String =
        File("src/main/java/$path").readText()

    private fun compact(text: String): String =
        text.replace(Regex("\\s+"), " ")

    private val serviceSrc by lazy { src("com/example/service/AutoClickerService.kt") }
    private val serviceC by lazy { compact(serviceSrc) }

    private fun bodyBetween(beforeMarker: String, endMarker: String): String {
        val c = serviceC
        val start = c.indexOf(beforeMarker)
        val end = c.indexOf(endMarker, start + beforeMarker.length)
        assertTrue("marker must exist: $beforeMarker", start >= 0)
        assertTrue("closing marker must exist after: $endMarker", end > start)
        return c.substring(start, end)
    }

    @Test
    fun `manual run persists desiredRunning only after both start gates pass`() {
        val startSpan = bodyBetween(
            "ACTION_START_OVERLAY -> {",
            "ACTION_STOP_OVERLAY -> {"
        )
        // Gates must be evaluated before the intent is persisted.
        val killSwitchIdx = startSpan.indexOf("RemoteKillSwitch.isAppDisabled(this)")
        val subscriptionIdx = startSpan.indexOf("SubscriptionUiPolicy.canUseProtectedAutomation(")
        val persistIdx = startSpan.indexOf("AutomationRunStatePrefs.setDesiredRunning(this, true)")
        assertTrue("kill switch gate must be present", killSwitchIdx >= 0)
        assertTrue("subscription gate must be present", subscriptionIdx >= 0)
        assertTrue("persist call must exist", persistIdx >= 0)
        assertTrue(
            "the intent must be persisted only inside the gate-pass branch",
            persistIdx > subscriptionIdx && persistIdx > killSwitchIdx
        )
        assertTrue(
            "manual run must still launch through the shared start path",
            startSpan.contains("loadActiveConfigAndShowOverlay()")
        )
    }

    @Test
    fun `ACTION_STOP_OVERLAY routes through the explicit-user-stop helper`() {
        val stopSpan = bodyBetween(
            "ACTION_STOP_OVERLAY -> {",
            "ACTION_RELOAD_CONFIG -> {"
        )
        assertTrue(
            "explicit stop must route through stopForExplicitUserStop()",
            stopSpan.contains("stopForExplicitUserStop()")
        )
        assertTrue(
            "stop path must not inline stopClicker/removeOverlay separately",
            !stopSpan.contains("stopClicker()")
        )
    }

    @Test
    fun `bubble close control restored routes through explicit user stop`() {
        val close = bodyBetween(
            "overlayController = OverlayController(this)",
            "isServiceRunning = true"
        )
        assertTrue(
            "bubble close X must route through stopForExplicitUserStop()",
            close.contains("stopForExplicitUserStop()")
        )
        assertTrue(
            "OverlayController must be constructed with the trailing OnCloseRequested lambda",
            close.contains("OverlayController(this) {")
        )
    }

    @Test
    fun `explicit user stop helper persists desiredRunning false before stopping runtime`() {
        val stop = bodyBetween(
            "private fun stopForExplicitUserStop()",
            "private fun startBubbleWatchdog()"
        )
        val persistIdx = stop.indexOf("AutomationRunStatePrefs.setDesiredRunning(this, false)")
        val stopClickerIdx = stop.indexOf("stopClicker()")
        val removeIdx = stop.indexOf("removeOverlay()")
        assertTrue("desiredRunning=false must be persisted", persistIdx >= 0)
        assertTrue("stopClicker() must be called", stopClickerIdx > persistIdx)
        assertTrue("removeOverlay() must be called", removeIdx > stopClickerIdx)
    }

    @Test
    fun `onDestroy never clears desiredRunning`() {
        val destroy = bodyBetween(
            "override fun onDestroy()",
            "private val NOTIFICATION_ID"
        )
        assertFalse(
            "process/service teardown must NOT erase the user run intent",
            destroy.contains("setDesiredRunning")
        )
    }

    @Test
    fun `stopClicker never clears desiredRunning`() {
        val stopClicker = bodyBetween(
            "private fun stopClicker(",
            "private fun removeOverlay("
        )
        assertTrue("stopClicker body must exist", stopClicker.isNotEmpty())
        assertFalse(
            "the pure runtime stopper must not erase the user run intent",
            stopClicker.contains("setDesiredRunning")
        )
    }

    @Test
    fun `ACTION_RELOAD_CONFIG preserves desiredRunning`() {
        val reload = bodyBetween(
            "ACTION_RELOAD_CONFIG -> {",
            "if (intent == null)"
        )
        assertFalse(
            "config reload must preserve desiredRunning=true (it is a reload, not a stop)",
            reload.contains("setDesiredRunning")
        )
        assertTrue(
            "config reload must still use stopClicker(cancelPendingSounds=false) + shared start path",
            reload.contains("loadActiveConfigAndShowOverlay()")
        )
    }

    @Test
    fun `service is START_STICKY and null intent routes to the restore coordinator`() {
        val startCommand = bodyBetween(
            "override fun onStartCommand(",
            "override fun onServiceConnected()"
        )
        assertTrue(
            "START_STICKY must be retained so the system can recreate the service",
            startCommand.contains("return START_STICKY")
        )
        assertTrue(
            "null intent (resurrected service) must route to the restore coordinator",
            startCommand.contains("if (intent == null)") &&
                startCommand.indexOf("attemptRestoreDesiredAutomation()") >
                startCommand.indexOf("if (intent == null)")
        )
    }

    @Test
    fun `onServiceConnected routes to the restore coordinator`() {
        val connected = bodyBetween(
            "override fun onServiceConnected()",
            "private var lastScanTime"
        )
        assertTrue(
            "accessibility-service connection must be a restore trigger",
            connected.contains("attemptRestoreDesiredAutomation()")
        )
    }

    @Test
    fun `restore coordinator is idempotent, gated, and uses the shared start path`() {
        val rest = bodyBetween(
            "private fun attemptRestoreDesiredAutomation()",
            "private fun stopForExplicitUserStop()"
        )
        assertTrue("fast path must bail out when desire is false", rest.contains("isDesiredRunning(this)"))
        assertTrue("must bail out when already scanning", rest.contains("isClicking"))
        assertTrue(
            "duplicate-concurrent restore must be guarded",
            rest.contains("restoreAttemptInFlight")
        )
        assertTrue(
            "restore must be gated through the kill switch",
            rest.contains("RemoteKillSwitch.isAppDisabled(this)")
        )
        assertTrue(
            "restore must be gated through the subscription policy",
            rest.contains("SubscriptionUiPolicy.canUseProtectedAutomation(")
        )
        assertTrue(
            "restore must be gated through the overlay permission",
            rest.contains("Settings.canDrawOverlays(this)")
        )
        assertTrue(
            "restore must consult the pure decision matrix",
            rest.contains("RestoreEligibility.decide(")
        )
        assertTrue(
            "restore must reuse the shared start path (foreground + bubble + watchdog)",
            rest.contains("loadActiveConfigAndShowOverlay()")
        )
    }

    @Test
    fun `watchdog loop is guarded on isClicking so it can never spin while stopped`() {
        val watchdog = bodyBetween(
            "private fun startBubbleWatchdog()",
            "private fun startClicker()"
        )
        assertTrue(
            "watchdog MUST loop only while isClicking=true",
            watchdog.contains("while (isActive && isClicking)")
        )
        assertTrue(
            "watchdog MUST re-show the bubble when the monitor still expects one",
            watchdog.contains("showBubble(")
        )
        assertTrue(
            "watchdog MUST never erase the user run intent",
            !watchdog.contains("setDesiredRunning")
        )
    }

    @Test
    fun `shared start path proves restored runs get foreground, bubble, and watchdog`() {
        val start = bodyBetween(
            "private suspend fun loadActiveConfigAndShowOverlay()",
            "private fun attemptRestoreDesiredAutomation()"
        )
        assertTrue(
            "restored run must call showServiceNotification() (which calls startForeground)",
            start.contains("showServiceNotification()")
        )
        assertTrue(
            "restored run must recreate the bubble",
            start.contains("overlayController.showBubble(")
        )
        assertTrue(
            "restored run must restart the watchdog",
            start.contains("startBubbleWatchdog()")
        )
    }

    @Test
    fun `restore gate reads the persisted subscription store so it survives process death`() {
        val rest = bodyBetween(
            "private fun attemptRestoreDesiredAutomation()",
            "private fun stopForExplicitUserStop()"
        )
        assertTrue(
            "restore must read subscription through SubscriptionStateStore.load() (persisted, uid-scoped, expiry-checked) " +
                "instead of the process-local volatile runtime",
            rest.contains("SubscriptionStateStore.load(")
        )
        assertFalse(
            "restore must not rely on in-memory SubscriptionRuntimeState that a cold process cannot populate",
            rest.contains("SubscriptionRuntimeState.current(")
        )
    }

    @Test
    fun `shared start path re-validates intent and gates after the config load suspension`() {
        val start = bodyBetween(
            "private suspend fun loadActiveConfigAndShowOverlay()",
            "private fun attemptRestoreDesiredAutomation()"
        )
        assertTrue(
            "the post-suspension re-check must consult the persisted intent",
            start.contains("AutomationRunStatePrefs.isDesiredRunning(this@AutoClickerService)")
        )
        assertTrue(
            "the post-suspension re-check must re-apply the persisted subscription store",
            start.contains("SubscriptionStateStore.load(")
        )
        assertTrue(
            "the post-suspension re-check must re-apply the kill switch",
            start.contains("RemoteKillSwitch.isAppDisabled(this@AutoClickerService)")
        )
        assertTrue(
            "the post-suspension re-check must re-apply the overlay permission",
            start.contains("Settings.canDrawOverlays(this@AutoClickerService)")
        )
        val gateIdx = start.indexOf("AutomationRunStatePrefs.isDesiredRunning(this@AutoClickerService)")
        val startIdx = start.indexOf("showServiceNotification()")
        assertTrue(
            "gates must be re-checked BEFORE the foreground + bubble + scanner start",
            gateIdx >= 0 && startIdx > gateIdx
        )
    }

    @Test
    fun `start suppression guards the explicit user stop when the intent was cleared during load`() {
        assertTrue(
            "a stale-intent start must be suppressed rather than resumed",
            serviceC.contains("START_SUPPRESSED reason=intent_or_gate_stale")
        )
    }
}
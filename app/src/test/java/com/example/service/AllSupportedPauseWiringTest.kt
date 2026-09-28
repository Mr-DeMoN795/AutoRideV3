package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AllSupportedPauseWiringTest {
    private val base = File(if (File("src/main").exists()) "." else "app")
    private fun source(path: String) = File(base, "src/main/java/com/example/$path").readText()

    private val service = source("service/AutoClickerService.kt")
    private val engine = source("rebuild/automation/RebuildAutomationEngine.kt")
    private val rejectExecutor = source("rebuild/automation/RebuildRejectExecutor.kt")
    private val confirmation = source("service/AcceptConfirmationCoordinator.kt")
    private val controller = source("service/ActiveOrderPauseController.kt")
    private val state = source("service/AllSupportedActiveOrderPause.kt")

    @Test
    fun `rebuilt scan and reject retry remain pause gated`() {
        assertTrue(service.contains("paused = { mode -> allSupportedPause.isPaused(mode) }"))
        assertTrue(engine.contains("paused(config.selectedMode)"))
        assertTrue(rejectExecutor.contains("paused(configProvider().selectedMode)"))
    }

    @Test
    fun `confirmed accept delegates pause entry to extracted controller`() {
        assertTrue(service.contains("enterActiveOrderPause = { activeOrderPauseController.enter(it) }"))
        assertTrue(confirmation.contains("PostAcceptNavigationRoute.SKIP_AND_PAUSE"))
        assertTrue(confirmation.contains("enterActiveOrderPause(it)"))
    }

    @Test
    fun `resume clears pause and asks the rebuilt engine for an immediate scan`() {
        assertTrue(controller.contains("pause.clear()"))
        assertTrue(controller.contains("requestImmediateScan()"))
        assertFalse(controller.contains("setDesiredRunning"))
        assertFalse(controller.contains("stopClicker"))
    }

    @Test
    fun `pause model remains manual and timer free`() {
        assertTrue(state.contains("all_supported_pause_active"))
        assertTrue(state.contains("all_supported_pause_provider"))
        assertTrue(state.contains("fun isPaused(selectedTaxi: TaxiApp)"))
        for (token in listOf("postDelayed", "scheduleAtFixedRate", "Timer(", "elapsedRealtime", "delay(")) {
            assertFalse("pause state must not contain $token", state.contains(token))
        }
    }
}

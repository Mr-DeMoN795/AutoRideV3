package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PostAcceptContinuationTest {
    private val base = File(if (File("src/main").exists()) "." else "app")
    private fun source(path: String) = File(base, "src/main/java/com/example/$path").readText()

    @Test
    fun `confirmed accepts are deduplicated and continue through confirmation coordinator`() {
        val confirmation = source("service/AcceptConfirmationCoordinator.kt")
        val engine = source("rebuild/automation/RebuildAutomationEngine.kt")
        val service = source("service/AutoClickerService.kt")
        assertTrue(confirmation.contains("acceptedOrderGuard.markAccepted("))
        assertTrue(engine.contains("mayProcessOrder(snapshot.packageName, fingerprint)"))
        assertTrue(service.contains("acceptedOrderGuard.mayProcess(pkg, orderId)"))
    }

    @Test
    fun `legacy RideHold runtime is absent`() {
        assertFalse(File(base, "src/main/java/com/example/service/RideHoldManager.kt").exists())
        val safety = source("service/TaxiActionSafety.kt")
        assertTrue(safety.contains("persistentHoldActivated: Boolean = false"))
        assertFalse(safety.contains("RideHoldManager"))
    }

    @Test
    fun `bubble close uses explicit user stop`() {
        val service = source("service/AutoClickerService.kt")
        val closeIdx = service.indexOf("OverlayController(this) {")
        val stopIdx = service.indexOf("stopForExplicitUserStop()", closeIdx)
        assertTrue(closeIdx >= 0 && stopIdx > closeIdx)
    }

    @Test
    fun `post accept pause presentation is outside AutoClickerService`() {
        val service = source("service/AutoClickerService.kt")
        val controller = source("service/ActiveOrderPauseController.kt")
        assertTrue(service.contains("activeOrderPauseController"))
        assertTrue(controller.contains("overlay.showActiveOrderPause"))
        assertFalse(service.contains("fun resumeFromActiveOrderPause"))
        assertFalse(service.contains("fun reconcileActiveOrderPauseUi"))
    }
}

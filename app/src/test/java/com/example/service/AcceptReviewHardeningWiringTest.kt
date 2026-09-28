package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AcceptReviewHardeningWiringTest {
    private val service =
        File("src/main/java/com/example/service/AutoClickerService.kt").readText()
    private val coordinator =
        File("src/main/java/com/example/service/AcceptConfirmationCoordinator.kt").readText()
    private val classifier =
        File("src/main/java/com/example/service/AcceptConfirmationClassifier.kt").readText()
    private val acceptExecutor =
        File("src/main/java/com/example/rebuild/automation/RebuildAcceptExecutor.kt").readText()

    @Test
    fun `missing or foreign provider root never confirms accept`() {
        assertTrue(classifier.contains(
            "confirmRoot == null || confirmRoot.packageName?.toString() != sourcePackage"
        ))
        val guard = classifier.substringAfter(
            "confirmRoot == null || confirmRoot.packageName?.toString() != sourcePackage"
        ).substringBefore("val snapshot")
        assertTrue(guard.contains("AcceptanceConfirmationPolicy.Result.AMBIGUOUS"))
        assertFalse(guard.contains("CONFIRMED_GONE"))
    }

    @Test
    fun `stop reload or provider change aborts before confirmed side effects`() {
        val stale = coordinator.indexOf(
            "!automationActive() || actionContextVersion() != expectedContextVersion"
        )
        val root = coordinator.indexOf("rootResolver.findPackageRoot(sourcePackage)")
        val confirmed = coordinator.indexOf("if (confirmation.confirmed)")
        assertTrue(stale >= 0 && stale < root && root < confirmed)
        val beforeConfirmed = coordinator.substring(stale, confirmed)
        assertFalse(beforeConfirmed.contains("acceptedOrderGuard.markAccepted"))
        assertFalse(beforeConfirmed.contains("acceptSoundScheduler.schedule("))
        assertFalse(beforeConfirmed.contains("postAcceptNavigationScheduler.schedule("))
    }

    @Test
    fun `unconfirmed accept attempts stay bounded and reset on success stop or foreground change`() {
        assertTrue(service.contains("private const val MAX_ACCEPT_CONFIRM_ATTEMPTS = 2"))
        assertTrue(service.contains("maxAttempts = MAX_ACCEPT_CONFIRM_ATTEMPTS"))
        assertTrue(coordinator.contains("confirmationAttempts >= maxAttempts"))
        assertTrue(coordinator.contains("fun resetAttempts()"))
        assertTrue(coordinator.substringAfter("if (confirmation.confirmed)")
            .contains("resetAttempts()"))
        assertTrue(service.substringAfter("private fun stopClicker(")
            .contains("acceptConfirmationCoordinator.resetAttempts()"))
        assertTrue(service.substringAfter("private fun observeForegroundPackage(")
            .contains("acceptConfirmationCoordinator.resetAttempts()"))
    }

    @Test
    fun `confirmation fingerprint comes from the fresh rebuilt provider snapshot`() {
        assertTrue(acceptExecutor.contains("fresh.identityPriceToken"))
        assertTrue(acceptExecutor.contains("fresh.identityTimeToken"))
        assertTrue(service.contains("fallbackPrice = price"))
        assertTrue(service.contains("fallbackTime = eta"))
        assertTrue(classifier.contains("observedOrderId = snapshot?.fingerprint"))
        assertTrue(classifier.contains("requiredFieldsReady = snapshot?.complete == true"))
    }
}

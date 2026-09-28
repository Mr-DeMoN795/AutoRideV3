package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AcceptConfirmationWindowWiringTest {
    private val service =
        File("src/main/java/com/example/service/AutoClickerService.kt").readText()
    private val coordinator =
        File("src/main/java/com/example/service/AcceptConfirmationCoordinator.kt").readText()
    private val classifier =
        File("src/main/java/com/example/service/AcceptConfirmationClassifier.kt").readText()

    @Test
    fun `service preserves confirmation constants and delegates the lifecycle`() {
        assertTrue(service.contains("private const val ACCEPT_CONFIRMATION_WINDOW_MS = 1_500L"))
        assertTrue(service.contains("private const val ACCEPT_CONFIRMATION_OBSERVATION_INTERVAL_MS = 150L"))
        assertTrue(service.contains("private const val ACCEPT_CONFIRMATION_STABLE_REQUIRED = 2"))
        assertTrue(service.contains("acceptConfirmationCoordinator.finish("))
        assertTrue(service.contains("confirmationWindowMs = ACCEPT_CONFIRMATION_WINDOW_MS"))
        assertTrue(service.contains("stableRequired = ACCEPT_CONFIRMATION_STABLE_REQUIRED"))
    }

    @Test
    fun `confirmation is bounded and each observation reacquires the provider root`() {
        assertTrue(coordinator.contains("val deadlineNanos"))
        assertTrue(coordinator.contains("while (true)"))
        assertTrue(coordinator.contains("rootResolver.findPackageRoot(sourcePackage)"))
        assertTrue(coordinator.contains("AcceptConfirmationClassifier.classify("))
        assertTrue(coordinator.contains("SystemClock.elapsedRealtimeNanos() >= deadlineNanos"))
        assertTrue(coordinator.contains("delay(if (stableConfirmations > 0) 50L else observationIntervalMs)"))
    }

    @Test
    fun `confirmed side effects remain behind the confirmation gate`() {
        val gate = coordinator.indexOf("if (confirmation.confirmed)")
        assertTrue(gate >= 0)
        assertTrue(coordinator.indexOf("acceptedOrderGuard.markAccepted") > gate)
        assertTrue(coordinator.indexOf("acceptSoundScheduler.schedule(") > gate)
        assertTrue(coordinator.indexOf("postAcceptNavigationScheduler.schedule(request)") > gate)
        assertFalse(coordinator.substringBefore("if (confirmation.confirmed)")
            .contains("acceptedOrderGuard.markAccepted"))
    }

    @Test
    fun `unconfirmed attempts stay observer only and budgeted`() {
        assertTrue(coordinator.contains("private var confirmationFingerprint"))
        assertTrue(coordinator.contains("private var confirmationAttempts"))
        assertTrue(coordinator.contains("confirmationAttempts >= maxAttempts"))
        assertTrue(coordinator.contains("StageResult.ATTEMPT_LIMIT"))
        assertTrue(coordinator.contains("ACCEPT_ATTEMPTS_EXHAUSTED"))
        val attemptBlock = coordinator.substringAfter("private fun recordAttempt(")
        assertFalse(attemptBlock.contains("acceptedOrderGuard.markAccepted"))
    }

    @Test
    fun `provider confirmation reuses the rebuilt scanner and only rescues ride state`() {
        assertTrue(classifier.contains("RebuildProviderScanner.scan(confirmRoot, scanConfig, BuildConfig.DEBUG)"))
        assertTrue(classifier.contains("observedOrderId = snapshot?.fingerprint"))
        assertTrue(classifier.contains("?: return AcceptanceConfirmationPolicy.Result.AMBIGUOUS"))
        assertTrue(classifier.contains("TaxiClickTargetSafety.hasRideStateEvidence("))
        assertTrue(classifier.contains("classified == AcceptanceConfirmationPolicy.Result.AMBIGUOUS && !hasActionTarget"))
        assertTrue(classifier.contains("if (rideState) return AcceptanceConfirmationPolicy.Result.CONFIRMED_GONE"))
    }
}

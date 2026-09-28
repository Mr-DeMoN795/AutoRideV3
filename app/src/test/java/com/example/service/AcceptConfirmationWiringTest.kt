package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AcceptConfirmationWiringTest {
    private val service =
        File("src/main/java/com/example/service/AutoClickerService.kt").readText()
    private val coordinator =
        File("src/main/java/com/example/service/AcceptConfirmationCoordinator.kt").readText()
    private val classifier =
        File("src/main/java/com/example/service/AcceptConfirmationClassifier.kt").readText()

    @Test
    fun `successful accept is not concluded until confirmation passes`() {
        val gate = coordinator.indexOf("if (confirmation.confirmed)")
        assertTrue(gate >= 0)
        assertTrue(coordinator.indexOf("OrderFinal.ACCEPT_CONFIRMED") > gate)
        assertTrue(coordinator.indexOf("acceptedOrderGuard.markAccepted") > gate)
        assertTrue(coordinator.contains("OrderFinal.ACCEPT_UNCONFIRMED"))
    }

    @Test
    fun `fresh root and provider classifier own post-click confirmation`() {
        assertTrue(coordinator.contains("rootResolver.findPackageRoot(sourcePackage)"))
        assertTrue(coordinator.contains("AcceptConfirmationClassifier.classify("))
        assertTrue(classifier.contains("RebuildProviderScanner.scan(confirmRoot, scanConfig, BuildConfig.DEBUG)"))
        assertTrue(classifier.contains("?: return AcceptanceConfirmationPolicy.Result.AMBIGUOUS"))
        assertFalse(classifier.contains("JeenyDetector.detect("))
        assertFalse(classifier.contains("PetraDetector.detect("))
    }

    @Test
    fun `confirmation lifecycle contains no coordinate click`() {
        assertFalse(coordinator.contains("performClickAt("))
        assertFalse(coordinator.contains("dispatchGesture("))
        assertFalse(classifier.contains("performClickAt("))
    }

    @Test
    fun `action lock is released from confirmation coordinator finally`() {
        assertTrue(coordinator.contains("finally"))
        assertTrue(coordinator.contains("taxiActionSafety.finishAccept("))
        assertTrue(coordinator.lastIndexOf("taxiActionSafety.finishAccept(") >
            coordinator.indexOf("if (confirmation.confirmed)"))
    }

    @Test
    fun `service finish method is now only an orchestration seam`() {
        val finish = service.substringAfter("private fun finishAcceptAction(")
            .substringBefore("private suspend fun finishPostAcceptNavigationLifecycle(")
        assertTrue(finish.contains("acceptConfirmationCoordinator.finish("))
        assertFalse(finish.contains("while (true)"))
        assertFalse(finish.contains("AcceptanceConfirmationPolicy.classify("))
    }
}

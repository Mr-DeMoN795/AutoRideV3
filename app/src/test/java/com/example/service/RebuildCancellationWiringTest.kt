package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RebuildCancellationWiringTest {
    private val base = File(if (File("src/main").exists()) "." else "app")
    private fun source(path: String) = File(base, "src/main/java/com/example/$path").readText()

    private val service = source("service/AutoClickerService.kt")
    private val engine = source("rebuild/automation/RebuildAutomationEngine.kt")
    private val rejectExecutor = source("rebuild/automation/RebuildRejectExecutor.kt")
    private val scanner = source("rebuild/automation/RebuildProviderScanner.kt")
    private val jeenyCancel = source("rebuild/automation/jeeny/JeenyCancel.kt")
    private val petraCancel = source("rebuild/automation/petra/PetraCancel.kt")

    @Test
    fun `live service delegates reject execution to rebuilt engine only`() {
        assertTrue(service.contains("rebuildEngine = RebuildAutomationEngine("))
        assertTrue(service.contains("rebuildEngine.onAccessibilityEvent(event)"))
        assertFalse(service.contains("cancellationCoordinator"))
        assertFalse(service.contains("scannerCoordinator"))
    }

    @Test
    fun `reject stays opt in and both providers own target acquisition`() {
        assertTrue(engine.contains("RebuildDecisionEngine.mayExecuteReject"))
        assertTrue(engine.contains("RebuildDiagnostics.Reason.REJECT_DISABLED"))
        assertTrue(engine.contains("RebuildDiagnostics.Reason.REJECT_DECISION_REACHED"))
        assertTrue(scanner.contains("JeenyScanner.resolveRejectTarget(fresh)"))
        assertTrue(scanner.contains("PetraScanner.resolveRejectTarget(root, fresh)"))
        assertTrue(jeenyCancel.contains("CancelDetector.detectCancelButton"))
        assertTrue(petraCancel.contains("snapshot.rejectNode"))
        assertTrue(petraCancel.contains("PetraOrderParser.isExactReject(label)"))
        assertTrue(petraCancel.contains("MAX_VISITED_NODES = 192"))
        assertFalse(petraCancel.contains("PetraOrderScanner.scan(root)"))
    }

    @Test
    fun `reject retries are bounded and keep the trace open through attempt two`() {
        assertTrue(rejectExecutor.contains("MAX_ATTEMPTS = 2"))
        assertTrue(rejectExecutor.contains("for (attempt in 1..MAX_ATTEMPTS)"))
        assertTrue(rejectExecutor.contains("RETRY_DELAY_MS = 250L"))
        val notConfirmed = rejectExecutor.indexOf("RebuildDiagnostics.Reason.CANCEL_NOT_CONFIRMED")
        val final = rejectExecutor.indexOf("RebuildDiagnostics.Reason.CANCEL_ATTEMPT_LIMIT")
        assertTrue(notConfirmed >= 0 && final > notConfirmed)
        assertTrue(rejectExecutor.substring(notConfirmed, final).contains("Keep the trace open"))
    }

    @Test
    fun `post reject confirmation polls fresh roots for one point five seconds`() {
        assertTrue(rejectExecutor.contains("CONFIRM_INTERVAL_MS = 120L"))
        assertTrue(rejectExecutor.contains("CONFIRM_WINDOW_MS = 1_500L"))
        assertTrue(rejectExecutor.contains("REQUIRED_GONE_SAMPLES = 2"))
        assertTrue(rejectExecutor.contains("rootResolver.findPackageRoot(packageName)"))
    }

    @Test
    fun `engine contains no direct gesture implementation`() {
        assertTrue(rejectExecutor.contains("current.fingerprint != fingerprint"))
        assertTrue(rejectExecutor.contains("RebuildProviderScanner.resolveRejectTarget("))
        assertFalse(rejectExecutor.contains("performClickAt("))
        assertFalse(rejectExecutor.contains("dispatchGesture("))
    }
}

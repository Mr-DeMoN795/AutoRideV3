package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RebuildRejectTraceWiringTest {
    private val base = File(if (File("src/main").exists()) "." else "app")
    private val engine =
        File(base, "src/main/java/com/example/rebuild/automation/RebuildAutomationEngine.kt").readText()
    private val rejectExecutor =
        File(base, "src/main/java/com/example/rebuild/automation/RebuildRejectExecutor.kt").readText()

    @Test
    fun `missing target is staged instead of producing a zero stage trace`() {
        assertTrue(rejectExecutor.contains("RebuildDiagnostics.Stage.TARGET_ACQUISITION"))
        assertTrue(rejectExecutor.contains("RebuildDiagnostics.StageResult.NOT_FOUND"))
        assertTrue(rejectExecutor.contains("RebuildDiagnostics.Reason.CANCEL_NO_CANDIDATE"))
    }

    @Test
    fun `failed click is staged before retry continues`() {
        assertTrue(rejectExecutor.contains("RebuildDiagnostics.Stage.ACTION_CLICK"))
        assertTrue(rejectExecutor.contains("RebuildDiagnostics.StageResult.FAIL"))
        assertTrue(rejectExecutor.contains("RebuildDiagnostics.Reason.CANCEL_CLICK_FAILED"))
    }

    @Test
    fun `rebuild reject loop is bounded and contains no direct gesture dispatch`() {
        assertTrue(rejectExecutor.contains("for (attempt in 1..MAX_ATTEMPTS)"))
        assertTrue(rejectExecutor.contains("MAX_ATTEMPTS = 2"))
        assertFalse(rejectExecutor.contains("performClickAt("))
        assertFalse(rejectExecutor.contains("dispatchGesture("))
    }

    @Test
    fun `attempt one not confirmed does not finish before retry`() {
        val notConfirmed = rejectExecutor.indexOf("RebuildDiagnostics.Reason.CANCEL_NOT_CONFIRMED")
        val attemptLimit = rejectExecutor.indexOf("RebuildDiagnostics.Reason.CANCEL_ATTEMPT_LIMIT")
        assertTrue(notConfirmed >= 0 && attemptLimit > notConfirmed)
        assertFalse(
            rejectExecutor.substring(notConfirmed, attemptLimit)
                .contains("RebuildDiagnostics.OrderFinal.REJECT_UNCONFIRMED")
        )
    }
}

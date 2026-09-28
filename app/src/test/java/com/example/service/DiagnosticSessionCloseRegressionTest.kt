package com.example.service

import com.google.firebase.firestore.FieldValue
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ECC BUGFIX — diagnostic session does not close after an explicit user Stop.
 *
 * Regression contract for the close half of the diagnostic lifecycle:
 *
 *  - OPEN diagnostic session -> explicit user Stop -> CLOSE invoked (exactly once).
 *  - CLOSE uses the SAME sessionId used at OPEN (single `diagnosticSessions/{sessionId}` document).
 *  - CLOSE payload contract: endKind = NORMAL_USER_STOP, automation.runs = 1, automation.stops = 1,
 *    durationMs >= 0, endedAtMs present, updatedAt present, codes included even when empty,
 *    orderTraces included even when empty, populated codes/traces survive into the payload.
 *  - **Every value in the CLOSE payload must be a Firestore-serializable type.** The Firebase
 *    Android SDK rejects any `Collection` that is not a `List` ("Serializing Collections is not
 *    supported, please use Lists instead") synchronously inside `set(map, merge())` — which
 *    previously made the CLOSE write throw before it was issued, leaving the session OPEN forever.
 *  - Local diagnostic state must NOT be cleared before the CLOSE request is issued, and the close
 *    path must attach success + failure listeners and log safely (no sessionId/ownerUid/PII).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiagnosticSessionCloseRegressionTest {

    @Before
    fun resetRecorder() {
        DiagnosticOrderTrace.resetForTest()
    }

    private fun closeDocument(
        endKind: String = DiagnosticReporter.NORMAL_USER_STOP,
        startedAtMs: Long = 1_000L,
        endedAtMs: Long = 3_500L,
        counterCodes: Map<String, Int> = emptyMap()
    ): Map<String, Any> = DiagnosticReporter.buildCloseDocument(
        endKind = endKind,
        startedAtMs = startedAtMs,
        endedAtMs = endedAtMs,
        counterCodes = counterCodes
    )

    // ---------------------------------------------------------------------------------------------
    // CLOSE PAYLOAD CONTRACT
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `1 close payload endKind is NORMAL_USER_STOP`() {
        assertEquals(DiagnosticReporter.NORMAL_USER_STOP, closeDocument()["endKind"])
    }

    @Test
    fun `2 automation stays runs=1 and becomes stops=1`() {
        val automation = closeDocument()["automation"] as Map<*, *>
        assertEquals(1, automation["runs"])
        assertEquals(1, automation["stops"])
    }

    @Test
    fun `3 durationMs exists and is non-negative`() {
        val doc = closeDocument(startedAtMs = 1_000L, endedAtMs = 3_500L)
        assertTrue("durationMs must be present", doc.containsKey("durationMs"))
        val duration = (doc["durationMs"] as Number).toLong()
        assertTrue("durationMs must be >= 0, was $duration", duration >= 0L)
        assertEquals(2_500L, duration)
    }

    @Test
    fun `4 endedAtMs exists`() {
        val doc = closeDocument()
        assertTrue("endedAtMs must be present", doc.containsKey("endedAtMs"))
        assertTrue("endedAtMs must be a positive epoch millis", (doc["endedAtMs"] as Number).toLong() > 0L)
    }

    @Test
    fun `5 updatedAt exists as a Firestore server timestamp sentinel`() {
        val doc = closeDocument()
        assertTrue("updatedAt must be present", doc.containsKey("updatedAt"))
        assertTrue("updatedAt must be a FieldValue sentinel", doc["updatedAt"] is FieldValue)
    }

    @Test
    fun `6 codes included even when empty`() {
        val codes = closeDocument(counterCodes = emptyMap())["codes"] as Map<*, *>
        assertNotNull("codes key must always be present at CLOSE", codes)
        assertTrue("empty code map must survive into the payload", codes.isEmpty())
    }

    @Test
    fun `7 populated codes survive into close payload`() {
        val codes = closeDocument(counterCodes = mapOf("SCAN.THROTTLED" to 2, "CLICK.STALE_NODE" to 1))["codes"] as Map<*, *>
        assertEquals(2, codes["SCAN.THROTTLED"])
        assertEquals(1, codes["CLICK.STALE_NODE"])
    }

    @Test
    fun `8 orderTraces included even when empty`() {
        val traces = closeDocument()["orderTraces"] as List<*>
        assertNotNull("orderTraces key must always be present at CLOSE", traces)
        assertTrue("empty order trace ring must still emit the (empty) orderTraces field", traces.isEmpty())
    }

    @Test
    fun `9 populated orderTraces survive into the close payload with provider action and final`() {
        val handle = OrderDiagnosticBridge.beginOrder(providerToken = "PETRA", actionToken = "REJECT")
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_TARGET_ACQUISITION,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_CONFIRMED)

        val traces = closeDocument()["orderTraces"] as List<Map<String, Any>>
        assertEquals("finished traces must be emitted at CLOSE", 1, traces.size)
        assertEquals("PETRA", traces.single()["providerToken"])
        assertEquals("REJECT", traces.single()["actionToken"])
        assertEquals("REJECT_CONFIRMED", traces.single()["final"])
    }

    @Test
    fun `10 every close payload value is a Firestore-serializable type (no Set no non-List Collection)`() {
        // The actual ECC regression: buildCloseTraces() embedded java.util.Set<String> "flags"
        // values; the Firestore Android SDK throws synchronously in set(map, merge()) for any
        // Collection that is not a List, so the CLOSE write never reached Firestore and the
        // document stayed OPEN. This test walks the WHOLE close payload and forbids that shape.
        val accept = OrderDiagnosticBridge.beginOrder(
            providerToken = "JEENY_OR_PETRA",
            actionToken = "ACCEPT",
            fingerprintFlags = setOfNotNull("clicked")
        )
        OrderDiagnosticBridge.stage(
            accept,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK,
            flags = setOfNotNull("clicked")
        )
        OrderDiagnosticBridge.finish(accept, OrderDiagnosticBridge.OrderFinal.ACCEPT_CONFIRMED)

        val doc = closeDocument(counterCodes = mapOf("SCAN.THROTTLED" to 1))
        assertFirestoreSafe(doc, "close")
    }

    @Test
    fun `11 emitter flags are Lists (trace-level and stage-level) for a populated accept trace`() {
        val accept = OrderDiagnosticBridge.beginOrder(
            providerToken = "JEENY_OR_PETRA",
            actionToken = "ACCEPT",
            fingerprintFlags = setOfNotNull("clicked")
        )
        OrderDiagnosticBridge.stage(
            accept,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK,
            flags = setOfNotNull("clicked")
        )
        OrderDiagnosticBridge.finish(accept, OrderDiagnosticBridge.OrderFinal.ACCEPT_CONFIRMED)

        val traces = closeDocument()["orderTraces"] as List<Map<String, Any>>
        val doc = traces.single()
        assertTrue(
            "trace-level flags must be a List, was ${doc["flags"]?.javaClass?.name}",
            doc["flags"] is List<*>
        )
        val stages = doc["stages"] as List<Map<String, Any>>
        assertTrue(
            "stage-level flags must be a List, was ${stages.single()["flags"]?.javaClass?.name}",
            stages.single()["flags"] is List<*>
        )
        assertEquals(listOf("clicked"), doc["flags"])
        assertEquals(listOf("clicked"), stages.single()["flags"])
    }

    @Test
    fun `12 empty flags sets are still emitted as Lists`() {
        val handle = OrderDiagnosticBridge.beginOrder(
            providerToken = "JEENY_OR_PETRA",
            actionToken = "ACCEPT",
            fingerprintFlags = emptySet()
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.ACCEPT_UNCONFIRMED)

        val traces = closeDocument()["orderTraces"] as List<Map<String, Any>>
        val doc = traces.single()
        assertTrue(
            "empty trace-level flags must be emitted as a List, was ${doc["flags"]?.javaClass?.name}",
            doc["flags"] is List<*>
        )
        assertEquals(emptyList<String>(), doc["flags"])
    }

    @Test
    fun `13 empty ring still yields an empty orderTraces field`() {
        assertTrue(DiagnosticOrderTrace.buildCloseTraces().isEmpty())
        assertEquals(emptyList<Any>(), closeDocument()["orderTraces"])
    }

    // ---------------------------------------------------------------------------------------------
    // LIFECYCLE / WIRING (source-verified integration, mirroring existing wiring tests)
    // ---------------------------------------------------------------------------------------------

    private fun diagnosticReporterSrc(): String =
        File("src/main/java/com/example/service/DiagnosticReporter.kt").readText()

    private fun autoClickerServiceSrc(): String =
        File("src/main/java/com/example/service/AutoClickerService.kt").readText()

    @Test
    fun `14 close builds the payload BEFORE clearing session state so a serialize failure cannot orphan`() {
        val src = diagnosticReporterSrc()
        val body = span(src, "fun endAutomationRun(", "fun report(")
        val buildIdx = body.indexOf("buildCloseDocument(")
        val clearInMemoryIdx = body.indexOf("activeSessionId = null")
        val clearPrefsIdx = body.indexOf("clearOpenSessionRecord(context)")
        assertTrue("buildCloseDocument(...) must be called in endAutomationRun", buildIdx >= 0)
        assertTrue("in-memory session id must be cleared inside endAutomationRun", clearInMemoryIdx >= 0)
        assertTrue("prefs record must be cleared inside endAutomationRun", clearPrefsIdx >= 0)
        assertTrue(
            "the close payload MUST be built before the session state is cleared (found build at $buildIdx, clear at $clearInMemoryIdx)",
            buildIdx < clearInMemoryIdx && buildIdx < clearPrefsIdx
        )
    }

    @Test
    fun `15 close issues the Firestore write BEFORE clearing session state`() {
        val src = diagnosticReporterSrc()
        val body = span(src, "fun endAutomationRun(", "fun report(")
        val setIdx = body.indexOf(".set(doc, SetOptions.merge())")
        val clearInMemoryIdx = body.indexOf("activeSessionId = null")
        assertTrue("the CLOSE update()/set(...,merge()) call must exist", setIdx >= 0)
        assertTrue(
            "the Firestore CLOSE request must be issued BEFORE the session state is cleared (set at $setIdx, clear at $clearInMemoryIdx)",
            setIdx < clearInMemoryIdx
        )
    }

    @Test
    fun `16 close attaches both success and failure listeners`() {
        val src = diagnosticReporterSrc()
        val body = span(src, "fun endAutomationRun(", "fun report(")
        assertTrue("CLOSE must observe write success", body.contains("addOnSuccessListener"))
        assertTrue("CLOSE must observe write failure", body.contains("addOnFailureListener"))
    }

    @Test
    fun `17 close logs lifecycle only and never logs session id or owner uid`() {
        val src = diagnosticReporterSrc()
        val body = span(src, "fun endAutomationRun(", "fun report(")
        assertTrue("CLOSE start marker must be logged", body.contains("DIAG_CLOSE start"))
        assertTrue("CLOSE session presence must be logged", body.contains("DIAG_CLOSE session_present=true"))
        assertTrue("CLOSE payload build must be logged", body.contains("DIAG_CLOSE payload_built"))
        assertTrue("CLOSE write attempt must be logged", body.contains("DIAG_CLOSE firestore_update_started"))
        assertTrue("CLOSE write success must be logged", body.contains("DIAG_CLOSE firestore_update_success"))
        assertTrue(
            "CLOSE write failure must be logged with an exception class only",
            body.contains("DIAG_CLOSE firestore_update_failure=\${")
        )
        assertFalse("CLOSE logs must not interpolate the session id", body.contains("\$id"))
        assertFalse("CLOSE logs must not write ownerUid", body.contains("ownerUid"))
    }

    @Test
    fun `18 explicit user stop invokes the diagnostic close exactly once before removeOverlay`() {
        val src = autoClickerServiceSrc()
        val body = span(src, "private fun stopForExplicitUserStop()", "private fun startClicker()")
        val closeIdx = body.indexOf("DiagnosticReporter.endAutomationRun(this)")
        val stopClickerIdx = body.indexOf("stopClicker()")
        val removeIdx = body.indexOf("removeOverlay()")
        assertTrue("explicit stop must call DiagnosticReporter.endAutomationRun(this)", closeIdx >= 0)
        assertEquals(
            "explicit stop must close the diagnostic session exactly once with no inline duplicate",
            closeIdx,
            body.indexOf("DiagnosticReporter.endAutomationRun(", closeIdx + 1)
                .let { if (it >= 0) it else closeIdx }
        )
        assertTrue("close must come after the clicker is stopped", closeIdx > stopClickerIdx)
        assertTrue("close must come before the overlay is removed", closeIdx < removeIdx)
    }

    @Test
    fun `19 close is idempotent guard against duplicate stops`() {
        val src = diagnosticReporterSrc()
        val body = span(src, "fun endAutomationRun(", "fun report(")
        assertTrue(
            "duplicate Stop must be a no-op: endAutomationRun must return early when no session is active",
            body.contains("activeSessionId ?: return")
        )
        val serviceSrc = autoClickerServiceSrc()
        val count = Regex("DiagnosticReporter\\.endAutomationRun\\(").findAll(serviceSrc).count()
        assertEquals("only the explicit-stop path may invoke endAutomationRun", 1, count)
    }

    @Test
    fun `20 diagnostic reporting stays session-lifecycle-only with zero per-stage Firestore writes`() {
        val serviceSrc = autoClickerServiceSrc()
        val engineSrc = File(
            "src/main/java/com/example/rebuild/automation/RebuildAutomationEngine.kt"
        ).readText()
        val adapterSrc = File(
            "src/main/java/com/example/service/ServiceRebuildDiagnostics.kt"
        ).readText()

        assertFalse(
            "AutoClickerService must never open the diagnosticSessions collection directly",
            serviceSrc.contains("diagnosticSessions")
        )
        assertFalse(
            "hot scanner must not depend directly on DiagnosticReporter",
            engineSrc.contains("DiagnosticReporter")
        )
        assertTrue(
            "scanner counters must be adapted to the session reporter outside the engine",
            adapterSrc.contains("DiagnosticReporter.report(")
        )

        val closeCount = Regex("DiagnosticReporter\\.endAutomationRun\\(").findAll(serviceSrc).count()
        val startCount = Regex("DiagnosticReporter\\.startAutomationRun\\(").findAll(serviceSrc).count()
        assertEquals("one session open per clicker start", 1, startCount)
        assertEquals("one session close per explicit stop", 1, closeCount)
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------

    private fun span(text: String, beforeMarker: String, endMarker: String): String {
        val start = text.indexOf(beforeMarker)
        val end = text.indexOf(endMarker, start + beforeMarker.length)
        assertTrue("marker must exist: $beforeMarker", start >= 0)
        assertTrue("closing marker must exist after: $endMarker", end > start)
        return text.substring(start, end)
    }

    private fun assertFirestoreSafe(value: Any?, path: String) {
        when (value) {
            null, is Boolean, is Int, is Long, is Float, is Double, is String, is FieldValue -> Unit
            is Map<*, *> -> value.forEach { (k, v) ->
                assertTrue("$path: Firestore map keys must be non-null Strings", k is String)
                assertFirestoreSafe(v, "$path.${k as String}")
            }
            is List<*> -> value.forEachIndexed { i, v -> assertFirestoreSafe(v, "$path[$i]") }
            else -> fail(
                "$path: value of type ${value?.javaClass?.name} is not a Firestore-supported type " +
                    "(the Firebase SDK rejects non-List collections such as Set synchronously in set()/merge())"
            )
        }
    }
}
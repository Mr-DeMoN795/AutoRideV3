package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Contract tests for the pipeline-facing diagnostic façade [OrderDiagnosticBridge].
 *
 * The bridge is the ONLY entry point the production pipeline (AutoClickerService) may use for
 * order-trace orchestration. It is a pure observer façade in front of the single
 * [DiagnosticOrderTrace] recorder:
 *
 *  - It MUST NOT duplicate recording (no double `beginOrder`, no second ring).
 *  - It MUST delegate to the same underlying ring the reporter consumes via
 *    [DiagnosticOrderTrace.buildCloseTraces], so a trace begun through the bridge is reported by the
 *    existing close document with zero reporter changes.
 *  - It MUST keep the observer-only guarantees: no throw into the pipeline, no control-flow reads,
 *    no unbounded growth, no raw order text / PII in emitted documents.
 *  - Its stage-token constants and enum key surface MUST stay identical to the underlying tracer to
 *    prevent silent contract drift on the accept / Jeeny-reject / Petra-reject hot paths.
 *
 * Tests read the emitted documents straight from the underlying tracer ring (the same ring
 * AutoClickerService writes to via the bridge), which also proves delegation and rules out a
 * parallel "ghost ring" in the bridge.
 */
class OrderDiagnosticBridgeTest {

    @Before
    fun resetRecorder() {
        DiagnosticOrderTrace.resetForTest()
    }

    private fun finishedDocuments(): List<Map<String, Any>> = DiagnosticOrderTrace.buildCloseTraces()

    private fun singleDocument(): Map<String, Any> = finishedDocuments().single()

    private fun stagesOf(doc: Map<String, Any>): List<Map<String, Any>> = doc["stages"] as List<Map<String, Any>>

    private fun beginReject(provider: String, action: String = "REJECT"): OrderDiagnosticBridge.OrderTraceHandle =
        OrderDiagnosticBridge.beginOrder(providerToken = provider, actionToken = action)

    // ------------------------------------------------------------------------------------------------
    // 1-4  DELEGATION + ROUND-TRIP FIDELITY
    // ------------------------------------------------------------------------------------------------

    @Test
    fun `1 beginOrder returns a valid handle whose trace is recorded in the underlying tracer ring`() {
        val handle = beginReject("PETRA")
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_UNCONFIRMED)

        val doc = singleDocument()
        assertEquals("PETRA", doc["providerToken"])
        assertEquals("REJECT", doc["actionToken"])
        assertEquals("REJECT_UNCONFIRMED", doc["final"])
    }

    @Test
    fun `2 stage then finish round-trip preserves exact stage order and final in the close document`() {
        val handle = beginReject("JEENY")
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_TARGET_ACQUISITION,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_CONFIRMATION,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_CONFIRMED)

        val doc = singleDocument()
        assertEquals(3, doc["stageCount"])
        assertEquals(3, stagesOf(doc).size)
        assertEquals(
            listOf("TARGET_ACQUISITION", "ACTION_CLICK", "CONFIRMATION"),
            stagesOf(doc).map { it["stage"] }
        )
        assertEquals(listOf("OK", "OK", "OK"), stagesOf(doc).map { it["result"] })
        assertEquals("REJECT_CONFIRMED", doc["final"])
    }

    @Test
    fun `3 bridge StageResult keys match the underlying tracer StageResult keys`() {
        val expected = DiagnosticOrderTrace.StageResult.values().map { it.key }.sorted()
        val actual = OrderDiagnosticBridge.StageResult.values().map { it.key }.sorted()
        assertEquals("bridge StageResult surface drifts from the tracer", expected, actual)
    }

    @Test
    fun `4 bridge OrderFinal keys match the underlying tracer OrderFinal keys`() {
        val expected = DiagnosticOrderTrace.OrderFinal.values().map { it.key }.sorted()
        val actual = OrderDiagnosticBridge.OrderFinal.values().map { it.key }.sorted()
        assertEquals("bridge OrderFinal surface drifts from the tracer", expected, actual)
    }

    // ------------------------------------------------------------------------------------------------
    // 5-8  OBSERVER-ONLY SAFETY (never throws, never influences flow)
    // ------------------------------------------------------------------------------------------------

    @Test
    fun `5 stage with the Invalid handle is a silent no-op`() {
        OrderDiagnosticBridge.stage(
            OrderDiagnosticBridge.OrderTraceHandle.Invalid,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK
        )
        assertTrue("Invalid-handle stage must not create a trace", finishedDocuments().isEmpty())
    }

    @Test
    fun `6 finish with the Invalid handle is a silent no-op`() {
        OrderDiagnosticBridge.finish(
            OrderDiagnosticBridge.OrderTraceHandle.Invalid,
            OrderDiagnosticBridge.OrderFinal.REJECT_CONFIRMED
        )
        assertTrue("Invalid-handle finish must not create a trace", finishedDocuments().isEmpty())
    }

    @Test
    fun `7 stage after finish is ignored`() {
        val handle = beginReject("PETRA")
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_CONFIRMED)
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK
        )

        val doc = singleDocument()
        assertEquals(0, doc["stageCount"])
        assertEquals("REJECT_CONFIRMED", doc["final"])
    }

    @Test
    fun `8 finish is first-write-wins`() {
        val handle = beginReject("PETRA")
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_CONFIRMED)
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.ATTEMPT_LIMIT)

        assertEquals("REJECT_CONFIRMED", singleDocument()["final"])
    }

    // ------------------------------------------------------------------------------------------------
    // 9-12  BOUNDING (identical to the tracer contract)
    // ------------------------------------------------------------------------------------------------

    @Test
    fun `9 stage respects MAX_STAGES_PER_TRACE bound`() {
        val handle = beginReject("PETRA")
        repeat(DiagnosticOrderTrace.MAX_STAGES_PER_TRACE + 20) {
            OrderDiagnosticBridge.stage(
                handle,
                OrderDiagnosticBridge.STAGE_ACTION_CLICK,
                OrderDiagnosticBridge.StageResult.OK
            )
        }
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_UNCONFIRMED)

        assertEquals(DiagnosticOrderTrace.MAX_STAGES_PER_TRACE, singleDocument()["stageCount"])
    }

    @Test
    fun `10 trace ring is bounded at MAX_ORDER_TRACES under load`() {
        repeat(DiagnosticOrderTrace.MAX_ORDER_TRACES + 5) { i ->
            val handle = OrderDiagnosticBridge.beginOrder(
                providerToken = "A".repeat(i + 1), // distinct valid uppercase tokens
                actionToken = "REJECT"
            )
            OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.NO_ACTION)
        }

        assertEquals(DiagnosticOrderTrace.MAX_ORDER_TRACES, finishedDocuments().size)
    }

    @Test
    fun `11 when the ring is full finished traces are evicted before the fresh unfinished trace`() {
        repeat(DiagnosticOrderTrace.MAX_ORDER_TRACES) { i ->
            val handle = OrderDiagnosticBridge.beginOrder(
                providerToken = "A".repeat(i + 1),
                actionToken = "REJECT"
            )
            OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.NO_ACTION)
        }

        // Ring is full of FINISHED traces; the next beginOrder must evict an older finished one so
        // the fresh (higher diagnostic value) trace survives.
        val fresh = OrderDiagnosticBridge.beginOrder("ZZZZ", "REJECT")
        assertEquals(
            "a finished trace must be evicted to make room for the fresh one",
            DiagnosticOrderTrace.MAX_ORDER_TRACES - 1,
            finishedDocuments().size
        )

        OrderDiagnosticBridge.finish(fresh, OrderDiagnosticBridge.OrderFinal.NO_ACTION)
        val docs = finishedDocuments()
        assertEquals(DiagnosticOrderTrace.MAX_ORDER_TRACES, docs.size)
        assertTrue("fresh trace must survive the eviction", docs.any { it["providerToken"] == "ZZZZ" })
    }

    @Test
    fun `12 beginOrder caps oversized fingerprint flag sets to MAX_STAGES_PER_TRACE`() {
        val manyFlags = (0 until 40).map { "FLAG_$it" }.toSet()
        val handle = OrderDiagnosticBridge.beginOrder(
            providerToken = "PETRA",
            actionToken = "REJECT",
            fingerprintFlags = manyFlags
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.NO_ACTION)

        // Flags are emitted as a Firestore-safe List (the SDK rejects Set synchronously).
        val emittedFlags = singleDocument()["flags"] as List<*>
        assertTrue(emittedFlags.size <= DiagnosticOrderTrace.MAX_STAGES_PER_TRACE)
    }

    // ------------------------------------------------------------------------------------------------
    // 13-16  PRIVACY NEUTRALIZATION + NO DRIFT + OPAQUE HANDLES
    // ------------------------------------------------------------------------------------------------

    @Test
    fun `13 non-token provider and action text is neutralized to UNSAFE_TOKEN`() {
        val handle = OrderDiagnosticBridge.beginOrder(
            providerToken = "\u062E\u0627\u0644\u062F \u0633\u0639\u0631", // Arabic "Khalid price"
            actionToken = "order text 12.5"
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.NO_ACTION)

        val doc = singleDocument()
        assertEquals("UNSAFE_TOKEN", doc["providerToken"])
        assertEquals("UNSAFE_TOKEN", doc["actionToken"])
    }

    @Test
    fun `14 non-token stage text is neutralized to UNSAFE_TOKEN`() {
        val handle = beginReject("PETRA")
        OrderDiagnosticBridge.stage(
            handle,
            "shared card text",
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_UNCONFIRMED)

        val stage = stagesOf(singleDocument()).single()
        assertEquals("UNSAFE_TOKEN", stage["stage"])
        assertEquals("OK", stage["result"])
    }

    @Test
    fun `15 bridge stage-token constants are identical to the underlying tracer`() {
        assertEquals(DiagnosticOrderTrace.STAGE_ORDER_CONTEXT, OrderDiagnosticBridge.STAGE_ORDER_CONTEXT)
        assertEquals(DiagnosticOrderTrace.STAGE_FIELDS_READY, OrderDiagnosticBridge.STAGE_FIELDS_READY)
        assertEquals(DiagnosticOrderTrace.STAGE_CONDITIONS, OrderDiagnosticBridge.STAGE_CONDITIONS)
        assertEquals(DiagnosticOrderTrace.STAGE_DECISION, OrderDiagnosticBridge.STAGE_DECISION)
        assertEquals(DiagnosticOrderTrace.STAGE_CORRELATION, OrderDiagnosticBridge.STAGE_CORRELATION)
        assertEquals(DiagnosticOrderTrace.STAGE_TARGET_ACQUISITION, OrderDiagnosticBridge.STAGE_TARGET_ACQUISITION)
        assertEquals(DiagnosticOrderTrace.STAGE_TARGET_SAFETY, OrderDiagnosticBridge.STAGE_TARGET_SAFETY)
        assertEquals(DiagnosticOrderTrace.STAGE_ACTION_CLICK, OrderDiagnosticBridge.STAGE_ACTION_CLICK)
        assertEquals(DiagnosticOrderTrace.STAGE_CONFIRMATION, OrderDiagnosticBridge.STAGE_CONFIRMATION)
        assertEquals(DiagnosticOrderTrace.STAGE_RETRY, OrderDiagnosticBridge.STAGE_RETRY)
        assertEquals(DiagnosticOrderTrace.STAGE_FINAL, OrderDiagnosticBridge.STAGE_FINAL)
    }

    @Test
    fun `16 bridge handles are opaque and never equal the Invalid sentinel`() {
        val handle = beginReject("PETRA")
        assertTrue("valid handle must be accepted", handle is OrderDiagnosticBridge.OrderTraceHandle)
        assertNotEquals(
            "a valid handle must never be conflated with the Invalid sentinel",
            OrderDiagnosticBridge.OrderTraceHandle.Invalid,
            handle
        )
    }

    // ------------------------------------------------------------------------------------------------
    // 17-19  ACCEPT FLOW (AutoClickerService.finishAcceptAction shape)
    // ------------------------------------------------------------------------------------------------

    @Test
    fun `17 accept flow clicked=true routes through the bridge without losing flags`() {
        val clicked = true
        val handle = OrderDiagnosticBridge.beginOrder(
            providerToken = "JEENY_OR_PETRA",
            actionToken = "ACCEPT",
            fingerprintFlags = setOfNotNull("clicked".takeIf { clicked })
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK,
            flags = setOfNotNull("clicked".takeIf { clicked })
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.ACCEPT_CONFIRMED)

        val doc = singleDocument()
        assertEquals("JEENY_OR_PETRA", doc["providerToken"])
        assertEquals("ACCEPT", doc["actionToken"])
        assertEquals("ACCEPT_CONFIRMED", doc["final"])
        assertEquals("ACCEPT_CONFIRMED", doc["final"])
        assertEquals(listOf("clicked"), doc["flags"] as List<String>)
        assertEquals(listOf("ACTION_CLICK"), stagesOf(doc).map { it["stage"] })
        assertEquals(listOf("OK"), stagesOf(doc).map { it["result"] })
        assertEquals(listOf("clicked"), stagesOf(doc).single()["flags"] as List<String>)
    }

    @Test
    fun `18 accept flow clicked=false keeps ACCEPT_CONFIRMED with empty flags`() {
        val clicked = false
        val handle = OrderDiagnosticBridge.beginOrder(
            providerToken = "JEENY_OR_PETRA",
            actionToken = "ACCEPT",
            fingerprintFlags = setOfNotNull("clicked".takeIf { clicked })
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK,
            flags = setOfNotNull("clicked".takeIf { clicked })
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.ACCEPT_CONFIRMED)

        val doc = singleDocument()
        assertEquals("ACCEPT_CONFIRMED", doc["final"])
        assertEquals(emptyList<String>(), doc["flags"] as List<String>)
        assertEquals(emptyList<String>(), stagesOf(doc).single()["flags"] as List<String>)
    }

    @Test
    fun `19 accept event is recorded exactly once through the bridge`() {
        val handle = beginReject("JEENY_OR_PETRA", action = "ACCEPT")
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.ACCEPT_CONFIRMED)

        val docs = finishedDocuments()
        assertEquals("the bridge must never double-record one event", 1, docs.size)
        assertEquals(1, stagesOf(docs.single()).size)
        assertEquals("ACCEPT_CONFIRMED", docs.single()["final"])
    }

    // ------------------------------------------------------------------------------------------------
    // 20-21  REJECT FLOWS (AutoClickerService production shapes)
    // ------------------------------------------------------------------------------------------------

    @Test
    fun `20 petra reject flow routes through the bridge with the exact production stage sequence`() {
        // Mirrors attemptPetraCancellation: TARGET_ACQUISITION -> ACTION_CLICK -> CONFIRMATION.
        val handle = beginReject("PETRA")
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_TARGET_ACQUISITION,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_CONFIRMATION,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_CONFIRMED)
        // Product finally-tail may still run a defensive REJECT_UNCONFIRMED; first-write-wins must hold.
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_UNCONFIRMED)

        val doc = singleDocument()
        assertEquals("PETRA", doc["providerToken"])
        assertEquals(
            listOf("TARGET_ACQUISITION", "ACTION_CLICK", "CONFIRMATION"),
            stagesOf(doc).map { it["stage"] }
        )
        assertEquals(listOf("OK", "OK", "OK"), stagesOf(doc).map { it["result"] })
        assertEquals("REJECT_CONFIRMED", doc["final"])
    }

    @Test
    fun `21 jeeny reject flow routes through the bridge with the exact production stage sequence`() {
        // Mirrors attemptCancellation: TARGET_ACQUISITION(NOT_FOUND) -> TARGET_ACQUISITION(OK) ->
        // ACTION_CLICK(OK) -> CONFIRMATION(NOT_CONFIRMED) -> finish(REJECT_UNCONFIRMED) +
        // finish(ATTEMPT_LIMIT) on exhaustion; first finish wins.
        val handle = beginReject("JEENY")
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_TARGET_ACQUISITION,
            OrderDiagnosticBridge.StageResult.NOT_FOUND
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_TARGET_ACQUISITION,
            OrderDiagnosticBridge.StageResult.OK,
            flags = setOf("attempt=1")
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK,
            flags = setOf("attempt=1")
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_CONFIRMATION,
            OrderDiagnosticBridge.StageResult.NOT_CONFIRMED,
            flags = setOf("attempt=1")
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_UNCONFIRMED)
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.ATTEMPT_LIMIT)

        val doc = singleDocument()
        assertEquals("JEENY", doc["providerToken"])
        assertEquals(
            listOf("TARGET_ACQUISITION", "TARGET_ACQUISITION", "ACTION_CLICK", "CONFIRMATION"),
            stagesOf(doc).map { it["stage"] }
        )
        assertEquals(
            listOf("NOT_FOUND", "OK", "OK", "NOT_CONFIRMED"),
            stagesOf(doc).map { it["result"] }
        )
        assertEquals(
            listOf(emptyList<String>(), listOf("attempt=1"), listOf("attempt=1"), listOf("attempt=1")),
            stagesOf(doc).map { it["flags"] as List<String> }
        )
        assertEquals("REJECT_UNCONFIRMED", doc["final"])
    }

    // ------------------------------------------------------------------------------------------------
    // 22  THE KEPT TEST: NO RAW UI TEXT / PII
    // ------------------------------------------------------------------------------------------------

    @Test
    fun `22 no raw UI text or PII appears in any close document emitted through the bridge`() {
        val rawPhone = "01012345678"
        val rawEmail = "rider@example.com"
        val rawAddress = "12 \u0634\u0627\u0631\u0639 \u0627\u0644\u0628\u062D\u0631" // "12 Sea St"
        val rawOrderText = "price 12.5 ETA 20min"

        // Feed PII through the position that carries order/UI text today: token positions.
        val handle = OrderDiagnosticBridge.beginOrder(
            providerToken = rawPhone,
            actionToken = rawAddress,
            fingerprintFlags = setOfNotNull("attempt=1", "clicked")
        )
        OrderDiagnosticBridge.stage(
            handle,
            rawOrderText,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.stage(
            handle,
            rawEmail,
            OrderDiagnosticBridge.StageResult.NOT_CONFIRMED,
            flags = setOf("attempt=1")
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_UNCONFIRMED)

        // 1) The emitted document must contain none of the raw payloads and none of their fragments.
        val docs = finishedDocuments()
        assertFalse("raw phone leaked", allStringValues(docs).any { it.contains("010123") })
        assertFalse("raw e-mail leaked", allStringValues(docs).any { it.contains("@") || it.contains("example.com") })
        assertFalse("raw address leaked", allStringValues(docs).any { it.contains("\u0634\u0627\u0631\u0639") })
        assertFalse("raw order text leaked", allStringValues(docs).any { it.contains("price") || it.contains("ETA") })

        // 2) Token positions are neutralized to the fixed marker, proving the bridge admits no raw text.
        assertEquals("UNSAFE_TOKEN", docs.single()["providerToken"])
        assertEquals("UNSAFE_TOKEN", docs.single()["actionToken"])
        assertEquals(
            listOf("UNSAFE_TOKEN", "UNSAFE_TOKEN"),
            stagesOf(docs.single()).map { it["stage"] }
        )

        // 3) Fidelity: the same stream pushed through the tracer directly yields structurally identical
        //    documents (minus monotonic clock fields), i.e. the bridge adds no extra string surface of
        //    its own and loses nothing the tracer would keep.
        DiagnosticOrderTrace.resetForTest()
        val tracerHandle = DiagnosticOrderTrace.beginOrder(
            providerToken = rawPhone,
            actionToken = rawAddress,
            fingerprintFlags = setOfNotNull("attempt=1", "clicked")
        )
        DiagnosticOrderTrace.stage(tracerHandle, rawOrderText, DiagnosticOrderTrace.StageResult.OK)
        DiagnosticOrderTrace.stage(
            tracerHandle,
            rawEmail,
            DiagnosticOrderTrace.StageResult.NOT_CONFIRMED,
            flags = setOf("attempt=1")
        )
        DiagnosticOrderTrace.finish(tracerHandle, DiagnosticOrderTrace.OrderFinal.REJECT_UNCONFIRMED)

        assertEquals(
            "bridge output must match tracer output byte-for-byte (modulo clock fields)",
            stripClockFields(DiagnosticOrderTrace.buildCloseTraces()),
            stripClockFields(docs)
        )
    }

    // ------------------------------------------------------------------------------------------------
    // 23-25  TAIL SEMANTICS + ISOLATION
    // ------------------------------------------------------------------------------------------------

    @Test
    fun `23 reject attempt-limit tail keeps first-write-wins final and its bounded stage count`() {
        // Mirrors the attempt>=MAX_CANCEL_ATTEMPTS tail that calls finish(REJECT_UNCONFIRMED) in the
        // finally block and finish(ATTEMPT_LIMIT) on exhaustion.
        val handle = beginReject("PETRA")
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_TARGET_ACQUISITION,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.FAIL
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_UNCONFIRMED)
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.ATTEMPT_LIMIT)

        val doc = singleDocument()
        assertEquals(2, doc["stageCount"])
        assertEquals("REJECT_UNCONFIRMED", doc["final"])
        assertEquals(
            listOf("TARGET_ACQUISITION", "ACTION_CLICK"),
            stagesOf(doc).map { it["stage"] }
        )
    }

    @Test
    fun `24 resetForTest clears all bridge-recorded traces for isolated test runs`() {
        val handle = beginReject("PETRA")
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.NO_ACTION)
        assertTrue("precondition: a trace must exist before reset", finishedDocuments().isNotEmpty())

        DiagnosticOrderTrace.resetForTest()
        assertTrue("reset must empty the ring the bridge writes to", finishedDocuments().isEmpty())
    }

    @Test
    fun `25 close documents are empty before any trace and stage deltas stay monotonic non-negative`() {
        assertTrue("recorder must start empty", finishedDocuments().isEmpty())

        val handle = beginReject("PETRA")
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_TARGET_ACQUISITION,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK
        )
        OrderDiagnosticBridge.stage(
            handle,
            OrderDiagnosticBridge.STAGE_CONFIRMATION,
            OrderDiagnosticBridge.StageResult.NOT_CONFIRMED
        )
        OrderDiagnosticBridge.finish(handle, OrderDiagnosticBridge.OrderFinal.REJECT_UNCONFIRMED)

        val deltas = stagesOf(singleDocument()).map { it["deltaMs"] as Long }
        assertTrue("deltas must never go negative", deltas.all { it >= 0L })
        assertEquals("deltas must be monotonic non-decreasing", deltas.sorted(), deltas)
    }

    // ------------------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------------------

    private fun allStringValues(collection: Any): List<String> = when (collection) {
        is Map<*, *> -> collection.values.flatMap { allStringValues(it!!) }
        is List<*> -> collection.flatMap { allStringValues(it!!) }
        is Set<*> -> collection.flatMap { allStringValues(it!!) }
        is String -> listOf(collection)
        else -> emptyList()
    }

    private fun stripClockFields(docs: List<Map<String, Any>>): List<Map<String, Any>> =
        docs.map { doc ->
            doc.filterKeys { it != "startedDeltaMs" && it != "deltaMs" }.mapValues { (_, value) ->
                when (value) {
                    is List<*> -> value.map {
                        if (it is Map<*, *>) stripClockFields(listOf(it as Map<String, Any>)).single()
                        else it
                    }
                    else -> value
                }
            }
        }
}
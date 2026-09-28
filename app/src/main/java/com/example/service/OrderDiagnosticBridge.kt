package com.example.service

/**
 * Pipeline-facing observer ONTO-side façade in front of [DiagnosticOrderTrace].
 *
 * CONTRACT (pinned by OrderDiagnosticBridgeTest, 25 tests):
 *
 *  - EXCLUSIVE ENTRY POINT: production pipeline orchestration (AutoClickerService) may ONLY touch
 *    order-trace recording through this bridge. It is the single seam that keeps the observer
 *    recorder behind one façade; direct [DiagnosticOrderTrace] orchestration in the service is zero.
 *  - DELEGATION, NOT DUPLICATION: every call is forwarded to the SAME underlying [DiagnosticOrderTrace]
 *    ring that [DiagnosticReporter] consumes via [DiagnosticOrderTrace.buildCloseTraces]. There is no
 *    second ring, no ghost buffer — a trace begun through the bridge is reported by the existing close
 *    document with zero reporter changes, and each event is recorded exactly once.
 *  - OBSERVER-ONLY: identical guarantees to the recorder — never throws into the pipeline, never
 *    blocks, never reads a trace back to influence a decision, never grows unbounded, never stores raw
 *    UI text / PII (token positions are neutralized by the recorder exactly as before).
 *  - NO DRIFT: stage-token constants and the enum key surfaces are identical to the underlying
 *    tracer, so the accept / Jeeny-reject / Petra-reject hot paths cannot silently drift.
 *
 * Implementation is a pure delegate: begin/stage/finish map 1:1 onto [DiagnosticOrderTrace] with
 * explicit enum-key-safe conversions. No product logic, retry bookkeeping, or flag content is
 * interpreted here.
 */
object OrderDiagnosticBridge {

    const val MAX_ORDER_TRACES = DiagnosticOrderTrace.MAX_ORDER_TRACES
    const val MAX_STAGES_PER_TRACE = DiagnosticOrderTrace.MAX_STAGES_PER_TRACE

    // Stage tokens — 1:1 with DiagnosticOrderTrace so call sites never drift.
    const val STAGE_ORDER_CONTEXT = DiagnosticOrderTrace.STAGE_ORDER_CONTEXT
    const val STAGE_FIELDS_READY = DiagnosticOrderTrace.STAGE_FIELDS_READY
    const val STAGE_CONDITIONS = DiagnosticOrderTrace.STAGE_CONDITIONS
    const val STAGE_DECISION = DiagnosticOrderTrace.STAGE_DECISION
    const val STAGE_CORRELATION = DiagnosticOrderTrace.STAGE_CORRELATION
    const val STAGE_TARGET_ACQUISITION = DiagnosticOrderTrace.STAGE_TARGET_ACQUISITION
    const val STAGE_TARGET_SAFETY = DiagnosticOrderTrace.STAGE_TARGET_SAFETY
    const val STAGE_ACTION_CLICK = DiagnosticOrderTrace.STAGE_ACTION_CLICK
    const val STAGE_CONFIRMATION = DiagnosticOrderTrace.STAGE_CONFIRMATION
    const val STAGE_RETRY = DiagnosticOrderTrace.STAGE_RETRY
    const val STAGE_FINAL = DiagnosticOrderTrace.STAGE_FINAL

    /** Fixed final kinds — identical key surface to the recorder's [DiagnosticOrderTrace.OrderFinal]. */
    enum class OrderFinal(val key: String) {
        ACCEPT_CONFIRMED("ACCEPT_CONFIRMED"),
        ACCEPT_UNCONFIRMED("ACCEPT_UNCONFIRMED"),
        REJECT_CONFIRMED("REJECT_CONFIRMED"),
        REJECT_UNCONFIRMED("REJECT_UNCONFIRMED"),
        ATTEMPT_LIMIT("ATTEMPT_LIMIT"),
        NO_ACTION("NO_ACTION"),
        EXCEPTION("EXCEPTION")
    }

    /** Fixed stage result tokens — identical key surface to the recorder's [DiagnosticOrderTrace.StageResult]. */
    enum class StageResult(val key: String) {
        OK("OK"),
        PASS("PASS"),
        FAIL("FAIL"),
        TIMEOUT("TIMEOUT"),
        NOT_FOUND("NOT_FOUND"),
        NOT_CONFIRMED("NOT_CONFIRMED"),
        ATTEMPT_LIMIT("ATTEMPT_LIMIT"),
        EXCEPTION("EXCEPTION")
    }

    /** Opaque handles; the pipeline never dereferences them. */
    sealed class OrderTraceHandle {
        internal data class Valid internal constructor(
            internal val delegate: DiagnosticOrderTrace.OrderTraceHandle
        ) : OrderTraceHandle()

        data object Invalid : OrderTraceHandle()
    }

    /** BEGIN (sync): creates a bounded trace on the shared recorder and returns an opaque handle. */
    fun beginOrder(
        providerToken: String,
        actionToken: String,
        fingerprintFlags: Set<String> = emptySet()
    ): OrderTraceHandle {
        val handle = DiagnosticOrderTrace.beginOrder(providerToken, actionToken, fingerprintFlags)
        return if (handle is DiagnosticOrderTrace.OrderTraceHandle.Valid) {
            OrderTraceHandle.Valid(handle)
        } else {
            OrderTraceHandle.Invalid
        }
    }

    /** STAGE (sync): appends a bounded marker via the recorder; never throws into the pipeline. */
    fun stage(
        handle: OrderTraceHandle,
        stageToken: String,
        result: StageResult,
        flags: Set<String> = emptySet()
    ) {
        if (handle !is OrderTraceHandle.Valid) return
        DiagnosticOrderTrace.stage(handle.delegate, stageToken, result.toRecorder(), flags)
    }

    /** FINISH (sync): closes a trace once via the recorder; later FINISH calls are ignored. */
    fun finish(handle: OrderTraceHandle, finalKind: OrderFinal) {
        if (handle !is OrderTraceHandle.Valid) return
        DiagnosticOrderTrace.finish(handle.delegate, finalKind.toRecorder())
    }

    private fun StageResult.toRecorder(): DiagnosticOrderTrace.StageResult = when (this) {
        StageResult.OK -> DiagnosticOrderTrace.StageResult.OK
        StageResult.PASS -> DiagnosticOrderTrace.StageResult.PASS
        StageResult.FAIL -> DiagnosticOrderTrace.StageResult.FAIL
        StageResult.TIMEOUT -> DiagnosticOrderTrace.StageResult.TIMEOUT
        StageResult.NOT_FOUND -> DiagnosticOrderTrace.StageResult.NOT_FOUND
        StageResult.NOT_CONFIRMED -> DiagnosticOrderTrace.StageResult.NOT_CONFIRMED
        StageResult.ATTEMPT_LIMIT -> DiagnosticOrderTrace.StageResult.ATTEMPT_LIMIT
        StageResult.EXCEPTION -> DiagnosticOrderTrace.StageResult.EXCEPTION
    }

    private fun OrderFinal.toRecorder(): DiagnosticOrderTrace.OrderFinal = when (this) {
        OrderFinal.ACCEPT_CONFIRMED -> DiagnosticOrderTrace.OrderFinal.ACCEPT_CONFIRMED
        OrderFinal.ACCEPT_UNCONFIRMED -> DiagnosticOrderTrace.OrderFinal.ACCEPT_UNCONFIRMED
        OrderFinal.REJECT_CONFIRMED -> DiagnosticOrderTrace.OrderFinal.REJECT_CONFIRMED
        OrderFinal.REJECT_UNCONFIRMED -> DiagnosticOrderTrace.OrderFinal.REJECT_UNCONFIRMED
        OrderFinal.ATTEMPT_LIMIT -> DiagnosticOrderTrace.OrderFinal.ATTEMPT_LIMIT
        OrderFinal.NO_ACTION -> DiagnosticOrderTrace.OrderFinal.NO_ACTION
        OrderFinal.EXCEPTION -> DiagnosticOrderTrace.OrderFinal.EXCEPTION
    }
}
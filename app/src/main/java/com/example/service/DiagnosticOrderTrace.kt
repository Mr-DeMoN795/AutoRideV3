package com.example.service

import java.util.concurrent.atomic.AtomicLong

/**
 * Bounded, in-memory, OBSERVER-ONLY per-order diagnostic trace recorder (V2 additive, local-only).
 *
 * CONTRACT (pinned by DiagnosticOrderTraceTest):
 *
 *  - OBSERVER-ONLY: [beginOrder] returns an opaque [OrderTraceHandle]. Every method is
 *    observer-only, never throws, never blocks, and no production control flow (accept, reject,
 *    cancellation, retry count, scanner, correlation, navigation) ever reads a trace back or
 *    depends on the recorder. There are zero Firestore writes per stage and zero Accessibility
 *    tree walks; the recorder only consumes already-computed enum/boolean stage tokens that the
 *    production pipeline produced.
 *  - BOUNDED: at most [MAX_ORDER_TRACES] traces are retained, and each trace holds at most
 *    [MAX_STAGES_PER_TRACE] stage markers. When the ring is full an older FINISHED trace is
 *    evicted preferentially so recent FAILED traces (highest diagnostic value) survive longer.
 *  - PRIVACY: only fixed enum tokens and booleans are stored — no raw node text, no order/card
 *    text, no price/ETA/address/phone/email/coordinates, no provider package name, no rider
 *    identity, no screenshots, no raw timestamps (only relative monotonically-scaled deltas).
 *
 * All entry points are @Synchronized so the recorder is safe from any pipeline thread but is
 * completely inert to the pipeline: it never throws into the caller and never changes a decision.
 */
object DiagnosticOrderTrace {

    const val MAX_ORDER_TRACES = 10
    const val MAX_STAGES_PER_TRACE = 20

    const val STAGE_ORDER_CONTEXT = "ORDER_CONTEXT"
    const val STAGE_FIELDS_READY = "FIELDS_READY"
    const val STAGE_CONDITIONS = "CONDITIONS"
    const val STAGE_DECISION = "DECISION"
    const val STAGE_CORRELATION = "CORRELATION"
    const val STAGE_TARGET_ACQUISITION = "TARGET_ACQUISITION"
    const val STAGE_TARGET_SAFETY = "TARGET_SAFETY"
    const val STAGE_ACTION_CLICK = "ACTION_CLICK"
    const val STAGE_CONFIRMATION = "CONFIRMATION"
    const val STAGE_RETRY = "RETRY"
    const val STAGE_FINAL = "FINAL"

    /** Final kinds; fixed enum tokens for the CLOSE document. */
    enum class OrderFinal(val key: String) {
        ACCEPT_CONFIRMED("ACCEPT_CONFIRMED"),
        ACCEPT_UNCONFIRMED("ACCEPT_UNCONFIRMED"),
        REJECT_CONFIRMED("REJECT_CONFIRMED"),
        REJECT_UNCONFIRMED("REJECT_UNCONFIRMED"),
        ATTEMPT_LIMIT("ATTEMPT_LIMIT"),
        NO_ACTION("NO_ACTION"),
        EXCEPTION("EXCEPTION")
    }

    /** Fixed stage result tokens — never free text. */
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
        internal data class Valid internal constructor(internal val traceRef: MutableOrderTrace) :
            OrderTraceHandle()

        data object Invalid : OrderTraceHandle()
    }

    internal class MutableOrderTrace(
        val startedAtNanos: Long,
        val providerToken: String,
        val actionToken: String,
        val fingerprintFlags: Set<String>
    ) {
        var finalKind: OrderFinal? = null
        val stages: ArrayDeque<StageMarker> = ArrayDeque()
    }

    internal data class StageMarker(
        val stageToken: String,
        val result: StageResult,
        val deltaNanos: Long,
        val flags: Set<String>
    )

    private val ring = ArrayDeque<MutableOrderTrace>()
    private val stageClock = AtomicLong(0L)
    private var startedNanosBase = System.nanoTime()

    /** BEGIN (sync): creates a bounded trace and returns an opaque handle. */
    @Synchronized
    fun beginOrder(
        providerToken: String,
        actionToken: String,
        fingerprintFlags: Set<String> = emptySet()
    ): OrderTraceHandle {
        return try {
            val now = clockNanos()
            val trace = MutableOrderTrace(
                startedAtNanos = now,
                providerToken = boundedToken(providerToken),
                actionToken = boundedToken(actionToken),
                fingerprintFlags = bounds(fingerprintFlags)
            )
            if (ring.size >= MAX_ORDER_TRACES) {
                // Prefer evicting an older FINISHED (non-failed-first) trace before a fresh one.
                val finished = ring.indexOfFirst { it.finalKind != null }
                if (finished >= 0) ring.removeAt(finished) else ring.removeFirst()
            }
            ring.addLast(trace)
            OrderTraceHandle.Valid(trace)
        } catch (t: Throwable) {
            OrderTraceHandle.Invalid
        }
    }

    /** STAGE (sync): appends a bounded marker to [handle]; never throws, never unbounded. */
    @Synchronized
    fun stage(
        handle: OrderTraceHandle,
        stageToken: String,
        result: StageResult,
        flags: Set<String> = emptySet()
    ) {
        if (handle !is OrderTraceHandle.Valid) return
        try {
            val tr = handle.traceRef
            if (tr.finalKind != null) return
            if (tr.stages.size >= MAX_STAGES_PER_TRACE) return
            val delta = clockNanos() - tr.startedAtNanos
            tr.stages.addLast(StageMarker(boundedToken(stageToken), result, delta, bounds(flags)))
        } catch (t: Throwable) {
            // observer-only: never throw into the pipeline
        }
    }

    /** FINISH (sync): sets the final kind once; later FINISH calls are ignored. */
    @Synchronized
    fun finish(handle: OrderTraceHandle, finalKind: OrderFinal) {
        if (handle !is OrderTraceHandle.Valid) return
        try {
            val tr = handle.traceRef
            if (tr.finalKind == null) tr.finalKind = finalKind
        } catch (t: Throwable) {
            // observer-only: never throw into the pipeline
        }
    }

    /** Bounded, privacy-safe snapshot for the CLOSE document. Empty list when nothing is FINISH.
     *  All values are Firestore-safe; flags are emitted as Lists (the SDK rejects non-List
     *  collections such as Set synchronously in set(map, merge)). */
    @Synchronized
    fun buildCloseTraces(): List<Map<String, Any>> =
        try {
            val base = startedNanosBase
            ring.mapNotNull { tr ->
                val finalKind = tr.finalKind ?: return@mapNotNull null
                mapOf(
                    "providerToken" to tr.providerToken,
                    "actionToken" to tr.actionToken,
                    "final" to finalKind.key,
                    "startedDeltaMs" to ((tr.startedAtNanos - base) / 1_000_000L),
                    "stageCount" to tr.stages.size,
                    "flags" to tr.fingerprintFlags.sorted(),
                    "stages" to tr.stages.map { m ->
                        mapOf(
                            "stage" to m.stageToken,
                            "result" to m.result.key,
                            "deltaMs" to (m.deltaNanos / 1_000_000L),
                            "flags" to m.flags.sorted()
                        )
                    }
                )
            }
        } catch (t: Throwable) {
            emptyList()
        }

    /** FOR TESTS ONLY: clears all retained traces and resets the monotonic base. */
    @Synchronized
    fun resetForTest() {
        ring.clear()
        stageClock.set(0L)
        startedNanosBase = System.nanoTime()
    }

    private fun clockNanos(): Long {
        val next = stageClock.incrementAndGet()
        return startedNanosBase + next
    }

    private fun bounds(flags: Set<String>): Set<String> {
        if (flags.size <= MAX_STAGES_PER_TRACE) return flags
        return flags.take(MAX_STAGES_PER_TRACE).toSet()
    }

    private fun boundedToken(token: String): String {
        if (token.length <= 24 && token.all { it.isUpperCase() || it == '_' }) return token
        // Non-token strings never reach the document; fall back to a fixed stable marker.
        return "UNSAFE_TOKEN"
    }
}

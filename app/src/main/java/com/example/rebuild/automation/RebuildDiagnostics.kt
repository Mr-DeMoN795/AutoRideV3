package com.example.rebuild.automation

/**
 * Scanner-side observability contract.
 *
 * The rebuild engine depends only on this tiny interface. Firestore/session persistence and the
 * legacy trace recorder are adapters outside the automation module, so the hot scanner has no
 * compile-time telemetry/Firebase dependency.
 */
interface RebuildDiagnostics {
    enum class Reason {
        SCAN_FUNNEL_EXCEPTION,
        SCAN_NO_ORDER_CONTEXT,
        SCAN_NO_ACCEPT_NODE,
        SCAN_FIELDS_NOT_READY,
        SCAN_SUPPRESSED_HANDLED,
        CLICK_STALE_NODE,
        ACTION_LOCK_BUSY,
        REJECT_DECISION_REACHED,
        REJECT_DISABLED,
        CANCEL_NO_CANDIDATE,
        CANCEL_CLICK_FAILED,
        CANCEL_NOT_CONFIRMED,
        CANCEL_ATTEMPT_LIMIT,
        CANCEL_EXCEPTION
    }

    enum class Stage {
        DECISION,
        TARGET_SAFETY,
        TARGET_ACQUISITION,
        ACTION_CLICK,
        CONFIRMATION,
        RETRY,
        FINAL
    }

    enum class StageResult {
        OK,
        PASS,
        FAIL,
        NOT_FOUND,
        NOT_CONFIRMED,
        ATTEMPT_LIMIT
    }

    enum class OrderFinal {
        ACCEPT_UNCONFIRMED,
        REJECT_CONFIRMED,
        REJECT_UNCONFIRMED,
        NO_ACTION,
        EXCEPTION
    }

    interface TraceHandle

    fun report(reason: Reason)

    fun beginOrder(
        providerToken: String,
        actionToken: String,
        fingerprintFlags: Set<String> = emptySet()
    ): TraceHandle

    fun stage(
        handle: TraceHandle,
        stage: Stage,
        result: StageResult,
        flags: Set<String> = emptySet()
    )

    fun finish(handle: TraceHandle, finalKind: OrderFinal)
}

package com.example.service

import com.example.rebuild.automation.RebuildDiagnostics

/**
 * Bridges the Firebase-free rebuild engine to the existing bounded in-memory/session diagnostics.
 * Firestore writes remain owned by DiagnosticReporter and never occur synchronously in the scanner.
 */
class ServiceRebuildDiagnostics : RebuildDiagnostics {

    private data class BridgeTrace(
        val handle: OrderDiagnosticBridge.OrderTraceHandle
    ) : RebuildDiagnostics.TraceHandle

    override fun report(reason: RebuildDiagnostics.Reason) {
        DiagnosticReporter.report(
            when (reason) {
                RebuildDiagnostics.Reason.SCAN_FUNNEL_EXCEPTION ->
                    DiagnosticReporter.DiagnosticReason.SCAN_FUNNEL_EXCEPTION
                RebuildDiagnostics.Reason.SCAN_NO_ORDER_CONTEXT ->
                    DiagnosticReporter.DiagnosticReason.SCAN_NO_ORDER_CONTEXT
                RebuildDiagnostics.Reason.SCAN_NO_ACCEPT_NODE ->
                    DiagnosticReporter.DiagnosticReason.SCAN_NO_ACCEPT_NODE
                RebuildDiagnostics.Reason.SCAN_FIELDS_NOT_READY ->
                    DiagnosticReporter.DiagnosticReason.SCAN_FIELDS_NOT_READY
                RebuildDiagnostics.Reason.SCAN_SUPPRESSED_HANDLED ->
                    DiagnosticReporter.DiagnosticReason.SCAN_SUPPRESSED_HANDLED
                RebuildDiagnostics.Reason.CLICK_STALE_NODE ->
                    DiagnosticReporter.DiagnosticReason.CLICK_STALE_NODE
                RebuildDiagnostics.Reason.ACTION_LOCK_BUSY ->
                    DiagnosticReporter.DiagnosticReason.ACTION_LOCK_BUSY
                RebuildDiagnostics.Reason.REJECT_DECISION_REACHED ->
                    DiagnosticReporter.DiagnosticReason.REJECT_DECISION_REACHED
                RebuildDiagnostics.Reason.REJECT_DISABLED ->
                    DiagnosticReporter.DiagnosticReason.REJECT_DISABLED
                RebuildDiagnostics.Reason.CANCEL_NO_CANDIDATE ->
                    DiagnosticReporter.DiagnosticReason.CANCEL_NO_CANDIDATE
                RebuildDiagnostics.Reason.CANCEL_CLICK_FAILED ->
                    DiagnosticReporter.DiagnosticReason.CANCEL_CLICK_FAILED
                RebuildDiagnostics.Reason.CANCEL_NOT_CONFIRMED ->
                    DiagnosticReporter.DiagnosticReason.CANCEL_NOT_CONFIRMED
                RebuildDiagnostics.Reason.CANCEL_ATTEMPT_LIMIT ->
                    DiagnosticReporter.DiagnosticReason.CANCEL_ATTEMPT_LIMIT
                RebuildDiagnostics.Reason.CANCEL_EXCEPTION ->
                    DiagnosticReporter.DiagnosticReason.CANCEL_EXCEPTION
            }
        )
    }

    override fun beginOrder(
        providerToken: String,
        actionToken: String,
        fingerprintFlags: Set<String>
    ): RebuildDiagnostics.TraceHandle =
        BridgeTrace(
            OrderDiagnosticBridge.beginOrder(
                providerToken = providerToken,
                actionToken = actionToken,
                fingerprintFlags = fingerprintFlags
            )
        )

    override fun stage(
        handle: RebuildDiagnostics.TraceHandle,
        stage: RebuildDiagnostics.Stage,
        result: RebuildDiagnostics.StageResult,
        flags: Set<String>
    ) {
        val bridge = (handle as? BridgeTrace)?.handle ?: return
        OrderDiagnosticBridge.stage(
            bridge,
            when (stage) {
                RebuildDiagnostics.Stage.DECISION -> OrderDiagnosticBridge.STAGE_DECISION
                RebuildDiagnostics.Stage.TARGET_SAFETY -> OrderDiagnosticBridge.STAGE_TARGET_SAFETY
                RebuildDiagnostics.Stage.TARGET_ACQUISITION -> OrderDiagnosticBridge.STAGE_TARGET_ACQUISITION
                RebuildDiagnostics.Stage.ACTION_CLICK -> OrderDiagnosticBridge.STAGE_ACTION_CLICK
                RebuildDiagnostics.Stage.CONFIRMATION -> OrderDiagnosticBridge.STAGE_CONFIRMATION
                RebuildDiagnostics.Stage.RETRY -> OrderDiagnosticBridge.STAGE_RETRY
                RebuildDiagnostics.Stage.FINAL -> OrderDiagnosticBridge.STAGE_FINAL
            },
            when (result) {
                RebuildDiagnostics.StageResult.OK -> OrderDiagnosticBridge.StageResult.OK
                RebuildDiagnostics.StageResult.PASS -> OrderDiagnosticBridge.StageResult.PASS
                RebuildDiagnostics.StageResult.FAIL -> OrderDiagnosticBridge.StageResult.FAIL
                RebuildDiagnostics.StageResult.NOT_FOUND -> OrderDiagnosticBridge.StageResult.NOT_FOUND
                RebuildDiagnostics.StageResult.NOT_CONFIRMED -> OrderDiagnosticBridge.StageResult.NOT_CONFIRMED
                RebuildDiagnostics.StageResult.ATTEMPT_LIMIT -> OrderDiagnosticBridge.StageResult.ATTEMPT_LIMIT
            },
            flags
        )
    }

    override fun finish(
        handle: RebuildDiagnostics.TraceHandle,
        finalKind: RebuildDiagnostics.OrderFinal
    ) {
        val bridge = (handle as? BridgeTrace)?.handle ?: return
        OrderDiagnosticBridge.finish(
            bridge,
            when (finalKind) {
                RebuildDiagnostics.OrderFinal.ACCEPT_UNCONFIRMED ->
                    OrderDiagnosticBridge.OrderFinal.ACCEPT_UNCONFIRMED
                RebuildDiagnostics.OrderFinal.REJECT_CONFIRMED ->
                    OrderDiagnosticBridge.OrderFinal.REJECT_CONFIRMED
                RebuildDiagnostics.OrderFinal.REJECT_UNCONFIRMED ->
                    OrderDiagnosticBridge.OrderFinal.REJECT_UNCONFIRMED
                RebuildDiagnostics.OrderFinal.NO_ACTION ->
                    OrderDiagnosticBridge.OrderFinal.NO_ACTION
                RebuildDiagnostics.OrderFinal.EXCEPTION ->
                    OrderDiagnosticBridge.OrderFinal.EXCEPTION
            }
        )
    }

    fun unwrap(handle: RebuildDiagnostics.TraceHandle?): OrderDiagnosticBridge.OrderTraceHandle? =
        (handle as? BridgeTrace)?.handle
}

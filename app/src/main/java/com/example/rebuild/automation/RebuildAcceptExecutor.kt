package com.example.rebuild.automation

import com.example.rebuild.automation.model.RebuildOrderSnapshot
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.example.service.AccessibilityRootResolver
import com.example.service.ScanConfigSnapshot

/**
 * Owns the final fresh-root ACCEPT revalidation and click handoff.
 *
 * The main engine only decides ACCEPT and acquires the action lock. This executor re-reads the
 * provider tree, proves the same order still matches, records target-safety diagnostics, and then
 * invokes the native-first click adapter. Confirmation remains outside this module through the
 * injected finishAccept callback.
 */
class RebuildAcceptExecutor(
    private val rootResolver: AccessibilityRootResolver,
    private val configProvider: () -> ScanConfigSnapshot,
    private val isDebug: Boolean,
    private val diagnostics: RebuildDiagnostics,
    private val latency: RebuildLatency = RebuildLatency.None,
    private val mayAct: (String) -> Boolean,
    private val clickNode: (
        AccessibilityNodeInfo,
        String,
        Boolean,
        String,
        Boolean
    ) -> Boolean,
    private val finishAccept: (
        Boolean,
        String,
        String,
        String?,
        String?,
        RebuildDiagnostics.TraceHandle?
    ) -> Unit,
    private val releaseAction: () -> Unit,
    private val recordAttempt: (String) -> Unit
) {

    fun execute(
        snapshot: RebuildOrderSnapshot,
        decisionConfig: RebuildScannerConfig,
        firstSeenAtMs: Long
    ) {
        val fingerprint = snapshot.fingerprint ?: run {
            releaseAction()
            return
        }
        val trace = diagnostics.beginOrder(
            providerToken = snapshot.provider.name,
            actionToken = "ACCEPT",
            fingerprintFlags = setOfNotNull("FAST_ID".takeIf { snapshot.fastPath })
        )
        diagnostics.stage(
            trace,
            RebuildDiagnostics.Stage.DECISION,
            RebuildDiagnostics.StageResult.PASS,
            setOf("ACCEPT")
        )

        val freshRoot = rootResolver.findPackageRoot(snapshot.packageName)
        val fresh = freshRoot?.let {
            runCatching {
                RebuildProviderScanner.scan(it, configProvider(), isDebug)
            }.getOrNull()
        }
        if (fresh == null ||
            fresh.fingerprint != fingerprint ||
            fresh.acceptNode == null ||
            !fresh.complete
        ) {
            diagnostics.report(RebuildDiagnostics.Reason.CLICK_STALE_NODE)
            diagnostics.stage(
                trace,
                RebuildDiagnostics.Stage.TARGET_SAFETY,
                RebuildDiagnostics.StageResult.FAIL,
                setOf("STALE")
            )
            diagnostics.finish(trace, RebuildDiagnostics.OrderFinal.ACCEPT_UNCONFIRMED)
            releaseAction()
            return
        }

        val freshDecision = RebuildDecisionEngine.decide(
            decisionConfig,
            RebuildOrderFacts(
                price = fresh.price,
                etaSeconds = fresh.etaSeconds,
                locationState = fresh.locationState,
                orderAgeMs = (SystemClock.elapsedRealtime() - firstSeenAtMs).coerceAtLeast(0L)
            )
        )
        if (freshDecision.action != RebuildOrderAction.ACCEPT || !mayAct(snapshot.packageName)) {
            diagnostics.stage(
                trace,
                RebuildDiagnostics.Stage.TARGET_SAFETY,
                RebuildDiagnostics.StageResult.FAIL,
                setOf("DECISION_CHANGED")
            )
            diagnostics.finish(trace, RebuildDiagnostics.OrderFinal.ACCEPT_UNCONFIRMED)
            releaseAction()
            return
        }

        diagnostics.stage(
            trace,
            RebuildDiagnostics.Stage.TARGET_SAFETY,
            RebuildDiagnostics.StageResult.OK
        )
        latency.markLiveTarget(fingerprint)
        recordAttempt(fingerprint)

        val clicked = clickNode(
            fresh.acceptNode,
            snapshot.packageName,
            true,
            fingerprint,
            true
        )
        finishAccept(
            clicked,
            snapshot.packageName,
            fingerprint,
            fresh.identityPriceToken,
            fresh.identityTimeToken,
            trace
        )
    }
}

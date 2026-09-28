package com.example.rebuild.automation

import com.example.rebuild.automation.model.RebuildOrderSnapshot
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.example.service.AccessibilityRootResolver
import com.example.service.ScanConfigSnapshot
import com.example.service.TaxiApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Owns the bounded REJECT/CANCEL action lifecycle for both supported providers.
 *
 * The engine decides that an order should be rejected; this executor alone owns fresh-root
 * revalidation, provider target acquisition, up to two clicks, 1.5-second confirmation polling,
 * and final handled-state/diagnostic completion.
 */
class RebuildRejectExecutor(
    private val scope: CoroutineScope,
    private val rootResolver: AccessibilityRootResolver,
    private val configProvider: () -> ScanConfigSnapshot,
    private val automationActive: () -> Boolean,
    private val paused: (TaxiApp) -> Boolean,
    private val isDebug: Boolean,
    private val diagnostics: RebuildDiagnostics,
    private val mayAct: (String) -> Boolean,
    private val clickNode: (
        AccessibilityNodeInfo,
        String,
        Boolean,
        String,
        Boolean
    ) -> Boolean,
    private val releaseAction: () -> Unit,
    private val markHandled: (String, String) -> Unit
) {

    fun execute(
        snapshot: RebuildOrderSnapshot,
        decisionConfig: RebuildScannerConfig
    ) {
        val fingerprint = snapshot.fingerprint ?: run {
            releaseAction()
            return
        }
        val trace = diagnostics.beginOrder(
            providerToken = snapshot.provider.name,
            actionToken = "REJECT",
            fingerprintFlags = setOfNotNull("FAST_ID".takeIf { snapshot.fastPath })
        )
        diagnostics.stage(
            trace,
            RebuildDiagnostics.Stage.DECISION,
            RebuildDiagnostics.StageResult.PASS,
            setOf("REJECT")
        )

        scope.launch(Dispatchers.Main.immediate) {
            try {
                var clickedAtLeastOnce = false

                for (attempt in 1..MAX_ATTEMPTS) {
                    if (attempt > 1) {
                        diagnostics.stage(
                            trace,
                            RebuildDiagnostics.Stage.RETRY,
                            RebuildDiagnostics.StageResult.OK,
                            setOf("attempt=$attempt")
                        )
                        delay(RETRY_DELAY_MS)
                    }

                    if (!automationActive() ||
                        paused(configProvider().selectedMode) ||
                        !mayAct(snapshot.packageName)
                    ) {
                        diagnostics.finish(
                            trace,
                            RebuildDiagnostics.OrderFinal.REJECT_UNCONFIRMED
                        )
                        return@launch
                    }

                    val root = rootResolver.findPackageRoot(snapshot.packageName)
                    val current = root?.let {
                        runCatching {
                            RebuildProviderScanner.scan(it, configProvider(), isDebug)
                        }.getOrNull()
                    }

                    if (clickedAtLeastOnce &&
                        current != null &&
                        current.complete &&
                        current.fingerprint != null &&
                        current.fingerprint != fingerprint
                    ) {
                        finishConfirmed(trace, snapshot.packageName, fingerprint, attempt, "REPLACED")
                        return@launch
                    }

                    if (root == null ||
                        current == null ||
                        current.fingerprint != fingerprint ||
                        !current.complete
                    ) {
                        if (clickedAtLeastOnce &&
                            confirmGone(snapshot.packageName, fingerprint)
                        ) {
                            finishConfirmed(trace, snapshot.packageName, fingerprint, attempt, "GONE")
                            return@launch
                        }
                        diagnostics.report(RebuildDiagnostics.Reason.CANCEL_NO_CANDIDATE)
                        diagnostics.stage(
                            trace,
                            RebuildDiagnostics.Stage.TARGET_ACQUISITION,
                            RebuildDiagnostics.StageResult.NOT_FOUND,
                            setOf("attempt=$attempt")
                        )
                        continue
                    }

                    val currentDecision = RebuildDecisionEngine.decide(
                        decisionConfig,
                        RebuildOrderFacts(
                            price = current.price,
                            etaSeconds = current.etaSeconds,
                            locationState = current.locationState,
                            orderAgeMs = LOCATION_RESOLUTION_GRACE_MS
                        )
                    )
                    if (currentDecision.action != RebuildOrderAction.REJECT) {
                        diagnostics.stage(
                            trace,
                            RebuildDiagnostics.Stage.TARGET_SAFETY,
                            RebuildDiagnostics.StageResult.FAIL,
                            setOf("DECISION_CHANGED", "attempt=$attempt")
                        )
                        diagnostics.finish(trace, RebuildDiagnostics.OrderFinal.NO_ACTION)
                        return@launch
                    }

                    // current was produced from this fresh root immediately above.
                    // Reuse it instead of scanning the same hierarchy a second time.
                    val target = RebuildProviderScanner.resolveRejectTarget(root, current)
                    if (target == null) {
                        diagnostics.report(RebuildDiagnostics.Reason.CANCEL_NO_CANDIDATE)
                        diagnostics.stage(
                            trace,
                            RebuildDiagnostics.Stage.TARGET_ACQUISITION,
                            RebuildDiagnostics.StageResult.NOT_FOUND,
                            setOf("attempt=$attempt")
                        )
                        continue
                    }

                    diagnostics.stage(
                        trace,
                        RebuildDiagnostics.Stage.TARGET_ACQUISITION,
                        RebuildDiagnostics.StageResult.OK,
                        setOf("attempt=$attempt")
                    )
                    val clicked = clickNode(
                        target,
                        snapshot.packageName,
                        false,
                        fingerprint,
                        true
                    )
                    if (!clicked) {
                        diagnostics.report(RebuildDiagnostics.Reason.CANCEL_CLICK_FAILED)
                        diagnostics.stage(
                            trace,
                            RebuildDiagnostics.Stage.ACTION_CLICK,
                            RebuildDiagnostics.StageResult.FAIL,
                            setOf("attempt=$attempt")
                        )
                        continue
                    }

                    clickedAtLeastOnce = true
                    diagnostics.stage(
                        trace,
                        RebuildDiagnostics.Stage.ACTION_CLICK,
                        RebuildDiagnostics.StageResult.OK,
                        setOf("attempt=$attempt")
                    )

                    if (confirmGone(snapshot.packageName, fingerprint)) {
                        finishConfirmed(trace, snapshot.packageName, fingerprint, attempt, null)
                        return@launch
                    }

                    diagnostics.report(RebuildDiagnostics.Reason.CANCEL_NOT_CONFIRMED)
                    diagnostics.stage(
                        trace,
                        RebuildDiagnostics.Stage.CONFIRMATION,
                        RebuildDiagnostics.StageResult.NOT_CONFIRMED,
                        setOf("attempt=$attempt")
                    )
                    // Keep the trace open: attempt 2 must stay visible in diagnosticSessions.
                }

                diagnostics.report(RebuildDiagnostics.Reason.CANCEL_ATTEMPT_LIMIT)
                diagnostics.stage(
                    trace,
                    RebuildDiagnostics.Stage.FINAL,
                    RebuildDiagnostics.StageResult.ATTEMPT_LIMIT
                )
                diagnostics.finish(
                    trace,
                    RebuildDiagnostics.OrderFinal.REJECT_UNCONFIRMED
                )
            } catch (_: Exception) {
                diagnostics.report(RebuildDiagnostics.Reason.CANCEL_EXCEPTION)
                diagnostics.finish(trace, RebuildDiagnostics.OrderFinal.EXCEPTION)
            } finally {
                releaseAction()
            }
        }
    }

    private suspend fun confirmGone(
        packageName: String,
        expectedFingerprint: String
    ): Boolean {
        val deadline = SystemClock.elapsedRealtime() + CONFIRM_WINDOW_MS
        var consecutiveGone = 0

        while (automationActive() && SystemClock.elapsedRealtime() < deadline) {
            delay(CONFIRM_INTERVAL_MS)
            val root = rootResolver.findPackageRoot(packageName)
            if (root == null) {
                consecutiveGone = 0
                continue
            }

            val current = runCatching {
                RebuildProviderScanner.scan(root, configProvider(), isDebug)
            }.getOrNull()

            // Fail closed on an unreadable/exceptional scan. A parser failure is not proof that
            // the order disappeared; only a successfully parsed empty provider snapshot may count
            // toward the two-sample GONE confirmation.
            if (current == null) {
                consecutiveGone = 0
                continue
            }

            if (current.acceptNode == null && current.price == null && current.etaSeconds == null) {
                consecutiveGone++
                if (consecutiveGone >= REQUIRED_GONE_SAMPLES) return true
                continue
            }

            if (current.complete &&
                current.fingerprint != null &&
                current.fingerprint != expectedFingerprint
            ) {
                return true
            }

            consecutiveGone = 0
        }
        return false
    }

    private fun finishConfirmed(
        trace: RebuildDiagnostics.TraceHandle,
        packageName: String,
        fingerprint: String,
        attempt: Int,
        flag: String?
    ) {
        markHandled(packageName, fingerprint)
        diagnostics.stage(
            trace,
            RebuildDiagnostics.Stage.CONFIRMATION,
            RebuildDiagnostics.StageResult.OK,
            setOfNotNull(flag, "attempt=$attempt")
        )
        diagnostics.finish(trace, RebuildDiagnostics.OrderFinal.REJECT_CONFIRMED)
    }

    companion object {
        private const val LOCATION_RESOLUTION_GRACE_MS = 1_200L
        const val MAX_ATTEMPTS = 2
        const val RETRY_DELAY_MS = 250L
        const val CONFIRM_INTERVAL_MS = 120L
        const val CONFIRM_WINDOW_MS = 1_500L
        const val REQUIRED_GONE_SAMPLES = 2
    }
}

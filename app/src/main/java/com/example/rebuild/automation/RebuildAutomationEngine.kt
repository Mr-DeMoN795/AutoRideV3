package com.example.rebuild.automation

import com.example.rebuild.automation.model.RebuildOrderSnapshot
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.service.AccessibilityRootResolver
import com.example.service.ScanConfigSnapshot
import com.example.service.TaxiApp
import com.example.service.TaxiAppPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Small event-driven runtime for Auto Ride 2.0.
 *
 * Critical-path rules:
 *  - no Firebase, Room, Compose, billing, analytics, or network access
 *  - event.source first
 *  - provider fast paths first (exact-ID Jeeny, bounded strict Petra), semantic fallback only when necessary
 *  - bounded 2/8/16/32 ms render burst, never a permanent 2 ms poll
 *  - 100 ms taxi-foreground recovery / 500 ms unsupported recovery
 *  - native ACTION_CLICK first; gesture is supplied only as a validated fallback
 *  - every action is re-read from a fresh provider root immediately before the click
 */
class RebuildAutomationEngine(
    private val scope: CoroutineScope,
    private val rootResolver: AccessibilityRootResolver,
    private val configProvider: () -> ScanConfigSnapshot,
    private val automationActive: () -> Boolean,
    private val paused: (TaxiApp) -> Boolean,
    private val isDebug: Boolean,
    private val diagnostics: RebuildDiagnostics,
    private val latency: RebuildLatency = RebuildLatency.None,
    private val acquireAction: (String) -> Boolean,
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
    private val releaseNonAccept: () -> Unit,
    private val mayProcessOrder: (String, String) -> Boolean,
    private val markHandled: (String, String) -> Unit,
    private val forgetHandled: (String) -> Unit,
    private val onForegroundPackageObserved: (String?) -> Unit = {},
    private val showBlockedLocation: (String?) -> Unit
) {
    enum class Outcome { NO_ORDER, INCOMPLETE, COMPLETE }

    private data class SeenOrder(
        val fingerprint: String,
        val firstSeenAtMs: Long
    )

    private var recoveryJob: Job? = null
    private var burstJob: Job? = null
    private var lastForegroundSupported: Boolean? = null
    private var unsupportedRecoveryStreak = 0
    private var lastReportedSupportedPackage: String? = null
    private val seenByPackage = mutableMapOf<String, SeenOrder>()
    private val noOrderStreakByPackage = mutableMapOf<String, Int>()
    private var lastBlockedFingerprint: String? = null
    private val recentActionAt = LinkedHashMap<String, Long>()
    private val acceptExecutor = RebuildAcceptExecutor(
        rootResolver = rootResolver,
        configProvider = configProvider,
        isDebug = isDebug,
        diagnostics = diagnostics,
        latency = latency,
        mayAct = mayAct,
        clickNode = clickNode,
        finishAccept = finishAccept,
        releaseAction = releaseNonAccept,
        recordAttempt = ::recordRecentAction
    )
    private val rejectExecutor = RebuildRejectExecutor(
        scope = scope,
        rootResolver = rootResolver,
        configProvider = configProvider,
        automationActive = automationActive,
        paused = paused,
        isDebug = isDebug,
        diagnostics = diagnostics,
        mayAct = mayAct,
        clickNode = clickNode,
        releaseAction = releaseNonAccept,
        markHandled = markHandled
    )

    fun start() {
        stop()
        requestImmediate()
        recoveryJob = scope.launch(Dispatchers.Main.immediate) {
            while (isActive && automationActive()) {
                val delayMs = RebuildRecoveryPolicy.recoveryDelayMs(lastForegroundSupported)
                delay(delayMs)
                if (!automationActive()) break
                val config = configProvider()
                if (paused(config.selectedMode)) continue
                val root = rootResolver.findSupportedRoot(config.selectedMode, isDebug)
                if (root != null) {
                    root.packageName?.toString()?.let(::noteSupportedForeground)
                    scan(root)
                } else {
                    noteUnsupportedForeground()
                }
            }
        }
    }

    fun stop() {
        burstJob?.cancel()
        burstJob = null
        recoveryJob?.cancel()
        recoveryJob = null
        lastForegroundSupported = null
        unsupportedRecoveryStreak = 0
        lastReportedSupportedPackage = null
        seenByPackage.clear()
        noOrderStreakByPackage.clear()
        recentActionAt.clear()
        lastBlockedFingerprint = null
    }

    fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !automationActive()) return
        val config = configProvider()
        if (paused(config.selectedMode)) return

        val pkg = event.packageName?.toString() ?: return
        if (!TaxiAppPolicy.mayReachScanner(config.selectedMode, pkg, isDebug)) return

        noteSupportedForeground(pkg)

        val source = event.source
        var outcome = Outcome.INCOMPLETE
        if (source != null &&
            source.packageName?.toString() == pkg &&
            source.isVisibleToUser
        ) {
            outcome = scan(source)
        }

        if (outcome != Outcome.COMPLETE) {
            val root = rootResolver.findPackageRoot(pkg)
            if (root != null) {
                outcome = scan(root)
            }
        }

        if (outcome != Outcome.COMPLETE) {
            scheduleBurst(pkg)
        }
    }

    fun requestImmediate() {
        if (!automationActive()) return
        val config = configProvider()
        if (paused(config.selectedMode)) return
        val root = rootResolver.findSupportedRoot(config.selectedMode, isDebug) ?: return
        val pkg = root.packageName?.toString() ?: return
        noteSupportedForeground(pkg)
        val outcome = scan(root)
        if (outcome != Outcome.COMPLETE) scheduleBurst(pkg)
    }

    private fun scheduleBurst(packageName: String) {
        burstJob?.cancel()
        burstJob = scope.launch(Dispatchers.Main.immediate) {
            for (delayMs in RebuildRecoveryPolicy.BURST_DELAYS_MS) {
                delay(delayMs)
                if (!automationActive()) return@launch
                val config = configProvider()
                if (paused(config.selectedMode) ||
                    !TaxiAppPolicy.mayReachScanner(config.selectedMode, packageName, isDebug)
                ) {
                    return@launch
                }

                val root = rootResolver.findPackageRoot(packageName) ?: continue
                noteSupportedForeground(packageName)
                if (scan(root) == Outcome.COMPLETE) return@launch
            }
        }
    }

    private fun noteSupportedForeground(packageName: String) {
        lastForegroundSupported = true
        unsupportedRecoveryStreak = 0
        if (lastReportedSupportedPackage == packageName) return
        lastReportedSupportedPackage = packageName
        onForegroundPackageObserved(packageName)
    }

    private fun noteUnsupportedForeground() {
        lastForegroundSupported = false
        if (lastReportedSupportedPackage == null) return

        unsupportedRecoveryStreak += 1
        if (unsupportedRecoveryStreak < RebuildRecoveryPolicy.REQUIRED_UNSUPPORTED_OBSERVATIONS) {
            return
        }

        // Accessibility delivery is package-scoped, so Maps/System UI cannot send us a direct
        // departure event. Require consecutive recovery misses before declaring the taxi app gone;
        // this clears stale handled-order identity without reacting to one transient missing root.
        unsupportedRecoveryStreak = 0
        lastReportedSupportedPackage = null
        onForegroundPackageObserved(null)
    }

    private fun scan(root: AccessibilityNodeInfo): Outcome {
        if (!automationActive()) return Outcome.NO_ORDER

        val config = configProvider()
        if (paused(config.selectedMode)) return Outcome.NO_ORDER

        val rootPackage = root.packageName?.toString()
        val snapshot = try {
            RebuildProviderScanner.scan(root, config, isDebug)
        } catch (_: Exception) {
            diagnostics.report(RebuildDiagnostics.Reason.SCAN_FUNNEL_EXCEPTION)
            return Outcome.INCOMPLETE
        } ?: run {
            rootPackage?.let(::noteNoOrder)
            return Outcome.NO_ORDER
        }

        if (snapshot.acceptNode == null && snapshot.price == null && snapshot.etaSeconds == null) {
            noteNoOrder(snapshot.packageName)
            diagnostics.report(RebuildDiagnostics.Reason.SCAN_NO_ORDER_CONTEXT)
            return Outcome.NO_ORDER
        }
        noOrderStreakByPackage[snapshot.packageName] = 0
        if (snapshot.acceptNode == null) {
            diagnostics.report(RebuildDiagnostics.Reason.SCAN_NO_ACCEPT_NODE)
            return Outcome.INCOMPLETE
        }

        // Jeeny benchmark stages T0/T1 are in-memory only and injected through RebuildLatency.
        val latencyCandidateKey = latency.markOrderDetectable(
            snapshot.packageName,
            snapshot.acceptNode
        )
        if (!snapshot.complete || snapshot.fingerprint == null) {
            diagnostics.report(RebuildDiagnostics.Reason.SCAN_FIELDS_NOT_READY)
            return Outcome.INCOMPLETE
        }

        val fingerprint = snapshot.fingerprint
        latencyCandidateKey?.let { candidateKey ->
            latency.markFieldsReady(candidateKey)
            latency.bindAction(candidateKey, fingerprint)
        }

        val now = SystemClock.elapsedRealtime()
        val seen = seenByPackage[snapshot.packageName]
        val firstSeenAt = if (seen?.fingerprint == fingerprint) {
            seen.firstSeenAtMs
        } else {
            now.also {
                seenByPackage[snapshot.packageName] = SeenOrder(fingerprint, it)
            }
        }

        val decisionConfig = RebuildScannerConfig(
            priceEnabled = config.isPriceEnabled,
            priceGreaterOrEqual = config.isPriceGreater,
            priceThreshold = config.priceCondition,
            maxEtaSeconds = config.timeCondition.coerceAtLeast(0) * 60,
            rejectEnabled = config.rejectEnabled,
            cancellationSupported = true,
            locationResolutionGraceMs = LOCATION_RESOLUTION_GRACE_MS
        )
        val decision = RebuildDecisionEngine.decide(
            decisionConfig,
            RebuildOrderFacts(
                price = snapshot.price,
                etaSeconds = snapshot.etaSeconds,
                locationState = snapshot.locationState,
                orderAgeMs = (now - firstSeenAt).coerceAtLeast(0L)
            )
        )

        return when (decision.action) {
            RebuildOrderAction.WAIT -> Outcome.INCOMPLETE
            RebuildOrderAction.MANUAL -> {
                if (lastBlockedFingerprint != fingerprint) {
                    lastBlockedFingerprint = fingerprint
                    showBlockedLocation(snapshot.matchedBlockedEntry)
                }
                Outcome.COMPLETE
            }
            RebuildOrderAction.ACCEPT -> {
                latency.markDecisionAccept(fingerprint)
                attemptAccept(snapshot, decisionConfig)
                Outcome.COMPLETE
            }
            RebuildOrderAction.REJECT -> {
                diagnostics.report(RebuildDiagnostics.Reason.REJECT_DECISION_REACHED)
                if (!RebuildDecisionEngine.mayExecuteReject(decisionConfig, decision)) {
                    diagnostics.report(RebuildDiagnostics.Reason.REJECT_DISABLED)
                    Outcome.COMPLETE
                } else {
                    attemptReject(snapshot, decisionConfig)
                    Outcome.COMPLETE
                }
            }
        }
    }

    private fun attemptAccept(
        snapshot: RebuildOrderSnapshot,
        decisionConfig: RebuildScannerConfig
    ) {
        val fingerprint = snapshot.fingerprint ?: return
        if (!mayProcessOrder(snapshot.packageName, fingerprint)) {
            diagnostics.report(RebuildDiagnostics.Reason.SCAN_SUPPRESSED_HANDLED)
            return
        }
        if (recentlyAttempted(fingerprint)) return
        if (!acquireAction(snapshot.packageName)) {
            diagnostics.report(RebuildDiagnostics.Reason.ACTION_LOCK_BUSY)
            return
        }

        val firstSeenAtMs = seenByPackage[snapshot.packageName]
            ?.takeIf { it.fingerprint == fingerprint }
            ?.firstSeenAtMs
            ?: SystemClock.elapsedRealtime().minus(LOCATION_RESOLUTION_GRACE_MS)

        acceptExecutor.execute(snapshot, decisionConfig, firstSeenAtMs)
    }

    private fun attemptReject(
        snapshot: RebuildOrderSnapshot,
        decisionConfig: RebuildScannerConfig
    ) {
        val fingerprint = snapshot.fingerprint ?: return
        if (!mayProcessOrder(snapshot.packageName, fingerprint)) {
            diagnostics.report(RebuildDiagnostics.Reason.SCAN_SUPPRESSED_HANDLED)
            return
        }
        if (recentlyAttempted(fingerprint)) return
        if (!acquireAction(snapshot.packageName)) {
            diagnostics.report(RebuildDiagnostics.Reason.ACTION_LOCK_BUSY)
            return
        }

        recordRecentAction(fingerprint)
        rejectExecutor.execute(snapshot, decisionConfig)
    }

    private fun noteNoOrder(packageName: String) {
        val streak = (noOrderStreakByPackage[packageName] ?: 0) + 1
        noOrderStreakByPackage[packageName] = streak
        if (streak < REQUIRED_NO_ORDER_SAMPLES) return

        // Only a stable no-order observation clears the previous handled identity. A one-frame
        // partial redraw never reaches this threshold, so duplicate clicks remain suppressed.
        noOrderStreakByPackage[packageName] = 0
        seenByPackage.remove(packageName)
        forgetHandled(packageName)
        recentActionAt.keys.removeAll { it.startsWith("$packageName|") }
        if (lastBlockedFingerprint?.startsWith("$packageName|") == true) {
            lastBlockedFingerprint = null
        }
    }

    private fun recordRecentAction(fingerprint: String) {
        val now = SystemClock.elapsedRealtime()
        pruneRecentActions(now)
        recentActionAt.remove(fingerprint)
        recentActionAt[fingerprint] = now
        while (recentActionAt.size > MAX_RECENT_ACTIONS) {
            recentActionAt.remove(recentActionAt.entries.first().key)
        }
    }

    private fun recentlyAttempted(fingerprint: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        pruneRecentActions(now)
        return recentActionAt.containsKey(fingerprint)
    }

    private fun pruneRecentActions(now: Long) {
        val iterator = recentActionAt.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now - entry.value >= ACTION_DEDUP_MS) {
                iterator.remove()
            }
        }
    }

    companion object {
        private const val LOCATION_RESOLUTION_GRACE_MS = 1_200L
        private const val ACTION_DEDUP_MS = 1_500L
        private const val MAX_RECENT_ACTIONS = 64

        private const val REQUIRED_NO_ORDER_SAMPLES = 2
    }
}

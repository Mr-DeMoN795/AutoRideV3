package com.example.service

/** Internal completeness of the currently inspected accessibility subtree/window. */
enum class ScanResultState { NO_ORDER, INCOMPLETE, COMPLETE, SUPPRESSED }

/** Keeps UI completeness separate from the user's later accept/reject condition outcome. */
object ScanResultClassifier {
    fun classify(
        isMainSettingsScreen: Boolean,
        hasActionTarget: Boolean,
        hasOrderEvidence: Boolean,
        requiredFieldsReady: Boolean
    ): ScanResultState = when {
        isMainSettingsScreen -> ScanResultState.NO_ORDER
        hasActionTarget && hasOrderEvidence && requiredFieldsReady -> ScanResultState.COMPLETE
        hasActionTarget || hasOrderEvidence -> ScanResultState.INCOMPLETE
        else -> ScanResultState.NO_ORDER
    }
}

object ScanSourcePolicy {
    fun isUsable(
        eventPackage: String,
        sourcePackage: String?,
        visible: Boolean,
        hasParent: Boolean = true
    ): Boolean = visible && hasParent && sourcePackage == eventPackage

    fun requiresFullRoot(result: ScanResultState): Boolean =
        result != ScanResultState.COMPLETE && result != ScanResultState.SUPPRESSED
}

enum class EventScanRoute { IGNORE, SCAN_SOURCE, SCAN_ROOT_NOW }
enum class EventScanFollowUp { NONE, FRESH_ROOT_NOW }
enum class ScannerKind { JEENY, PETRA }

/** Pure, cheap package/source routing performed before scanner coordination is touched. */
object EventScanPolicy {
    fun route(
        selected: TaxiApp,
        eventPackage: String?,
        sourcePackage: String?,
        sourceVisible: Boolean,
        sourceHasParent: Boolean,
        isDebug: Boolean
    ): EventScanRoute {
        if (!TaxiAppPolicy.mayReachScanner(selected, eventPackage, isDebug)) return EventScanRoute.IGNORE
        return if (eventPackage != null && ScanSourcePolicy.isUsable(
                eventPackage, sourcePackage, sourceVisible, sourceHasParent
            )
        ) EventScanRoute.SCAN_SOURCE else EventScanRoute.SCAN_ROOT_NOW
    }

    fun afterSource(result: ScanResultState): EventScanFollowUp = when (result) {
        // SUPPRESSED means the throttle skipped the scan entirely — the tree was never examined —
        // so it must NOT be re-born as a fresh full-root walk. The retry belongs to the next event
        // or the existing 2 ms fallback loop (which is unthrottled for ROOT sources).
        ScanResultState.COMPLETE, ScanResultState.SUPPRESSED -> EventScanFollowUp.NONE
        else -> EventScanFollowUp.FRESH_ROOT_NOW
    }

    fun scannerFor(packageName: String?): ScannerKind? = when (TaxiAppPolicy.sourceTaxiForPackage(packageName)) {
        TaxiApp.JEENY -> ScannerKind.JEENY
        TaxiApp.PETRA_RIDE -> ScannerKind.PETRA
        else -> null
    }
}

/** INCOMPLETE scans are retried by the next event or the existing 2 ms fallback, not a second timer. */
object IncompleteRetryPolicy {
    const val USES_EVENT_OR_FALLBACK = true
    const val FALLBACK_DELAY_MS = 2L
    val BURST_DELAYS_MS = longArrayOf()
}

/** Pure last-moment invariants shared by the fresh-verification tests and service click funnel. */
object PreClickVerificationPolicy {
    fun allows(
        automationRunning: Boolean,
        selected: TaxiApp,
        targetPackage: String,
        livePackage: String?,
        alreadyHandled: Boolean,
        sameOrder: Boolean,
        isDebug: Boolean = false
    ): Boolean = automationRunning && !alreadyHandled && sameOrder && livePackage == targetPackage &&
        TaxiAppPolicy.mayReachScanner(selected, targetPackage, isDebug)
}

/**
 * A one-slot coalescer: one expensive root scan may run, while any number of newer requests collapse
 * to the newest package. It intentionally has no time-based debounce, so a meaningful later render
 * is processed immediately after the current scan.
 */
class ScanRequestCoalescer {
    var isRunning: Boolean = false
        private set
    private var pendingPackage: String? = null

    @Synchronized
    fun request(packageName: String): Boolean {
        if (!isRunning) {
            isRunning = true
            return true
        }
        pendingPackage = packageName
        return false
    }

    @Synchronized
    fun finishAndNext(): String? {
        val next = pendingPackage
        pendingPackage = null
        if (next == null) isRunning = false
        return next
    }

    @Synchronized
    fun clear() {
        pendingPackage = null
        isRunning = false
    }
}

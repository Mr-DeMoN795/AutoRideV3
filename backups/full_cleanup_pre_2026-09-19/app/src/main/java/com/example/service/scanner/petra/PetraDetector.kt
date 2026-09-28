package com.example.service.scanner.petra

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.accept.AcceptanceConditions
import com.example.petra.PetraOrderEvaluator
import com.example.petra.PetraOrderScanResult
import com.example.petra.PetraOrderScanner
import com.example.service.AutoClickerService
import com.example.service.OrderActionChecks
import com.example.service.ScanConfigSnapshot

// PetraDetector — the SYNCHRONOUS Petra detection child extracted from AutoClickerService (R2A).
//
// It reproduces EXACTLY the inline Petra detection/evaluation logic that previously lived in
// handlePetraOrder / handlePetraReject by ORCHESTRATING the existing, already-tested helpers
// (PetraOrderScanner / PetraOrderEvaluator / OrderActionChecks / AcceptanceConditions) instead of
// duplicating them. It adds ZERO behavior: any decision difference from the old inline funnel
// would be a regression.
//
// CAPABILITY CONTRACT of this child:
//   - It acts ONLY on a SUPPLIED root (detect / reVerifyAccept / reVerifyReject). It never acquires
//     the active-window root, never launches a coroutine, and never schedules a fallback scan.
//   - It NEVER executes an action: no accessibility click, no gesture dispatch, no action call.
//   - It reads NO preferences — it evaluates the observed, immutable ScanConfigSnapshot only.
//   - It MUTATES NOTHING: no order-guard/tombstone writes, no lock acquisition, no finishing calls,
//     no per-order state, no audit counters.
//
// Everything this child does NOT do remains in the parent AutoClickerService (the coordinator):
// root acquisition, the action lock, the click, the gesture fallback, the guard/tombstone updates,
// the final package verification, the coroutine jobs, snapshot ownership and the audit hooks.
object PetraDetector {

    // Outcome of the initial scan of a supplied root: the underlying scan result plus the pure
    // decision booleans the old funnel consumed inline (order evidence, required fields ready,
    // evaluator match, and the order fingerprint derived from the exact Accept node).
    data class PetraDetection(
        val scan: PetraOrderScanResult,
        val hasOrderEvidence: Boolean,
        val requiredFieldsReady: Boolean,
        val matched: Boolean,
        val orderFingerprint: String?
    )

    // Failure reason for a live re-verification, mirroring the exact abort branches of the old
    // inline funnel. FIELDS_OR_FINGERPRINT covers the silent composite (fields-not-ready OR
    // fingerprint mismatch); the caller separately consults the guard's isHandled state, exactly
    // where the old composite did. MAIN_SETTINGS_SCREEN and FIELDS_OR_FINGERPRINT are silent
    // branches, matching the old inline returns.
    enum class PetraAbortReason {
        MAIN_SETTINGS_SCREEN,
        ORDER_CONTEXT_LOST,
        ACCEPT_NODE_STALE,
        FIELDS_OR_FINGERPRINT,
        REJECT_NODE_STALE,
        CONDITION_CHANGED
    }

    data class PetraLiveReview(
        val valid: Boolean,
        val liveScan: PetraOrderScanResult,
        val reason: PetraAbortReason? = null,
        val freshAccept: AccessibilityNodeInfo? = null,
        val freshReject: AccessibilityNodeInfo? = null
    )

    // Initial Petra funnel detection over a supplied root. Package routing (which package may
    // reach the Petra scanner at all) is decided by the coordinator via TaxiAppPolicy BEFORE this
    // is ever called; the detector itself does no routing and never acquires a root.
    fun detect(
        rootNode: AccessibilityNodeInfo,
        scanConfig: ScanConfigSnapshot,
        currentPackage: String
    ): PetraDetection {
        val scan = PetraOrderScanner.scan(rootNode)
        val hasOrderEvidence = scan.detectedPrice != null || scan.detectedTimeMinutes != null
        val requiredFieldsReady = OrderActionChecks.fieldsReady(
            scanConfig,
            scan.detectedPrice,
            scan.detectedTimeMinutes
        )
        val acceptButton = scan.acceptButtonNode
        val orderFingerprint = acceptButton?.let {
            orderFingerprint(
                currentPackage,
                it,
                scan.detectedPrice?.toString(),
                scan.detectedTimeMinutes?.toString()
            )
        }
        val matched = PetraOrderEvaluator.matches(scanConfig, scan.detectedPrice, scan.detectedTimeMinutes)
        return PetraDetection(scan, hasOrderEvidence, requiredFieldsReady, matched, orderFingerprint)
    }

    // Live ACCEPT re-verification over a SUPPLIED live root, run by the coordinator immediately
    // before an accept click. Reproduces the old per-scan checks in the old order: main-settings
    // screen, order context present, exact Accept node present, fields+fingerprint still the same
    // order, evaluator still matching (falling back to the original evidence). The caller keeps
    // checking its own guard isHandled inside that composite, then performs the click itself.
    fun reVerifyAccept(
        liveRoot: AccessibilityNodeInfo,
        scanConfig: ScanConfigSnapshot,
        currentPackage: String,
        expectedOrderId: String,
        fallbackPrice: Double?,
        fallbackTimeMinutes: Double?
    ): PetraLiveReview {
        val liveScan = PetraOrderScanner.scan(liveRoot)
        if (liveScan.isMainSettingsScreen) return invalid(liveScan, PetraAbortReason.MAIN_SETTINGS_SCREEN)
        if (liveScan.detectedPrice == null && liveScan.detectedTimeMinutes == null) {
            return invalid(liveScan, PetraAbortReason.ORDER_CONTEXT_LOST)
        }
        val freshAccept = liveScan.acceptButtonNode
        if (freshAccept == null) return invalid(liveScan, PetraAbortReason.ACCEPT_NODE_STALE)
        if (fingerprintOrFieldsBlock(liveScan, scanConfig, currentPackage, expectedOrderId)) {
            return invalid(liveScan, PetraAbortReason.FIELDS_OR_FINGERPRINT)
        }
        if (!PetraOrderEvaluator.matches(
                scanConfig,
                liveScan.detectedPrice ?: fallbackPrice,
                liveScan.detectedTimeMinutes ?: fallbackTimeMinutes
            )
        ) {
            return invalid(liveScan, PetraAbortReason.CONDITION_CHANGED)
        }
        return PetraLiveReview(valid = true, liveScan = liveScan, freshAccept = freshAccept)
    }

    // Live REJECT re-verification over a SUPPLIED live root, run by the coordinator immediately
    // before an opt-in reject click. Same ordered checks as reVerifyAccept, then the exact reject
    // node must still be present and the evaluator must STILL NOT match ("conditionsChangedToMatch"
    // aborts the reject the moment conditions flip to acceptable).
    fun reVerifyReject(
        liveRoot: AccessibilityNodeInfo,
        scanConfig: ScanConfigSnapshot,
        currentPackage: String,
        expectedOrderId: String,
        fallbackPrice: Double?,
        fallbackTimeMinutes: Double?
    ): PetraLiveReview {
        val liveScan = PetraOrderScanner.scan(liveRoot)
        if (liveScan.isMainSettingsScreen) return invalid(liveScan, PetraAbortReason.MAIN_SETTINGS_SCREEN)
        if (liveScan.detectedPrice == null && liveScan.detectedTimeMinutes == null) {
            return invalid(liveScan, PetraAbortReason.ORDER_CONTEXT_LOST)
        }
        if (liveScan.acceptButtonNode == null) return invalid(liveScan, PetraAbortReason.ACCEPT_NODE_STALE)
        if (fingerprintOrFieldsBlock(liveScan, scanConfig, currentPackage, expectedOrderId)) {
            return invalid(liveScan, PetraAbortReason.FIELDS_OR_FINGERPRINT)
        }
        val freshReject = liveScan.rejectButtonNode
        if (freshReject == null) return invalid(liveScan, PetraAbortReason.REJECT_NODE_STALE)
        if (PetraOrderEvaluator.matches(
                scanConfig,
                liveScan.detectedPrice ?: fallbackPrice,
                liveScan.detectedTimeMinutes ?: fallbackTimeMinutes
            )
        ) {
            return invalid(liveScan, PetraAbortReason.CONDITION_CHANGED)
        }
        return PetraLiveReview(valid = true, liveScan = liveScan, freshReject = freshReject)
    }

    // The Petra order identity previously computed by AutoClickerService.acceptedOrderFingerprint.
    // Pure and mode-agnostic: package + price + time + bounds quantized to the same coarse grid
    // (kept as ONE source of truth in the coordinator's companion object). Moved here because the
    // detector is the only consumer besides the coordinator's queued-gesture re-verification.
    fun orderFingerprint(
        currentPackage: String,
        acceptNode: AccessibilityNodeInfo,
        price: String?,
        time: String?
    ): String {
        val bounds = Rect().also(acceptNode::getBoundsInScreen)
        return AcceptanceConditions.orderIdentityFingerprint(
            pkg = currentPackage,
            price = price,
            time = time,
            boundsLeft = bounds.left / AutoClickerService.BLOCKED_WARN_BOUNDS_BUCKET,
            boundsTop = bounds.top / AutoClickerService.BLOCKED_WARN_BOUNDS_BUCKET,
            boundsWidth = bounds.width() / AutoClickerService.BLOCKED_WARN_BOUNDS_BUCKET,
            boundsHeight = bounds.height() / AutoClickerService.BLOCKED_WARN_BOUNDS_BUCKET
        )
    }

    // True when the live scan's fields/fingerprint no longer describe the expected order. This is
    // the "silent" half of the old live composite; the guard's isHandled half stays in the caller.
    private fun fingerprintOrFieldsBlock(
        liveScan: PetraOrderScanResult,
        scanConfig: ScanConfigSnapshot,
        currentPackage: String,
        expectedOrderId: String
    ): Boolean {
        if (!OrderActionChecks.fieldsReady(scanConfig, liveScan.detectedPrice, liveScan.detectedTimeMinutes)) {
            return true
        }
        val liveAccept = liveScan.acceptButtonNode
        if (liveAccept == null) return true
        return orderFingerprint(
            currentPackage,
            liveAccept,
            liveScan.detectedPrice?.toString(),
            liveScan.detectedTimeMinutes?.toString()
        ) != expectedOrderId
    }

    private fun invalid(liveScan: PetraOrderScanResult, reason: PetraAbortReason): PetraLiveReview =
        PetraLiveReview(valid = false, liveScan = liveScan, reason = reason)
}
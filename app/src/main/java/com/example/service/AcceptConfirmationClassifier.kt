package com.example.service

import android.view.accessibility.AccessibilityNodeInfo
import com.example.BuildConfig
import com.example.rebuild.automation.RebuildProviderScanner
import com.example.rebuild.automation.RebuildSemanticNodes

/**
 * Fresh-root post-Accept classifier for the rebuilt engine.
 *
 * Confirmation now reuses the same provider scanners that produced the click decision. The old
 * JeenyDetector/PetraDetector confirmation path is gone, so there is one provider interpretation
 * model for scan, live revalidation, reject confirmation, and accept confirmation.
 */
object AcceptConfirmationClassifier {

    @Suppress("UNUSED_PARAMETER")
    fun classify(
        confirmRoot: AccessibilityNodeInfo?,
        sourcePackage: String,
        acceptedEventId: String,
        fallbackPrice: String?,
        fallbackTime: String?,
        scanConfig: ScanConfigSnapshot
    ): AcceptanceConfirmationPolicy.Result {
        if (confirmRoot == null || confirmRoot.packageName?.toString() != sourcePackage) {
            return AcceptanceConfirmationPolicy.Result.AMBIGUOUS
        }

        val snapshot = runCatching {
            RebuildProviderScanner.scan(confirmRoot, scanConfig, BuildConfig.DEBUG)
        }.getOrNull() ?: return AcceptanceConfirmationPolicy.Result.AMBIGUOUS

        val hasActionTarget = snapshot?.acceptNode != null
        val hasOrderEvidence =
            snapshot?.price != null ||
                snapshot?.etaSeconds != null ||
                snapshot?.rejectNode != null

        val classified = AcceptanceConfirmationPolicy.classify(
            expectedOrderId = acceptedEventId,
            hasActionTarget = hasActionTarget,
            hasOrderEvidence = hasOrderEvidence,
            requiredFieldsReady = snapshot?.complete == true,
            observedOrderId = snapshot?.fingerprint
        )

        // Some providers replace the offer card with active-ride controls before every offer node
        // disappears cleanly. Only on an otherwise ambiguous no-Accept observation do one bounded
        // semantic read to recognize that progression; normal confirmations stay on provider scans.
        if (classified == AcceptanceConfirmationPolicy.Result.AMBIGUOUS && !hasActionTarget) {
            val rideState = TaxiClickTargetSafety.hasRideStateEvidence(
                RebuildSemanticNodes.collect(confirmRoot, sourcePackage)
                    .map(RebuildSemanticNodes::label)
            )
            if (rideState) return AcceptanceConfirmationPolicy.Result.CONFIRMED_GONE
        }

        return classified
    }
}

package com.example.rebuild.automation.model

import android.view.accessibility.AccessibilityNodeInfo
import com.example.cancel.CancelDetector
import com.example.rebuild.automation.RebuildLocationState
import com.example.service.TaxiApp

/**
 * Provider-neutral order snapshot produced by Jeeny/Petra scanners.
 *
 * This is the only Android-node-bearing model that crosses from provider parsing into the
 * orchestration layer. Firebase, UI, account, billing, and network state are deliberately absent.
 * Nodes are ephemeral and valid only for the synchronous scan/revalidation that produced them.
 */
data class RebuildOrderSnapshot(
    val provider: TaxiApp,
    val packageName: String,
    val price: Float?,
    val etaSeconds: Int?,
    val acceptNode: AccessibilityNodeInfo?,
    val rejectNode: AccessibilityNodeInfo?,
    val evidenceNodes: List<AccessibilityNodeInfo>,
    val scope: CancelDetector.OrderScope?,
    val locationState: RebuildLocationState,
    val matchedBlockedEntry: String?,
    val identityPriceToken: String?,
    val identityTimeToken: String?,
    val fingerprint: String?,
    val complete: Boolean,
    val fastPath: Boolean
)

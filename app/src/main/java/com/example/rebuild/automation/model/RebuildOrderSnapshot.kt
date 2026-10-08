package com.example.rebuild.automation.model

import android.view.accessibility.AccessibilityNodeInfo
import com.example.cancel.CancelDetector
import com.example.service.TaxiApp

data class RebuildOrderSnapshot(
    val provider: TaxiApp,
    val packageName: String,
    val price: Float?,
    val etaSeconds: Int?,
    val acceptNode: AccessibilityNodeInfo?,
    val rejectNode: AccessibilityNodeInfo?,
    val evidenceNodes: List<AccessibilityNodeInfo>,
    val scope: CancelDetector.OrderScope?,
    val locationState: String = "CLEAR",
    val matchedBlockedEntry: String? = null,
    val identityPriceToken: String? = null,
    val identityTimeToken: String? = null,
    val fingerprint: String? = null,
    val complete: Boolean,
    val fastPath: Boolean
)

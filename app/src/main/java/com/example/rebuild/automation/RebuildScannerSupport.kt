package com.example.rebuild.automation

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.cancel.CancelDetector
import com.example.service.OrderIdentity

internal object RebuildScannerSupport {
    fun resolveLocation(
        scope: CancelDetector.OrderScope?,
        visibleNodes: List<AccessibilityNodeInfo>?,
        blockedLocations: Set<String>
    ): Pair<RebuildLocationState, String?> {
        val resolved = RebuildLocationResolver.resolve(
            scope = scope,
            visibleNodes = visibleNodes,
            blockedLocations = blockedLocations
        )
        return resolved.state to resolved.matchedEntry
    }

    fun stableFingerprint(
        pkg: String,
        actionNode: AccessibilityNodeInfo,
        scope: CancelDetector.OrderScope?,
        price: String?,
        eta: String?
    ): String {
        if (scope != null) {
            return OrderIdentity.currentOrderFingerprint(pkg, scope, price, eta)
        }
        val r = Rect().also(actionNode::getBoundsInScreen)
        val bucket = OrderIdentity.BLOCKED_WARN_BOUNDS_BUCKET
        return "$pkg|${price ?: "-"}|${eta ?: "-"}|" +
            "${r.left / bucket},${r.top / bucket},${r.width() / bucket},${r.height() / bucket}"
    }
}

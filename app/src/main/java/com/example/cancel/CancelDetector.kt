package com.example.cancel

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

object CancelDetector {
    data class OrderScope(
        val containerNode: AccessibilityNodeInfo?,
        val scopeRect: Rect?,
        val acceptNode: AccessibilityNodeInfo?,
        val rootNode: AccessibilityNodeInfo?,
        val currentPackage: String?
    )

    fun findOrderContainer(
        root: AccessibilityNodeInfo,
        pkg: String,
        acceptNode: AccessibilityNodeInfo,
        evidenceNodes: List<AccessibilityNodeInfo>
    ): OrderScope {
        val bounds = Rect()
        acceptNode.getBoundsInScreen(bounds)
        for (evidence in evidenceNodes) {
            val evBounds = Rect()
            evidence.getBoundsInScreen(evBounds)
            bounds.union(evBounds)
        }
        if (!bounds.isEmpty) {
            bounds.inset(-20, -20)
        }
        return OrderScope(
            containerNode = acceptNode.parent,
            scopeRect = if (bounds.isEmpty) null else bounds,
            acceptNode = acceptNode,
            rootNode = root,
            currentPackage = pkg
        )
    }
}

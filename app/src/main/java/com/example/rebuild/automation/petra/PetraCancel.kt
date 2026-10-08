package com.example.rebuild.automation.petra

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.cancel.CancelDetector
import com.example.petra.PetraOrderParser
import com.example.rebuild.automation.model.RebuildOrderSnapshot

object PetraCancel {
    private const val MAX_VISITED_NODES = 192

    fun resolve(snapshot: RebuildOrderSnapshot): AccessibilityNodeInfo? =
        snapshot.rejectNode?.takeIf {
            isInOrderScope(it, snapshot.packageName, snapshot.scope)
        }

    fun resolveFallback(
        root: AccessibilityNodeInfo,
        expectedPackage: String,
        scope: CancelDetector.OrderScope?
    ): AccessibilityNodeInfo? {
        if (root.packageName?.toString() != expectedPackage || scope == null ||
            scope.currentPackage != expectedPackage || scope.scopeRect == null
        ) return null

        val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var visited = 0
        var exactAcceptCount = 0
        var exactRejectCount = 0
        var scopedRejectCount = 0
        var scopedReject: AccessibilityNodeInfo? = null
        var onlyReject: AccessibilityNodeInfo? = null

        while (pending.isNotEmpty() && visited++ < MAX_VISITED_NODES) {
            val node = pending.removeFirst()
            if (node.packageName?.toString() == expectedPackage &&
                node.isEnabled && node.isVisibleToUser
            ) {
                val text = node.text?.toString().orEmpty().trim()
                val label = if (text.isNotEmpty()) {
                    text
                } else {
                    node.contentDescription?.toString().orEmpty().trim()
                }
                if (PetraOrderParser.isExactAccept(label)) exactAcceptCount++
                if (PetraOrderParser.isExactReject(label)) {
                    exactRejectCount++
                    onlyReject = node
                    if (isInOrderScope(node, expectedPackage, scope)) {
                        scopedRejectCount++
                        scopedReject = node
                    }
                }
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(pending::addLast)
            }
        }

        if (pending.isNotEmpty()) return null
        if (scopedRejectCount == 1) return scopedReject
        if (scopedRejectCount > 1) return null

        return onlyReject?.takeIf {
            exactAcceptCount == 1 &&
                exactRejectCount == 1 &&
                scope.acceptNode?.let { accept ->
                    isInOrderScope(accept, expectedPackage, scope)
                } == true
        }
    }

    private fun isInOrderScope(
        node: AccessibilityNodeInfo,
        expectedPackage: String,
        scope: CancelDetector.OrderScope?
    ): Boolean {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return scope?.currentPackage == expectedPackage &&
            scope.scopeRect?.contains(bounds) == true &&
            !bounds.isEmpty &&
            node.packageName?.toString() == expectedPackage &&
            node.isEnabled && node.isVisibleToUser
    }
}

package com.example.rebuild.automation

import android.view.accessibility.AccessibilityNodeInfo
import com.example.cancel.CancelDetector

object RebuildScannerSupport {
    fun resolveLocation(
        scope: CancelDetector.OrderScope?,
        visibleNodes: List<AccessibilityNodeInfo>?,
        blockedLocations: Set<String>
    ): Pair<String, String?> {
        if (blockedLocations.isEmpty()) return "CLEAR" to null
        val nodes = visibleNodes ?: emptyList()
        for (node in nodes) {
            val text = (node.text?.toString() ?: node.contentDescription?.toString()).orEmpty().trim()
            if (text.isEmpty()) continue
            for (blocked in blockedLocations) {
                if (blocked.isNotBlank() && text.contains(blocked.trim(), ignoreCase = true)) {
                    return "BLOCKED" to blocked
                }
            }
        }
        return "CLEAR" to null
    }

    fun stableFingerprint(
        pkg: String,
        anchor: AccessibilityNodeInfo,
        scope: CancelDetector.OrderScope?,
        price: String?,
        time: String?
    ): String = "$pkg|$price|$time|${scope?.scopeRect}"
}

object RebuildSemanticNodes {
    fun collect(root: AccessibilityNodeInfo, expectedPackage: String, maxVisited: Int): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < maxVisited) {
            val node = queue.removeFirst()
            if (node.packageName?.toString() == expectedPackage && node.isEnabled && node.isVisibleToUser) {
                list.add(node)
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let(queue::addLast)
            }
        }
        return list
    }

    fun label(node: AccessibilityNodeInfo): String {
        val text = node.text?.toString().orEmpty().trim()
        return if (text.isNotEmpty()) text else node.contentDescription?.toString().orEmpty().trim()
    }
}

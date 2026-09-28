package com.example.rebuild.automation

import android.view.accessibility.AccessibilityNodeInfo

/**
 * Bounded semantic-node collector shared by provider fallbacks.
 *
 * Fast paths never call this. It is used only after a provider's exact/strict hot path could not
 * produce a complete order. The traversal keeps only nodes that can contribute semantics and stops
 * at a hard node budget so a complex screen can never turn the fallback into an unbounded walk.
 */
object RebuildSemanticNodes {
    const val DEFAULT_MAX_VISITED = 384

    fun collect(
        root: AccessibilityNodeInfo,
        expectedPackage: String,
        maxVisited: Int = DEFAULT_MAX_VISITED
    ): List<AccessibilityNodeInfo> {
        if (root.packageName?.toString() != expectedPackage) return emptyList()

        val out = ArrayList<AccessibilityNodeInfo>(48)
        val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var visited = 0

        while (pending.isNotEmpty() && visited++ < maxVisited) {
            val node = pending.removeFirst()
            if (node.packageName?.toString() == expectedPackage &&
                node.isEnabled &&
                node.isVisibleToUser
            ) {
                val hasText = !node.text?.toString().isNullOrBlank()
                val hasDescription = !node.contentDescription?.toString().isNullOrBlank()
                val hasId = !node.viewIdResourceName?.toString().isNullOrBlank()
                if (hasText || hasDescription || hasId) out.add(node)
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(pending::addLast)
            }
        }
        return out
    }

    fun label(node: AccessibilityNodeInfo): String {
        val text = node.text?.toString().orEmpty().trim()
        val description = node.contentDescription?.toString().orEmpty().trim()
        return when {
            text.isNotEmpty() && description.isNotEmpty() -> "$text $description"
            text.isNotEmpty() -> text
            else -> description
        }
    }
}

package com.example.rebuild.automation

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.cancel.CancelDetector
import com.example.location.BlockedLocationMatcher

/**
 * Blocked-location resolver owned entirely by the rebuilt automation module.
 *
 * It reads only the current order scope and never the whole screen unless that scope is the bounded
 * fallback region created for this order. No SharedPreferences, Firebase, service state, or legacy
 * AcceptanceConditions types are involved.
 */
internal object RebuildLocationResolver {

    data class Result(
        val state: RebuildLocationState,
        val matchedEntry: String?
    )

    fun resolve(
        scope: CancelDetector.OrderScope?,
        visibleNodes: List<AccessibilityNodeInfo>?,
        blockedLocations: Set<String>
    ): Result {
        if (blockedLocations.isEmpty()) {
            return Result(RebuildLocationState.CLEAR, null)
        }

        val texts = collect(scope, visibleNodes)
        if (texts.isEmpty()) {
            return Result(RebuildLocationState.UNKNOWN, null)
        }

        val matched = BlockedLocationMatcher.matchedEntry(texts, blockedLocations)
        return if (matched != null) {
            Result(RebuildLocationState.BLOCKED, matched)
        } else {
            Result(RebuildLocationState.CLEAR, null)
        }
    }

    private fun collect(
        scope: CancelDetector.OrderScope?,
        visibleNodes: List<AccessibilityNodeInfo>?
    ): List<String> {
        if (scope == null) return emptyList()
        val expectedPackage = scope.currentPackage ?: return emptyList()
        val out = ArrayList<String>()

        return try {
            val container = scope.containerNode
            if (container != null) {
                val nodes = visibleNodes
                    ?.filter { isInside(it, container) }
                    ?: RebuildSemanticNodes.collect(container, expectedPackage)
                appendLabels(nodes, out)
            } else {
                val root = scope.rootNode
                val rect = scope.scopeRect
                if (root != null && rect != null) {
                    val nodes = visibleNodes ?: RebuildSemanticNodes.collect(root, expectedPackage)
                    for (node in nodes) {
                        val bounds = Rect()
                        node.getBoundsInScreen(bounds)
                        if (bounds.isEmpty || !Rect.intersects(rect, bounds)) continue
                        appendLabel(node, out)
                    }
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun appendLabels(
        nodes: Iterable<AccessibilityNodeInfo>,
        out: MutableList<String>
    ) {
        for (node in nodes) appendLabel(node, out)
    }

    private fun appendLabel(
        node: AccessibilityNodeInfo,
        out: MutableList<String>
    ) {
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
    }

    private fun isInside(
        node: AccessibilityNodeInfo,
        container: AccessibilityNodeInfo
    ): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth++ < MAX_PARENT_DEPTH) {
            if (current == container) return true
            current = current.parent
        }
        return false
    }

    private const val MAX_PARENT_DEPTH = 32
}

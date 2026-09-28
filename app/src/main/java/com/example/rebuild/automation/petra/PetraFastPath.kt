package com.example.rebuild.automation.petra

import android.view.accessibility.AccessibilityNodeInfo
import com.example.petra.PetraOrderParser

object PetraFastPath {
    private const val MAX_VISITED_NODES = 192

    data class Candidate(
        val acceptNode: AccessibilityNodeInfo,
        val rejectNode: AccessibilityNodeInfo?,
        val priceNode: AccessibilityNodeInfo,
        val etaNode: AccessibilityNodeInfo,
        val price: Double,
        val etaMinutes: Double
    )

    fun probe(root: AccessibilityNodeInfo): Candidate? {
        val pkg = root.packageName?.toString() ?: return null
        val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)

        var accept: AccessibilityNodeInfo? = null
        var reject: AccessibilityNodeInfo? = null
        var priceNode: AccessibilityNodeInfo? = null
        var etaNode: AccessibilityNodeInfo? = null
        var price: Double? = null
        var etaMinutes: Double? = null
        var visited = 0

        while (pending.isNotEmpty() && visited++ < MAX_VISITED_NODES) {
            val node = pending.removeFirst()
            if (node.packageName?.toString() == pkg && node.isEnabled && node.isVisibleToUser) {
                val label = labelOf(node)
                if (label.isNotEmpty()) {
                    if (accept == null && PetraOrderParser.isExactAccept(label)) accept = node
                    if (reject == null && PetraOrderParser.isExactReject(label)) reject = node
                    if (price == null) {
                        PetraOrderParser.parsePrice(label)?.let {
                            price = it
                            priceNode = node
                        }
                    }
                    if (etaMinutes == null) {
                        PetraOrderParser.parseTimeDistance(label)?.let {
                            etaMinutes = it.time
                            etaNode = node
                        }
                    }
                }
            }
            // Accept + fare + ETA are enough to decide the order. Do not keep walking the
            // hierarchy just to discover Reject: the reject executor re-acquires its target from a
            // fresh root only when the decision is actually REJECT.
            if (accept != null && price != null && etaMinutes != null) break
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(pending::addLast)
            }
        }

        return Candidate(
            acceptNode = accept ?: return null,
            rejectNode = reject,
            priceNode = priceNode ?: return null,
            etaNode = etaNode ?: return null,
            price = price ?: return null,
            etaMinutes = etaMinutes ?: return null
        )
    }

    private fun labelOf(node: AccessibilityNodeInfo): String {
        val text = node.text?.toString().orEmpty().trim()
        return if (text.isNotEmpty()) text else node.contentDescription?.toString().orEmpty().trim()
    }
}

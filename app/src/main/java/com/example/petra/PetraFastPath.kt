package com.example.petra

import android.view.accessibility.AccessibilityNodeInfo
import com.example.service.ProductShellAccessibilityService

object PetraFastPath {
    private const val MAX_VISITED_NODES = 256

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
            if (ProductShellAccessibilityService.isMapCanvasOrControlNode(node)) continue
            if (node.packageName?.toString() == pkg && node.isEnabled && node.isVisibleToUser) {
                val label = labelOf(node)
                if (label.isNotEmpty()) {
                    if (ProductShellAccessibilityService.isOrderTakenBannerText(label)) return null
                    val isPastOrNonOffer = ProductShellAccessibilityService.isPastTenseOrNonOfferLabel(label)
                    if (!isPastOrNonOffer) {
                        if (accept == null && (PetraOrderParser.isExactAccept(label) || node.viewIdResourceName?.endsWith(":id/accept_button") == true)) {
                            accept = node
                        }
                        if (price == null) {
                            PetraOrderParser.parsePrice(label)?.let {
                                price = it
                                priceNode = node
                            }
                        }
                    }
                    if (reject == null && (PetraOrderParser.isExactReject(label) || node.viewIdResourceName?.endsWith(":id/reject_button") == true)) {
                        reject = node
                    }
                    if (etaMinutes == null) {
                        PetraOrderParser.parseTimeDistance(label)?.let {
                            etaMinutes = it.time
                            etaNode = node
                        }
                    }
                }
            }
            if (accept != null && reject != null && price != null && etaMinutes != null) break
            for (index in node.childCount - 1 downTo 0) {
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

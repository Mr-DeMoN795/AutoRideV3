package com.example.rebuild.automation.jeeny

import android.view.accessibility.AccessibilityNodeInfo
import com.example.scanner.EtaParser
import com.example.service.CurrencyHelper

/**
 * Exact-resource-ID fast path for Jeeny.
 *
 * Reads only the three order controls that matter to the hot path. It never performs a whole-tree
 * semantic walk and never clicks. The caller still verifies that Accept/fare/ETA share one bounded
 * order container before using the result, so speed never bypasses same-card safety.
 */
object JeenyFastPath {
    const val PACKAGE_NAME = "me.com.easytaxista"
    const val ACCEPT_ID = "$PACKAGE_NAME:id/ride_offer_accept"
    const val FARE_ID = "$PACKAGE_NAME:id/estimated_fare"
    const val ETA_ID = "$PACKAGE_NAME:id/ride_offer_eta"

    data class Candidate(
        val acceptNode: AccessibilityNodeInfo,
        val fareNode: AccessibilityNodeInfo,
        val etaNode: AccessibilityNodeInfo,
        val price: Float,
        val etaMinutes: Int,
        val etaSeconds: Int
    )

    fun probe(root: AccessibilityNodeInfo): Candidate? {
        if (root.packageName?.toString() != PACKAGE_NAME) return null

        val nodes = findExactNodes(root)
        val accept = nodes.accept ?: return null
        val fare = nodes.fare ?: return null
        val eta = nodes.eta ?: return null

        val price = parsePrice(labelOf(fare)) ?: return null
        val parsedEta = EtaParser.parseInEtaContext(labelOf(eta)) ?: return null

        return Candidate(
            acceptNode = accept,
            fareNode = fare,
            etaNode = eta,
            price = price,
            etaMinutes = parsedEta.minutes,
            etaSeconds = parsedEta.totalSeconds
        )
    }

    internal fun parsePrice(raw: String): Float? {
        val normalized = CurrencyHelper.toEnglishDigits(raw)
            .replace('\u066B', '.')
            .replace(',', '.')
        val match = PRICE.find(normalized) ?: return null
        return match.value.toFloatOrNull()?.takeIf { it > 0f }
    }

    private data class ExactNodes(
        var accept: AccessibilityNodeInfo? = null,
        var fare: AccessibilityNodeInfo? = null,
        var eta: AccessibilityNodeInfo? = null
    ) {
        val complete: Boolean get() = accept != null && fare != null && eta != null
    }

    private fun findExactNodes(root: AccessibilityNodeInfo): ExactNodes {
        val result = ExactNodes(
            accept = indexed(root, ACCEPT_ID),
            fare = indexed(root, FARE_ID),
            eta = indexed(root, ETA_ID)
        )
        if (result.complete) return result

        // Detached/test trees can reject Android's indexed View-ID lookup. Fill any missing IDs
        // with ONE bounded traversal, not one traversal per field.
        val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var visited = 0
        while (pending.isNotEmpty() && visited++ < MAX_FALLBACK_VISITED_NODES) {
            val node = pending.removeFirst()
            if (isUsableExactId(node)) {
                when (node.viewIdResourceName?.toString()) {
                    ACCEPT_ID -> if (result.accept == null) result.accept = node
                    FARE_ID -> if (result.fare == null) result.fare = node
                    ETA_ID -> if (result.eta == null) result.eta = node
                }
                if (result.complete) break
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(pending::addLast)
            }
        }
        return result
    }

    private fun indexed(
        root: AccessibilityNodeInfo,
        id: String
    ): AccessibilityNodeInfo? =
        runCatching { root.findAccessibilityNodeInfosByViewId(id) }
            .getOrNull()
            ?.firstOrNull(::isUsableExactId)

    private fun isUsableExactId(node: AccessibilityNodeInfo): Boolean =
        node.packageName?.toString() == PACKAGE_NAME &&
            node.isEnabled &&
            node.isVisibleToUser

    private fun labelOf(node: AccessibilityNodeInfo): String {
        val text = node.text?.toString().orEmpty().trim()
        return if (text.isNotEmpty()) text else node.contentDescription?.toString().orEmpty().trim()
    }

    private const val MAX_FALLBACK_VISITED_NODES = 192
    private val PRICE = Regex("""\d+(?:\.\d+)?""")
}

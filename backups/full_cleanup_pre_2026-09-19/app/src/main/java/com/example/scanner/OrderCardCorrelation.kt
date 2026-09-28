package com.example.scanner

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

// Stage 1 — Wrong/Phantom Accept Protection.
//
// A real ride accept requires the Accept control AND at least one piece of order evidence
// (price or ETA) to live inside the SAME bounded UI card. Merely having an accept-word anywhere
// in the window (dashboard "قبول الطلبات", chat, terms) plus an unrelated price/ETA elsewhere is
// NOT an order — clicking it would be a phantom accept (wrong-order accept click + success sound).
//
// This is deliberately independent from [com.example.cancel.CancelDetector.findOrderContainer],
// which bounds the cancel/× search region and intentionally broadens its scope via a union
// fallback — its result is NOT a safe accept-candidate gate by itself.
object OrderCardCorrelation {

    // True when the accept control and at least one price/ETA evidence node share a bounded,
    // non-root ancestor "card" in the same accessibility tree. A whole-window container is never
    // a real order card, so direct-root-children layouts are rejected too.
    fun isInSameOrderCard(
        rootNode: AccessibilityNodeInfo,
        acceptNode: AccessibilityNodeInfo,
        evidenceNodes: List<AccessibilityNodeInfo>
    ): Boolean {
        if (evidenceNodes.isEmpty()) return false
        val rootRect = Rect()
        rootNode.getBoundsInScreen(rootRect)
        if (rootRect.width() <= 0 || rootRect.height() <= 0) return false

        // Fail-closed on a KNOWN package mismatch (null packages are common on virtual views and
        // are allowed through; the surrounding package gate already covers them).
        val rootPackage = rootNode.packageName?.toString()
        if (rootPackage != null && acceptNode.packageName?.toString() != rootPackage) return false

        val acceptPath = ancestorPath(acceptNode).toSet()
        for (evidence in evidenceNodes) {
            if (evidence === acceptNode) continue
            if (rootPackage != null && evidence.packageName?.toString() != rootPackage) continue
            for (ancestor in ancestorPath(evidence)) {
                if (!acceptPath.contains(ancestor) || ancestor === acceptNode || ancestor === evidence) continue
                val rect = Rect()
                ancestor.getBoundsInScreen(rect)
                if (rect.width() <= 0 || rect.height() <= 0) continue
                val isWholeRoot =
                    rect.width() >= rootRect.width() - 4 && rect.height() >= rootRect.height() - 4
                if (!isWholeRoot) return true
            }
        }
        return false
    }

    private fun ancestorPath(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val path = mutableListOf<AccessibilityNodeInfo>()
        var temp: AccessibilityNodeInfo? = node
        var depth = 0
        while (temp != null && depth <= MAX_ANCESTOR_DEPTH) {
            path.add(temp)
            temp = temp.parent
            depth++
        }
        return path
    }

    private const val MAX_ANCESTOR_DEPTH = 128
}
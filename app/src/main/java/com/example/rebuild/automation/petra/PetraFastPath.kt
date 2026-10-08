package com.example.rebuild.automation.petra

import android.view.accessibility.AccessibilityNodeInfo
import com.example.petra.PetraFastPath as InternalFastPath

object PetraFastPath {
    data class Candidate(
        val acceptNode: AccessibilityNodeInfo,
        val rejectNode: AccessibilityNodeInfo?,
        val priceNode: AccessibilityNodeInfo,
        val etaNode: AccessibilityNodeInfo,
        val price: Double,
        val etaMinutes: Double
    )

    fun probe(root: AccessibilityNodeInfo): Candidate? {
        val result = InternalFastPath.probe(root) ?: return null
        return Candidate(
            acceptNode = result.acceptNode,
            rejectNode = result.rejectNode,
            priceNode = result.priceNode,
            etaNode = result.etaNode,
            price = result.price,
            etaMinutes = result.etaMinutes
        )
    }
}

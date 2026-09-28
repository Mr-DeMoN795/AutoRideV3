package com.example.service

import android.view.accessibility.AccessibilityNodeInfo

/** Reject ambiguous containers rather than escalating a failed child click to another action. */
object TaxiClickTargetSafety {
    private val rideControls = listOf("arrival", "arrived", "start trip", "complete ride", "complete trip",
        "navigation", "navigate", "dashboard", "map control", "الوصول", "وصلت", "وصل السائق",
        "بدء الرحلة", "إنهاء الرحلة", "انهاء الرحلة", "إكمال الرحلة", "اكمال الرحلة")
    private val rejects = listOf("reject", "decline", "رفض", "cancel", "إلغاء", "الغاء")
    private val accepts = listOf("accept", "confirm", "agree", "take", "قبول", "أقبل", "وافق", "تأكيد")

    fun forbiddenAccept(text: String): Boolean {
        val lower = text.lowercase()
        return (rideControls + rejects).any { lower.contains(it) }
    }

    private fun safeTree(node: AccessibilityNodeInfo, accepting: Boolean): Boolean {
        val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
        pending.add(node)
        var visited = 0
        while (pending.isNotEmpty()) {
            if (++visited > 256) return false
            val current = pending.removeFirst()
            val label = "${current.text?.toString().orEmpty()} ${current.contentDescription?.toString().orEmpty()}".lowercase()
            if (rideControls.any { label.contains(it) } ||
                (if (accepting) rejects else accepts).any { label.contains(it) }) return false
            for (i in 0 until current.childCount) current.getChild(i)?.let { pending.add(it) }
        }
        return true
    }

    fun resolve(node: AccessibilityNodeInfo, pkg: String, accepting: Boolean): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var steps = 0
        while (current != null && steps++ < 16) {
            if (current.packageName?.toString() != pkg || !current.isEnabled || !current.isVisibleToUser) return null
            if (!safeTree(current, accepting)) return null
            if (current.isClickable) return current
            current = current.parent
        }
        // No clickable ancestor: only Accept may use its separately revalidated gesture fallback.
        return if (accepting && current == null) node else null
    }

    fun clickNative(
        node: AccessibilityNodeInfo, pkg: String, accepting: Boolean,
        mayAct: () -> Boolean,
        refresh: (AccessibilityNodeInfo) -> Boolean = { it.refresh() },
        click: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
    ): Boolean {
        if (!refresh(node)) return false
        val target = resolve(node, pkg, accepting) ?: return false
        // Resolve the ancestor once. After its final refresh, re-check the same safety invariants
        // directly instead of recursively resolving/scanning the target subtree a second time.
        if (!refresh(target) || target.packageName?.toString() != pkg || !target.isEnabled ||
            !target.isVisibleToUser || !target.isClickable || !safeTree(target, accepting) || !mayAct()
        ) return false
        return click(target)
    }
}

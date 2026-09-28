package com.example.service

import android.view.accessibility.AccessibilityNodeInfo

/** Reject ambiguous containers rather than escalating a failed child click to another action. */
object TaxiClickTargetSafety {
    // Generic terms that must never be clicked as Accept buttons, but alone do NOT indicate active ride state
    private val genericRideTerms = listOf(
        "client", "rider", "passenger", "call", "chat", "message", "contact",
        "العميل", "الراكب", "اتصال", "اتصل", "محادثة", "رسالة", "تواصل"
    )

    // Unambiguous ride progression states that can confirm an in-ride transition during post-Accept confirmation window
    private val rideProgressionKeywords = listOf(
        "arrival", "arrived", "start trip", "complete ride", "complete trip",
        "navigation", "navigate", "dashboard", "map control", "directions", "heading", "pickup",
        "on the way", "to pickup", "trip details", "active ride", "active trip", "accepted",
        "الوصول", "وصلت", "وصل السائق", "بدء الرحلة", "إنهاء الرحلة", "انهاء الرحلة", "إكمال الرحلة", "اكمال الرحلة",
        "انتقال", "التوجه", "الاتجاهات", "موقع العميل", "تفاصيل الرحلة",
        "في الطريق", "إلى العميل", "موقع الركوب", "مكان الركوب",
        "نقطة الالتقاء", "موقع النزول", "مكان النزول", "الذهاب إلى",
        "إلغاء الرحلة", "إلغاء الطلب", "طلب قيد التنفيذ",
        "رحلة جارية", "طلب جاري", "رحلة نشطة", "تم قبول الطلب", "تم القبول", "جاري التنفيذ",
        "رمز الأمان", "رمز التحقق", "عرض على الخريطة", "فتح الخريطة", "أفتح الخريطة", "خريطة"
    )

    private val rideControls = rideProgressionKeywords + genericRideTerms
    private val rejects = listOf("reject", "decline", "رفض", "cancel", "إلغاء", "الغاء")
    private val accepts = listOf("accept", "confirm", "agree", "take", "قبول", "أقبل", "وافق", "تأكيد")

    fun forbiddenAccept(text: String): Boolean {
        val lower = text.lowercase()
        return (rideControls + rejects).any { lower.contains(it) }
    }

    /** True when any supplied visible text/description carries provider ride-state vocabulary. Generic words alone (call, chat, client) do not suffice. */
    fun hasRideStateEvidence(texts: Iterable<String>): Boolean {
        val lowered = texts.map { it.lowercase() }
        return rideProgressionKeywords.any { control -> lowered.any { it.contains(control) } }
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
            if (current.packageName?.toString() != pkg || !current.isEnabled || !current.isVisibleToUser) {
                return null
            }
            if (current.isClickable) {
                // The old implementation walked the full candidate subtree at every ancestor level.
                // Validate only the actual clickable target; clickNative performs one final check
                // after refresh, keeping the same fail-closed semantics without repeated tree walks.
                return if (safeTree(current, accepting)) current else null
            }
            current = current.parent
        }
        // No clickable ancestor: only Accept may use its separately revalidated gesture fallback.
        return if (accepting &&
            node.packageName?.toString() == pkg &&
            node.isEnabled && node.isVisibleToUser &&
            safeTree(node, accepting)
        ) node else null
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

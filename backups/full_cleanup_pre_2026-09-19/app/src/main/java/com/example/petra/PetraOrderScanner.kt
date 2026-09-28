package com.example.petra

import android.view.accessibility.AccessibilityNodeInfo
import com.example.scanner.OrderScanner

// Petra-specific order scanner, deliberately separate from the Jeeny OrderScanner.
//
// The accept signal is EXACTLY the word قبول (via PetraOrderParser.isExactAccept), never a
// substring match, so menu/chat text like "نسبة القبول" and "قبول الطلبات" can never become an
// accept button. The reject signal is EXACTLY the word رفض (via PetraOrderParser.isExactReject),
// never a substring, so "رفض الطلب"/"رفض الطلبات" can never become a reject button. The
// price/time/distance evidence is parsed ONLY from JOD-paired numbers and minute-distance bullet
// text (PetraOrderParser), so plain window numbers never become order evidence. This is what keeps
// a whole-window text scan safe for Petra — there is no broad "first price on screen" or "any
// قبول/رفض-like word" fallback.
data class PetraOrderScanResult(
    val isMainSettingsScreen: Boolean,
    val acceptButtonNode: AccessibilityNodeInfo?,
    val rejectButtonNode: AccessibilityNodeInfo?,
    val detectedPrice: Double?,
    val detectedTimeMinutes: Double?,
    val detectedDistanceKm: Double?,
    val orderEvidenceNodes: List<AccessibilityNodeInfo>,
    val visibleTextNodes: List<AccessibilityNodeInfo>
)

object PetraOrderScanner {

    // Same main-settings screen guard phrases as the Jeeny OrderScanner. If the current window
    // carries one of these strings it is this app's own dashboard, and no action may be taken.
    private val MAIN_SCREEN_PHRASES = listOf(
        "دليل الاستخدام",
        "تعديل الشروط",
        "إعدادات الصلاحيات",
        "صوت عند قبول",
        "Quick Start",
        "Permissions Settings"
    )

    // A pure decision result over the ordered list of the tree's text-node texts (traversal order).
    // Kept as a pure function over strings so the whole classification is unit-testable without an
    // accessibility tree; `scan` binds these decisions back to the actual nodes.
    data class PetraTextClassification(
        val isMainSettingsScreen: Boolean,
        val hasExactAccept: Boolean,
        val hasExactReject: Boolean,
        val price: Double?,
        val timeMinutes: Double?,
        val distanceKm: Double?,
        val evidenceIndexes: List<Int>,
        val acceptIndex: Int?,
        val rejectIndex: Int?
    )

    fun classifyTexts(texts: List<String>): PetraTextClassification {
        var mainScreen = false
        var hasExactAccept = false
        var hasExactReject = false
        var price: Double? = null
        var timeMinutes: Double? = null
        var distanceKm: Double? = null
        var acceptIndex: Int? = null
        var rejectIndex: Int? = null
        val evidence = LinkedHashSet<Int>()

        for ((index, raw) in texts.withIndex()) {
            if (!mainScreen && MAIN_SCREEN_PHRASES.any { raw.contains(it) }) {
                mainScreen = true
            }
            if (!hasExactAccept && PetraOrderParser.isExactAccept(raw)) {
                hasExactAccept = true
                acceptIndex = index
            }
            if (!hasExactReject && PetraOrderParser.isExactReject(raw)) {
                hasExactReject = true
                rejectIndex = index
            }
            if (price == null) {
                PetraOrderParser.parsePrice(raw)?.let { found ->
                    price = found
                    evidence.add(index)
                }
            }
            if (timeMinutes == null || distanceKm == null) {
                PetraOrderParser.parseTimeDistance(raw)?.let { td ->
                    if (timeMinutes == null) {
                        timeMinutes = td.time
                        evidence.add(index)
                    }
                    if (distanceKm == null) distanceKm = td.distanceKm
                }
            }
        }

        return PetraTextClassification(
            isMainSettingsScreen = mainScreen,
            hasExactAccept = hasExactAccept,
            hasExactReject = hasExactReject,
            price = price,
            timeMinutes = timeMinutes,
            distanceKm = distanceKm,
            evidenceIndexes = evidence.toList(),
            acceptIndex = acceptIndex,
            rejectIndex = rejectIndex
        )
    }

    // Scans the active window's text nodes and binds the pure classification result back to nodes.
    // The accept node returned is the EXACT "قبول" text node; ascent to its clickable ancestor
    // happens at click time (AutoClickerService.clickNode already walks up to the first clickable
    // parent, so the scanner never has to guess coordinates or composite controls).
    fun scan(rootNode: AccessibilityNodeInfo): PetraOrderScanResult {
        val textNodes = mutableListOf<AccessibilityNodeInfo>()
        OrderScanner.getAllTextNodes(rootNode, textNodes)
        val texts = textNodes.map { it.text?.toString() ?: "" }
        val classification = classifyTexts(texts)

        val acceptButtonNode = classification.acceptIndex?.let(textNodes::get)
        val rejectButtonNode = classification.rejectIndex?.let(textNodes::get)
        val evidenceNodes = classification.evidenceIndexes.map { textNodes[it] }

        return PetraOrderScanResult(
            isMainSettingsScreen = classification.isMainSettingsScreen,
            acceptButtonNode = acceptButtonNode,
            rejectButtonNode = rejectButtonNode,
            detectedPrice = classification.price,
            detectedTimeMinutes = classification.timeMinutes,
            detectedDistanceKm = classification.distanceKm,
            orderEvidenceNodes = evidenceNodes,
            visibleTextNodes = textNodes
        )
    }
}

package com.example.scanner

import android.view.accessibility.AccessibilityNodeInfo
import com.example.service.CurrencyHelper

// Reusable order-scanning logic: traverses the active window's text nodes, identifies a potential
// accept button, and extracts the order's price/ETA evidence. Detection behavior is unchanged —
// this is a mechanical extraction of the scanning loop from AutoClickerService. Price/time
// parsing and what qualifies as order evidence are preserved exactly.
object OrderScanner {

    private val PRICE_PATTERN = """\d+(\.\d+)?""".toRegex()
    private val TIME_PATTERN = """\d+""".toRegex()
    // Matches surge multiplier patterns like "1.3x", "2x", "1.5X" (case-insensitive).
    // Used to exclude multiplier values from fare/price parsing.
    private val MULTIPLIER_PATTERN = """^\d+(\.\d+)?x$""".toRegex(RegexOption.IGNORE_CASE)

    // Currency keywords (Saudi Arabia + Jordan, Arabic & English) lowercased ONCE and reused by
    // every scan/text node. Equivalent to per-node `kw -> lowerText.contains(kw.lowercase())`
    // because lowerText is already lowercase; `contains` semantics are unchanged.
    private val CURRENCY_KEYWORDS_LOWER =
        CurrencyHelper.getAllSupportedCurrencyKeywords().map { it.lowercase() }

    // Result of a single order scan over the active window. `isMainSettingsScreen` signals that
    // the current window is this app's own settings/dashboard UI, in which case no action should
    // be taken at all.
data class OrderScanResult(
    val isMainSettingsScreen: Boolean,
    val acceptButtonNode: AccessibilityNodeInfo?,
    val detectedPrice: Float?,
    val detectedTime: Int?,
    val orderEvidenceNodes: List<AccessibilityNodeInfo>,
    // Ephemeral per-scan snapshot. Callers may reuse it during this synchronous scan only; it must
    // never be cached across accessibility redraws.
    val visibleTextNodes: List<AccessibilityNodeInfo>
)

// Returns true if the given text (already normalized to English digits, trimmed, lowercase)
// matches a surge multiplier pattern like "1.3x", "2x", "1.5x".
// This is used to exclude multiplier values from being parsed as fare/price or ETA.
internal fun isSurgeMultiplier(text: String): Boolean {
    return MULTIPLIER_PATTERN.matches(text)
}

fun getAllTextNodes(node: AccessibilityNodeInfo?, list: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        try {
            if (node.text != null && node.text.toString().isNotBlank()) {
                list.add(node)
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                getAllTextNodes(child, list)
            }
        } catch (e: Exception) {
            // Safe traversal catch
        }
    }

    // Scans the window for order evidence. Uses a single text-node traversal (matching the
    // original single-pass approach) and returns both the main-settings-screen guard and the
    // detected accept/price/time evidence.
    fun scan(rootNode: AccessibilityNodeInfo): OrderScanResult {
        val textNodes = mutableListOf<AccessibilityNodeInfo>()
        getAllTextNodes(rootNode, textNodes)

        var isOnMainScreen = false
        var detectedPrice: Float? = null
        var detectedTime: Int? = null
        var acceptButtonNode: AccessibilityNodeInfo? = null

        // Anchors that contribute to a real order: the node(s) that carry the price/time
        // evidence. These, together with the accept button, define the bounds of the order
        // container that the close/× search must be scoped to (never the whole window).
        val orderEvidenceNodes = mutableListOf<AccessibilityNodeInfo>()

        var hasCurrencyContextOnScreen = false

        for (node in textNodes) {
            val rawText = node.text?.toString() ?: continue
            if (!isOnMainScreen && (rawText.contains("دليل الاستخدام") ||
                    rawText.contains("تعديل الشروط") ||
                    rawText.contains("إعدادات الصلاحيات") ||
                    rawText.contains("صوت عند قبول") ||
                    rawText.contains("Quick Start") ||
                    rawText.contains("Permissions Settings"))) {
                isOnMainScreen = true
            }
            val text = CurrencyHelper.toEnglishDigits(rawText)
            val lowerText = text.lowercase()

            // 1. Detect Accept Button (supporting many common driver app keywords in Arabic and English)
            val isAcceptBtn = lowerText.contains("قبول") ||
                              lowerText.contains("accept") ||
                              lowerText.contains("تأكيد") ||
                              lowerText.contains("confirm") ||
                              lowerText.contains("أقبل") ||
                              lowerText.contains("وافق") ||
                              lowerText.contains("موافق") ||
                              lowerText.contains("أوافق") ||
                              lowerText.contains("agree") ||
                              lowerText.contains("take") ||
                              (lowerText.contains("عرض") && lowerText.contains("قبول"))
            if (isAcceptBtn && !com.example.service.TaxiClickTargetSafety.forbiddenAccept(
                    "$lowerText ${node.contentDescription?.toString().orEmpty()}")) {
                acceptButtonNode = node
            }

            // 2. Detect Currency symbol / Money context keywords (Saudi Arabia & Jordan)
            val isCurrencyKeyword = CURRENCY_KEYWORDS_LOWER.any { kw -> lowerText.contains(kw) } ||
                                    lowerText.contains("$") ||
                                    lowerText.contains("€") ||
                                    lowerText.contains("£") ||
                                    lowerText.contains("أرباح") ||
                                    lowerText.contains("الأرباح") ||
                                    lowerText.contains("السعر") ||
                                    lowerText.contains("سعر") ||
                                    lowerText.contains("صافي") ||
                                    lowerText.contains("fare") ||
                                    lowerText.contains("price") ||
                                    lowerText.contains("earnings") ||
                                    lowerText.contains("amount") ||
                                    lowerText.contains("cost") ||
                                    lowerText.contains("total")

            if (isCurrencyKeyword) {
                hasCurrencyContextOnScreen = true
            }

            if (isCurrencyKeyword && detectedPrice == null) {
                val normalized = text.replace(',', '.')
                val match = PRICE_PATTERN.find(normalized)
                if (match != null) {
                    val matchedText = match.value
                    // Exclude surge multiplier patterns (e.g., "1.3x", "2x") from being parsed as fare
                    if (!isSurgeMultiplier(matchedText.lowercase())) {
                        val parsed = matchedText.toFloatOrNull()
                        if (parsed != null) {
                            detectedPrice = parsed
                            orderEvidenceNodes.add(node)
                        }
                    }
                }
            }

            // 3. Detect Time (supporting minutes in both Arabic and English, making sure we don't
            // match distance meters/meters away)
            if (!isCurrencyKeyword) {
                val isTimeText = lowerText.contains("دقيقة") ||
                                 lowerText.contains("دقائق") ||
                                 lowerText.contains("min") ||
                                 lowerText.contains("mins") ||
                                 lowerText.contains("minute") ||
                                 lowerText.contains("minutes") ||
                                 lowerText.endsWith(" د") ||
                                 lowerText.contains(" د ")

                val isDistanceText = lowerText.contains("متر") ||
                                     lowerText.contains("كيلو") ||
                                     lowerText.contains("كم") ||
                                     lowerText.contains("km") ||
                                     (lowerText.contains("م") && !lowerText.contains("موافق") && !lowerText.contains("دقائق") && !lowerText.contains("دقيقة") && !lowerText.contains("يوم"))

                if (isTimeText && !isDistanceText) {
                    val match = TIME_PATTERN.find(text)
                    if (match != null) {
                        val parsed = match.value.toIntOrNull()
                        if (parsed != null) {
                            detectedTime = parsed
                            orderEvidenceNodes.add(node)
                        }
                    }
                }
            }
        }

        // Fallback Pass for Price: If price wasn't in the same node as currency symbol, but
        // currency context exists on screen
        if (detectedPrice == null && hasCurrencyContextOnScreen) {
            for (node in textNodes) {
                val rawText = node.text?.toString() ?: continue
                val text = CurrencyHelper.toEnglishDigits(rawText)
                val lowerText = text.lowercase()

                val isTimeOrDist = lowerText.contains("دقيقة") || lowerText.contains("دقائق") ||
                                   lowerText.contains("min") || lowerText.contains("متر") ||
                                   lowerText.contains("كيلو") || lowerText.contains("كم") || lowerText.contains("km")
                if (isTimeOrDist) continue

                val normalized = text.replace(',', '.')
                val match = PRICE_PATTERN.find(normalized)
                if (match != null) {
                    val matchedText = match.value
                    // Exclude surge multiplier patterns (e.g., "1.3x", "2x") from being parsed as fare
                    if (!isSurgeMultiplier(matchedText.lowercase())) {
                        val parsed = matchedText.toFloatOrNull()
                        if (parsed != null && parsed > 0) {
                            detectedPrice = parsed
                            orderEvidenceNodes.add(node)
                            break
                        }
                    }
                }
            }
        }

        return OrderScanResult(
            isMainSettingsScreen = isOnMainScreen,
            acceptButtonNode = acceptButtonNode,
            detectedPrice = detectedPrice,
            detectedTime = detectedTime,
            orderEvidenceNodes = orderEvidenceNodes,
            visibleTextNodes = textNodes
        )
    }
}

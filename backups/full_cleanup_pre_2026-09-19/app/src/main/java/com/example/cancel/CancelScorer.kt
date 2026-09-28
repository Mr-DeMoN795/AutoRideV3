package com.example.cancel

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

// Container-scoped cancel scoring. Detection is multi-signal (semantic + structural + positional)
// and scored by confidence. Scoring never uses absolute pixel coordinates — all position checks
// are relative to the detected order card bounds and only reinforce a likely close-corner
// location. Scoring is shared by every supported cancellation package (Jeeny + test app).
object CancelScorer {

    const val MIN_CANCEL_SCORE = 100

    // Normalized lower-case tokens whose presence in text/contentDescription indicates a
    // close/cancel/reject control. Kept as Sets (and lower-cased once here) to avoid repeated
    // allocations/lowercasing on the hot polling path.
    private val CLOSE_KEYWORDS: Set<String> = setOf(
        "close", "cancel", "dismiss", "decline", "hide", "remove", "reject", "delete",
        "إغلاق", "اغلاق", "إلغاء", "الغاء", "إخفاء", "اخفاء", "رفض", "تجاهل", "حذف", "غلق"
    )
    private val ACCEPT_KEYWORDS: Set<String> = setOf(
        "قبول", "أقبل", "وافق", "موافق", "أوافق", "تأكيد",
        "accept", "confirm", "agree", "take"
    )
    private val CLOSE_VIEW_ID_TOKENS: Set<String> = setOf(
        "close", "cancel", "reject", "dismiss", "remove", "decline", "exit", "delete", "clear"
    )
    // Exact bare glyphs that represent an X / close icon.
    private val CLOSE_GLYPHS: Set<String> = setOf("✕", "×", "✖", "❌", "╳", "🗙", "x", "X")

    // Scores how strongly a node's semantic signals indicate a close/cancel control.
    // Returns the semantic score and flags whether any strong semantic evidence was present.
    data class SemanticSignals(val score: Int, val hasStrong: Boolean)

    fun semanticCloseSignals(node: AccessibilityNodeInfo): SemanticSignals {
        val cd = node.contentDescription?.toString()?.trim().orEmpty()
        val text = node.text?.toString()?.trim().orEmpty()
        val viewId = node.viewIdResourceName?.toString().orEmpty()

        val lowerCd = cd.lowercase()
        val lowerText = text.lowercase()
        val lowerId = viewId.lowercase()

        // Never treat accept-word text/desc as a close button.
        for (w in ACCEPT_KEYWORDS) {
            if (lowerCd.contains(w) || lowerText.contains(w)) return SemanticSignals(-80, false)
        }

        var score = 0
        var hasStrong = false

        // ContentDescription strong match.
        if (lowerCd.isNotEmpty()) {
            if (CLOSE_KEYWORDS.any { lowerCd.contains(it) }) {
                score += 90
                hasStrong = true
            } else if (CLOSE_GLYPHS.contains(cd)) {
                score += 80
                hasStrong = true
            }
        }

        // Text strong match.
        if (lowerText.isNotEmpty()) {
            if (CLOSE_GLYPHS.contains(text)) {
                // A bare glyph on its own is ambiguous/icon-like: it still needs structural backing
                // AND (handled by the caller) a close-corner position. It is not treated as strong
                // semantic evidence, so unrelated "x"-labeled text is not clicked.
                score += 60
            } else if (CLOSE_KEYWORDS.any { lowerText.contains(it) }) {
                score += 80
                hasStrong = true
            }
        }

        // View-ID strong match (e.g. btn_close, iv_cancel, action_dismiss).
        if (lowerId.isNotEmpty()) {
            if (CLOSE_VIEW_ID_TOKENS.any { token ->
                    lowerId.contains(token) || lowerId.endsWith("_$token") ||
                        lowerId.endsWith("_${token}_") }
            ) {
                score += 100
                hasStrong = true
            }
        }

        return SemanticSignals(score, hasStrong)
    }

    // Structural/positional scoring for a candidate within the order scope. Returns accumulated
    // points plus the corner-position bonus. Position is always relative to the order container
    // (never absolute coordinates). The close control is expected in the top-right corner for
    // every supported cancellation package. Position is only a supporting signal and never
    // overrides package ownership.
    fun structuralAndPositionScore(
        node: AccessibilityNodeInfo,
        rect: Rect,
        containerRect: Rect,
        hasStrong: Boolean
    ): Int {
        val className = node.className?.toString().orEmpty()
        var score = 0
        if (node.isClickable) score += 35
        if (node.isEnabled || node.isClickable) score += 20
        if (node.isVisibleToUser) score += 20

        val w = rect.width()
        val h = rect.height()
        val isCompact = w > 0 && h > 0 && w <= 160 && h <= 160 && (w >= 10 || h >= 10)
        if (isCompact) score += 15

        if (className.contains("ImageButton")) score += 15
        else if (className.contains("ImageView")) score += 15
        else if (className.contains("Button")) score += 15

        // Position relative to the container (never absolute coordinates). Close is typically in
        // the top corner of the card (top-right for Jeeny / test app). Strong semantic evidence
        // relaxes the position need (the "hasStrong" bonus is smaller).
        if (containerRect.width() > 0 && containerRect.height() > 0) {
            val cx = rect.centerX()
            val cy = rect.centerY()
            val relX = (cx - containerRect.left).toDouble() / containerRect.width()
            val relY = (cy - containerRect.top).toDouble() / containerRect.height()

            // Rightmost 25–35% and top 25–40%: treat as the expected close corner.
            val inTopRight = relX >= 0.65 && relX <= 1.05 && relY >= -0.05 && relY <= 0.45
            if (inTopRight) {
                score += if (hasStrong) 15 else 25
            }
        }

        return score
    }

    // Positional sanity check for icon-only candidates (no strong semantic signal). Used only to
    // require a likely top-right close-corner location for ambiguous icon-only nodes — never the
    // sole deciding signal and never applied to candidates with strong semantic evidence.
    fun inLikelyCloseCorner(rect: Rect, containerRect: Rect): Boolean {
        if (containerRect.width() <= 0 || containerRect.height() <= 0) return false
        val cx = rect.centerX()
        val cy = rect.centerY()
        val relX = (cx - containerRect.left).toDouble() / containerRect.width()
        val relY = (cy - containerRect.top).toDouble() / containerRect.height()
        return (relX >= 0.65 && relX <= 1.05 && relY >= -0.05 && relY <= 0.45)
    }

    // Public accessors for diagnostics (read-only, no mutation)
    fun getCloseKeywords(): Set<String> = CLOSE_KEYWORDS
    fun getCloseViewIdTokens(): Set<String> = CLOSE_VIEW_ID_TOKENS
    fun getCloseGlyphs(): Set<String> = CLOSE_GLYPHS
}

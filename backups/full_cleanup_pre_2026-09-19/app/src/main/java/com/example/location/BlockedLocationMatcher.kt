package com.example.location

// Pure, side-effect-free matching for the "Blocked Locations" feature.
//
// This object owns ONLY the text normalization + normalized-phrase matching logic so it can be
// unit-tested without any Android/Accessibility dependency. Any AccessibilityNodeInfo traversal
// that gathers order-location text happens elsewhere (in the scanner/service) and is fed into
// `matchesBlockedLocation` as plain strings.
//
// Normalization is deliberately conservative:
//   - English: lowercase, trim, collapse repeated spaces.
//   - Arabic: trim/collapse spaces, strip common diacritics (tashkeel), normalize the common
//     letter variants أ / إ / آ -> ا and ى -> ي. ك is handled conservatively (not merged).
//   - Neither language is translated to the other; if the user wants both spellings covered they
//     can save both names as separate blocked entries.
//
// Matching is normalized-phrase containment with word boundaries, so a saved location only
// matches a meaningful standalone phrase in the order text — never a short substring buried inside
// an unrelated word (e.g. "Amman" must not match inside "Hammam").
object BlockedLocationMatcher {

    // Verbose diacritics (fatha, damma, kasra, sukun, shadda, tanwin, maddah, superscript alef,
    // alef-wasla, and the tatweel/kashida). Stripped before matching so user input vs. live order
    // text that differ only by vowel marks still match.
    private val ARABIC_DIACRITICS = Regex("""[\u064B-\u065F\u0670\u0640]""")

    // A "word character" is a letter or digit (Arabic letters, Western letters/digits). Spaces,
    // colons, punctuation, and other symbols are NOT word characters, so they form a boundary.
    private fun isWordChar(c: Char): Boolean = Character.isLetterOrDigit(c)

    // Normalizes a single piece of text for comparison. Public because the UI uses it to dedupe
    // user-entered locations and the matcher uses it internally.
    fun normalize(raw: String?): String {
        if (raw == null) return ""
        var s = raw.trim()
        s = ARABIC_DIACRITICS.replace(s, "")
        // Collapse ASCII + non-breaking + narrow-nbsp space runs to a single space.
        s = s.replace(Regex("""[\s\u00A0\u2009\u200A\u202F]+"""), " ")
        s = s.trim()
        val sb = StringBuilder(s.length)
        var prevWasSpace = false
        for (ch in s) {
            val c = when (ch) {
                'أ', 'إ', 'آ' -> 'ا'
                'ى' -> 'ي'
                else -> ch
            }
            sb.append(c)
            prevWasSpace = c == ' '
        }
        var out = sb.toString().trim()
        if (out.isEmpty()) return ""
        // Lowercase Latin (safe: Arabic has no case).
        out = buildString { for (c in out) append(if (c in 'A'..'Z') c + 32 else c) }
        return out
    }

    // True when `phrase` appears in `text` as a standalone, word-bounded phrase.
    private fun containsPhrase(text: String, phrase: String): Boolean {
        if (phrase.isEmpty() || text.isEmpty()) return false
        var idx = text.indexOf(phrase)
        while (idx >= 0) {
            val beforeOk = idx == 0 || !isWordChar(text[idx - 1])
            val afterIdx = idx + phrase.length
            val afterOk = afterIdx >= text.length || !isWordChar(text[afterIdx])
            if (beforeOk && afterOk) return true
            idx = text.indexOf(phrase, idx + 1)
        }
        return false
    }

    // Pure entry point. Returns true when any saved blocked location's normalized phrase appears
    // as a standalone phrase in any of the order-location texts.
    fun matchesBlockedLocation(orderLocationTexts: List<String>, blockedLocations: Set<String>): Boolean {
        if (blockedLocations.isEmpty() || orderLocationTexts.isEmpty()) return false
        val blocked = blockedLocations.map { normalize(it) }.filter { it.isNotEmpty() }.toSet()
        if (blocked.isEmpty()) return false
        for (raw in orderLocationTexts) {
            val norm = normalize(raw)
            if (norm.isEmpty()) continue
            for (b in blocked) {
                if (containsPhrase(norm, b)) return true
            }
        }
        return false
    }

    // Returns the single saved location (raw form) that produced a match against the order texts,
    // or null if none matched. Used only for diagnostics; costs the same single pass as the
    // boolean check.
    fun matchedEntry(orderLocationTexts: List<String>, blockedLocations: Set<String>): String? {
        if (blockedLocations.isEmpty() || orderLocationTexts.isEmpty()) return null
        val normTexts = orderLocationTexts.map { normalize(it) }.filter { it.isNotEmpty() }
        if (normTexts.isEmpty()) return null
        for (saved in blockedLocations) {
            val nb = normalize(saved)
            if (nb.isEmpty()) continue
            for (norm in normTexts) {
                if (containsPhrase(norm, nb)) return saved
            }
        }
        return null
    }
}

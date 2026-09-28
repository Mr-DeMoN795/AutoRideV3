package com.example.petra

import com.example.service.CurrencyHelper

// Petra-specific order parsing. Deliberately SEPARATE from the Jeeny OrderScanner:
//   - a price must be a number immediately paired with the JOD symbol (د.أ) — there is NO broad
//     "first number on screen" fallback, so street numbers, percentages, and trip counts can never
//     become prices
//   - time supports decimal minutes (2.65 / 3.47) and is never truncated to an integer
//   - the accept marker is the EXACT word قبول (never a substring match)
object PetraOrderParser {

    // Primary: number before the JOD symbol  -> "4.72 د.أ" parses 4.72
    // Secondary: JOD symbol before the number -> "د.أ 4.72" parses 4.72 (same-node only)
    private val PRICE_PATTERN = Regex("""(\d+(?:\.\d+)?)\s*د\s*\.\s*أ\.?""")
    private val PRICE_PREFIX_PATTERN = Regex("""د\s*\.\s*أ\s*(\d+(?:\.\d+)?)""")

    // Full: "3.47 دقيقة • 1.4 كم" / "28 دقيقة • 31.5 كم". Bullet is U+2022; whitespace around it is
    // tolerated (including zero spaces, as produced by some drivers' fonts).
    private val TIME_DISTANCE_PATTERN = Regex(
        """(\d+(?:\.\d+)?)\s*دقيقة\s*[\u2022•]\s*(\d+(?:\.\d+)?)\s*كم"""
    )
    // Time-only fallback: "18 دقيقة" — a valid time with no distance yet.
    private val TIME_ONLY_PATTERN = Regex("""(\d+(?:\.\d+)?)\s*دقيقة""")

    data class PetraTimeDistance(
        val time: Double,
        val distanceKm: Double? = null
    )

    // Normalizes digits (Arabic-Indic, Persian) and both decimal separators (٫ ,) so every known
    // driver rendering normalizes to Western "N.NN".
    private fun normalizeDigits(text: String): String {
        return CurrencyHelper.toEnglishDigits(text)
            .replace('\u066B', '.') // Arabic decimal separator ٫
            .replace(",", ".")
    }

    // Returns the Petra order price as a Double only when the JOD symbol د.أ immediately
    // accompanies a number. Returns null for any node that lacks the JOD pair — plain numbers never
    // parse as prices here.
    fun parsePrice(text: String): Double? {
        val normalized = normalizeDigits(text)
        val primary = PRICE_PATTERN.find(normalized)
        if (primary != null) {
            return primary.groupValues[1].toDoubleOrNull()
        }
        return PRICE_PREFIX_PATTERN.find(normalized)?.groupValues?.get(1)?.toDoubleOrNull()
    }

    // Parses the time (and optional distance) from a node like "3.47 دقيقة • 1.4 كم". The value
    // following دقيقة is the TIME; the value following كم is the distance. Returns null when the
    // node has no minute pattern at all.
    fun parseTimeDistance(text: String): PetraTimeDistance? {
        val normalized = normalizeDigits(text)
        val full = TIME_DISTANCE_PATTERN.find(normalized)
        if (full != null) {
            val time = full.groupValues[1].toDoubleOrNull() ?: return null
            val distance = full.groupValues[2].toDoubleOrNull()
            return PetraTimeDistance(time = time, distanceKm = distance)
        }
        // Time-only form: "... 28 دقيقة" with no distance fragment.
        return TIME_ONLY_PATTERN.find(normalized)?.let {
            it.groupValues[1].toDoubleOrNull()?.let { time -> PetraTimeDistance(time = time) }
        }
    }

    // EXACT match: the node text (after trimming) is the single word قبول. Never a substring —
    // "نسبة القبول" and "قبول الطلبات" must NOT be treated as accept buttons.
    fun isExactAccept(text: String): Boolean =
        text.trim() == "قبول"

    // EXACT match for the REJECT signal: the node text (after trimming) is the single word رفض.
    // Never a substring — "رفض الطلب" and "رفض الطلبات" must NOT be treated as reject buttons.
    // The exact رفض node sits in the Petra order-screen header (clickable ancestor) while the
    // order card itself carries the exact قبول node; both must be found in the SAME scan.
    fun isExactReject(text: String): Boolean =
        text.trim() == "رفض"
}
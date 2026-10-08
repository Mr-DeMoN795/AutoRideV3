package com.example.petra

import com.example.service.CurrencyHelper

// Petra-specific order parsing:
//   - a price must be a number immediately paired with the JOD symbol (د.أ)
//   - time supports decimal minutes (2.65 / 3.47) and dash / bullet delimiters (e.g. "4 دقيقة - 1.6 كم")
//   - the accept marker is the EXACT word قبول
//   - the reject marker is the EXACT word رفض
object PetraOrderParser {

    private val PRICE_PATTERN = Regex("""(\d+(?:\.\d+)?)\s*د\s*\.\s*[أا]\.?""")
    private val PRICE_PREFIX_PATTERN = Regex("""د\s*\.\s*[أا]\.?\s*(\d+(?:\.\d+)?)""")

    private val TIME_DISTANCE_PATTERN = Regex(
        """(\d+(?:\.\d+)?)\s*دقيقة\s*[\u2022•\-\–]\s*(\d+(?:\.\d+)?)\s*كم"""
    )
    private val TIME_ONLY_PATTERN = Regex("""(\d+(?:\.\d+)?)\s*دقيقة""")

    data class PetraTimeDistance(
        val time: Double,
        val distanceKm: Double? = null
    )

    private fun normalizeDigits(text: String): String {
        return CurrencyHelper.toEnglishDigits(text)
            .replace('\u066B', '.') // Arabic decimal separator ٫
            .replace(",", ".")
    }

    fun parsePrice(text: String): Double? {
        val normalized = normalizeDigits(text)
        val primary = PRICE_PATTERN.find(normalized)
        if (primary != null) {
            return primary.groupValues[1].toDoubleOrNull()
        }
        return PRICE_PREFIX_PATTERN.find(normalized)?.groupValues?.get(1)?.toDoubleOrNull()
    }

    fun parseTimeDistance(text: String): PetraTimeDistance? {
        val normalized = normalizeDigits(text)
        val full = TIME_DISTANCE_PATTERN.find(normalized)
        if (full != null) {
            val time = full.groupValues[1].toDoubleOrNull() ?: return null
            val distance = full.groupValues[2].toDoubleOrNull()
            return PetraTimeDistance(time = time, distanceKm = distance)
        }
        return TIME_ONLY_PATTERN.find(normalized)?.let {
            it.groupValues[1].toDoubleOrNull()?.let { time -> PetraTimeDistance(time = time) }
        }
    }

    fun isExactAccept(text: String): Boolean =
        text.trim() == "قبول"

    fun isExactReject(text: String): Boolean =
        text.trim() == "رفض"
}

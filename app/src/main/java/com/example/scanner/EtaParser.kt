package com.example.scanner

import com.example.service.CurrencyHelper

object EtaParser {
    private val TIME_COLON_PATTERN = """(?<!\d)(\d{1,2}):(\d{2})(?!\d)""".toRegex()
    private val TIME_DOT_PATTERN = """(?<!\d)(\d{1,2})\.(\d{2})(?!\d)""".toRegex()
    private val TIME_INT_PATTERN = """(?<!\d)(\d+)(?!\d)""".toRegex()

    private val CURRENCY_KEYWORDS_LOWER =
        CurrencyHelper.getAllSupportedCurrencyKeywords().map { it.lowercase() }

    data class ParsedEta(
        val minutes: Int,
        val seconds: Int,
        val totalMinutesFractional: Double,
        val totalMinutesCeil: Int,
        val totalMinutesFloor: Int = minutes,
        val totalSeconds: Int = (minutes * 60) + seconds
    )

    fun hasCurrencyMarker(text: String): Boolean {
        val lower = text.lowercase()
        return CURRENCY_KEYWORDS_LOWER.any { lower.contains(it) } ||
            lower.contains('$') || lower.contains('€') || lower.contains('£')
    }

    fun parseColonTime(text: String): ParsedEta? {
        if (hasCurrencyMarker(text)) return null
        val normalized = CurrencyHelper.toEnglishDigits(text)
        val match = TIME_COLON_PATTERN.find(normalized) ?: return null
        val mins = match.groupValues[1].toIntOrNull() ?: return null
        val secs = match.groupValues[2].toIntOrNull() ?: return null
        if (secs >= 60) return null
        val fractional = mins + (secs / 60.0)
        val ceil = if (secs > 0) mins + 1 else mins
        return ParsedEta(mins, secs, fractional, ceil, mins)
    }

    fun parseDotTime(text: String): ParsedEta? {
        if (hasCurrencyMarker(text)) return null
        val normalized = CurrencyHelper.toEnglishDigits(text)
        val match = TIME_DOT_PATTERN.find(normalized) ?: return null
        val mins = match.groupValues[1].toIntOrNull() ?: return null
        val secs = match.groupValues[2].toIntOrNull() ?: return null
        if (secs >= 60) return null
        val fractional = mins + (secs / 60.0)
        val ceil = if (secs > 0) mins + 1 else mins
        return ParsedEta(mins, secs, fractional, ceil, mins)
    }

    fun parseIntTime(text: String): ParsedEta? {
        if (hasCurrencyMarker(text)) return null
        if (text.contains('.') || text.contains(':')) return null
        val normalized = CurrencyHelper.toEnglishDigits(text)
        val match = TIME_INT_PATTERN.find(normalized) ?: return null
        val mins = match.groupValues[1].toIntOrNull() ?: return null
        return ParsedEta(mins, 0, mins.toDouble(), mins, mins)
    }

    /**
     * Parses ETA inside a confirmed ETA context (e.g. view ID like `ride_offer_eta` or an explicit time field).
     * In this context, dot-delimited time like "6.53" is safe to interpret as 6m 53s because the node is
     * strictly dedicated to ETA.
     */
    fun parseInEtaContext(text: String): ParsedEta? {
        val trimmed = text.trim()
        if (hasCurrencyMarker(trimmed)) return null
        val colon = parseColonTime(trimmed)
        if (colon != null) return colon
        val dot = parseDotTime(trimmed)
        if (dot != null) return dot
        if (trimmed.contains('.') || trimmed.contains(':')) return null
        return parseIntTime(trimmed)
    }

    /**
     * Parses ETA from text containing explicit time unit/keyword (e.g. "6.53 دقيقة", "2.35 min", "1:51").
     */
    fun parseTimeWithUnit(text: String): ParsedEta? {
        val trimmed = text.trim()
        if (hasCurrencyMarker(trimmed)) return null
        val colon = parseColonTime(trimmed)
        if (colon != null) return colon
        val dot = parseDotTime(trimmed)
        if (dot != null) return dot
        if (trimmed.contains('.') || trimmed.contains(':')) return null
        return parseIntTime(trimmed)
    }
}

package com.example.scanner

import com.example.service.CurrencyHelper
import org.junit.Assert.*
import org.junit.Test

class OrderScannerTest {

    @Test
    fun `surge multiplier recognized 1 1x`() {
        assertTrue(OrderScanner.isSurgeMultiplier("1.1x"))
    }

    @Test
    fun `surge multiplier recognized 1 2x`() {
        assertTrue(OrderScanner.isSurgeMultiplier("1.2x"))
    }

    @Test
    fun `surge multiplier recognized 1 3x`() {
        assertTrue(OrderScanner.isSurgeMultiplier("1.3x"))
    }

    @Test
    fun `surge multiplier recognized 1 5x`() {
        assertTrue(OrderScanner.isSurgeMultiplier("1.5x"))
    }

    @Test
    fun `surge multiplier recognized 1 75x`() {
        assertTrue(OrderScanner.isSurgeMultiplier("1.75x"))
    }

    @Test
    fun `surge multiplier recognized 2x`() {
        assertTrue(OrderScanner.isSurgeMultiplier("2x"))
    }

    @Test
    fun `surge multiplier recognized 2 5x`() {
        assertTrue(OrderScanner.isSurgeMultiplier("2.5x"))
    }

    @Test
    fun `surge multiplier recognized 3x`() {
        assertTrue(OrderScanner.isSurgeMultiplier("3x"))
    }

    @Test
    fun `surge multiplier recognized uppercase X`() {
        assertTrue(OrderScanner.isSurgeMultiplier("1.3X"))
    }

    @Test
    fun `surge multiplier NOT recognized JOD 1 68`() {
        assertFalse(OrderScanner.isSurgeMultiplier("jod 1.68"))
    }

    @Test
    fun `surge multiplier NOT recognized 1 68 JOD`() {
        assertFalse(OrderScanner.isSurgeMultiplier("1.68 jod"))
    }

    @Test
    fun `surge multiplier NOT recognized 1 68`() {
        assertFalse(OrderScanner.isSurgeMultiplier("1.68"))
    }

    @Test
    fun `surge multiplier NOT recognized 7 min arabic`() {
        assertFalse(OrderScanner.isSurgeMultiplier("7 دقائق"))
    }

    @Test
    fun `surge multiplier NOT recognized 7 min`() {
        assertFalse(OrderScanner.isSurgeMultiplier("7 min"))
    }

    @Test
    fun `surge multiplier NOT recognized 2 km`() {
        assertFalse(OrderScanner.isSurgeMultiplier("2 km"))
    }

    @Test
    fun `surge multiplier NOT recognized 2 km arabic`() {
        assertFalse(OrderScanner.isSurgeMultiplier("2 كم"))
    }

    @Test
    fun `surge multiplier NOT recognized normal location text`() {
        assertFalse(OrderScanner.isSurgeMultiplier("riyadh king fahd road"))
    }

    @Test
    fun `surge multiplier NOT recognized plain integer`() {
        assertFalse(OrderScanner.isSurgeMultiplier("5"))
        assertFalse(OrderScanner.isSurgeMultiplier("10"))
    }

    @Test
    fun `currency keyword list contains representative supported forms`() {
        val keywords = CurrencyHelper.getAllSupportedCurrencyKeywords()
        assertTrue(keywords.contains("SAR"))
        assertTrue(keywords.contains("SR"))
        assertTrue(keywords.contains("ريال"))
        assertTrue(keywords.contains("JOD"))
        assertTrue(keywords.contains("دينار"))
    }

    @Test
    fun `currency keyword matched - SAR`() {
        assertTrue(matchesCurrencyKeyword("12 sar"))
    }

    @Test
    fun `currency keyword matched - SR`() {
        assertTrue(matchesCurrencyKeyword("fare 15 sr"))
    }

    @Test
    fun `currency keyword matched - Arabic Riyal`() {
        assertTrue(matchesCurrencyKeyword("٤٥ ريال"))
    }

    @Test
    fun `currency keyword matched - JOD`() {
        assertTrue(matchesCurrencyKeyword("12 jod"))
    }

    @Test
    fun `currency keyword matched - Arabic Dinar`() {
        assertTrue(matchesCurrencyKeyword("٣ دينار"))
    }

    @Test
    fun `currency keyword matched - mixed case capitalized English`() {
        assertTrue(matchesCurrencyKeyword("Fare 15 SaR"))
        assertTrue(matchesCurrencyKeyword("Total 12 J.O.D"))
    }

    @Test
    fun `currency keyword NOT matched - unrelated text`() {
        assertFalse(matchesCurrencyKeyword("hello world"))
        assertFalse(matchesCurrencyKeyword("12 34"))
        assertFalse(matchesCurrencyKeyword(""))
    }

    private fun matchesCurrencyKeyword(normalizedText: String): Boolean {
        val lower = normalizedText.lowercase()
        return CurrencyHelper.getAllSupportedCurrencyKeywords().any { keyword ->
            lower.contains(keyword.lowercase())
        }
    }
}
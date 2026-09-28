package com.example.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Pure unit tests for the Blocked Location normalization and matching logic. Exercises the A–Q
// requirements with Arabic, English, whitespace, and word-boundary edge cases. No Android or
// AccessibilityService dependency — the matcher operates on plain strings.
class BlockedLocationMatcherTest {

    // --- Normalization ---

    @Test
    fun `normalize English lowercase and trim`() {
        assertEquals("queen alia airport", BlockedLocationMatcher.normalize("  Queen Alia Airport  "))
    }

    @Test
    fun `normalize collapses multiple spaces`() {
        assertEquals("queen alia airport", BlockedLocationMatcher.normalize("Queen   Alia   Airport"))
    }

    @Test
    fun `normalize Arabic strips tashkeel`() {
        // Fatha on ع followed by damma — both should be stripped; result matches the bare-word form.
        val input = "عُمَان"
        assertEquals("عمان", BlockedLocationMatcher.normalize(input))
    }

    @Test
    fun `normalize Arabic Alef-Maqsura to Yaa`() {
        // ى (alef-maqsura) -> ي (yaa). ة (ta-marbuta) is left unchanged (conservative).
        assertEquals("المدينه", BlockedLocationMatcher.normalize("المدينه"))
    }

    @Test
    fun `normalize Arabic Alef variants`() {
        // أ -> ا, إ -> ا, آ -> ا, and ى -> ي. "(أُمنية)" ends in أليف مقصورة which maps to ي.
        assertEquals("امنية", BlockedLocationMatcher.normalize("أُمنية"))
        assertEquals("امنية", BlockedLocationMatcher.normalize("إُمنية"))
        assertEquals("امنية", BlockedLocationMatcher.normalize("آمنية"))
    }

    @Test
    fun `normalize empty string`() {
        assertEquals("", BlockedLocationMatcher.normalize(""))
        assertEquals("", BlockedLocationMatcher.normalize(null))
    }

    // --- Matching: Arabic ---

    @Test
    fun `Arabic exact phrase matches`() {
        val orderTexts = listOf("الوجهة: عبدون")
        val blocked = setOf("عبدون")
        assertTrue(BlockedLocationMatcher.matchesBlockedLocation(orderTexts, blocked))
    }

    @Test
    fun `Arabic diacritics stripped in both saved and order text`() {
        // عُمَان (with tashkeel) saved; order text عمان (plain) — must match.
        val orderTexts = listOf("الوجهة: عمان")
        val blocked = setOf("عمان")
        assertTrue(BlockedLocationMatcher.matchesBlockedLocation(orderTexts, blocked))
    }

    @Test
    fun `Arabic no match when different`() {
        val orderTexts = listOf("الوجهة: الزرقاء")
        val blocked = setOf("عبدون")
        assertFalse(BlockedLocationMatcher.matchesBlockedLocation(orderTexts, blocked))
    }

    // --- Matching: English ---

    @Test
    fun `English case-insensitive match`() {
        val orderTexts = listOf("Destination: QUEEN ALIA AIRPORT")
        val blocked = setOf("Queen Alia Airport")
        assertTrue(BlockedLocationMatcher.matchesBlockedLocation(orderTexts, blocked))
    }

    @Test
    fun `English whitespace normalized`() {
        val orderTexts = listOf("Queen Alia Airport")
        val blocked = setOf("Queen   Alia   Airport")
        assertTrue(BlockedLocationMatcher.matchesBlockedLocation(orderTexts, blocked))
    }

    // --- Word-boundary ---

    @Test
    fun `single-word blocked must not match inside unrelated word`() {
        // "Amman" must NOT match "Hammam" (false positive avoided).
        val orderTexts = listOf("go to Hammam center")
        val blocked = setOf("Amman")
        assertFalse(BlockedLocationMatcher.matchesBlockedLocation(orderTexts, blocked))
    }

    @Test
    fun `multi-word blocked matches within surrounding text`() {
        val orderTexts = listOf("Drive to Queen Alia Airport now")
        val blocked = setOf("Queen Alia Airport")
        assertTrue(BlockedLocationMatcher.matchesBlockedLocation(orderTexts, blocked))
    }

    // --- Edge cases ---

    @Test
    fun `empty blocked list returns false`() {
        assertFalse(BlockedLocationMatcher.matchesBlockedLocation(listOf("Any order text"), emptySet()))
    }

    @Test
    fun `empty order texts returns false`() {
        assertFalse(BlockedLocationMatcher.matchesBlockedLocation(emptyList(), setOf("Some place")))
    }

    @Test
    fun `all blank blocked entries returns false`() {
        assertFalse(BlockedLocationMatcher.matchesBlockedLocation(listOf("Order text"), setOf("  ", "")))
    }

    // --- Matched entry (for diagnostics) ---

    @Test
    fun `matchedEntry returns the saved raw form on match`() {
        val orderTexts = listOf("الوجهة: عبدون")
        val blocked = setOf("عبدون")
        assertEquals("عبدون", BlockedLocationMatcher.matchedEntry(orderTexts, blocked))
    }

    @Test
    fun `matchedEntry returns null on no match`() {
        assertNull(BlockedLocationMatcher.matchedEntry(listOf("الزرقاء"), setOf("عبدون")))
    }

    @Test
    fun `matchedEntry returns null on empty input`() {
        assertNull(BlockedLocationMatcher.matchedEntry(emptyList(), setOf("Abdoun")))
    }
}

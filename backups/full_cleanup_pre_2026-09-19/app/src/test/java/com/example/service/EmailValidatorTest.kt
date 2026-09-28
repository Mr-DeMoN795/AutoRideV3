package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Pure JVM unit tests for the email sanitisation used by the Confirm Email /
 * Create Account flow. Comparison is normalised (lowercase, whitespace-free,
 * invisible RTL/bidi/zero-width characters stripped), so accidental mistyped or
 * visually-identical emails are caught before account creation.
 */
class EmailValidatorTest {

    @Test
    fun `sanitize lowercases the email`() {
        assertEquals("user@example.com", EmailValidator.sanitizeEmail("USER@Example.COM"))
    }

    @Test
    fun `sanitize strips leading and trailing whitespace`() {
        assertEquals("user@example.com", EmailValidator.sanitizeEmail("  user@example.com  "))
    }

    @Test
    fun `sanitize strips all internal whitespace`() {
        assertEquals("user@example.com", EmailValidator.sanitizeEmail("u s e r@example.com"))
    }

    @Test
    fun `sanitize removes RTL and bidi invisible characters`() {
        // U+200F RTL mark, U+202E RTL override stripped by the normaliser.
        assertEquals("user@example.com", EmailValidator.sanitizeEmail("\u200Fuser@example.com"))
        assertEquals("user@example.com", EmailValidator.sanitizeEmail("\u202Euser@example.com"))
    }

    @Test
    fun `sanitize removes zero-width and bidi-range characters`() {
        assertEquals("user@example.com", EmailValidator.sanitizeEmail("use\u200Br@example.com"))
        assertEquals("user@example.com", EmailValidator.sanitizeEmail("use\u2060r@example.com"))
    }

    @Test
    fun `sanitize replaces nbsp with regular space before stripping`() {
        assertEquals("user@example.com", EmailValidator.sanitizeEmail("user\u00A0@example.com"))
    }

    @Test
    fun `confirm email comparison is case and whitespace insensitive`() {
        val entered = EmailValidator.sanitizeEmail("  USER@Example.COM ")
        val confirmed = EmailValidator.sanitizeEmail("user@example.com")
        assertEquals(entered, confirmed)
    }

    @Test
    fun `confirm email comparison detects real differences`() {
        val entered = EmailValidator.sanitizeEmail("user@example.com")
        val confirmed = EmailValidator.sanitizeEmail("other@example.com")
        assertNotEquals(entered, confirmed)
    }

    @Test
    fun `sanitize is idempotent`() {
        val once = EmailValidator.sanitizeEmail("\u200F USER@Example.COM ")
        assertEquals(once, EmailValidator.sanitizeEmail(once))
    }

    @Test
    fun `empty and whitespace-only emails sanitize to empty`() {
        assertEquals("", EmailValidator.sanitizeEmail(""))
        assertEquals("", EmailValidator.sanitizeEmail("   "))
        assertEquals("", EmailValidator.sanitizeEmail("\u200B\u200B"))
    }
}

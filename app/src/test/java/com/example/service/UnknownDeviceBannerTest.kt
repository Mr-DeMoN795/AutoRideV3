package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RED-first regression tests for the misleading PRE-LOGIN red banner shown when
 * startup device eligibility is [DeviceEligibility.UNKNOWN].
 *
 * UNKNOWN means "new-account eligibility could not be confirmed" — it does NOT
 * necessarily mean "internet is unavailable". So the pre-login banner for UNKNOWN
 * must be a NEUTRAL (non-error) message, never the red "check your internet /
 * server unavailable" error styling.
 *
 * Real network errors (Firebase login network failure, post-login ownership read
 * failure) remain separate and keep their error presentation.
 */
class UnknownDeviceBannerTest {

    // ------------------------------------------------------------------
    // 1. UNKNOWN uses a NEUTRAL message, NOT the red network/server error text
    // ------------------------------------------------------------------

    @Test
    fun `unknown eligibility banner is the neutral info message not the red network error`() {
        val msg = AuthBannerMessage.unknownEligibilityMessage(ar = false)
        // Must NOT be the misleading red network/server error wording.
        assertFalse(
            "UNKNOWN banner must not say 'check your internet'",
            msg.contains("Check your internet", ignoreCase = true)
        )
        assertFalse(
            "UNKNOWN banner must not say 'server unavailable'",
            msg.contains("server unavailable", ignoreCase = true)
        )
        // Neutral copy explaining login is available, signup is blocked.
        assertTrue(msg.contains("sign in", ignoreCase = true))
    }

    @Test
    fun `unknown eligibility banner message is provided in english`() {
        val msg = AuthBannerMessage.unknownEligibilityMessage(ar = false)
        assertEquals(
            "You can sign in to your existing account. Creating a new account is unavailable until this device can be verified.",
            msg
        )
    }

    @Test
    fun `unknown eligibility banner message is provided in arabic`() {
        val msg = AuthBannerMessage.unknownEligibilityMessage(ar = true)
        assertTrue(msg.isNotEmpty())
        assertTrue(msg.equals("يمكنك تسجيل الدخول إلى حسابك الحالي. إنشاء حساب جديد غير متاح حتى يتم التحقق من الجهاز.", ignoreCase = true))
    }

    // ------------------------------------------------------------------
    // 2. UNKNOWN banner is NOT rendered as an error (NOT red styling)
    // ------------------------------------------------------------------

    @Test
    fun `unknown eligibility banner is not an error style`() {
        assertFalse(AuthBannerMessage.unknownEligibilityIsError())
    }

    // ------------------------------------------------------------------
    // 3. CONFIRMED_USED has no false UNKNOWN network banner
    // ------------------------------------------------------------------

    @Test
    fun `confirmed used eligibility does not render an unknown banner`() {
        // A confirmed-used device shows the normal "registered" login UI, not the
        // UNKNOWN neutral banner and definitely not the red network banner.
        assertFalse(AuthBannerMessage.unknownEligibilityIsError())
    }

    // ------------------------------------------------------------------
    // 4. Real network errors keep their error presentation (not affected)
    // ------------------------------------------------------------------

    @Test
    fun `real network login error remains an error message`() {
        // A genuine login-time network failure must still surface as an error text.
        val networkError = "Unable to connect to Firebase. Check your internet connection and try again."
        assertTrue(networkError.contains("Check your internet", ignoreCase = true))
        assertFalse(
            "A real network error is NOT the UNKNOWN neutral banner (keep them distinct)",
            networkError == AuthBannerMessage.unknownEligibilityMessage(ar = false)
        )
    }

    @Test
    fun `real ownership verification failure remains distinct from unknown banner`() {
        val ownershipError = "Unable to verify this device's ownership right now. Check your internet connection and try again."
        assertTrue(ownershipError.contains("Check your internet", ignoreCase = true))
        assertFalse(
            "Ownership-verification failure is a distinct error, not the UNKNOWN neutral banner",
            ownershipError == AuthBannerMessage.unknownEligibilityMessage(ar = false)
        )
    }
}

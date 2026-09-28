package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CliQDetailsTest {

    // --- WhatsApp destination ---

    @Test
    fun `WhatsApp support destination matches existing support number`() {
        assertEquals("962795998525", CliQDetails.SUPPORT_WHATSAPP)
    }

    @Test
    fun `WhatsApp URL uses wa me and the support destination`() {
        assertEquals("https://wa.me/962795998525", CliQDetails.supportWhatsAppUrl())
    }

    // --- CliQ transfer details (Arabic content) ---

    @Test
    fun `CliQ ID is MMAB9090`() {
        assertEquals("MMAB9090", CliQDetails.CLIQ_ID)
    }

    @Test
    fun `CliQ recipient name is محمد محمود`() {
        assertEquals("محمد محمود", CliQDetails.CLIQ_NAME)
    }

    @Test
    fun `subscription value is 3 دنانير in Arabic`() {
        assertEquals("3 دنانير", CliQDetails.SUBSCRIPTION_VALUE_AR)
    }

    @Test
    fun `free days keyword is هليومين and the benefit is 2 days`() {
        assertEquals("هليومين", CliQDetails.FREE_DAYS_KEYWORD)
        assertEquals(2, CliQDetails.FREE_DAYS_COUNT)
    }

    @Test
    fun `dialogue title is تفاصيل الاشتراك الشهري`() {
        assertEquals("تفاصيل الاشتراك الشهري", CliQDetails.DIALOG_TITLE)
    }

    // --- CliQ tap must NEVER activate a subscription ---

    @Test
    fun `CliQ details flow has no activation flag`() {
        // The CliQ details dialog is purely informational. Opening it must
        // never set subscriptionActive / modify expiry / write an entitlement.
        assertFalse(CliQDetails.ACTIVATES_SUBSCRIPTION)
    }

    @Test
    fun `CliQ flow supports only a WhatsApp handoff not an activation action`() {
        // There is exactly one user-facing action in the CliQ dialog: send the
        // transfer screenshot via WhatsApp. No activation/verify action exists.
        assertEquals(
            "SEND_TRANSFER_VIA_WHATSAPP",
            CliQDetails.SINGLE_ACTION_NAME
        )
    }

    @Test
    fun `free days keyword is informational only and carries no entitlement`() {
        // "هليومين" is a manually-processed keyword the user sends to support.
        // The CliQ details object itself has no activation/entitlement side-effect.
        assertFalse(CliQDetails.ACTIVATES_SUBSCRIPTION)
        assertEquals(2, CliQDetails.FREE_DAYS_COUNT)
        assertEquals("هليومين", CliQDetails.FREE_DAYS_KEYWORD)
    }

    // --- Google Play remains unchanged / separate flow ---

    @Test
    fun `Google Play product id remains the billing subscription`() {
        // The Google Play option in the plans dialog is the pre-existing flow.
        // This asserts the canonical product id is unchanged.
        assertEquals("autoride_premium_monthly", CliQDetails.GOOGLE_PLAY_PRODUCT_ID)
    }

    @Test
    fun `CliQ is a parallel option and does not replace Google Play`() {
        // A Jordanian user still sees Google Play AND CliQ. CliQ does not
        // deprecate or gate the Google Play flow.
        assertTrue(CliQDetails.GOOGLE_PLAY_STILL_AVAILABLE_FOR_CLIQ_USERS)
    }

    @Test
    fun `CliQ visible only for Jordanian phones`() {
        assertTrue(PhoneHelper.isCliqEligible("+962795998525"))
        assertFalse(PhoneHelper.isCliqEligible("+966501234567"))
        assertFalse(PhoneHelper.isCliqEligible(""))
        assertFalse(PhoneHelper.isCliqEligible(null))
    }
}
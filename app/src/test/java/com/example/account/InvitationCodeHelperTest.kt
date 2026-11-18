package com.example.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InvitationCodeHelperTest {

    @Test
    fun fromUid_generatesDeterministicSixCharacterCode() {
        val uid = "sample_firebase_user_12345"
        val code1 = InvitationCodeHelper.fromUid(uid)
        val code2 = InvitationCodeHelper.fromUid(uid)

        assertNotNull(code1)
        assertEquals(6, code1?.length)
        assertEquals(code1, code2)
        assertTrue(code1!!.all { it.isLetterOrDigit() && (it.isUpperCase() || it.isDigit()) })
    }

    @Test
    fun fromUid_returnsNullForNullOrBlank() {
        assertNull(InvitationCodeHelper.fromUid(null))
        assertNull(InvitationCodeHelper.fromUid(""))
        assertNull(InvitationCodeHelper.fromUid("   "))
    }

    @Test
    fun fromUid_generatesDistinctCodesForDifferentUsers() {
        val codeA = InvitationCodeHelper.fromUid("user_alpha_99")
        val codeB = InvitationCodeHelper.fromUid("user_beta_88")
        assertNotEquals(codeA, codeB)
    }

    @Test
    fun normalize_handlesFormattingCorrectly() {
        assertEquals("K9X2P4", InvitationCodeHelper.normalize("k9x2p4"))
        assertEquals("K9X2P4", InvitationCodeHelper.normalize(" #k9x2p4 "))
        assertEquals("ABC123", InvitationCodeHelper.normalize("#abc123"))
        assertEquals("", InvitationCodeHelper.normalize(null))
        assertEquals("", InvitationCodeHelper.normalize("   "))
    }

    @Test
    fun isValidCode_validatesFormatCorrectly() {
        assertTrue(InvitationCodeHelper.isValidCode("K9X2P4"))
        assertTrue(InvitationCodeHelper.isValidCode("#k9x2p4"))
        assertFalse(InvitationCodeHelper.isValidCode("12345")) // too short
        assertFalse(InvitationCodeHelper.isValidCode("1234567")) // too long
        assertFalse(InvitationCodeHelper.isValidCode(""))
        assertFalse(InvitationCodeHelper.isValidCode(null))
    }

    @Test
    fun calculateBonusExpiryMs_addsThreeDaysToFutureExpiry() {
        val now = 1_700_000_000_000L
        val existingExpiry = now + 86_400_000L // 1 day remaining
        val expected = existingExpiry + (3L * 24L * 60L * 60L * 1000L)

        val result = InvitationCodeHelper.calculateBonusExpiryMs(now, existingExpiry)
        assertEquals(expected, result)
    }

    @Test
    fun calculateBonusExpiryMs_addsThreeDaysFromNowIfExpired() {
        val now = 1_700_000_000_000L
        val expired = now - 50_000L
        val expected = now + (3L * 24L * 60L * 60L * 1000L)

        val result = InvitationCodeHelper.calculateBonusExpiryMs(now, expired)
        assertEquals(expected, result)

        val resultZero = InvitationCodeHelper.calculateBonusExpiryMs(now, 0L)
        assertEquals(expected, resultZero)
    }

    @Test
    fun shareMessage_containsCode() {
        val code = "K9X2P4"
        val arMsg = InvitationCodeHelper.shareMessage(code, isArabic = true)
        val enMsg = InvitationCodeHelper.shareMessage(code, isArabic = false)

        assertTrue(arMsg.contains(code))
        assertTrue(enMsg.contains(code))
    }
}

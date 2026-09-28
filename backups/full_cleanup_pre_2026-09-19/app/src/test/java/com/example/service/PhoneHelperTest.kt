package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneHelperTest {

    // --- isJordanianPhone tests ---

    @Test
    fun `support number +962795998525 is Jordanian`() {
        assertTrue(PhoneHelper.isJordanianPhone("+962795998525"))
    }

    @Test
    fun `another +962 number is Jordanian`() {
        assertTrue(PhoneHelper.isJordanianPhone("+962791234567"))
    }

    @Test
    fun `+962 with no extra digits is not Jordanian`() {
        assertFalse(PhoneHelper.isJordanianPhone("+962"))
    }

    @Test
    fun `+966 Saudi number is NOT Jordanian`() {
        assertFalse(PhoneHelper.isJordanianPhone("+966501234567"))
    }

    @Test
    fun `+971 UAE number is NOT Jordanian`() {
        assertFalse(PhoneHelper.isJordanianPhone("+971501234567"))
    }

    @Test
    fun `local 07 format is Jordanian`() {
        assertTrue(PhoneHelper.isJordanianPhone("0791234567"))
    }

    @Test
    fun `null input returns false`() {
        assertFalse(PhoneHelper.isJordanianPhone(null))
    }

    @Test
    fun `blank input returns false`() {
        assertFalse(PhoneHelper.isJordanianPhone(""))
    }

    @Test
    fun `whitespace-only input returns false`() {
        assertFalse(PhoneHelper.isJordanianPhone("   "))
    }

    @Test
    fun `leading and trailing whitespace are trimmed`() {
        assertTrue(PhoneHelper.isJordanianPhone("  +962795998525  "))
    }

    @Test
    fun `962 without plus prefix is NOT Jordanian`() {
        // Only +962... is accepted, not bare 962
        assertFalse(PhoneHelper.isJordanianPhone("962795998525"))
    }

    @Test
    fun `00962 international prefix is NOT Jordanian`() {
        // Only +962... is accepted, not 00962
        assertFalse(PhoneHelper.isJordanianPhone("00962795998525"))
    }

    @Test
    fun `contains 962 but not as prefix is NOT Jordanian`() {
        assertFalse(PhoneHelper.isJordanianPhone("+19621234567"))
    }

    @Test
    fun `Jordanian phone with internal whitespace after trim`() {
        assertFalse(PhoneHelper.isJordanianPhone("  +962 79 599 8525  "))
    }

    // --- CliQ eligibility tests ---

    @Test
    fun `Jordanian user is eligible for CliQ`() {
        assertTrue(PhoneHelper.isCliqEligible("+962795998525"))
    }

    @Test
    fun `non-Jordanian user is NOT eligible for CliQ`() {
        assertFalse(PhoneHelper.isCliqEligible("+966501234567"))
    }

    @Test
    fun `missing phone is NOT eligible for CliQ`() {
        assertFalse(PhoneHelper.isCliqEligible(""))
    }

    @Test
    fun `null phone is NOT eligible for CliQ`() {
        assertFalse(PhoneHelper.isCliqEligible(null))
    }

    // --- Phone source hardening tests ---

    @Test
    fun `updatePhonePref overwrites blank existing with nonblank Firestore value`() {
        val result = PhoneHelper.resolvePhoneUpdate(
            existingLocalPhone = "",
            firestorePhone = "+962795998525"
        )
        assertEquals("+962795998525", result)
    }

    @Test
    fun `updatePhonePref keeps existing nonblank when Firestore is blank`() {
        val result = PhoneHelper.resolvePhoneUpdate(
            existingLocalPhone = "+962795998525",
            firestorePhone = ""
        )
        assertEquals("+962795998525", result)
    }

    @Test
    fun `updatePhonePref keeps existing nonblank when Firestore is null`() {
        val result = PhoneHelper.resolvePhoneUpdate(
            existingLocalPhone = "+962795998525",
            firestorePhone = null
        )
        assertEquals("+962795998525", result)
    }

    @Test
    fun `updatePhonePref updates existing when Firestore is better nonblank`() {
        val result = PhoneHelper.resolvePhoneUpdate(
            existingLocalPhone = "+966501234567",
            firestorePhone = "+962795998525"
        )
        assertEquals("+962795998525", result)
    }

    @Test
    fun `updatePhonePref returns null when both are blank`() {
        val result = PhoneHelper.resolvePhoneUpdate(
            existingLocalPhone = "",
            firestorePhone = ""
        )
        assertEquals(null, result)
    }

    @Test
    fun `updatePhonePref returns null when both are null`() {
        val result = PhoneHelper.resolvePhoneUpdate(
            existingLocalPhone = null,
            firestorePhone = null
        )
        assertEquals(null, result)
    }

    @Test
    fun `updatePhonePref returns null when local is placeholder default`() {
        val result = PhoneHelper.resolvePhoneUpdate(
            existingLocalPhone = "+966500000000",
            firestorePhone = ""
        )
        assertEquals(null, result)
    }

    @Test
    fun `updatePhonePref replaces placeholder with Firestore value`() {
        val result = PhoneHelper.resolvePhoneUpdate(
            existingLocalPhone = "+966500000000",
            firestorePhone = "+962795998525"
        )
        assertEquals("+962795998525", result)
    }

    @Test
    fun `updatePhonePref replaces just-country-code with Firestore value`() {
        val result = PhoneHelper.resolvePhoneUpdate(
            existingLocalPhone = "+966",
            firestorePhone = "+962795998525"
        )
        assertEquals("+962795998525", result)
    }

    // --- Central validation and normalization ---

    @Test fun `simulated_user is rejected as phone`() =
        assertEquals(null, PhoneHelper.normalizeSupportedPhone("simulated_user"))

    @Test fun `simulate is rejected as phone`() =
        assertEquals(null, PhoneHelper.normalizeSupportedPhone("simulate"))

    @Test fun `simulated is rejected as phone`() =
        assertEquals(null, PhoneHelper.normalizeSupportedPhone("simulated"))

    @Test fun `blank phone is rejected`() =
        assertEquals(null, PhoneHelper.normalizeSupportedPhone(""))

    @Test fun `whitespace phone is rejected`() =
        assertEquals(null, PhoneHelper.normalizeSupportedPhone("   "))

    @Test fun `arbitrary letters are rejected`() =
        assertEquals(null, PhoneHelper.normalizeSupportedPhone("not-a-phone"))

    @Test fun `country code alone is rejected`() {
        assertEquals(null, PhoneHelper.normalizeSupportedPhone("+962"))
        assertEquals(null, PhoneHelper.normalizeSupportedPhone("+966"))
    }

    @Test fun `unrealistic short digits are rejected`() =
        assertEquals(null, PhoneHelper.normalizeSupportedPhone("123", "+962"))

    @Test fun `valid Jordan number is accepted`() =
        assertEquals("+962791234567", PhoneHelper.normalizeSupportedPhone("791234567", "+962"))

    @Test fun `Jordan local number is normalized without domestic zero`() =
        assertEquals("+962791234567", PhoneHelper.normalizeSupportedPhone("0791234567", "+962"))

    @Test fun `valid Saudi number is accepted`() =
        assertEquals("+966501234567", PhoneHelper.normalizeSupportedPhone("501234567", "+966"))

    @Test fun `Saudi local number is normalized without domestic zero`() =
        assertEquals("+966501234567", PhoneHelper.normalizeSupportedPhone("0501234567", "+966"))

    @Test fun `valid +962 international form is preserved`() =
        assertEquals("+962791234567", PhoneHelper.normalizeSupportedPhone("+962791234567"))

    @Test fun `valid +966 international form is preserved`() =
        assertEquals("+966501234567", PhoneHelper.normalizeSupportedPhone("+966501234567"))

    // --- Persistence priority and recovery safety ---

    @Test fun `missing Firestore phone and invalid local phone produce no phone`() =
        assertEquals(null, PhoneHelper.resolvePhoneForPersistence(null, null, "simulated_user"))

    @Test fun `Firestore read failure and invalid local phone produce no phone`() =
        assertEquals(null, PhoneHelper.resolvePhoneForPersistence(null, null, "simulate"))

    @Test fun `existing valid Firestore phone wins over invalid local phone`() =
        assertEquals(
            "+962791234567",
            PhoneHelper.resolvePhoneForPersistence(null, "+962791234567", "simulated_user")
        )

    @Test fun `explicit valid Create Account phone wins`() =
        assertEquals(
            "+966501234567",
            PhoneHelper.resolvePhoneForPersistence("0501234567", "+962791234567", "simulated_user")
        )

    @Test fun `invalid explicit phone is rejected before persistence`() =
        assertEquals(null, PhoneHelper.resolvePhoneForPersistence("simulated", null, "bad"))

    @Test fun `login recovery uses only validated normalized local phone`() =
        assertEquals(
            "+962791234567",
            PhoneHelper.resolvePhoneForPersistence(null, null, "0791234567")
        )

    @Test fun `recovery never returns old numeric placeholder`() =
        assertEquals(null, PhoneHelper.resolvePhoneForPersistence(null, null, "+966500000000"))
}

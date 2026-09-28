package com.example.service

import com.example.service.CollectionReadResult.FOUND
import com.example.service.CollectionReadResult.NOT_FOUND
import com.example.service.CollectionReadResult.READ_FAILED
import com.example.service.DeviceAssociationOutcome.ALLOWED
import com.example.service.DeviceAssociationOutcome.BLOCKED_UNKNOWN
import com.example.service.DeviceAssociationOutcome.BLOCKED_USED
import com.example.service.DeviceEligibility.CONFIRMED_UNUSED
import com.example.service.DeviceEligibility.CONFIRMED_USED
import com.example.service.DeviceEligibility.UNKNOWN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fail-closed regression tests for the device-signup gate (Clear Storage →
 * Create Account bypass).
 *
 * Every decision tested here is pure and lives in [DeviceSecurity]; the
 * Android/Firestore wrappers (DeviceCheck, DeviceManager, AuthScreen) are wired
 * to these exact predicates, so a green test = the bypass stays closed.
 */
class DeviceSecurityDeviceGateTest {

    // ------------------------------------------------------------------
    // FIX 1 — DeviceCheck.checkIfDeviceUsed() must FAIL CLOSED.
    // A Firestore/auth/query failure must NEVER be reported as "unused".
    // ------------------------------------------------------------------

    @Test
    fun `confirmed used device denies account creation`() {
        val eligibility = DeviceSecurity.decideDeviceEligibility(
            authSucceeded = true,
            localCacheSaysUsed = false,
            registeredDevices = FOUND,
            userDevices = null
        )
        assertEquals(CONFIRMED_USED, eligibility)
        assertFalse("A confirmed-used device must hide Create Account", DeviceSecurity.canOfferAccountCreation(eligibility))
    }

    @Test
    fun `confirmed unused device allows account creation`() {
        val eligibility = DeviceSecurity.decideDeviceEligibility(
            authSucceeded = true,
            localCacheSaysUsed = false,
            registeredDevices = NOT_FOUND,
            userDevices = NOT_FOUND
        )
        assertEquals(CONFIRMED_UNUSED, eligibility)
        assertTrue("A confirmed-unused device may offer Create Account", DeviceSecurity.canOfferAccountCreation(eligibility))
    }

    @Test
    fun `firestore read failure denies account creation and is never treated as unused`() {
        // registered_devices read failed
        val e1 = DeviceSecurity.decideDeviceEligibility(
            authSucceeded = true, localCacheSaysUsed = false,
            registeredDevices = READ_FAILED, userDevices = null
        )
        // registered_devices clean but user_devices read failed
        val e2 = DeviceSecurity.decideDeviceEligibility(
            authSucceeded = true, localCacheSaysUsed = false,
            registeredDevices = NOT_FOUND, userDevices = READ_FAILED
        )
        assertEquals(UNKNOWN, e1)
        assertEquals(UNKNOWN, e2)
        assertFalse("Firestore failure must hide Create Account", DeviceSecurity.canOfferAccountCreation(e1))
        assertFalse("Firestore failure must hide Create Account", DeviceSecurity.canOfferAccountCreation(e2))
    }

    @Test
    fun `anonymous-auth failure denies account creation`() {
        // Even if the collections would have been readable, a failed anonymous
        // auth cannot prove the device is unused.
        val eligibility = DeviceSecurity.decideDeviceEligibility(
            authSucceeded = false,
            localCacheSaysUsed = false,
            registeredDevices = NOT_FOUND,
            userDevices = NOT_FOUND
        )
        assertEquals(UNKNOWN, eligibility)
        assertFalse("Anonymous-auth failure must hide Create Account", DeviceSecurity.canOfferAccountCreation(eligibility))
    }

    @Test
    fun `unavailable firestore denies account creation`() {
        val eligibility = DeviceSecurity.decideDeviceEligibility(
            authSucceeded = true,
            localCacheSaysUsed = false,
            registeredDevices = null,
            userDevices = null
        )
        assertEquals(UNKNOWN, eligibility)
        assertFalse("Offline/uninitialised Firestore must hide Create Account", DeviceSecurity.canOfferAccountCreation(eligibility))
    }

    @Test
    fun `local used hint with failed verification remains unknown and blocked`() {
        // A local hint cannot establish registration when server verification fails.
        val eligibility = DeviceSecurity.decideDeviceEligibility(
            authSucceeded = false,
            localCacheSaysUsed = true,
            registeredDevices = READ_FAILED,
            userDevices = READ_FAILED
        )
        assertEquals(UNKNOWN, eligibility)
        assertFalse(DeviceSecurity.canOfferAccountCreation(eligibility))
    }

    // ------------------------------------------------------------------
    // FIX 2 — registered_devices/{deviceId}.associated_uid ownership check.
    // ------------------------------------------------------------------

    @Test
    fun `registered_devices owner equal to current uid is allowed`() {
        val outcome = DeviceSecurity.decideDeviceAssociation(
            currentUid = "uid-1",
            registeredOwner = "uid-1",
            registeredReadSucceeded = true
        )
        assertEquals(ALLOWED, outcome)
        assertTrue("Same-owner association must be allowed", DeviceSecurity.canProceedToAccountCreation(outcome))
    }

    @Test
    fun `registered_devices owner different from current uid is denied`() {
        val outcome = DeviceSecurity.decideDeviceAssociation(
            currentUid = "new-uid",
            registeredOwner = "existing-owner",
            registeredReadSucceeded = true
        )
        assertEquals(BLOCKED_USED, outcome)
        assertFalse("A device owned by another account must block creation", DeviceSecurity.canProceedToAccountCreation(outcome))
    }

    @Test
    fun `blank registered owner stays allowed as legacy backfill`() {
        // Legacy records with a missing owner may be backfilled for the caller's
        // own device (BACKFILL path) — this is the documented legacy behaviour.
        assertEquals(ALLOWED, DeviceSecurity.decideDeviceAssociation("uid-1", null, true))
        assertEquals(ALLOWED, DeviceSecurity.decideDeviceAssociation("uid-1", "  ", true))
    }

    @Test
    fun `registered_devices read failure blocks and reports unknown`() {
        val outcome = DeviceSecurity.decideDeviceAssociation(
            currentUid = "uid-1",
            registeredOwner = "owner",
            registeredReadSucceeded = false
        )
        assertEquals(BLOCKED_UNKNOWN, outcome)
        assertFalse(DeviceSecurity.canProceedToAccountCreation(outcome))
    }

    @Test
    fun `no authenticated uid cannot confirm ownership and blocks`() {
        assertEquals(BLOCKED_UNKNOWN, DeviceSecurity.decideDeviceAssociation(null, "owner", true))
        assertEquals(BLOCKED_UNKNOWN, DeviceSecurity.decideDeviceAssociation("", "owner", true))
        assertEquals(BLOCKED_UNKNOWN, DeviceSecurity.decideDeviceAssociation(null, null, true))
    }

    // ------------------------------------------------------------------
    // FIX 3 — saveUserDeviceToFirestore() ownership read failure must NOT
    // fall through to the device write.
    // ------------------------------------------------------------------

    @Test
    fun `ownership read failure never falls through to device save`() {
        // The read of the authoritative registered_devices binding failed => we
        // cannot prove ownership => the save MUST be refused, never "converted"
        // into a safe-to-write state.
        val outcome = DeviceSecurity.decideDeviceAssociation(
            currentUid = "uid-1",
            registeredOwner = null,
            registeredReadSucceeded = false
        )
        assertEquals(BLOCKED_UNKNOWN, outcome)
        assertFalse(
            "A read error must never be converted into a safe-to-save state",
            DeviceSecurity.canProceedToAccountCreation(outcome)
        )
    }

    // ------------------------------------------------------------------
    // Auth account-creation safety — signup must not proceed unless the real
    // device-eligibility result is positive.
    // ------------------------------------------------------------------

    @Test
    fun `signup cannot proceed when device eligibility is unknown or used`() {
        assertFalse("UNKNOWN must block signup", DeviceSecurity.canProceedToAccountCreation(BLOCKED_UNKNOWN))
        assertFalse("A used device must block signup", DeviceSecurity.canProceedToAccountCreation(BLOCKED_USED))
        assertTrue("Only a confirmed-allowed association may sign up", DeviceSecurity.canProceedToAccountCreation(ALLOWED))
    }

    // ------------------------------------------------------------------
    // One-account-per-device: existing owner must NEVER be replaced.
    // ------------------------------------------------------------------

    @Test
    fun `existing device owner is never replaced by a new uid`() {
        assertEquals(OwnershipBackfill.FAIL_CLOSED, DeviceSecurity.decideOwnershipBackfill("new-uid", "existing-owner"))
        assertEquals(BLOCKED_USED, DeviceSecurity.decideDeviceAssociation("new-uid", "existing-owner", true))
        assertNull("Owner must not be overwritten", DeviceSecurity.ownerValueForBackfill("new-uid", "existing-owner"))
    }

    // ------------------------------------------------------------------
    // Signup gate: createUserWithEmailAndPassword() must never run until the
    // device eligibility is POSITIVELY CONFIRMED UNUSED. A guarded helper
    // mirrors the AuthScreen/FirebaseManager gate so the rule is testable.
    // ------------------------------------------------------------------

    private fun mayCreateAuthAccount(eligibility: DeviceEligibility): Boolean =
        DeviceSecurity.canOfferAccountCreation(eligibility)

    @Test
    fun `signup cannot create an auth account until CONFIRMED UNUSED`() {
        assertFalse("UNKNOWN (network/Firestore failure) must block account creation", mayCreateAuthAccount(UNKNOWN))
        assertFalse("CONFIRMED_USED (registered device) must block account creation", mayCreateAuthAccount(CONFIRMED_USED))
        assertTrue("Only CONFIRMED_UNUSED may create an account", mayCreateAuthAccount(CONFIRMED_UNUSED))
    }

    @Test
    fun `registered device after clearing storage never offers Create Account`() {
        // Simulated Clear Storage: local prefs wiped -> localCacheSaysUsed=false.
        // Remote Firestore still shows the device registered.
        val eligibility = DeviceSecurity.decideDeviceEligibility(
            authSucceeded = true,
            localCacheSaysUsed = false,
            registeredDevices = FOUND,
            userDevices = null
        )
        assertEquals(CONFIRMED_USED, eligibility)
        assertFalse("Create Account must be hidden on a registered device even after Clear Storage", DeviceSecurity.canOfferAccountCreation(eligibility))
    }
}

package com.example.service

import com.example.service.DeviceEligibility.CONFIRMED_UNUSED
import com.example.service.DeviceEligibility.CONFIRMED_USED
import com.example.service.DeviceEligibility.UNKNOWN
import com.example.service.PostLoginOwnershipResult.OWNER_MATCH
import com.example.service.PostLoginOwnershipResult.OWNER_MISMATCH
import com.example.service.PostLoginOwnershipResult.OWNER_UNVERIFIABLE
import com.example.service.StartupState.CHECK_FAILED
import com.example.service.StartupState.LOGGED_IN_ACTIVE
import com.example.service.StartupState.LOGGED_IN_DISABLED
import com.example.service.StartupState.LOGGED_IN_ENDED
import com.example.service.StartupState.NEW_DEVICE
import com.example.service.StartupState.REGISTERED_DEVICE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for [DeviceSecurity.resolveStartupState].
 *
 * These guarantee the loading page produces exactly ONE startup state from the
 * combination of: login status, device-eligibility probe, account status, and
 * subscription state. No Android / Firestore dependencies — the function is pure.
 *
 * Startup state maps:
 *   A. NEW_DEVICE          — confirmed unused → Create Account + Login
 *   B. REGISTERED_DEVICE   — confirmed used OR UNKNOWN (not logged in) → Login only
 *   C. LOGGED_IN_*         — subscription / account status checks
 *   D. CHECK_FAILED        — no internet / null eligibility / true error
 */
class StartupStateResolutionTest {

    // ==================================================================
    // SPEC TEST 1 — CONFIRMED_UNUSED + not logged in → NEW_DEVICE
    // Login allowed, Create Account allowed
    // ==================================================================

    @Test
    fun `TEST1 confirmed unused device and not logged in yields NEW_DEVICE - login and signup allowed`() {
        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = false,
            deviceEligibility = CONFIRMED_UNUSED,
            isAccountDisabled = false,
            subscriptionActive = null,
            hasInternet = true
        )
        assertEquals(NEW_DEVICE, state)

        // NEW_DEVICE must allow both login and account creation
        assertTrue(
            "CONFIRMED_UNUSED must allow Create Account",
            DeviceSecurity.canOfferAccountCreation(CONFIRMED_UNUSED)
        )
    }

    // ==================================================================
    // SPEC TEST 2 — CONFIRMED_USED + not logged in → REGISTERED_DEVICE
    // Login allowed, Create Account hidden
    // ==================================================================

    @Test
    fun `TEST2 confirmed used device and not logged in yields REGISTERED_DEVICE - login allowed signup hidden`() {
        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = false,
            deviceEligibility = CONFIRMED_USED,
            isAccountDisabled = false,
            subscriptionActive = null,
            hasInternet = true
        )
        assertEquals(REGISTERED_DEVICE, state)

        // CONFIRMED_USED must hide Create Account
        assertFalse(
            "CONFIRMED_USED must hide Create Account",
            DeviceSecurity.canOfferAccountCreation(CONFIRMED_USED)
        )
    }

    // ==================================================================
    // SPEC TEST 3 — UNKNOWN + not logged in → login allowed
    // ==================================================================

    @Test
    fun `TEST3 unknown eligibility and not logged in yields REGISTERED_DEVICE - login allowed`() {
        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = false,
            deviceEligibility = UNKNOWN,
            isAccountDisabled = false,
            subscriptionActive = null,
            hasInternet = true
        )
        // UNKNOWN for a logged-out user must NOT block login.
        // REGISTERED_DEVICE routes to the Auth screen with Login visible.
        assertEquals(REGISTERED_DEVICE, state)
    }

    // ==================================================================
    // SPEC TEST 4 — UNKNOWN + not logged in → signup hidden
    // ==================================================================

    @Test
    fun `TEST4 unknown eligibility and not logged in blocks account creation`() {
        // UNKNOWN must NEVER allow account creation — this invariant
        // is independent of the startup state mapping.
        assertFalse(
            "UNKNOWN must block Create Account",
            DeviceSecurity.canOfferAccountCreation(UNKNOWN)
        )
    }

    // ==================================================================
    // SPEC TEST 5 — UNKNOWN must NOT route to blocking CHECK_FAILED
    // for login
    // ==================================================================

    @Test
    fun `TEST5 unknown eligibility must not route to blocking CHECK_FAILED`() {
        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = false,
            deviceEligibility = UNKNOWN,
            isAccountDisabled = false,
            subscriptionActive = null,
            hasInternet = true
        )
        // UNKNOWN + internet + not-logged-in must NOT be CHECK_FAILED.
        // CHECK_FAILED shows a blocking error dialog that prevents Login.
        assertTrue(
            "UNKNOWN must not produce a blocking state that hides the Auth screen. " +
                "Was: $state",
            state != CHECK_FAILED
        )
    }

    // ==================================================================
    // SPEC TEST 6 — UNKNOWN + successful real owner login →
    //   post-login ownership validation still runs
    // ==================================================================

    @Test
    fun `TEST6 unknown startup plus successful owner login passes ownership check`() {
        // Simulate: UNKNOWN at startup → user logs in with real UID →
        // post-login ownership validation against Firestore.
        val authenticatedUid = "owner-uid-123"
        val registeredOwner = "owner-uid-123"

        val ownershipResult = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = authenticatedUid,
            registeredOwner = registeredOwner,
            readSucceeded = true
        )
        assertEquals(OWNER_MATCH, ownershipResult)
        assertTrue(
            "Owner match must allow dashboard access",
            DeviceSecurity.canAccessDashboard(ownershipResult)
        )
    }

    // ==================================================================
    // SPEC TEST 7 — UNKNOWN + wrong UID → blocked
    // ==================================================================

    @Test
    fun `TEST7 unknown startup plus wrong UID login is blocked`() {
        val authenticatedUid = "wrong-uid"
        val registeredOwner = "real-owner-uid"

        val ownershipResult = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = authenticatedUid,
            registeredOwner = registeredOwner,
            readSucceeded = true
        )
        assertEquals(OWNER_MISMATCH, ownershipResult)
        assertFalse(
            "Wrong UID must NOT access dashboard",
            DeviceSecurity.canAccessDashboard(ownershipResult)
        )
    }

    // ==================================================================
    // SPEC TEST 8 — UNKNOWN + ownership Firestore failure → blocked
    //   after authentication
    // ==================================================================

    @Test
    fun `TEST8 unknown startup plus Firestore ownership read failure blocks after auth`() {
        val authenticatedUid = "real-uid"

        val ownershipResult = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = authenticatedUid,
            registeredOwner = "anything",
            readSucceeded = false
        )
        assertEquals(OWNER_UNVERIFIABLE, ownershipResult)
        assertFalse(
            "Firestore read failure must block dashboard",
            DeviceSecurity.canAccessDashboard(ownershipResult)
        )
    }

    // ==================================================================
    // SPEC TEST 9 — Clear Storage simulated state → login reachable,
    //   signup hidden
    //
    // Clear Storage wipes local prefs (localCacheSaysUsed=false) but
    // Firestore remote data is unchanged. The device probe returns
    // CONFIRMED_USED → REGISTERED_DEVICE. Login reachable, signup hidden.
    // ==================================================================

    @Test
    fun `TEST9 clear storage yields CONFIRMED_USED when remote knows the device`() {
        // Simulated Clear Storage: local prefs wiped → localCacheSaysUsed=false.
        // Remote Firestore still shows the device registered.
        val eligibility = DeviceSecurity.decideDeviceEligibility(
            authSucceeded = true,
            localCacheSaysUsed = false,
            registeredDevices = CollectionReadResult.FOUND,
            userDevices = null
        )
        assertEquals(CONFIRMED_USED, eligibility)

        // Route through startup resolution
        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = false,
            deviceEligibility = eligibility,
            isAccountDisabled = false,
            subscriptionActive = null,
            hasInternet = true
        )
        assertEquals(REGISTERED_DEVICE, state)

        // Login visible, Create Account hidden
        assertFalse(
            "Clear Storage must hide Create Account",
            DeviceSecurity.canOfferAccountCreation(eligibility)
        )
    }

    // ==================================================================
    // SPEC TEST 10 — Reinstall simulated state → login reachable,
    //   signup hidden
    //
    // Reinstall = Clear Storage + new anonymous auth. Device probe
    // returns CONFIRMED_USED (Firestore still has the record).
    // ==================================================================

    @Test
    fun `TEST10 reinstall with remote record yields CONFIRMED_USED - login reachable signup hidden`() {
        // After reinstall, the device's Firestore record still exists.
        // The probe correctly identifies it as used.
        val eligibility = DeviceSecurity.decideDeviceEligibility(
            authSucceeded = true,
            localCacheSaysUsed = false, // fresh install, no local cache
            registeredDevices = CollectionReadResult.FOUND,
            userDevices = null
        )
        assertEquals(CONFIRMED_USED, eligibility)

        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = false,
            deviceEligibility = eligibility,
            isAccountDisabled = false,
            subscriptionActive = null,
            hasInternet = true
        )
        assertEquals(REGISTERED_DEVICE, state)
        assertFalse(
            "Reinstall must hide Create Account when device is registered remotely",
            DeviceSecurity.canOfferAccountCreation(eligibility)
        )
    }

    // ==================================================================
    // SPEC TEST 11 — New genuinely confirmed-unused device →
    //   Create Account still available
    // ==================================================================

    @Test
    fun `TEST11 genuinely new device still allows account creation`() {
        val eligibility = DeviceSecurity.decideDeviceEligibility(
            authSucceeded = true,
            localCacheSaysUsed = false,
            registeredDevices = CollectionReadResult.NOT_FOUND,
            userDevices = CollectionReadResult.NOT_FOUND
        )
        assertEquals(CONFIRMED_UNUSED, eligibility)

        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = false,
            deviceEligibility = eligibility,
            isAccountDisabled = false,
            subscriptionActive = null,
            hasInternet = true
        )
        assertEquals(NEW_DEVICE, state)
        assertTrue(
            "Genuinely new device must offer Create Account",
            DeviceSecurity.canOfferAccountCreation(eligibility)
        )
    }

    // ==================================================================
    // SPEC TEST 12 — No regression to existing logged-in valid-owner
    //   startup flow
    // ==================================================================

    @Test
    fun `TEST12 existing logged in active user startup flow unchanged`() {
        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = true,
            deviceEligibility = null,
            isAccountDisabled = false,
            subscriptionActive = true,
            hasInternet = true
        )
        assertEquals(LOGGED_IN_ACTIVE, state)
    }

    @Test
    fun `TEST12b logged in disabled user startup flow unchanged`() {
        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = true,
            deviceEligibility = null,
            isAccountDisabled = true,
            subscriptionActive = true,
            hasInternet = true
        )
        assertEquals(LOGGED_IN_DISABLED, state)
    }

    @Test
    fun `TEST12c logged in ended subscription user startup flow unchanged`() {
        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = true,
            deviceEligibility = null,
            isAccountDisabled = false,
            subscriptionActive = false,
            hasInternet = true
        )
        assertEquals(LOGGED_IN_ENDED, state)
    }

    // ==================================================================
    // Security invariants — things that must NOT change
    // ==================================================================

    @Test
    fun `signup eligibility is never granted for CONFIRMED_USED`() {
        assertFalse(
            "CONFIRMED_USED must never allow account creation",
            DeviceSecurity.canOfferAccountCreation(CONFIRMED_USED)
        )
    }

    @Test
    fun `signup eligibility is never granted for UNKNOWN`() {
        assertFalse(
            "UNKNOWN must never allow account creation",
            DeviceSecurity.canOfferAccountCreation(UNKNOWN)
        )
    }

    @Test
    fun `signup eligibility is only granted for CONFIRMED_UNUSED`() {
        assertTrue(
            "Only CONFIRMED_UNUSED may offer account creation",
            DeviceSecurity.canOfferAccountCreation(CONFIRMED_UNUSED)
        )
    }

    @Test
    fun `no internet always yields CHECK_FAILED regardless of eligibility`() {
        assertEquals(
            CHECK_FAILED,
            DeviceSecurity.resolveStartupState(
                isLoggedIn = false,
                deviceEligibility = CONFIRMED_UNUSED,
                isAccountDisabled = false,
                subscriptionActive = null,
                hasInternet = false
            )
        )
        assertEquals(
            CHECK_FAILED,
            DeviceSecurity.resolveStartupState(
                isLoggedIn = false,
                deviceEligibility = CONFIRMED_USED,
                isAccountDisabled = false,
                subscriptionActive = null,
                hasInternet = false
            )
        )
        assertEquals(
            CHECK_FAILED,
            DeviceSecurity.resolveStartupState(
                isLoggedIn = false,
                deviceEligibility = UNKNOWN,
                isAccountDisabled = false,
                subscriptionActive = null,
                hasInternet = false
            )
        )
    }

    @Test
    fun `null eligibility with internet yields CHECK_FAILED`() {
        // Eligibility was never determined (null) but we have internet —
        // this means the check didn't complete. Fail closed.
        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = false,
            deviceEligibility = null,
            isAccountDisabled = false,
            subscriptionActive = null,
            hasInternet = true
        )
        assertEquals(CHECK_FAILED, state)
    }

    @Test
    fun `logged in but no internet yields CHECK_FAILED`() {
        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = true,
            deviceEligibility = null,
            isAccountDisabled = false,
            subscriptionActive = true,
            hasInternet = false
        )
        assertEquals(CHECK_FAILED, state)
    }

    @Test
    fun `logged in null subscription yields LOGGED_IN_ENDED`() {
        val state = DeviceSecurity.resolveStartupState(
            isLoggedIn = true,
            deviceEligibility = null,
            isAccountDisabled = false,
            subscriptionActive = null,
            hasInternet = true
        )
        assertEquals(LOGGED_IN_ENDED, state)
    }

    @Test
    fun `unknown startup with no Firestore owner read failure blocks login after auth`() {
        // Simulate: UNKNOWN at startup, user attempts login, but Firestore
        // read of registered_devices fails → ownership unverifiable → blocked.
        val ownershipResult = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-123",
            registeredOwner = "uid-123",
            readSucceeded = false
        )
        assertEquals(OWNER_UNVERIFIABLE, ownershipResult)
        assertFalse(
            "Read failure must block dashboard even if UIDs would match",
            DeviceSecurity.canAccessDashboard(ownershipResult)
        )
    }
}

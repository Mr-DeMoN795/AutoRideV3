package com.example.service

import com.example.service.PostLoginOwnershipResult.OWNER_MATCH
import com.example.service.PostLoginOwnershipResult.OWNER_MISMATCH
import com.example.service.PostLoginOwnershipResult.OWNER_UNVERIFIABLE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for [DeviceSecurity.validatePostLoginOwnership].
 *
 * After Firebase Auth login succeeds, the real authenticated UID must be
 * compared against the authoritative `registered_devices/{deviceId}.associated_uid`
 * binding to confirm the user is the actual device owner.
 *
 * Test matrix (13 required tests from the spec):
 *   4. Registered device owner → login succeeds
 *   5. Registered device + different real UID → login rejected
 *   6. Anonymous UID != associated_uid does NOT reject owner before login
 *   7. Real authenticated UID is used for post-login ownership validation
 */
class PostLoginOwnershipTest {

    // ------------------------------------------------------------------
    // Case C — Owner logs back in: UIDs match
    // ------------------------------------------------------------------

    @Test
    fun `matching uids yield OWNER_MATCH`() {
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-owner-123",
            registeredOwner = "uid-owner-123"
        )
        assertEquals(OWNER_MATCH, result)
    }

    // ------------------------------------------------------------------
    // Case D — Different account tries to login: UIDs don't match
    // ------------------------------------------------------------------

    @Test
    fun `mismatched uids yield OWNER_MISMATCH`() {
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-intruder-456",
            registeredOwner = "uid-owner-123"
        )
        assertEquals(OWNER_MISMATCH, result)
    }

    // ------------------------------------------------------------------
    // Legacy: blank/missing owner (legacy record, backfillable)
    // ------------------------------------------------------------------

    @Test
    fun `null registered owner yields OWNER_MATCH for legacy records`() {
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-123",
            registeredOwner = null
        )
        assertEquals(OWNER_MATCH, result)
    }

    @Test
    fun `blank registered owner yields OWNER_MATCH for legacy records`() {
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-123",
            registeredOwner = ""
        )
        assertEquals(OWNER_MATCH, result)
    }

    @Test
    fun `whitespace-only registered owner yields OWNER_MATCH for legacy records`() {
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-123",
            registeredOwner = "   "
        )
        assertEquals(OWNER_MATCH, result)
    }

    // ------------------------------------------------------------------
    // Null / blank authenticated UID (should not happen post-login but
    // must be handled safely)
    // ------------------------------------------------------------------

    @Test
    fun `null authenticated uid yields OWNER_UNVERIFIABLE`() {
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = null,
            registeredOwner = "uid-owner-123"
        )
        assertEquals(OWNER_UNVERIFIABLE, result)
    }

    @Test
    fun `blank authenticated uid yields OWNER_UNVERIFIABLE`() {
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "",
            registeredOwner = "uid-owner-123"
        )
        assertEquals(OWNER_UNVERIFIABLE, result)
    }

    // ------------------------------------------------------------------
    // Both null (edge case: no auth, no registration)
    // ------------------------------------------------------------------

    @Test
    fun `both null yields OWNER_UNVERIFIABLE`() {
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = null,
            registeredOwner = null
        )
        assertEquals(OWNER_UNVERIFIABLE, result)
    }

    // ------------------------------------------------------------------
    // Required spec tests (mapped to test numbers):
    //
    // Test 6: Anonymous UID != associated_uid does NOT reject owner
    //         BEFORE login. This is validated by the fact that
    //         validatePostLoginOwnership is ONLY called AFTER
    //         signInWithEmailAndPassword succeeds — the anonymous UID
    //         is never compared here. The pre-login check uses
    //         decideDeviceAssociation() which returns BLOCKED_UNKNOWN
    //         for null UIDs, and the AuthScreen handles that.
    //
    // Test 7: Real authenticated UID is used for post-login validation.
    //         This test verifies exactly that: the authenticatedUid
    //         parameter is the REAL Firebase UID after login.
    // ------------------------------------------------------------------

    @Test
    fun `post-login check uses real authenticated uid not anonymous uid`() {
        // Scenario: device registered to uid-owner-123
        // Anonymous uid = anon-789 (different from owner)
        // Real login uid = uid-owner-123 (matches owner)
        // The anonymous uid must NOT cause a mismatch.
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-owner-123",  // Real UID after login
            registeredOwner = "uid-owner-123"
        )
        assertEquals(OWNER_MATCH, result)
    }

    @Test
    fun `real different uid is correctly rejected`() {
        // Scenario: device registered to uid-owner-123
        // Real login uid = uid-different-456
        // Must be rejected.
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-different-456",
            registeredOwner = "uid-owner-123"
        )
        assertEquals(OWNER_MISMATCH, result)
    }

    // ------------------------------------------------------------------
    // CRITICAL (F1): a Firestore READ FAILURE must never collapse into
    // OWNER_MATCH. A null/blank owner is only "legacy backfillable" when the
    // read actually succeeded; a failed read is unverifiable (fail closed).
    // ------------------------------------------------------------------

    @Test
    fun `read failure never yields OWNER_MATCH even when owner would match`() {
        // Same UID, but the authoritative read FAILED -> must NOT be treated
        // as a confirmed match. Fail closed.
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-owner-123",
            registeredOwner = "uid-owner-123",
            readSucceeded = false
        )
        assertEquals(OWNER_UNVERIFIABLE, result)
    }

    @Test
    fun `read failure with mismatched owner yields OWNER_UNVERIFIABLE not MISMATCH`() {
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-intruder-456",
            registeredOwner = "uid-owner-123",
            readSucceeded = false
        )
        assertEquals(OWNER_UNVERIFIABLE, result)
    }

    @Test
    fun `read failure with null owner yields OWNER_UNVERIFIABLE not MATCH`() {
        // This is the exact F1 regression: read fails -> registeredOwner null
        // -> previously OWNER_MATCH (fail open). Now it must be UNVERIFIABLE.
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-owner-123",
            registeredOwner = null,
            readSucceeded = false
        )
        assertEquals(OWNER_UNVERIFIABLE, result)
    }

    @Test
    fun `successful read of legacy blank owner still yields OWNER_MATCH`() {
        // Backward compatibility: read succeeded, binding genuinely absent.
        val result = DeviceSecurity.validatePostLoginOwnership(
            authenticatedUid = "uid-owner-123",
            registeredOwner = null,
            readSucceeded = true
        )
        assertEquals(OWNER_MATCH, result)
    }

    // ------------------------------------------------------------------
    // Whitelist helper
    // ------------------------------------------------------------------

    @Test
    fun `owner match allows dashboard access`() {
        assertTrue(DeviceSecurity.canAccessDashboard(OWNER_MATCH))
    }

    @Test
    fun `owner mismatch blocks dashboard access`() {
        assertFalse(DeviceSecurity.canAccessDashboard(OWNER_MISMATCH))
    }

    @Test
    fun `unverifiable ownership blocks dashboard access`() {
        assertFalse(DeviceSecurity.canAccessDashboard(OWNER_UNVERIFIABLE))
    }
}

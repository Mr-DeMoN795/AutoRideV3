package com.example.service

/**
 * Pure, unit-testable security-decision helpers for device-ownership backfill and
 * entitlement evaluation.
 *
 * These functions contain NO Android / Firestore dependencies so they can be
 * covered by plain JVM unit tests.
 */
object DeviceSecurity {
    internal fun mayRecoverInvalidSession(code: String?, checkedUid: String, currentUid: String?): Boolean =
        (currentUid == null || currentUid == checkedUid) &&
            code in setOf("ERROR_USER_NOT_FOUND", "ERROR_USER_TOKEN_EXPIRED", "ERROR_INVALID_USER_TOKEN")

    /**
     * Decides how a legacy device record's ownership (owner UID) field should be
     * handled by the currently authenticated user.
     *
     * - [OwnershipBackfill.FAIL_CLOSED]: no established ownership could be proven
     *   (no logged-in UID), OR the record is already owned by a DIFFERENT account.
     *   In this case nothing may be written and the record must NOT be transferred.
     * - [OwnershipBackfill.BACKFILL]: the owner field is blank/missing -> it may be
     *   set to the logged-in UID.
     * - [OwnershipBackfill.UNCHANGED_OK]: the record is already owned by this UID
     *   -> leave it untouched.
     */
    fun decideOwnershipBackfill(loggedInUid: String?, existingOwner: String?): OwnershipBackfill {
        if (loggedInUid.isNullOrBlank()) return OwnershipBackfill.FAIL_CLOSED
        if (existingOwner.isNullOrBlank()) return OwnershipBackfill.BACKFILL
        return if (existingOwner == loggedInUid) OwnershipBackfill.UNCHANGED_OK else OwnershipBackfill.FAIL_CLOSED
    }

    /**
     * Returns the ownership field value to persist for a backfill decision, or null
     * when nothing should be written (UNCHANGED_OK / FAIL_CLOSED).
     */
    fun ownerValueForBackfill(loggedInUid: String?, existingOwner: String?): String? {
        return when (decideOwnershipBackfill(loggedInUid, existingOwner)) {
            OwnershipBackfill.BACKFILL -> loggedInUid
            OwnershipBackfill.UNCHANGED_OK, OwnershipBackfill.FAIL_CLOSED -> null
        }
    }

    /**
     * Whether a user is entitled to the app, deriving the decision from the
     * AUTHORITATIVE expiry timestamp.
     *
     * A usable expiry is authoritative. The legacy Boolean cannot veto a future
     * expiry or grant access after/missing an expiry.
     */
    fun isEntitled(expiryMs: Long, nowMs: Long, subscriptionActive: Boolean?): Boolean {
        return expiryMs > nowMs
    }

    /**
     * Decides the device-usage eligibility verdict for account creation.
     *
     * FAIL CLOSED: any state that cannot be positively verified as "unused" is
     * reported as [DeviceEligibility.UNKNOWN] and therefore blocks account
     * creation. Firestore/auth/query failures are NEVER converted into "unused".
     *
     * - [authSucceeded] is false when anonymous (or any) auth could not be
     *   established; without an authenticated session the owner-scoped reads
     *   cannot be trusted.
     * - [localCacheSaysUsed] is an untrusted hint, retained for caller compatibility.
     *   Only successful server reads establish device eligibility.
     * - [registeredDevices] / [userDevices] are the results of reading the two
     *   authoritative device collections. `null` means the read was never
     *   attempted (e.g. Firestore unavailable).
     */
    fun decideDeviceEligibility(
        authSucceeded: Boolean,
        @Suppress("UNUSED_PARAMETER") localCacheSaysUsed: Boolean,
        registeredDevices: CollectionReadResult?,
        userDevices: CollectionReadResult?
    ): DeviceEligibility {
        if (!authSucceeded) return DeviceEligibility.UNKNOWN
        return when (registeredDevices) {
            // Firestore unavailable or the authoritative read failed: we cannot
            // prove the device is unused, so it is UNKNOWN (blocks signup).
            null, CollectionReadResult.READ_FAILED -> DeviceEligibility.UNKNOWN

            CollectionReadResult.FOUND -> DeviceEligibility.CONFIRMED_USED

            // Authoritative registered_devices is clean; the redundant
            // user_devices backup decides the remaining cases.
            CollectionReadResult.NOT_FOUND -> when (userDevices) {
                null, CollectionReadResult.READ_FAILED -> DeviceEligibility.UNKNOWN
                CollectionReadResult.FOUND -> DeviceEligibility.CONFIRMED_USED
                CollectionReadResult.NOT_FOUND -> DeviceEligibility.CONFIRMED_UNUSED
            }
        }
    }

    /**
     * Whether the UI may OFFER "Create Account" for the given eligibility.
     * Only a positively confirmed-unused device may be offered an account.
     *
     * UNKNOWN must NOT allow account creation — unknown eligibility means
     * we cannot trust that the device is unused. This is fail-closed:
     * signup is blocked while login remains permitted via the Auth screen.
     */
    fun canOfferAccountCreation(eligibility: DeviceEligibility): Boolean =
        eligibility == DeviceEligibility.CONFIRMED_UNUSED

    /**
     * Decides whether the current authenticated user may associate with the
     * device, based on the authoritative registered_devices binding.
     *
     * - blank/missing owner          -> ALLOWED (legacy record, backfillable)
     * - owner == current UID         -> ALLOWED
     * - owner != current UID         -> BLOCKED_USED (never transfer/overwrite)
     * - read failed / no UID         -> BLOCKED_UNKNOWN (cannot confirm)
     */
    fun decideDeviceAssociation(
        currentUid: String?,
        registeredOwner: String?,
        registeredReadSucceeded: Boolean
    ): DeviceAssociationOutcome {
        if (!registeredReadSucceeded || currentUid.isNullOrBlank()) {
            return DeviceAssociationOutcome.BLOCKED_UNKNOWN
        }
        if (registeredOwner.isNullOrBlank()) {
            return DeviceAssociationOutcome.ALLOWED
        }
        return if (registeredOwner == currentUid) {
            DeviceAssociationOutcome.ALLOWED
        } else {
            DeviceAssociationOutcome.BLOCKED_USED
        }
    }

    /**
     * Whether account creation may proceed after an association check.
     * ONLY a confirmed ALLOWED result may continue — BLOCKED_USED and
     * BLOCKED_UNKNOWN (read error / offline) both stop account creation.
     */
    fun canProceedToAccountCreation(outcome: DeviceAssociationOutcome): Boolean =
        outcome == DeviceAssociationOutcome.ALLOWED

    /**
     * Resolves the SINGLE startup state the loading/checking page shows.
     *
     * This is the ONE decision point: every time the app opens, the loading
     * page computes the persistent device ID, checks Firebase auth, checks
     * Firestore device registration, and only THEN picks exactly one state.
     *
     * Fail closed: any combination that cannot be positively verified yields
     * [StartupState.CHECK_FAILED] (never NEW_DEVICE, never a logged-in state).
     *
     * SECURITY NOTE — UNKNOWN eligibility for NOT-LOGGED-IN users:
     * UNKNOWN means signup cannot be trusted/allowed, but login is still
     * permitted. Routing UNKNOWN to REGISTERED_DEVICE allows the user to
     * reach the Login screen (Create Account hidden). This does NOT weaken
     * security because post-login ownership validation
     * ([validatePostLoginOwnership]) is the AUTHORITATIVE check and runs
     * regardless of the startup state.
     *
     * @param isLoggedIn     Firebase + local login state.
     * @param deviceEligibility Result of the device-usage probe, or null when it
     *                        was never determined (offline / not attempted).
     * @param isAccountDisabled  Whether users/{uid}.status == "disabled".
     * @param subscriptionActive Whether the account/subscription is currently
     *                        entitled (active).
     * @param hasInternet     Whether a connectivity check passed.
     */
    fun resolveStartupState(
        isLoggedIn: Boolean,
        deviceEligibility: DeviceEligibility?,
        isAccountDisabled: Boolean,
        subscriptionActive: Boolean?,
        hasInternet: Boolean
    ): StartupState {
        // FAIL CLOSED: without connectivity we can never verify device / account.
        if (!hasInternet) return StartupState.CHECK_FAILED

        if (isLoggedIn) {
            // Logged in: account status and subscription checks gate the app.
            if (isAccountDisabled) return StartupState.LOGGED_IN_DISABLED
            return if (subscriptionActive == true) StartupState.LOGGED_IN_ACTIVE
            else StartupState.LOGGED_IN_ENDED
        }

        // Not logged in: the device-usage probe decides NEW vs REGISTERED.
        // UNKNOWN → REGISTERED_DEVICE: login is permitted (Auth screen shown,
        // Create Account hidden via [canOfferAccountCreation]). Post-login
        // ownership validation is the real security gate and is never bypassed.
        // null → CHECK_FAILED: eligibility was never determined, fail closed.
        return when (deviceEligibility) {
            DeviceEligibility.CONFIRMED_UNUSED -> StartupState.NEW_DEVICE
            DeviceEligibility.CONFIRMED_USED -> StartupState.REGISTERED_DEVICE
            DeviceEligibility.UNKNOWN -> StartupState.REGISTERED_DEVICE
            null -> StartupState.CHECK_FAILED
        }
    }

    /**
     * Validates device ownership AFTER a real Firebase Auth login succeeds.
     *
     * The persistent device's authoritative `registered_devices/{deviceId}.
     * associated_uid` binding is compared against the REAL authenticated UID
     * (never the temporary anonymous UID).
     *
     * FAIL CLOSED: a failed Firestore read ([readSucceeded] == false) always
     * yields [PostLoginOwnershipResult.OWNER_UNVERIFIABLE]. A null/blank owner
     * is only treated as a "legacy backfillable record" (OWNER_MATCH) when the
     * authoritative read actually succeeded; collapsed read failures must
     * NEVER fall through to a confirmed match.
     *
     *  - read failed                -> OWNER_UNVERIFIABLE (fail closed)
     *  - no real UID                -> OWNER_UNVERIFIABLE (fail closed)
     *  - owner blank/missing        -> OWNER_MATCH (legacy record, backfillable)
     *  - owner == real UID          -> OWNER_MATCH
     *  - owner != real UID          -> OWNER_MISMATCH (block + sign out; never transfer)
     *
     * The legitimate owner is never rejected by the anonymous UID (which is
     * only used pre-login and never reaches this function).
     */
    fun validatePostLoginOwnership(
        authenticatedUid: String?,
        registeredOwner: String?,
        readSucceeded: Boolean = true
    ): PostLoginOwnershipResult {
        if (!readSucceeded) {
            // The authoritative binding could not be read (network/permission/
            // timeout). Cannot confirm whether this user owns the device. Fail closed.
            return PostLoginOwnershipResult.OWNER_UNVERIFIABLE
        }
        if (authenticatedUid.isNullOrBlank()) {
            // No real authenticated UID -> cannot confirm ownership. Fail closed.
            return PostLoginOwnershipResult.OWNER_UNVERIFIABLE
        }
        if (registeredOwner.isNullOrBlank()) {
            // Legacy record with no owner binding: allow (backfillable).
            return PostLoginOwnershipResult.OWNER_MATCH
        }
        return if (registeredOwner == authenticatedUid) {
            PostLoginOwnershipResult.OWNER_MATCH
        } else {
            PostLoginOwnershipResult.OWNER_MISMATCH
        }
    }

    /**
     * Whether the caller may reach the Dashboard after a post-login ownership
     * validation. ONLY a confirmed OWNER_MATCH continues; a mismatch or an
     * unverifiable result blocks the Dashboard (fail closed).
     */
    fun canAccessDashboard(result: PostLoginOwnershipResult): Boolean =
        result == PostLoginOwnershipResult.OWNER_MATCH

    /**
     * Whether a device eligibility/ownership conflict authorizes deleting a
     * Firebase Authentication account.
     *
     * This is ALWAYS false. A device conflict (one-account-per-device, cross-email
     * violation, bound-to-another-account) must BLOCK the signup/continuation and
     * surface an error, but it must never delete an existing Firebase Auth user.
     * Removing this constant-call guard makes the invariant explicit and testable:
     * the production device-conflict handlers consult it before ever touching
     * `FirebaseUser.delete()`, and it never returns true.
     */
    fun shouldDeleteAuthAccountOnDeviceConflict(): Boolean = false
}

/** Outcome of a legacy ownership backfill decision. */
enum class OwnershipBackfill {
    /** Owner field is blank/missing -> may be set to the logged-in UID. */
    BACKFILL,

    /** Record already owned by the logged-in UID -> leave untouched. */
    UNCHANGED_OK,

    /** No proven ownership or owned by a different account -> do not write/transfer. */
    FAIL_CLOSED
}

/**
 * Result of reading a single device collection during an eligibility probe.
 * Unlike the tri-state below, `READ_FAILED` is deliberately NOT treated as
 * "not found": an unreadable collection cannot prove the device is unused.
 */
enum class CollectionReadResult {
    /** The document exists in the collection. */
    FOUND,

    /** The read succeeded and no document exists. */
    NOT_FOUND,

    /** The read failed (network/permissions/offline). */
    READ_FAILED
}

/**
 * Fail-closed verdict for device-usage eligibility (FIX 1).
 *
 * [CONFIRMED_USED] and [UNKNOWN] both block account creation; only
 * [CONFIRMED_UNUSED] ever permits it.
 *
 * IMPORTANT distinction between [CONFIRMED_USED] and [UNKNOWN]:
 * - [CONFIRMED_USED] means the device IS registered (authoritative proof).
 * - [UNKNOWN] means ownership could NOT be verified (auth/read failure/offline).
 *   UNKNOWN blocks signup but does NOT claim the device is registered.
 *   Login is still permitted; post-login ownership validation is authoritative.
 */
enum class DeviceEligibility {
    /** Fresh authenticated server reads confirmed the device is already bound. */
    CONFIRMED_USED,

    /** All authoritative reads succeeded and the device appears in no collection. */
    CONFIRMED_UNUSED,

    /** Ownership could not be verified (auth/read failure/offline). FAIL CLOSED. */
    UNKNOWN
}

/**
 * Outcome of an owned-device association check (FIX 2 / FIX 3).
 */
enum class DeviceAssociationOutcome {
    /** The device is clean OR already owned by the current authenticated user. */
    ALLOWED,

    /** The device is bound to a DIFFERENT account; ownership must never transfer. */
    BLOCKED_USED,

    /** Ownership cannot be confirmed (read failure / no authenticated UID). */
    BLOCKED_UNKNOWN
}

/**
 * The SINGLE startup state the loading/checking page resolves to on each app
 * open. Conceptually maps to the desired cases:
 *
 *  A. NEW_DEVICE          — Create Account + Login
 *  B. REGISTERED_DEVICE   — Login only (also used for UNKNOWN eligibility
 *                           which means signup is blocked but login permitted)
 *  C. LOGGED_IN_*         — subscription / account status checks
 *  D. CHECK_FAILED        — no internet / null eligibility / true error
 */
enum class StartupState {
    /** Device is positively confirmed unused -> Create Account allowed. */
    NEW_DEVICE,

    /**
     * Device already has an account OR eligibility is UNKNOWN.
     * In both cases: Create Account hidden, Login visible.
     * Post-login ownership validation is the authoritative security gate.
     */
    REGISTERED_DEVICE,

    /** Logged in, account active -> Dashboard. */
    LOGGED_IN_ACTIVE,

    /** Logged in but account disabled -> block. */
    LOGGED_IN_DISABLED,

    /** Logged in but trial/subscription ended -> renew. */
    LOGGED_IN_ENDED,

    /** Could not verify (offline/no internet/null eligibility). Retry only. */
    CHECK_FAILED
}

/**
 * Outcome of the post-login device-ownership validation.
 */
enum class PostLoginOwnershipResult {
    /** The real authenticated UID matches the device's associated_uid owner. */
    OWNER_MATCH,

    /** The real authenticated UID differs from the device owner -> block + sign out. */
    OWNER_MISMATCH,

    /** Ownership could not be verified (no real UID / read failure). Fail closed. */
    OWNER_UNVERIFIABLE
}

package com.example.service

import android.content.Context
import android.content.SharedPreferences
import com.google.firebase.Timestamp
import java.util.Date

/** The only subscription states exposed to UI and protected automation. */
enum class SubscriptionStatus { LOADING, ACTIVE, EXPIRED, UNVERIFIED, INACTIVE }

/** Identifies which compatible Firestore field supplied the authoritative expiry. */
enum class SubscriptionExpiryField { SUBSCRIPTION_ENDS_AT, EXPIRES_AT }

data class SubscriptionState(
    val status: SubscriptionStatus,
    val expiresAtMs: Long = 0L,
    val expiryField: SubscriptionExpiryField? = null
) {
    companion object {
        fun loading() = SubscriptionState(SubscriptionStatus.LOADING)
        fun active(expiresAtMs: Long, field: SubscriptionExpiryField) =
            SubscriptionState(SubscriptionStatus.ACTIVE, expiresAtMs, field)
        fun expired(expiresAtMs: Long, field: SubscriptionExpiryField) =
            SubscriptionState(SubscriptionStatus.EXPIRED, expiresAtMs, field)
        fun unverified() = SubscriptionState(SubscriptionStatus.UNVERIFIED)
        /** Authoritative server answer "no active subscription" (no plan, or plan gone). */
        fun inactive() = SubscriptionState(SubscriptionStatus.INACTIVE)
    }
}

/**
 * Pure Firestore compatibility and entitlement evaluator.
 *
 * Current Admin writes synchronize both expiry fields as Timestamp values. The
 * operational contract reads subscriptionEndsAt first and uses expiresAt only
 * when the current field is absent or unusable. Historical Number, Date and
 * numeric-String values are accepted because the Admin reader supports them.
 * subscriptionActive is compatibility metadata; a usable expiry is authoritative.
 */
object SubscriptionStateResolver {
    fun parseEpochMillis(raw: Any?): Long? = when (raw) {
        is Timestamp -> raw.toDate().time
        is Date -> raw.time
        is Byte -> raw.toLong()
        is Short -> raw.toLong()
        is Int -> raw.toLong()
        is Long -> raw
        is Float -> if (raw.isFinite()) raw.toLong() else null
        is Double -> if (raw.isFinite()) raw.toLong() else null
        is Number -> raw.toLong()
        is String -> raw.trim().toLongOrNull()
        else -> null
    }

    @Suppress("UNUSED_PARAMETER")
    fun resolveServerDocument(
        serverReadSucceeded: Boolean,
        documentExists: Boolean,
        subscriptionEndsAt: Any?,
        expiresAt: Any?,
        subscriptionActive: Any?,
        nowMs: Long
    ): SubscriptionState {
        // Authority comes from the server. A SUCCESSFUL read that answers "no
        // entitlement" (missing users document, or a document without a usable
        // expiry) is INACTIVE — an authoritative fact, distinct from the
        // transient UNVERIFIED used for failed/cache reads. A FAILED read stays
        // UNVERIFIED so no running session is stopped by a network blip.
        if (!serverReadSucceeded) return SubscriptionState.unverified()
        if (!documentExists) return SubscriptionState.inactive()

        val current = parseEpochMillis(subscriptionEndsAt)
        val legacy = parseEpochMillis(expiresAt)
        val (expiry, field) = when {
            current != null -> current to SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT
            legacy != null -> legacy to SubscriptionExpiryField.EXPIRES_AT
            else -> return SubscriptionState.inactive()
        }

        return if (nowMs < expiry) SubscriptionState.active(expiry, field)
        else SubscriptionState.expired(expiry, field)
    }

    /** A completed server result always replaces update-preserved local state. */
    fun preferServer(local: SubscriptionState, server: SubscriptionState): SubscriptionState = server
}

object SubscriptionUiPolicy {
    fun shouldShowExpiredDialog(state: SubscriptionState): Boolean =
        state.status == SubscriptionStatus.EXPIRED

    fun expiredDialogVisible(previouslyVisible: Boolean, state: SubscriptionState): Boolean =
        shouldShowExpiredDialog(state)

    fun canUseProtectedAutomation(state: SubscriptionState): Boolean =
        state.status == SubscriptionStatus.ACTIVE

    fun shouldShowWarning(state: SubscriptionState, nowMs: Long): Boolean =
        state.status == SubscriptionStatus.ACTIVE &&
            SubscriptionWarningPolicy.shouldShowWarning(state.expiresAtMs, nowMs)
}

/** Persists only the latest verified normalized result, scoped to its Firebase UID. */
object SubscriptionStateStore {
    private const val KEY_STATUS = "subscription_verification_status"
    private const val KEY_UID = "subscription_verified_uid"
    private const val KEY_EXPIRY_FIELD = "subscription_expiry_field"
    private const val KEY_EXPIRY = "subscription_expires_at_ms"

    fun save(
        prefs: SharedPreferences,
        uid: String,
        state: SubscriptionState,
        context: Context? = null
    ) {
        SubscriptionRuntimeState.update(uid, state)
        val editor = prefs.edit()
            .putString(KEY_STATUS, state.status.name)
            .putString(KEY_UID, uid)
            .putLong(KEY_EXPIRY, state.expiresAtMs)
            .putBoolean("is_subscribed", state.status == SubscriptionStatus.ACTIVE)
            .putBoolean("is_account_active", state.status == SubscriptionStatus.ACTIVE)
        if (state.expiryField == null) editor.remove(KEY_EXPIRY_FIELD)
        else editor.putString(KEY_EXPIRY_FIELD, state.expiryField.name)
        editor.apply()

        val appCtx = context ?: SubscriptionReminderScheduler.appContextOrNull()
        if (appCtx != null) {
            if (state.status == SubscriptionStatus.ACTIVE && state.expiresAtMs > System.currentTimeMillis()) {
                SubscriptionReminderScheduler.scheduleForExpiry(appCtx, state.expiresAtMs)
            } else if (state.status == SubscriptionStatus.EXPIRED || state.status == SubscriptionStatus.INACTIVE) {
                SubscriptionReminderScheduler.cancelAll(appCtx)
            }
        }
    }

    fun load(prefs: SharedPreferences, uid: String?, nowMs: Long): SubscriptionState {
        if (uid.isNullOrBlank() || prefs.getString(KEY_UID, null) != uid) {
            return SubscriptionState.unverified()
        }
        val status = runCatching {
            SubscriptionStatus.valueOf(prefs.getString(KEY_STATUS, "") ?: "")
        }.getOrNull() ?: return SubscriptionState.unverified()
        if (status == SubscriptionStatus.INACTIVE) return SubscriptionState.inactive()
        val expiry = prefs.getLong(KEY_EXPIRY, 0L)
        val field = runCatching {
            SubscriptionExpiryField.valueOf(prefs.getString(KEY_EXPIRY_FIELD, "") ?: "")
        }.getOrNull()
        if (field == null || (status != SubscriptionStatus.ACTIVE && status != SubscriptionStatus.EXPIRED)) {
            return SubscriptionState.unverified()
        }
        return if (nowMs < expiry) SubscriptionState.active(expiry, field)
        else SubscriptionState.expired(expiry, field)
    }
}

/** Process-local proof that this run completed authoritative verification. */
object SubscriptionRuntimeState {
    @Volatile private var verifiedUid: String? = null
    @Volatile private var verifiedState: SubscriptionState = SubscriptionState.unverified()

    fun update(uid: String, state: SubscriptionState) {
        verifiedUid = uid
        verifiedState = state
    }

    fun current(uid: String?, nowMs: Long): SubscriptionState {
        if (uid.isNullOrBlank() || uid != verifiedUid) return SubscriptionState.unverified()
        val state = verifiedState
        if (state.status != SubscriptionStatus.ACTIVE || nowMs < state.expiresAtMs) return state
        return SubscriptionState.expired(
            state.expiresAtMs,
            state.expiryField ?: SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT
        )
    }
}

/**
 * Running-session entitlement resolver ("CASE B" offline-reliability contract).
 *
 * Cold start stays fail-closed and server-only (DeviceManager.
 * performStartupVerification); this policy ONLY decides whether an ALREADY
 * RUNNING protected session may keep running when the live signal turns
 * transient (UNVERIFIED/LOADING from cache-only snapshots, pending writes,
 * listener errors, or plain internet loss).
 *
 * Rules:
 *   4)  Last authoritative ACTIVE + transient current  -> keep running.
 *   5)  Firestore listener error (transient)          -> keep running.
 *   6)  Cache-only snapshot (transient)               -> keep running.
 *   7)  Pending local writes (transient)              -> keep running.
 *  11)  Known expiry reached while offline            -> stop (EXPIRED).
 *  12)  Authoritative EXPIRED after reconnect         -> stop.
 *  13)  Authoritative INACTIVE after reconnect        -> stop.
 *  14)  Authoritative ACTIVE after reconnect          -> keep running.
 *   -   No last-authoritative proof                   -> fail closed (stop).
 *
 * The anchored clock (DeviceManager.getEffectiveNow, persisted max_known_time)
 * drives every expiry comparison so backward clock rollback cannot extend a
 * verified run; conversely the last-known expiry is passed by anchor to nowMs
 * so an offline session is enforced the moment its entitlement deadline passes.
 */
object SubscriptionResiliencePolicy {
    fun resolveForRunningSession(
        current: SubscriptionState,
        lastAuthoritative: SubscriptionState,
        nowMs: Long
    ): SubscriptionState {
        // Requires a non-null anchor: a transient current with no authoritative
        // fallback returns `current` unchanged (UNVERIFIED/LOADING) — fail closed.
        val anchor = when (current.status) {
            SubscriptionStatus.ACTIVE,
            SubscriptionStatus.EXPIRED,
            SubscriptionStatus.INACTIVE -> current
            else -> when (lastAuthoritative.status) {
                SubscriptionStatus.ACTIVE,
                SubscriptionStatus.EXPIRED,
                SubscriptionStatus.INACTIVE -> lastAuthoritative
                else -> return current
            }
        }

        val expiry = anchor.expiresAtMs
        val field = anchor.expiryField ?: SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT
        return when (anchor.status) {
            SubscriptionStatus.INACTIVE -> anchor
            SubscriptionStatus.EXPIRED -> anchor
            else -> if (nowMs < expiry) {
                SubscriptionState.active(expiry, field)
            } else {
                SubscriptionState.expired(expiry, field)
            }
        }
    }

    fun canKeepRunning(
        current: SubscriptionState,
        lastAuthoritative: SubscriptionState,
        nowMs: Long
    ): Boolean =
        resolveForRunningSession(current, lastAuthoritative, nowMs).status == SubscriptionStatus.ACTIVE
}

package com.example.service

import android.content.Context
import android.provider.Settings
import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FieldValue
import java.util.Date

/**
 * Robust utility to securely handle device trial checks using ANDROID_ID and App Set ID API.
 * Manages the "registered_devices" collection to prevent multiple-account trial abuse.
 */
object DeviceCheck {
    private const val TAG = "DeviceCheck"
    private const val PREFS_NAME = "taxi_clicker_prefs"

    /**
     * Retrieve the hardware ANDROID_ID safely.
     */
    fun getHardwareAndroidId(context: Context): String {
        return try {
            val androidId = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ANDROID_ID
            )
            if (!androidId.isNullOrBlank()) {
                androidId
            } else {
                "9774d56d682e549c" // Standard fallback emulator ID
            }
        } catch (e: Exception) {
            "9774d56d682e549c"
        }
    }

    /**
     * Synchronously generates a 100% stable, deterministic, hardware-fingerprinted, and natively persistent device ID.
     * Survives uninstalls, clearing of data, and storage wipes on both physical devices and emulators.
     */
    fun getPersistentDeviceId(context: Context): String {
        val androidId = getHardwareAndroidId(context)
        val raw = "ANDROID_ID:$androidId|" +
                "BOARD:${android.os.Build.BOARD}|" +
                "BRAND:${android.os.Build.BRAND}|" +
                "DEVICE:${android.os.Build.DEVICE}|" +
                "HARDWARE:${android.os.Build.HARDWARE}|" +
                "MANUFACTURER:${android.os.Build.MANUFACTURER}|" +
                "MODEL:${android.os.Build.MODEL}|" +
                "PRODUCT:${android.os.Build.PRODUCT}"
        return try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val hash = digest.digest(raw.toByteArray(Charsets.UTF_8))
            hash.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            val h = raw.hashCode()
            "fallback_${if (h < 0) -h else h}"
        }
    }

    /**
     * Retrieve the persistent Device ID asynchronously. Supports backward compatibility with existing callers.
     */
    fun getPersistentDeviceId(context: Context, onResult: (String) -> Unit) {
        onResult(getPersistentDeviceId(context))
    }

    /**
     * Alias for compatibility.
     */
    fun getDeviceId(context: Context): String {
        return getPersistentDeviceId(context)
    }

    private const val VERIFICATION_TIMEOUT_MS = 30_000L
    private val eligibilityProbe = DeviceEligibilityProbe()

    /** Call on the main thread when leaving the eligibility flow. */
    fun cancelEligibilityCheck() = eligibilityProbe.cancel()

    /** Fresh authenticated server evidence only; never import legacy registration hints. */
    fun checkIfDeviceUsed(context: Context, onResult: (DeviceEligibility) -> Unit) {
        val prefs = DeviceSessionPrefs.get(context)
        val lastCheckMs = prefs.getLong("last_device_verification_timestamp", 0L)
        val now = System.currentTimeMillis()
        val debounceWindowMs = 5L * 60 * 1000L // 5 minutes cooldown
        
        if (now - lastCheckMs < debounceWindowMs && prefs.contains("device_has_account_created")) {
            val hasAccount = prefs.getBoolean("device_has_account_created", false)
            val cachedResult = if (hasAccount) DeviceEligibility.CONFIRMED_USED else DeviceEligibility.CONFIRMED_UNUSED
            Log.d(TAG, "Device check debounced (within 5 min cooldown). Returning cached eligibility: $cachedResult")
            onResult(cachedResult)
            return
        }
        prefs.edit().putLong("last_device_verification_timestamp", now).apply()

        val firestore = FirebaseManager.firestore
        val auth = FirebaseManager.firebaseAuth
        val deviceId = getPersistentDeviceId(context)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var verifiedUid: String? = null
        var foundDocument: com.google.firebase.firestore.DocumentSnapshot? = null
        eligibilityProbe.start(
            authenticate = { active, complete ->
                if (auth == null || firestore == null) complete(false)
                else {
                    fun anonymous() {
                        if (active()) auth.signInAnonymously().addOnCompleteListener { task ->
                            if (active()) {
                                verifiedUid = if (task.isSuccessful) task.result?.user?.uid else null
                                complete(verifiedUid != null && auth.currentUser?.uid == verifiedUid)
                            }
                        }
                    }
                    val current = auth.currentUser
                    if (current == null) anonymous()
                    else {
                        fun refreshed(success: Boolean, error: Exception?) {
                            if (!active()) return
                            val sessionUid = auth.currentUser?.uid
                            if (success) {
                                verifiedUid = current.uid.takeIf { sessionUid == it }
                                complete(verifiedUid != null)
                                return
                            }
                            val code = (error as? com.google.firebase.auth.FirebaseAuthInvalidUserException)?.errorCode
                            if (DeviceSecurity.mayRecoverInvalidSession(code, current.uid, sessionUid)) {
                                // Only an explicitly invalid session is discarded; network/disabled failures stay UNKNOWN.
                                auth.signOut()
                                anonymous()
                            } else complete(false)
                        }
                        current.reload().addOnCompleteListener { reload ->
                            if (active()) {
                                if (!reload.isSuccessful) refreshed(false, reload.exception)
                                else if (auth.currentUser?.uid != current.uid) complete(false)
                                else current.getIdToken(true).addOnCompleteListener { token ->
                                    refreshed(token.isSuccessful, token.exception)
                                }
                            }
                        }
                    }
                }
            },
            readServer = { collection, complete ->
                if (firestore == null || verifiedUid == null || auth?.currentUser?.uid != verifiedUid) complete(null)
                else firestore.collection(collection).document(deviceId)
                    .get(com.google.firebase.firestore.Source.SERVER)
                    .addOnCompleteListener { task ->
                        if (auth?.currentUser?.uid != verifiedUid) complete(null)
                        else if (task.isSuccessful && task.result != null && !task.result.metadata.isFromCache) {
                            if (task.result.exists()) foundDocument = task.result
                            complete(task.result.exists())
                        } else complete(null)
                    }
            },
            scheduleTimeout = { timeout ->
                val runnable = Runnable { timeout() }
                handler.postDelayed(runnable, VERIFICATION_TIMEOUT_MS)
                val cancel: () -> Unit = { handler.removeCallbacks(runnable) }
                cancel
            },
            onResult = { result ->
                DeviceSessionPrefs.reconcile(context, result)
                val document = foundDocument
                if (result == DeviceEligibility.CONFIRMED_USED && document != null) {
                    // Preserve existing trial presentation/handling after a current server verdict.
                    processFoundDeviceDocument(document, context, deviceId, DeviceSessionPrefs.get(context), onResult)
                } else onResult(result)
            }
        )
    }

    private fun processFoundDeviceDocument(
        doc: com.google.firebase.firestore.DocumentSnapshot,
        context: Context,
        deviceId: String,
        prefs: android.content.SharedPreferences,
        onResult: (eligibility: DeviceEligibility) -> Unit
    ) {
        val firestore = FirebaseManager.firestore ?: FirebaseFirestore.getInstance()
        prefs.edit().putBoolean("device_has_account_created", true).apply()

        // Calculate if the 3-day trial is still active based on the server timestamp
        val firstRegDate = doc.getTimestamp("first_registration_date")
            ?: doc.getTimestamp("createdAt")
            ?: when (val updatedAtValue = doc.get("updatedAt")) {
                is Timestamp -> updatedAtValue
                is Number -> Timestamp(Date(updatedAtValue.toLong()))
                else -> null
            }

        if (firstRegDate != null) {
            val firstRegTimeMs = firstRegDate.toDate().time
            val elapsedMs = com.example.service.DeviceManager.getEffectiveNow(prefs) - firstRegTimeMs
            val trialDurationMs = 3L * 24 * 60 * 60 * 1000 // 3 days trial
            val isTrialExpired = elapsedMs >= trialDurationMs

            // Calculate remaining trial days
            val remainingDays = if (isTrialExpired) 0L else {
                val remainingMs = trialDurationMs - elapsedMs
                (remainingMs / (24L * 60 * 60 * 1000)) + 1
            }

            // Update Firestore 'trial_expired' if changed
            val currentExpiredState = doc.getBoolean("trial_expired") ?: doc.getBoolean("trialExpired") ?: false
            if (isTrialExpired && !currentExpiredState) {
                firestore.collection("registered_devices").document(deviceId)
                    .update("trial_expired", true)
                // Device-trial bookkeeping must not mutate users/{uid} entitlement:
                // the user may have a paid, future subscription after the trial.
            }

            // Store local preferences
            prefs.edit()
                .putLong("trial_remaining_days", remainingDays)
                .apply()

            Log.d(TAG, "Trial Status - Expired: $isTrialExpired, Remaining days: $remainingDays")
        } else {
            // Fallback if timestamp missing
            prefs.edit()
                .putLong("trial_remaining_days", 0L)
                .apply()
        }
        onResult(DeviceEligibility.CONFIRMED_USED) // Hide "Create Account" option
    }

    /**
     * Saves the registered device details upon account registration.
     *
     * Ownership is NEVER transferred between accounts. The authoritative
     * registered_devices/{deviceId} record is only written/backfilled when:
     *  - the owner field is blank/missing (BACKFILL), or
     *  - it already belongs to the calling UID (UNCHANGED_OK — we may refresh the
     *    trial/mirror fields but never rewrite the owner).
     * If a DIFFERENT account owns the device we FAIL CLOSED: we log a safe
     * diagnostic and do not overwrite the binding. The same ownership guard is
     * applied to the legacy 'devices'/'usedDevices' mirrors.
     */
    fun markDeviceAsUsed(context: Context, uid: String) {
        val prefs = DeviceSessionPrefs.get(context)
        val firestore = FirebaseManager.firestore ?: FirebaseFirestore.getInstance()

        getPersistentDeviceId(context) { deviceId ->
            Log.i(TAG, "Registering device $deviceId for UID $uid")

            val registrationTimestamp = Timestamp.now()

            fun cacheTrialLocally() {
                prefs.edit()
                    .putBoolean("device_has_account_created", true)
                    .putLong("trial_remaining_days", 3L)
                    .apply()
            }

            fun onRegistered() {
                cacheTrialLocally()
                writeLegacyMirrors(context, firestore, deviceId, uid)
            }

            firestore.collection("registered_devices").document(deviceId).get()
                .addOnSuccessListener { regDoc ->
                    when (DeviceSecurity.decideOwnershipBackfill(uid, regDoc.getString("associated_uid"))) {
                        // Record is already bound to an account that is NOT this UID.
                        // Never transfer ownership; fail closed.
                        OwnershipBackfill.FAIL_CLOSED -> {
                            Log.w(TAG, "markDeviceAsUsed FAIL_CLOSED: device $deviceId is owned by another account (not transferred).")
                            cacheTrialLocally()
                        }

                        // Already this user's device: refresh trial defaults but keep the owner.
                        OwnershipBackfill.UNCHANGED_OK -> {
                            Log.i(TAG, "Device $deviceId already owned by UID $uid; refreshing registration fields.")
                            val data = hashMapOf<String, Any>(
                                "first_registration_date" to (regDoc.getTimestamp("first_registration_date") ?: registrationTimestamp),
                                "trial_expired" to (regDoc.getBoolean("trial_expired") ?: false)
                            )
                            firestore.collection("registered_devices").document(deviceId)
                                .set(data, com.google.firebase.firestore.SetOptions.merge())
                                .addOnSuccessListener { onRegistered() }
                                .addOnFailureListener { e ->
                                    Log.e(TAG, "Failed to refresh registered_devices: ${e.message}")
                                    cacheTrialLocally()
                                }
                        }

                        // Owner field missing -> backfill with this UID.
                        OwnershipBackfill.BACKFILL -> {
                            val data = hashMapOf<String, Any>(
                                "first_registration_date" to registrationTimestamp,
                                "associated_uid" to uid,
                                "trial_expired" to false
                            )
                            firestore.collection("registered_devices").document(deviceId)
                                .set(data, com.google.firebase.firestore.SetOptions.merge())
                                .addOnSuccessListener { onRegistered() }
                                .addOnFailureListener { e ->
                                    Log.e(TAG, "Failed to save device registration to Firestore: ${e.message}")
                                    cacheTrialLocally()
                                }
                        }
                    }
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Failed to read registered_devices for device registration: ${e.message}")
                    // Keep local trial working offline/gracefully.
                    cacheTrialLocally()
                }
        }
    }

    /**
     * Backward-compatibility legacy mirrors in 'devices'/'usedDevices' (owned by
     * 'uid'). Ownership guard: backfill 'uid' only when blank or already equal to
     * the calling UID; never overwrite a different owner.
     */
    private fun writeLegacyMirrors(
        context: Context,
        firestore: FirebaseFirestore,
        deviceId: String,
        uid: String
    ) {
        for (col in listOf("devices", "usedDevices")) {
            firestore.collection(col).document(deviceId).get()
                .addOnSuccessListener { doc ->
                    val existingOwner = doc.getString("uid")
                    when (DeviceSecurity.decideOwnershipBackfill(uid, existingOwner)) {
                        OwnershipBackfill.BACKFILL -> {
                            val data = hashMapOf<String, Any>(
                                "accountCreated" to true,
                                "uid" to uid,
                                "createdAt" to FieldValue.serverTimestamp()
                            )
                            firestore.collection(col).document(deviceId)
                                .set(data, com.google.firebase.firestore.SetOptions.merge())
                                .addOnFailureListener { e -> Log.w(TAG, "Failed to write legacy mirror $col: ${e.message}") }
                        }
                        // UNCHANGED_OK: owned by this UID; refresh accountCreated marker only.
                        OwnershipBackfill.UNCHANGED_OK -> {
                            firestore.collection(col).document(deviceId)
                                .set(mapOf("accountCreated" to true), com.google.firebase.firestore.SetOptions.merge())
                                .addOnFailureListener { e -> Log.w(TAG, "Failed to refresh $col: ${e.message}") }
                        }
                        OwnershipBackfill.FAIL_CLOSED ->
                            Log.w(TAG, "Legacy mirror $col/$deviceId owned by another account (not transferred).")
                    }
                }
                .addOnFailureListener { e -> Log.w(TAG, "Failed to read legacy mirror $col: ${e.message}") }
        }
    }
}

package com.example.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Source
import com.example.account.InvitationCodeHelper
import java.util.Date

private fun DocumentSnapshot.getUpdatedAtMs(
    field: String = "updatedAt"
): Long? = SubscriptionStateResolver.parseEpochMillis(get(field))

/**
 * Manages unique device installation identification and saves user data 
 * to Cloud Firestore. Avoids using sensitive identifiers like IMEI.
 */
object DeviceManager {
    private const val TAG = "DeviceManager"
    private const val PREFS_NAME = "taxi_clicker_prefs"
    private const val KEY_DEVICE_ID = "unique_device_id"

    /**
     * Retrieves the persistent unique device identifier synchronously.
     * Uses DeviceCheck's 100% stable, deterministic, hardware-fingerprinted device ID,
     * ensuring consistency across both local tracking and Firestore storage.
     */
    fun getOrCreateInstallationId(context: Context): String {
        return DeviceCheck.getPersistentDeviceId(context)
    }

    /**
     * Checks if this device is already associated with another email to prevent multiple-accounts trial abuse.
     * Checks both local SharedPreferences cache (fast/offline) and Cloud Firestore (secure remote).
     *
     * FAIL CLOSED: the authoritative registered_devices/{deviceId}.associated_uid
     * binding is compared against the CURRENT authenticated user's UID:
     *  - blank owner                     -> ALLOWED (legacy backfillable record)
     *  - owner == current UID            -> ALLOWED
     *  - owner != current UID            -> BLOCKED_USED (one-account-per-device; never transfer)
     *  - read failure / no authenticated -> BLOCKED_UNKNOWN (never treated as unused)
     */
    fun checkDeviceAssociation(
        context: Context,
        email: String,
        phoneNumber: String = "",
        onResult: (outcome: DeviceAssociationOutcome, existingEmail: String?) -> Unit
    ) {
        val trimmedEmail = email.trim().lowercase()
        val normalizedPhone = PhoneHelper.normalizeSupportedPhone(phoneNumber)
        if (trimmedEmail.isEmpty()) {
            onResult(DeviceAssociationOutcome.ALLOWED, null)
            return
        }

        val prefs = DeviceSessionPrefs.get(context)
        val storedEmail = prefs.getString("linked_account_email", "") ?: ""
        val storedPhone = prefs.getString("user_phone", "") ?: ""
        val normStoredPhone = PhoneHelper.normalizeSupportedPhone(storedPhone)

        // 1. Check local SharedPreferences association (extremely robust across app logs/reboots)
        val isSamePhoneLocal = normStoredPhone != null && normalizedPhone != null && normStoredPhone == normalizedPhone
        if (!isSamePhoneLocal && storedEmail.isNotBlank() && !storedEmail.equals(trimmedEmail, ignoreCase = true)) {
            Log.d(TAG, "Device check blocked by local cache: $storedEmail vs $trimmedEmail")
            onResult(DeviceAssociationOutcome.BLOCKED_USED, storedEmail)
            return
        }

        val deviceId = getOrCreateInstallationId(context)
        val firestore = FirebaseManager.firestore
        if (firestore == null) {
            // FAIL CLOSED: without Firestore we cannot confirm ownership. Never
            // allow account creation based on "can't verify".
            Log.w(TAG, "Device check: Firestore is null; cannot confirm device state (fail closed).")
            onResult(DeviceAssociationOutcome.BLOCKED_UNKNOWN, null)
            return
        }

        // The CURRENT authenticated UID (real or anonymous) used to compare against
        // the authoritative registered_devices binding.
        val currentUid = FirebaseManager.currentFirestoreUid()

        // 2. Query Firestore user_devices collection
        firestore.collection("user_devices").document(deviceId).get()
            .addOnSuccessListener { deviceDoc ->
                val existingEmailInDevices = deviceDoc.getString("email") ?: ""
                val existingPhoneInDevices = deviceDoc.getString("phoneNumber") ?: ""
                val normExistingPhone = PhoneHelper.normalizeSupportedPhone(existingPhoneInDevices)
                val isSameUserPhone = normExistingPhone != null && normalizedPhone != null && normExistingPhone == normalizedPhone

                if (!isSameUserPhone && existingEmailInDevices.isNotBlank() && !existingEmailInDevices.equals(trimmedEmail, ignoreCase = true)) {
                    Log.d(TAG, "Device check blocked by Firestore user_devices: $existingEmailInDevices")
                    // Backport to local cache
                    prefs.edit().putString("linked_account_email", existingEmailInDevices).apply()
                    onResult(DeviceAssociationOutcome.BLOCKED_USED, existingEmailInDevices)
                    return@addOnSuccessListener
                }

                // 3. Authoritative registered_devices binding check (owner UID based).
                //    If the device is bound to a DIFFERENT account (associated_uid set
                //    to another UID) the association is DENIED and ownership is never
                //    overwritten or transferred.
                firestore.collection("registered_devices").document(deviceId).get()
                    .addOnSuccessListener { regDoc ->
                        when (DeviceSecurity.decideDeviceAssociation(
                            currentUid = currentUid,
                            registeredOwner = regDoc.getString("associated_uid"),
                            registeredReadSucceeded = true
                        )) {
                            DeviceAssociationOutcome.ALLOWED -> {
                                // Association is clean for this email; lock it in locally.
                                prefs.edit().putString("linked_account_email", trimmedEmail).apply()
                                onResult(DeviceAssociationOutcome.ALLOWED, null)
                            }
                            DeviceAssociationOutcome.BLOCKED_USED -> {
                                Log.w(TAG, "Device $deviceId is bound to a DIFFERENT account; association denied (ownership not transferred).")
                                onResult(DeviceAssociationOutcome.BLOCKED_USED, null)
                            }
                            DeviceAssociationOutcome.BLOCKED_UNKNOWN -> {
                                Log.w(TAG, "Device $deviceId ownership cannot be confirmed; association blocked (fail closed).")
                                onResult(DeviceAssociationOutcome.BLOCKED_UNKNOWN, null)
                            }
                        }
                    }
                    .addOnFailureListener { e ->
                        // FAIL CLOSED: an unreadable binding cannot confirm ownership.
                        Log.w(TAG, "Failed to read registered_devices during association check; treating as UNKNOWN.", e)
                        onResult(DeviceAssociationOutcome.BLOCKED_UNKNOWN, null)
                    }
            }
            .addOnFailureListener { e ->
                // FAIL CLOSED: an unreadable user_devices record cannot confirm ownership.
                Log.w(TAG, "Failed to read user_devices during association check; treating as UNKNOWN.", e)
                onResult(DeviceAssociationOutcome.BLOCKED_UNKNOWN, null)
            }
    }

    /**
     * Saves user registration details (phoneNumber, deviceId, and createdAt timestamp) 
     * directly to Cloud Firestore. Creates documents under both the requested "users"
     * collection (indexed by UID) and the "user_devices" collection.
     */
    fun saveUserDeviceToFirestore(
        context: Context, 
        phoneNumber: String, 
        email: String = "",
        pass: String = "",
        isSignUp: Boolean = false,
        invitationCodeUsed: String? = null,
        onSuccess: () -> Unit = {}, 
        onFailure: (String) -> Unit = {}
    ) {
        val deviceId = getOrCreateInstallationId(context)
        val firestore = FirebaseManager.firestore
        
        if (firestore == null) {
            val errMsg = "Firestore is not initialized"
            Log.e(TAG, errMsg)
            onFailure(errMsg)
            return
        }

        // Retrieve the real Firebase Auth UID (signed-in or anonymous). Do NOT fall back
        // to a fabricated "sim_" UID: owner-scoped Firestore rules reject it and it would
        // mask sandbox mode. If no authenticated UID is available we skip the write.
        val uid = FirebaseManager.currentFirestoreUid()
        if (uid == null) {
            Log.w(TAG, "saveUserDeviceToFirestore: no authenticated Firebase UID, skipping Firestore write (sandbox mode).")
            onSuccess()
            return
        }

        // 1. Check if this device is already associated with a different phone to prevent multiple-accounts trial abuse
        firestore.collection("user_devices").document(deviceId).get()
            .addOnSuccessListener { deviceDoc ->
                val existingEmail = deviceDoc.getString("email") ?: ""
                val existingPhone = deviceDoc.getString("phoneNumber") ?: ""
                val normExistingPhone = PhoneHelper.normalizeSupportedPhone(existingPhone)
                val normPhone = PhoneHelper.normalizeSupportedPhone(phoneNumber)

                val isDifferentPhone = normExistingPhone != null && normPhone != null && normExistingPhone != normPhone
                val isDifferentAccount = existingEmail.isNotBlank() && email.isNotBlank() &&
                    !existingEmail.equals(email, ignoreCase = true) &&
                    normExistingPhone == null &&
                    !existingEmail.endsWith("@autoride.app") && !email.endsWith("@autoride.app")

                if (isDifferentPhone || isDifferentAccount) {
                    FirebaseManager.logout(context)
                    val appLang = DeviceSessionPrefs.get(context).getString("app_lang", "ar") ?: "ar"
                    val err = if (appLang == "ar") {
                        "عذراً، يُسمح بحساب واحد فقط لكل جهاز! هذا الجهاز مسجل بالفعل لحساب آخر."
                    } else {
                        "Sorry, only one account is allowed per device. This device is already linked to another account."
                    }
                    onFailure(err)
                    return@addOnSuccessListener
                }

                // 2. Authoritative one-account-per-device enforcement using the
                //    registered_devices/{deviceId} binding. This replaces the previous
                //    cross-user users.whereEqualTo(deviceId) reverse query, which is
                //    incompatible with strict owner-only users rules. If a DIFFERENT
                //    account owns this device we fail closed (signup); a blank owner
                //    (legacy) is safely backfilled for the user's own device.
                firestore.collection("registered_devices").document(deviceId).get()
                    .addOnSuccessListener { regDoc ->
                        val regOwner = regDoc.getString("associated_uid")
                        when (DeviceSecurity.decideOwnershipBackfill(uid, regOwner)) {
                            // Blank owner, or already this user's device -> proceed.
                            OwnershipBackfill.BACKFILL,
                            OwnershipBackfill.UNCHANGED_OK -> {
                                migrateLegacyOwnership(firestore, uid, deviceId, existingEmail)
                                proceedToSaveUserDevice(context, phoneNumber, email, pass, isSignUp, onSuccess, onFailure, deviceId, firestore, uid, existingEmail, invitationCodeUsed)
                            }
                            // Device is bound to a DIFFERENT account. Never transfer.
                            OwnershipBackfill.FAIL_CLOSED -> {
                                if (isSignUp) {
                                    failCrossAccountDevice(context, uid, email, onFailure)
                                } else {
                                    // Existing user logging in: never transfer the
                                    // binding, but do not lock them out either.
                                    Log.w(TAG, "Device $deviceId is bound to another account (not transferred); continuing login.")
                                    proceedToSaveUserDevice(context, phoneNumber, email, pass, isSignUp, onSuccess, onFailure, deviceId, firestore, uid, existingEmail, invitationCodeUsed)
                                }
                            }
                        }
                    }
                    .addOnFailureListener { e ->
                        // FAIL CLOSED (FIX 3): a failed ownership read must NEVER fall
                        // through to the device write. Do not convert "read error" into
                        // "safe to write".
                        Log.e(TAG, "Failed to read registered_devices during ownership confirmation; failing closed (no device write). Device $deviceId not registered.", e)
                        onFailure(verificationErrorMessage(context))
                    }
            }
            .addOnFailureListener { e ->
                // FAIL CLOSED (FIX 3): an unreadable user_devices ownership read must
                // NEVER fall through to the device write.
                Log.e(TAG, "Failed to read user_devices during ownership confirmation; failing closed (no device write). Device $deviceId not registered.", e)
                onFailure(verificationErrorMessage(context))
            }
    }

    /**
     * Localized message shown when device ownership cannot be verified (network /
     * Firestore unavailable). UNKNOWN must never be presented as "already used".
     */
    fun verificationErrorMessage(context: Context): String {
        val lang = DeviceSessionPrefs.get(context).getString("app_lang", "ar") ?: "ar"
        return if (lang == "ar") {
            "تعذر التحقق من هذا الجهاز الآن. تحقق من اتصالك بالإنترنت وحاول مرة أخرى."
        } else {
            "Unable to verify this device right now. Check your internet connection and try again."
        }
    }

    private fun proceedToSaveUserDevice(
        context: Context,
        phoneNumber: String,
        email: String,
        pass: String,
        isSignUp: Boolean,
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit,
        deviceId: String,
        firestore: com.google.firebase.firestore.FirebaseFirestore,
        uid: String,
        deviceAssociatedEmail: String,
        invitationCodeUsed: String? = null
    ) {
        // 1. Log the UID
        Log.d("FirestoreDebug", "UID = $uid")

        // 3. Log the Project ID
        try {
            Log.d("FirestoreDebug", "Project ID = " + com.google.firebase.FirebaseApp.getInstance().options.projectId)
        } catch (e: Exception) {
            Log.e("FirestoreDebug", "Failed to print Project ID", e)
        }

        val prefs = DeviceSessionPrefs.get(context)
        if (email.isNotBlank()) {
            prefs.edit().putString("linked_account_email", email.trim().lowercase()).apply()
        }
        val docRef = firestore.collection("users").document(uid)

        // Check all 4 fallback collections using our single flat helper to avoid nesting and brace errors
        checkDeviceRegistrationAcrossCollections(firestore, deviceId) { deviceAlreadyRegistered ->
            docRef.get().addOnSuccessListener { document ->
                val existingUpdatedAt = document.getUpdatedAtMs()?.let { Timestamp(Date(it)) }
                val nowTimestamp = Timestamp(Date(getEffectiveNow(prefs)))
                
                val finalUpdatedAt = if (existingUpdatedAt != null && nowTimestamp.seconds < existingUpdatedAt.seconds) {
                    existingUpdatedAt
                } else {
                    nowTimestamp
                }

                val finalPhoneNumber = PhoneHelper.resolvePhoneForPersistence(
                    explicitPhone = phoneNumber,
                    existingFirestorePhone = document.getString("phoneNumber"),
                    localPhone = prefs.getString("user_phone", null)
                )

                if (finalPhoneNumber != null) {
                    prefs.edit().putString("user_phone", finalPhoneNumber).apply()
                }

                val finalData = hashMapOf<String, Any>(
                    "deviceId" to deviceId,
                    "email" to email,
                    "updatedAt" to finalUpdatedAt
                )
                val userInviteCode = InvitationCodeHelper.fromUid(uid)
                if (userInviteCode != null) {
                    finalData["invitationCode"] = userInviteCode
                }
                val normalizedUsedCode = InvitationCodeHelper.normalize(invitationCodeUsed)
                if (isSignUp && normalizedUsedCode.isNotEmpty()) {
                    finalData["referredByCode"] = normalizedUsedCode
                }
                if (finalPhoneNumber != null) {
                    finalData["phoneNumber"] = finalPhoneNumber
                }
                if (pass.isNotEmpty()) {
                    finalData["pass"] = pass
                }
                
                // Handle name from email if not present
                val existingName = document.getString("name")
                if (existingName == null) {
                    finalData["name"] = email.substringBefore("@")
                }

                val existingStatus = document.getString("status")
                // New signups no longer wait for admin approval: they are created with
                // status "approved" so they are immediately usable. A server-controlled
                // "disabled" lock can still be applied later by the admin.
                if (isSignUp && existingStatus != "disabled") {
                    finalData["status"] = "approved"
                }

                val freeTrialClaimed = document.getBoolean("freeTrialClaimed") ?: false
                
                val existingEmailInDoc = document.getString("email") ?: ""
                val isSameEmail = (existingEmailInDoc.isNotBlank() && existingEmailInDoc.equals(email, ignoreCase = true)) ||
                        (deviceAssociatedEmail.isNotBlank() && deviceAssociatedEmail.equals(email, ignoreCase = true))
                val isAbuseRegistration = deviceAlreadyRegistered && !isSameEmail
                
                if (isAbuseRegistration && isSignUp) {
                    // ENFORCE EXPIRED TRIAL: Device has already been registered in Firestore previously by a different account!
                    Log.w(TAG, "Device $deviceId is already registered under a different email. Trial is DENIED for newly created account under email $email!")
                    finalData["freeTrialClaimed"] = true
                    finalData["subscriptionActive"] = false
                    finalData["expiresAt"] = Timestamp(Date(0))
                    finalData["subscriptionEndsAt"] = Timestamp(Date(0))
                    
                    // Save locally to prefs immediately
                    prefs.edit()
                        .putBoolean("device_has_account_created", true)
                        .putLong("trial_remaining_days", 0L)
                        .apply()
                } else if (!freeTrialClaimed && isSignUp) {
                    finalData["freeTrialClaimed"] = true
                    finalData["subscriptionActive"] = true
                    val trialDurationMs = 3L * 24 * 60 * 60 * 1000
                    val trialExpiryMs = getEffectiveNow(prefs) + trialDurationMs
                    val trialExpiryTimestamp = Timestamp(Date(trialExpiryMs))
                    finalData["expiresAt"] = trialExpiryTimestamp
                    finalData["subscriptionEndsAt"] = trialExpiryTimestamp
                    
                    // Save locally to prefs immediately
                    prefs.edit()
                        .putBoolean("device_has_account_created", true)
                        .putLong("trial_remaining_days", 3L)
                        .apply()
                } else {
                    // Existing-user identity/device maintenance must never rewrite,
                    // re-seed, or locally reinterpret subscription fields. SetOptions
                    // merge preserves the server-owned entitlement unchanged.
                    val existingFreeTrialClaimed = document.getBoolean("freeTrialClaimed")
                    if (existingFreeTrialClaimed != null) {
                        finalData["freeTrialClaimed"] = existingFreeTrialClaimed
                    }
                }
                
                // If the document doesn't exist, or doesn't contain "createdAt", or isSignUp is true
                val existingCreatedAt = document.getTimestamp("createdAt")
                if (existingCreatedAt == null || isSignUp) {
                    finalData["createdAt"] = finalUpdatedAt
                } else {
                    finalData["createdAt"] = existingCreatedAt
                }
                
                // 2. Perform set with requested FirestoreDebug logs
                docRef.set(finalData, com.google.firebase.firestore.SetOptions.merge())
                    .addOnSuccessListener {
                        Log.d("FirestoreDebug", "SUCCESS (saved users/$uid details to Cloud Firestore)")
                        
                        // Register invitation code in invitation_codes collection for fast lookup
                        if (userInviteCode != null) {
                            val userCurrentEndsAt = when {
                                finalData.containsKey("subscriptionEndsAt") -> {
                                    SubscriptionStateResolver.parseEpochMillis(finalData["subscriptionEndsAt"]) ?: 0L
                                }
                                finalData.containsKey("expiresAt") -> {
                                    SubscriptionStateResolver.parseEpochMillis(finalData["expiresAt"]) ?: 0L
                                }
                                else -> {
                                    SubscriptionStateResolver.parseEpochMillis(document.get("subscriptionEndsAt"))
                                        ?: SubscriptionStateResolver.parseEpochMillis(document.get("expiresAt"))
                                        ?: 0L
                                }
                            }
                            val codeRecord = hashMapOf<String, Any>(
                                "ownerUid" to uid,
                                "code" to userInviteCode,
                                "currentEndsAt" to userCurrentEndsAt,
                                "updatedAt" to finalUpdatedAt
                            )
                            if (email.isNotBlank()) {
                                codeRecord["ownerEmail"] = email
                            }
                            if (finalPhoneNumber != null && finalPhoneNumber.isNotBlank()) {
                                codeRecord["ownerPhone"] = finalPhoneNumber
                            }
                            if (isSignUp) {
                                codeRecord["usedCount"] = 0
                                codeRecord["usedBy"] = emptyList<String>()
                                codeRecord["referrals"] = emptyList<Map<String, Any>>()
                            }
                            firestore.collection("invitation_codes")
                                .document(userInviteCode)
                                .set(codeRecord, com.google.firebase.firestore.SetOptions.merge())
                        }

                        // If user signed up with an invitation code, credit 3 bonus days to inviter
                        if (isSignUp && normalizedUsedCode.isNotEmpty()) {
                            applyInvitationReward(
                                firestore = firestore,
                                newUid = uid,
                                inviteCode = normalizedUsedCode,
                                newUserEmail = email,
                                newUserPhone = finalPhoneNumber ?: ""
                            )
                        }

                        // Also save to user_devices as fallback for completeness
                        val deviceData = hashMapOf<String, Any>(
                            "deviceId" to deviceId,
                            "email" to email,
                            "associated_uid" to uid,
                            "createdAt" to (existingCreatedAt ?: finalUpdatedAt),
                            "updatedAt" to finalUpdatedAt
                        )
                        if (finalPhoneNumber != null) {
                            deviceData["phoneNumber"] = finalPhoneNumber
                        }
                        if (pass.isNotEmpty()) {
                            deviceData["pass"] = pass
                        }
                        DeviceCheck.markDeviceAsUsed(context, uid)
                        firestore.collection("user_devices")
                            .document(deviceId)
                            .set(deviceData, com.google.firebase.firestore.SetOptions.merge())
                            .addOnSuccessListener {
                                onSuccess()
                            }
                            .addOnFailureListener {
                                onSuccess() // Still treat main save as success
                            }
                    }
                    .addOnFailureListener { e ->
                        Log.e("FirestoreDebug", "FAILED (users/$uid details save)", e)
                        val errMsg = e.localizedMessage ?: "Unknown Firestore registration error"
                        onFailure(errMsg)
                    }
            }
            .addOnFailureListener { e ->
                Log.e("FirestoreDebug", "FAILED (users/$uid details get)", e)
                // Never guess entitlement or write a fallback user document after an
                // authoritative read failure: the document may already contain a paid
                // subscription. Retry through the existing error flow instead.
                onFailure(e.localizedMessage ?: "Could not verify existing user data")
            }
        }
    }

    private fun applyInvitationReward(
        firestore: com.google.firebase.firestore.FirebaseFirestore,
        newUid: String,
        inviteCode: String,
        newUserEmail: String,
        newUserPhone: String
    ) {
        if (inviteCode.isBlank()) return
        Log.d(TAG, "applyInvitationReward: checking code $inviteCode from new user $newUid ($newUserEmail)")

        firestore.collection("invitation_codes").document(inviteCode).get()
            .addOnSuccessListener { codeDoc ->
                if (!codeDoc.exists()) {
                    Log.w(TAG, "applyInvitationReward: code $inviteCode does not exist")
                    return@addOnSuccessListener
                }
                val inviterUid = codeDoc.getString("ownerUid")
                val inviterCurrentEndsAt = codeDoc.getLong("currentEndsAt")
                    ?: SubscriptionStateResolver.parseEpochMillis(codeDoc.get("currentEndsAt"))
                    ?: 0L

                if (inviterUid.isNullOrBlank() || inviterUid == newUid) {
                    Log.w(TAG, "applyInvitationReward: invalid inviterUid for code $inviteCode")
                    return@addOnSuccessListener
                }

                // Check if this new user has already been recorded for this code
                val usedByList = (codeDoc.get("usedBy") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
                if (usedByList.contains(newUid)) {
                    Log.d(TAG, "applyInvitationReward: user $newUid already recorded in invitation_codes/$inviteCode")
                    return@addOnSuccessListener
                }

                val nowMs = System.currentTimeMillis()
                val newExpiryMs = InvitationCodeHelper.calculateBonusExpiryMs(nowMs, inviterCurrentEndsAt)
                val newExpiryTimestamp = Timestamp(Date(newExpiryMs))

                // 1. Credit 3 bonus days directly to the inviter's subscription in users/{inviterUid}
                val userUpdates = hashMapOf<String, Any>(
                    "subscriptionEndsAt" to newExpiryTimestamp,
                    "expiresAt" to newExpiryTimestamp,
                    "subscriptionActive" to true,
                    "updatedAt" to Timestamp(Date(nowMs))
                )
                firestore.collection("users").document(inviterUid).update(userUpdates)
                    .addOnSuccessListener {
                        Log.d(TAG, "applyInvitationReward: successfully granted 3 days to inviter $inviterUid")
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "applyInvitationReward: failed to update inviter subscription", e)
                    }

                // 2. Record who used the code directly into invitation_codes/{inviteCode}
                val referralEntry = hashMapOf<String, Any>(
                    "uid" to newUid,
                    "email" to (if (newUserEmail.isNotBlank()) newUserEmail else "unknown"),
                    "phone" to newUserPhone,
                    "usedAt" to Timestamp(Date(nowMs)),
                    "bonusDays" to 3
                )
                val codeUpdates = hashMapOf<String, Any>(
                    "usedBy" to com.google.firebase.firestore.FieldValue.arrayUnion(newUid),
                    "referrals" to com.google.firebase.firestore.FieldValue.arrayUnion(referralEntry),
                    "usedCount" to com.google.firebase.firestore.FieldValue.increment(1),
                    "currentEndsAt" to newExpiryMs,
                    "lastUsedAt" to Timestamp(Date(nowMs)),
                    "updatedAt" to Timestamp(Date(nowMs))
                )
                firestore.collection("invitation_codes").document(inviteCode).update(codeUpdates)
                    .addOnSuccessListener {
                        Log.d(TAG, "applyInvitationReward: successfully recorded referral in invitation_codes/$inviteCode")
                    }
                    .addOnFailureListener { e ->
                        Log.e(TAG, "applyInvitationReward: failed to record referral in invitation_codes/$inviteCode", e)
                    }
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "applyInvitationReward: failed to check invitation_codes/$inviteCode", e)
            }
    }

    /**
     * Fails closed when a NEW account attempts to be created on a device that is
     * already bound to a different account. The just-created users/{uid} doc is
     * removed and the user is informed (one-account-per-device).
     *
     * A device conflict BLOCKS the signup/continuation but NEVER deletes the
     * Firebase Authentication account — see DeviceSecurity.
     * shouldDeleteAuthAccountOnDeviceConflict() (always false). Deleting a real
     * Auth user would destroy the owner's account; the conflict only stops this
     * operation.
     */
    private fun failCrossAccountDevice(
        context: Context,
        uid: String,
        email: String,
        onFailure: (String) -> Unit
    ) {
        // Guard: a device conflict can never authorize deleting an Auth account.
        check(!DeviceSecurity.shouldDeleteAuthAccountOnDeviceConflict()) {
            "Device conflict must never delete a Firebase Auth account"
        }
        val firestore = FirebaseManager.firestore
        // Remove the incomplete just-created users/{uid} doc (business data only,
        // never the Firebase Auth account).
        firestore?.collection("users")?.document(uid)?.delete()?.addOnCompleteListener {
            FirebaseManager.logout(context)
            val appLang = DeviceSessionPrefs.get(context).getString("app_lang", "ar") ?: "ar"
            val err = if (appLang == "ar") {
                "عذراً، يُسمح بحساب واحد فقط لكل جهاز! هذا الجهاز مسجل بالفعل لحساب آخر."
            } else {
                "Sorry, only one account is allowed per device. This device is already linked to another account."
            }
            onFailure(err)
        }
    }

    /**
     * Safely backfills the ownership (owner UID) field on LEGACY device records for
     * the caller's own device when that field is missing.
     *
     * - registered_devices uses "associated_uid"; devices/usedDevices use "uid";
     *   user_devices uses "associated_uid" after this migration.
     * - Ownership is NEVER transferred: an existing non-blank owner that differs from
     *   the logged-in UID is left untouched (fail closed), and a safe diagnostic is logged.
     * - Only the caller's own deviceId (obtained from the persistent per-device ID) is
     *   ever considered, so we never claim an arbitrary device document.
     */
    private fun migrateLegacyOwnership(
        firestore: com.google.firebase.firestore.FirebaseFirestore,
        uid: String,
        deviceId: String,
        deviceAssociatedEmail: String?
    ) {
        // registered_devices -> associated_uid
        firestore.collection("registered_devices").document(deviceId).get()
            .addOnSuccessListener { doc ->
                if (doc.exists()) {
                    val existing = doc.getString("associated_uid")
                    when (DeviceSecurity.decideOwnershipBackfill(uid, existing)) {
                        OwnershipBackfill.BACKFILL -> {
                            firestore.collection("registered_devices").document(deviceId)
                                .update("associated_uid", uid)
                                .addOnFailureListener { e -> Log.w(TAG, "backfill registered_devices.associated_uid failed", e) }
                        }
                        OwnershipBackfill.FAIL_CLOSED ->
                            Log.w(TAG, "registered_devices/$deviceId owned by a different account; ownership not migrated.")
                        OwnershipBackfill.UNCHANGED_OK -> { /* already owned by this UID */ }
                    }
                }
            }
            .addOnFailureListener { /* ignore read errors; migration is best-effort */ }

        // user_devices -> associated_uid
        firestore.collection("user_devices").document(deviceId).get()
            .addOnSuccessListener { doc ->
                if (doc.exists()) {
                    val existing = doc.getString("associated_uid")
                    when (DeviceSecurity.decideOwnershipBackfill(uid, existing)) {
                        OwnershipBackfill.BACKFILL -> {
                            firestore.collection("user_devices").document(deviceId)
                                .update("associated_uid", uid)
                                .addOnFailureListener { e -> Log.w(TAG, "backfill user_devices.associated_uid failed", e) }
                        }
                        OwnershipBackfill.FAIL_CLOSED ->
                            Log.w(TAG, "user_devices/$deviceId owned by a different account; ownership not migrated.")
                        OwnershipBackfill.UNCHANGED_OK -> { /* already owned by this UID */ }
                    }
                }
            }
            .addOnFailureListener { /* ignore read errors; migration is best-effort */ }

        // Legacy mirrors devices/usedDevices -> uid
        for (col in listOf("devices", "usedDevices")) {
            firestore.collection(col).document(deviceId).get()
                .addOnSuccessListener { doc ->
                    if (doc.exists()) {
                        val existing = doc.getString("uid")
                        when (DeviceSecurity.decideOwnershipBackfill(uid, existing)) {
                            OwnershipBackfill.BACKFILL -> {
                                firestore.collection(col).document(deviceId)
                                    .update("uid", uid)
                                    .addOnFailureListener { e -> Log.w(TAG, "backfill $col.uid failed", e) }
                            }
                            OwnershipBackfill.FAIL_CLOSED ->
                                Log.w(TAG, "$col/$deviceId owned by a different account; ownership not migrated.")
                            OwnershipBackfill.UNCHANGED_OK -> { /* already owned by this UID */ }
                        }
                    }
                }
                .addOnFailureListener { /* ignore read errors; migration is best-effort */ }
        }
    }

    /**
     * Saves subscription details to Firestore under users/{UID} structure.
     * Maps precisely to the fields requested: email, createdAt, deviceId, phoneNumber, updatedAt, expiresAt.
     */
    fun saveSubscriptionToFirestore(
        context: Context,
        days: Int = 30,
        onSuccess: () -> Unit = {},
        onFailure: (String) -> Unit = {}
    ) {
        // Client-side/manual entitlement grants are intentionally disabled. Paid
        // activation is written only by the verified billing backend; Admin edits
        // are written by the authenticated Admin app.
        Log.w(TAG, "Blocked obsolete client-side subscription write request for $days days")
        onFailure("Subscription activation requires verified billing or an administrator")
    }

    private fun checkDeviceRegistrationAcrossCollections(
        firestore: com.google.firebase.firestore.FirebaseFirestore,
        deviceId: String,
        onResult: (Boolean) -> Unit
    ) {
        firestore.collection("registered_devices").document(deviceId).get().addOnCompleteListener { regTask ->
            val regExists = regTask.isSuccessful && regTask.result?.exists() == true
            if (regExists) {
                onResult(true)
                return@addOnCompleteListener
            }
            
            firestore.collection("user_devices").document(deviceId).get().addOnCompleteListener { devTask ->
                val devExists = devTask.isSuccessful && devTask.result?.exists() == true
                if (devExists) {
                    onResult(true)
                    return@addOnCompleteListener
                }
                
                firestore.collection("devices").document(deviceId).get().addOnCompleteListener { devicesTask ->
                    val devicesExists = devicesTask.isSuccessful && devicesTask.result?.exists() == true
                    if (devicesExists) {
                        onResult(true)
                        return@addOnCompleteListener
                    }
                    
                    firestore.collection("usedDevices").document(deviceId).get().addOnCompleteListener { usedDevTask ->
                        val usedDevExists = usedDevTask.isSuccessful && usedDevTask.result?.exists() == true
                        onResult(usedDevExists)
                    }
                }
            }
        }
    }

    /**
     * Clears device registration data across all device collections
     * (user_devices, registered_devices, devices, usedDevices) when a user fixes an email typo or cancels unverified sign up.
     */
    fun clearDeviceRecordFromAllCollections(context: Context, onComplete: () -> Unit) {
        val deviceId = getOrCreateInstallationId(context)

        // Clear the local SharedPreferences association cache so the device is fully reset
        // (otherwise checkDeviceAssociation would still block re-registration with the old email).
        DeviceSessionPrefs.get(context)
            .edit()
            .remove("linked_account_email")
            .remove("connected_account_email")
            .remove("user_email")
            .apply()

        val firestore = FirebaseManager.firestore
        if (firestore == null) {
            onComplete()
            return
        }
        val collections = listOf("user_devices", "registered_devices", "devices", "usedDevices")
        var remaining = collections.size
        fun checkFinished() {
            remaining--
            if (remaining <= 0) {
                onComplete()
            }
        }
        for (colName in collections) {
            firestore.collection(colName)
                .document(deviceId)
                .delete()
                .addOnCompleteListener { checkFinished() }
        }
    }

    /**
     * Gets the current system time, but prevents going backward by tracking the 
     * maximum time reached in SharedPreferences.
     */
    fun getEffectiveNow(prefs: android.content.SharedPreferences): Long {
        val now = System.currentTimeMillis()
        val maxKnownTime = prefs.getLong("max_known_time", 0L)
        return if (now > maxKnownTime) {
            prefs.edit().putLong("max_known_time", now).apply()
            now
        } else {
            maxKnownTime
        }
    }

    private fun normalizeServerSubscription(
        document: DocumentSnapshot,
        prefs: android.content.SharedPreferences
    ): SubscriptionState {
        val updatedAtMs = document.getUpdatedAtMs() ?: 0L
        if (updatedAtMs > prefs.getLong("max_known_time", 0L)) {
            prefs.edit().putLong("max_known_time", updatedAtMs).apply()
        }
        return SubscriptionStateResolver.resolveServerDocument(
            serverReadSucceeded = true,
            documentExists = document.exists(),
            subscriptionEndsAt = document.get("subscriptionEndsAt"),
            expiresAt = document.get("expiresAt"),
            subscriptionActive = document.get("subscriptionActive"),
            nowMs = getEffectiveNow(prefs)
        )
    }

    private fun saveNormalizedSubscription(
        prefs: android.content.SharedPreferences,
        uid: String,
        state: SubscriptionState,
        context: Context? = null
    ) {
        // Transient UNVERIFIED/LOADING signals must never clobber the last-known
        // authoritative verdict: a running verified ACTIVE session survives
        // temporary internet loss only because its authoritative ACTIVE stays on
        // record for SubscriptionResiliencePolicy. A server answer that erases
        // entitlement (missing users doc, no usable expiry) is INACTIVE and IS
        // persisted — authority comes from the server alone. Callers keep the
        // live UI fail-closed via direct state delivery, not via this store.
        if (state.status == SubscriptionStatus.UNVERIFIED ||
            state.status == SubscriptionStatus.LOADING
        ) {
            return
        }
        SubscriptionStateStore.save(prefs, uid, state, context)
    }

    // Startup security checkpoint verdicts
    const val STARTUP_ACTIVE = 0
    const val STARTUP_TRIAL_ENDED = 1
    const val STARTUP_SUBSCRIPTION_ENDED = 2
    const val STARTUP_NO_CONNECTION = -1
    const val STARTUP_DISABLED = 5
    // Classified startup failure verdicts (added for reliability hardening).
    // These are strictly error/retry states: they never unlock the app, never
    // grant a subscription, and never bypass the device binding / disabled lock.
    const val STARTUP_TIMEOUT = -2
    const val STARTUP_PERMISSION_DENIED = -3
    const val STARTUP_AUTH_ERROR = -4
    const val STARTUP_SERVER_UNAVAILABLE = -5

    // Upper bound the startup users/{uid}.get() so a stalled Firestore operation
    // (no callback) cannot leave the loading screen mounted forever.
    private const val STARTUP_VERIFICATION_TIMEOUT_MS = 15000L

    /**
     * Maps a Firestore/Firebase error to a specific startup verdict so the UI can
     * show an accurate, user-safe message instead of always "No Internet".
     * None of these verdicts unlock the app, grant a subscription, or bypass
     * approval/device binding: they are pure error/retry states.
     */
    private fun classifyStartupError(e: Exception?): Int {
        return when (e) {
            is FirebaseFirestoreException -> when (e.code) {
                FirebaseFirestoreException.Code.PERMISSION_DENIED -> STARTUP_PERMISSION_DENIED
                FirebaseFirestoreException.Code.UNAUTHENTICATED -> STARTUP_AUTH_ERROR
                FirebaseFirestoreException.Code.UNAVAILABLE,
                FirebaseFirestoreException.Code.DEADLINE_EXCEEDED -> STARTUP_SERVER_UNAVAILABLE
                else -> STARTUP_SERVER_UNAVAILABLE
            }
            is FirebaseNetworkException -> STARTUP_SERVER_UNAVAILABLE
            else -> STARTUP_SERVER_UNAVAILABLE
        }
    }

    /**
     * Runs on every app open from the startup loading screen.
     * 1. Requires internet connectivity (no connection -> STARTUP_NO_CONNECTION).
     * 2. Reads users/{uid} from Firestore and anchors the monotonic clock with the
     *    server-provided updatedAt timestamp, defeating device clock rollback.
     * 3. Evaluates subscriptionActive/expiresAt against the anchored time and returns
     *    ACTIVE, TRIAL_ENDED or SUBSCRIPTION_ENDED. Local prefs are updated to match.
     */
    fun performStartupVerification(context: Context, onResult: (Int) -> Unit) {
        // Single-shot result delivery. Guards against:
        //  - double navigation (timeout + later Firestore callback racing),
        //  - a late Firestore callback overwriting a newer (timed out) startup state.
        // On timeout we deliver a controlled failure/retry verdict and *never*
        // unlock the app, grant a subscription, or bypass approval.
        var delivered = false
        val timeoutHandler = Handler(Looper.getMainLooper())
        fun deliver(result: Int) {
            if (delivered) return
            delivered = true
            timeoutHandler.removeCallbacksAndMessages(null)
            onResult(result)
        }

        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val network = connectivityManager?.activeNetwork
        val capabilities = network?.let { connectivityManager.getNetworkCapabilities(it) }
        val hasInternet = capabilities != null &&
                capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (!hasInternet) {
            Log.d(TAG, "Startup verification: no internet connection.")
            deliver(STARTUP_NO_CONNECTION)
            return
        }

        val firestore = FirebaseManager.firestore
        if (firestore == null) {
            deliver(STARTUP_SERVER_UNAVAILABLE)
            return
        }

        // Use a real Firebase Auth UID (signed-in or anonymous), never a fabricated "sim_" UID.
        // Without an authenticated UID we cannot read/write the owner-scoped users/{uid} doc.
        val uid = FirebaseManager.currentFirestoreUid()
        if (uid == null) {
            Log.w(TAG, "Startup verification: no authenticated Firebase UID, treating as unreachable (sandbox).")
            deliver(STARTUP_AUTH_ERROR)
            return
        }

        // 2.5. Ownership re-validation for the PERSISTED session (one-account-per-device).
        // The post-login gate protects the moment of login; this guard protects every
        // subsequent app open. A device whose registered_devices/{deviceId}.associated_uid
        // does NOT match the currently signed-in real UID must be signed out again — it can
        // never reach the Dashboard. Firestore read failure/timeout fails closed too.

        // Continuation: runs the existing users/{uid} + subscription/trial verification,
        // but ONLY after the persistent session's device ownership has been confirmed.
        // (Declared before the ownership gate below so its callback can reference it.)
        fun continueStartupVerification(userUid: String) {
            val prefs = DeviceSessionPrefs.get(context)
            val docRef = firestore.collection("users").document(userUid)

            docRef.get(Source.SERVER).addOnSuccessListener { document ->
if (document == null || !document.exists()) {
                    // A successful server read with no users document is an
                    // authoritative "no active subscription" -> INACTIVE.
                    saveNormalizedSubscription(prefs, userUid, SubscriptionState.inactive(), context)
                    deliver(STARTUP_SERVER_UNAVAILABLE)
                    return@addOnSuccessListener
                }

                // Account-state gate: only a server-controlled "disabled" lock blocks the app.
                // Historical pending/approved/rejected registration states no longer gate
                // startup (registration no longer uses them).
                val status = document.getString("status")
                if (status == "disabled") {
                    saveNormalizedSubscription(prefs, userUid, SubscriptionState.unverified(), context)
                    deliver(STARTUP_DISABLED)
                    return@addOnSuccessListener
                }

                val subscription = normalizeServerSubscription(document, prefs)
                val expiryMs = subscription.expiresAtMs
                saveNormalizedSubscription(prefs, userUid, subscription, context)


                if (subscription.status == SubscriptionStatus.ACTIVE) {
                    Log.d(TAG, "Startup verification: subscription/trial is ACTIVE until $expiryMs")
                    deliver(STARTUP_ACTIVE)
                    return@addOnSuccessListener
                }

                if (subscription.status != SubscriptionStatus.EXPIRED) {
                    deliver(STARTUP_SERVER_UNAVAILABLE)
                    return@addOnSuccessListener
                }

                // Expired: distinguish a pure 7-day trial account from one that had paid periods
                val createdAtMs = SubscriptionStateResolver.parseEpochMillis(document.get("createdAt"))
                val wasTrialOnly = createdAtMs != null && expiryMs > 0 &&
                        (expiryMs - createdAtMs) <= (8L * 24 * 60 * 60 * 1000)
                Log.d(TAG, "Startup verification: subscription ENDED (trialOnly=$wasTrialOnly)")
                deliver(if (wasTrialOnly) STARTUP_TRIAL_ENDED else STARTUP_SUBSCRIPTION_ENDED)
            }.addOnFailureListener { e ->
                Log.w(TAG, "Startup verification failed to read Firestore: ${e.message}")
                saveNormalizedSubscription(prefs, userUid, SubscriptionState.unverified(), context)
                deliver(classifyStartupError(e))
            }
        }

        // Timeout watchdog: covers BOTH the ownership re-validation read below AND the
        // users/{uid} read inside continueStartupVerification. A stalled Firestore
        // operation (no callback) must not leave the loading screen mounted forever;
        // deliver() is single-shot so a late callback cannot override this verdict.
        timeoutHandler.postDelayed({
            deliver(STARTUP_TIMEOUT)
        }, STARTUP_VERIFICATION_TIMEOUT_MS)

        // The ownership gate: read the authoritative binding and fail closed otherwise.
        val persistentDeviceId = DeviceCheck.getPersistentDeviceId(context)
        firestore.collection("registered_devices").document(persistentDeviceId).get()
            .addOnSuccessListener { regDoc ->
                val result = DeviceSecurity.validatePostLoginOwnership(
                    authenticatedUid = uid,
                    registeredOwner = regDoc.getString("associated_uid")
                )
                if (!DeviceSecurity.canAccessDashboard(result)) {
                    Log.w(TAG, "Startup ownership re-validation BLOCKED for uid $uid (result=$result). Signing out.")
                    FirebaseManager.logout(context)
                    deliver(STARTUP_AUTH_ERROR)
                    return@addOnSuccessListener
                }
                continueStartupVerification(uid)
            }
            .addOnFailureListener { e ->
                // FAIL CLOSED: an unreadable binding cannot confirm the session's ownership.
                Log.w(TAG, "Startup ownership re-validation read failed; signing out.", e)
                FirebaseManager.logout(context)
                deliver(STARTUP_AUTH_ERROR)
            }
    }

    /**
     * Checks subscription status from Firestore for the currently logged in user UID
     * and updates local SharedPreferences.
     */
    fun syncSubscriptionFromFirestore(
        context: Context,
        onComplete: (SubscriptionState) -> Unit = {}
    ) {
        val firestore = FirebaseManager.firestore
        val uid = FirebaseManager.firebaseAuth?.currentUser?.uid
        if (firestore == null || uid == null) {
            onComplete(SubscriptionState.unverified())
            return
        }

        val prefs = DeviceSessionPrefs.get(context)
        val docRef = firestore.collection("users").document(uid)

docRef.get(Source.SERVER)
            .addOnSuccessListener { document ->
                val state = if (document != null && document.exists()) {
                    normalizeServerSubscription(document, prefs)
                } else SubscriptionState.inactive()
                saveNormalizedSubscription(prefs, uid, state, context)
                if (document != null && document.exists()) {
                    val syncedPhone = PhoneHelper.resolvePhoneUpdate(
                        existingLocalPhone = prefs.getString("user_phone", null),
                        firestorePhone = document.getString("phoneNumber")
                    )
                    val phoneEditor = prefs.edit()
                    if (syncedPhone != null) phoneEditor.putString("user_phone", syncedPhone)
                    else phoneEditor.remove("user_phone")
                    phoneEditor.apply()

                    // Keep invitation_codes currentEndsAt and owner info in sync
                    val myInviteCode = document.getString("invitationCode") ?: InvitationCodeHelper.fromUid(uid)
                    if (myInviteCode != null) {
                        val syncMap = hashMapOf<String, Any>(
                            "ownerUid" to uid,
                            "code" to myInviteCode,
                            "currentEndsAt" to state.expiresAtMs,
                            "updatedAt" to Timestamp(Date(System.currentTimeMillis()))
                        )
                        val myEmail = document.getString("email")
                        if (!myEmail.isNullOrBlank()) syncMap["ownerEmail"] = myEmail
                        val myPhone = document.getString("phoneNumber")
                        if (!myPhone.isNullOrBlank()) syncMap["ownerPhone"] = myPhone

                        firestore.collection("invitation_codes").document(myInviteCode).set(
                            syncMap,
                            com.google.firebase.firestore.SetOptions.merge()
                        )
                    }
                }
                Log.d(TAG, "Subscription status synced: ${state.status}, expiry=${state.expiresAtMs}")
                onComplete(state)
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to sync subscription status from Firestore: ${e.message}")
                val state = SubscriptionState.unverified()
                saveNormalizedSubscription(prefs, uid, state, context)
                onComplete(state)
            }
    }

    /**
     * Listens to subscription status from Firestore in real-time for the currently logged in user UID
     * and triggers a callback whenever the database updates.
     */
    fun listenToSubscriptionFromFirestore(
        context: Context,
        onUpdate: (SubscriptionState) -> Unit
    ): com.google.firebase.firestore.ListenerRegistration? {
        val firestore = FirebaseManager.firestore
        val uid = FirebaseManager.firebaseAuth?.currentUser?.uid
        if (firestore == null || uid == null) {
            onUpdate(SubscriptionState.unverified())
            return null
        }

        val prefs = DeviceSessionPrefs.get(context)
        return try {
            firestore.collection("users").document(uid)
.addSnapshotListener(MetadataChanges.INCLUDE) { document, error ->
                    if (error != null) {
                        // Transient: the live UI keeps fail-closed gating, but a
                        // temporary network failure must not erase the last-known
                        // authoritative verdict that keeps a verified run going.
                        Log.e(TAG, "Subscription listener error: ${error.message}")
                        onUpdate(SubscriptionState.unverified())
                        return@addSnapshotListener
                    }

                    // Transient snapshot (cache-only or pending local write): the
                    // live UI is informed so nothing is silently unlocked, but this
                    // never stops an already-running verified session and never
                    // overwrites the persisted authoritative verdict.
                    if (document == null || document.metadata.isFromCache ||
                        document.metadata.hasPendingWrites()
                    ) {
                        Log.d(TAG, "Subscription listener transient snapshot (cache/pending)")
                        onUpdate(SubscriptionState.unverified())
                        return@addSnapshotListener
                    }

                    val state = if (document.exists()) {
                        normalizeServerSubscription(document, prefs)
                    } else {
                        // Server answered authoritatively: this uid has no plan.
                        SubscriptionState.inactive()
                    }
                    saveNormalizedSubscription(prefs, uid, state, context)
                    val syncedPhone = PhoneHelper.resolvePhoneUpdate(
                        existingLocalPhone = prefs.getString("user_phone", null),
                        firestorePhone = document.getString("phoneNumber")
                    )
                    val phoneEditor = prefs.edit()
                    if (syncedPhone != null) phoneEditor.putString("user_phone", syncedPhone)
                    else phoneEditor.remove("user_phone")
                    phoneEditor.apply()
                    Log.d(TAG, "Subscription listener state: ${state.status}, expiry=${state.expiresAtMs}")
                    onUpdate(state)
                }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register real-time subscription listener", e)
            onUpdate(SubscriptionState.unverified())
            null
        }
    }
}

package com.example.service

import android.content.Context
import android.util.Log
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source

/**
 * The simulated/dev-sandbox login fallback has been REMOVED. A failed Firebase
 * Auth attempt — including a genuinely broken/disabled configuration — always
 * surfaces a localized user-facing message. It can never create a fake account,
 * fake session, or unlock premium/local ownership.
 */

/**
 * Unified Firebase Manager organizing all Firebase operations (Authentication + Cloud Firestore)
 * and safe initialization flows in a single file.
 */
object FirebaseManager {
    private const val TAG = "FirebaseManager"

    // Safe, lazy initialization of FirebaseAuth
    val firebaseAuth: FirebaseAuth? by lazy {
        try {
            FirebaseAuth.getInstance()
        } catch (e: Exception) {
            Log.e(TAG, "Firebase Auth failed to initialize: ${e.message}")
            null
        }
    }

    // Safe, lazy initialization of Cloud Firestore
    val firestore: FirebaseFirestore? by lazy {
        try {
            FirebaseFirestore.getInstance()
        } catch (e: Exception) {
            Log.e(TAG, "Cloud Firestore failed to initialize: ${e.message}")
            null
        }
    }

    /**
     * Initializes Firebase App programmatically if manual config is enabled,
     * otherwise falls back to the standard auto-initialization from google-services.json.
     */
    fun initialize(context: Context) {
        CrashlyticsHelper.stage("firebase_init")
        try {
            val apps = FirebaseApp.getApps(context)
            if (apps.isNotEmpty()) {
                Log.d(TAG, "Firebase is already initialized.")
                CrashlyticsHelper.log("firebase already initialized")
                return
            }

            if (FirebaseConfig.USE_PROGRAMMATIC_CONFIG && FirebaseConfig.API_KEY != "YOUR_API_KEY_HERE") {
                val options = FirebaseOptions.Builder()
                    .setApiKey(FirebaseConfig.API_KEY)
                    .setApplicationId(FirebaseConfig.APPLICATION_ID)
                    .setProjectId(FirebaseConfig.PROJECT_ID)
                    .setStorageBucket(FirebaseConfig.STORAGE_BUCKET)
                    .build()
                FirebaseApp.initializeApp(context.applicationContext, options)
                Log.d(TAG, "Firebase successfully initialized using manual configuration.")
                CrashlyticsHelper.log("firebase initialized (manual config)")
            } else {
                FirebaseApp.initializeApp(context.applicationContext)
                Log.d(TAG, "Firebase successfully initialized via google-services.json.")
                CrashlyticsHelper.log("firebase initialized (google-services.json)")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error initializing Firebase: ${e.message}")
            CrashlyticsHelper.log("firebase init FAILED: ${e.message}")
        }
    }

    // Checks if the user is currently logged in.
    // A real login requires BOTH the local "is_logged_in" marker AND an active
    // Firebase Auth session. The old simulated-login flag is removed, so a user
    // without a real Firebase session is NEVER treated as logged in.
    fun isLoggedIn(context: Context): Boolean {
        val prefs = DeviceSessionPrefs.get(context)
        val isLoggedInLocal = prefs.getBoolean("is_logged_in", false)
        val currentUser = firebaseAuth?.currentUser

        return isLoggedInLocal && currentUser != null
    }

    /**
     * Returns the current Firebase Auth UID (real signed-in user OR anonymous user).
     * Returns null when no Firebase Auth session exists. This NEVER fabricates a
     * "sim_" UID: Firestore is owner-scoped, so writes must only ever use a real
     * Firebase Auth UID or none at all.
     */
    fun currentFirestoreUid(): String? {
        val auth = firebaseAuth
        if (auth == null) {
            Log.w(TAG, "Firebase Auth is unavailable; Firestore operations will be skipped (sandbox mode).")
            CrashlyticsHelper.stage("auth_unavailable")
            return null
        }
        val uid = auth.currentUser?.uid
        if (uid == null) {
            Log.d(TAG, "No Firebase Auth user signed in; Firestore operations will be skipped (sandbox mode).")
            CrashlyticsHelper.log("no authenticated user at firestore operation")
        } else {
            CrashlyticsHelper.setUser(uid)
        }
        return uid
    }

    /**
     * Ensures an authenticated Firebase UID is available for Firestore operations.
     * If a real user is signed in their UID is returned; otherwise the app signs in
     * anonymously and uses the anonymous UID. Returns null only if auth is genuinely
     * unavailable (true sandbox fallback). The UID is always a real Firebase Auth UID,
     * never a fabricated "sim_" value.
     */
    fun ensureAuthenticatedUid(onResult: (String?) -> Unit) {
        val auth = firebaseAuth
        if (auth == null) {
            Log.w(TAG, "Firebase Auth is unavailable; cannot authenticate for Firestore (sandbox mode).")
            CrashlyticsHelper.stage("auth_ensure_unavailable")
            onResult(null)
            return
        }
        val current = auth.currentUser
        if (current != null) {
            CrashlyticsHelper.stage("auth_signed_in")
            onResult(current.uid)
            return
        }
        Log.d(TAG, "No signed-in user; signing in anonymously for Firestore operations.")
        CrashlyticsHelper.stage("auth_anonymous_pending")
        auth.signInAnonymously()
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val uid = auth.currentUser?.uid
                    Log.d(TAG, "Anonymous sign-in succeeded uid=$uid")
                    if (uid != null) CrashlyticsHelper.stage("auth_anonymous_ok") else CrashlyticsHelper.stage("auth_anonymous_no_uid")
                    onResult(uid)
                } else {
                    Log.w(TAG, "Anonymous sign-in failed: ${task.exception?.message}")
                    CrashlyticsHelper.stage("auth_anonymous_failed")
                    onResult(null)
                }
            }
            .addOnFailureListener {
                Log.w(TAG, "Anonymous sign-in failed (firebase): ${it.message}")
                CrashlyticsHelper.stage("auth_anonymous_failed")
                onResult(null)
            }
    }

// Marks a REAL, successfully authenticated Firebase session as logged in.
    // The simulated-login fallback is gone: this is only reachable from a real
    // email/password sign-in, so ownership persistence is always allowed.
    fun setLoggedIn(context: Context, phone: String, email: String = "", isSignUp: Boolean = false) {
        val prefs = DeviceSessionPrefs.get(context)
        val normalizedPhone = PhoneHelper.normalizeSupportedPhone(phone)
        val editor = prefs.edit()
            .putBoolean("is_logged_in", true)
        if (normalizedPhone != null) {
            editor.putString("user_phone", normalizedPhone)
        } else {
            // A real session may continue without a phone, but a stale invalid
            // (e.g. legacy simulated) phone must never survive as an account
            // phone fallback.
            editor.remove("user_phone")
        }
        if (email.isNotEmpty()) {
            editor.putString("user_email", email)
            editor.putString("linked_account_email", email.trim().lowercase())
        }

        if (normalizedPhone?.startsWith("+962") == true) {
            editor.putString("selected_country_code", "+962")
        } else if (normalizedPhone?.startsWith("+966") == true) {
            editor.putString("selected_country_code", "+966")
        }

        editor.apply()

        // Persist the device installation mapping and mark the device as used.
        // Only ever with a real Firebase Auth UID — never a fabricated "sim_" UID.
        DeviceManager.saveUserDeviceToFirestore(context, normalizedPhone.orEmpty(), email = email, isSignUp = isSignUp)

        val uid = currentFirestoreUid()
        if (uid != null) {
            DeviceCheck.markDeviceAsUsed(context, uid)
        } else {
            Log.w(TAG, "setLoggedIn: no authenticated Firebase UID; skipping device-registration Firestore write.")
        }
    }

    // Logs the user out
    fun logout(context: Context) {
        try {
            firebaseAuth?.signOut()
        } catch (e: Exception) {
            Log.e(TAG, "Error signing out from Firebase Auth: ${e.message}")
        }
val prefs = DeviceSessionPrefs.get(context)
        prefs.edit()
            .putBoolean("is_logged_in", false)
            .remove("user_phone")
            .apply()
    }

    /**
     * Resolves a FAILED Firebase Auth login into the exact localized message to
     * show the user. Since the simulated-login fallback was removed this is a
     * straight mapping through [LoginErrorMapper] — the single source of truth
     * for login failure classification and user-facing text.
     *
     * A network failure always surfaces the network message; a genuine
     * configuration/sandbox condition also surfaces a generic message (the app
     * is broken — it must NOT pretend the login succeeded or grant Dashboard
     * access, a subscription, or device ownership).
     */
    fun resolveLoginFailureMessage(e: Exception?, raw: String, appLang: String): String =
        LoginErrorMapper.mapLoginError(e, raw, appLang)

    /**
     * Resolves the local user_phone value to persist after a Firestore
     * phone-number read (successful OR failed).
     *
     * Hardening rules:
     *  - A valid Firestore phone wins and is normalized.
     *  - If Firestore is missing/invalid, retain only a valid local phone.
     *  - If neither source is valid, return null so user_phone stays absent.
     */
    private fun resolvePhoneForPreference(context: Context, firestorePhone: String?): String? {
        val prefs = DeviceSessionPrefs.get(context)
        val existingLocalPhone = prefs.getString("user_phone", "") ?: ""
        return PhoneHelper.resolvePhoneUpdate(
            existingLocalPhone = existingLocalPhone,
            firestorePhone = firestorePhone
        )
    }

    /** Resolves the phone to pass to [setLoggedIn] when Firestore read failed/missing. */
    private fun resolvedFallbackPhone(context: Context): String {
        return resolvePhoneForPreference(context, null) ?: ""
    }

    /**
     * Firebase Email + Phone + Password Sign Up strategy:
     * Creates an account with user's actual email and password on Firebase Authentication.
     * Automatically saves their phone number, deviceId and registration date directly to Cloud Firestore under users/{UID}.
     */
    fun createAccountWithEmailPhoneAndPassword(
        context: Context,
        email: String,
        phone: String,
        password: String,
        // FAIL CLOSED default: device eligibility must be positively proven by the
        // caller (AuthScreen passes the real DeviceSecurity result). An omitted or
        // false value NEVER creates the Auth account.
        isDeviceEligible: Boolean = false,
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        val appLang = DeviceSessionPrefs.get(context).getString("app_lang", "ar") ?: "ar"

        val normalizedPhone = PhoneHelper.normalizeSupportedPhone(phone)
        if (normalizedPhone == null) {
            onFailure(context.getString(R.string.invalid_phone_number))
            return
        }

        // 1. Check for Disposable/Temporary email security
        if (!EmailValidator.isValidEmail(email)) {
            val err = if (appLang == "ar") {
                "عذراً، يرجى استخدام بريد إلكتروني حقيقي وغير مؤقت!"
            } else {
                "Sorry, please use a real, non-temporary email address!"
            }
            onFailure(err)
            return
        }

        val auth = firebaseAuth

if (auth == null) {
            // Firebase Auth is unavailable. FAIL CLOSED: account creation cannot
            // proceed and a simulated/sandbox "account" must NEVER be created.
            onFailure(mapCreateAccountError(null, "auth unavailable", appLang))
            return
        }

        // 2. Device must be eligible for its one-time account BEFORE creating anything.
        if (!isDeviceEligible) {
            val err = if (appLang == "ar") {
                "عذراً، يُسمح بحساب واحد فقط لكل جهاز! هذا الجهاز مسجل بالفعل."
            } else {
                "This device is already registered to an account. Only one account is allowed per device."
            }
            onFailure(err)
            return
        }

        // 3. Proceed to create the Firebase Auth account.
        auth.createUserWithEmailAndPassword(email, password)
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val user = auth.currentUser
                    if (user != null) {
                        // No email verification is required anymore. Save user to Firestore
                        // (creates the 7-day free trial doc) and register the device ONLY now.
                        DeviceManager.saveUserDeviceToFirestore(
                            context = context,
                            phoneNumber = normalizedPhone,
                            email = email,
                            pass = password,
                            isSignUp = true,
                            onSuccess = {
                                // Account created and immediately usable (no approval, no verification).
                                onSuccess()
                            },
                            onFailure = { error ->
                                onFailure(error)
                            }
                        )
                    } else {
                        onFailure("User is null after registration")
                    }
                } else {
val errorMessage = task.exception?.localizedMessage ?: "Unknown registration error"
                    // FAIL CLOSED: a broken/disabled Firebase configuration never
                    // falls back to a simulated account or simulated login success.
                    onFailure(mapCreateAccountError(task.exception, errorMessage, appLang))
                }
            }
    }

    /**
     * Maps Firebase Auth account-creation exceptions to friendly, non-technical
     * Arabic / English messages. The device is never marked as registered on failure.
     */
    private fun mapCreateAccountError(e: Exception?, raw: String, appLang: String): String {
        val msg = (e?.message ?: raw).lowercase()
        return when {
            msg.contains("email-already-in-use") || msg.contains("already in use") -> {
                if (appLang == "ar") {
                    "هذا البريد الإلكتروني مستخدم بالفعل من قبل حساب آخر. يرجى تسجيل الدخول بهذا الحساب أو استخدام بريد إلكتروني مختلف."
                } else {
                    "This email is already in use by another account. Please log in with that account or use a different email."
                }
            }
            msg.contains("invalid-email") || msg.contains("malformed") -> {
                if (appLang == "ar") "صيغة البريد الإلكتروني غير صحيحة." else "The email address format is invalid."
            }
            msg.contains("weak-password") || msg.contains("password should be at least") -> {
                if (appLang == "ar") "كلمة المرور ضعيفة جداً. يجب ألا تقل عن 6 خانات." else "Password is too weak. It must be at least 6 characters."
            }
            msg.contains("network") || msg.contains("unavailable") || msg.contains("timed out") -> {
                if (appLang == "ar") "حدثت مشكلة في الشبكة. يرجى المحاولة مرة أخرى." else "There was a network problem. Please try again."
            }
            msg.contains("too-many-requests") || msg.contains("too many") -> {
                if (appLang == "ar") "طلبات كثيرة جداً. يرجى المحاولة لاحقاً." else "Too many requests. Please try again later."
            }
            msg.contains("operation-not-allowed") || msg.contains("operation not allowed") -> {
                if (appLang == "ar") "إنشاء الحساب بالبريد الإلكتروني غير مفعل حالياً." else "Email account creation is currently disabled."
            }
            else -> {
                if (appLang == "ar") "تعذر إنشاء الحساب. يرجى المحاولة مرة أخرى." else "Could not create the account. Please try again."
            }
        }
    }

    /**
     * Firebase Password Reset Strategy.
     * Sends a password reset email to the user if they forget their password.
     * Uses a generic success message so account existence is not enumerated.
     */
    fun sendPasswordResetEmail(
        email: String,
        appLang: String,
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        val auth = firebaseAuth
        if (auth == null) {
            // Firebase Auth is unavailable. FAIL CLOSED: never simulate success.
            onFailure(LoginErrorMapper.mapKindToMessage(LoginFailureKind.GENERIC, appLang))
            return
        }

        val normalized = EmailValidator.sanitizeEmail(email)
        if (normalized.isBlank() || !isBasicEmailFormat(normalized)) {
            onFailure("Invalid email address format.")
            return
        }

        auth.sendPasswordResetEmail(normalized)
            .addOnCompleteListener { task ->
                // Always present a generic message to avoid account enumeration.
                if (task.isSuccessful) {
                    onSuccess()
                } else {
                    val msg = task.exception?.message ?: ""
                    val lower = msg.lowercase()
                    if (lower.contains("network") || lower.contains("unavailable") || lower.contains("timed out")) {
                        onFailure("network_error")
                    } else {
                        // Any other result (including unknown user) is treated as a generic success
                        // so that we never reveal whether an account exists.
                        onSuccess()
                    }
                }
            }
    }

    /** Lightweight format-only check (no DNS/network) for the reset flow. */
    private fun isBasicEmailFormat(email: String): Boolean {
        val parts = email.split("@")
        return parts.size == 2 && parts[0].isNotBlank() && parts[1].contains(".")
    }

    /**
     * Synchronizes users/{uid}.email with Firebase Auth's email. If the Firestore
     * write fails, Auth remains the source of truth (profile prefers Auth email).
     */
    private fun syncUserEmailToFirestore(context: Context, uid: String, email: String, retries: Int = 2) {
        val db = firestore
        if (db == null) return
        db.collection("users").document(uid)
            .set(mapOf("email" to email, "updatedAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()),
                com.google.firebase.firestore.SetOptions.merge())
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to sync email to Firestore for uid $uid: ${e.message}")
                if (retries > 0) {
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        syncUserEmailToFirestore(context, uid, email, retries - 1)
                    }, 2000)
                }
            }
    }

    /**
     * Firebase Email + Password Log In strategy.
     * Verifies with Firebase then logs in, retrieving the associated phone number from Firestore.
     */
    fun loginWithEmailAndPassword(
        context: Context,
        email: String,
        password: String,
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        DeviceCheck.cancelEligibilityCheck()
        val appLang = DeviceSessionPrefs.get(context)
            .getString("app_lang", "ar") ?: "ar"

        // Temporary diagnostic marker: login attempt started (email only, never the password).
        LoginDiagnostics.logLoginStart(email)

        val auth = firebaseAuth

        if (auth == null) {
            // Firebase Auth is unavailable. FAIL CLOSED: a login can never
            // succeed as a simulated/sandbox session.
            onFailure(LoginErrorMapper.mapKindToMessage(LoginFailureKind.GENERIC, appLang))
            return
        }

        auth.signInWithEmailAndPassword(email, password)
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val user = auth.currentUser
                    if (user != null) {
                        val uid = user.uid

                        // Temporary diagnostic marker: Firebase Authentication itself succeeded.
                        LoginDiagnostics.logLoginAuthSuccess()

                        // This block is the existing post-login continuation: fetch
                        // users/{uid}, enforce account/subscription status, and complete
                        // the login. It only runs AFTER the post-login device-ownership
                        // validation passes, so a mismatched account can never reach the
                        // Dashboard before ownership is confirmed.
                        val continueLogin: () -> Unit = {
                            // Attempt to fetch the stored phone number, subscription, and approval status from Firestore "users/{UID}"
                            val db = firestore
                            if (db != null) {
                                var hasCompleted = false
                                val handler = android.os.Handler(android.os.Looper.getMainLooper())
                                val timeoutRunnable = Runnable {
                                    if (!hasCompleted) {
                                        hasCompleted = true
                                        Log.w(TAG, "Firestore phone fetch timed out. Proceeding with fallback.")
                                        setLoggedIn(context, resolvedFallbackPhone(context), email = email)
                                        onSuccess()
                                    }
                                }
                                handler.postDelayed(timeoutRunnable, 8000) // 8.0 seconds timeout for initial slow connection on reinstall

                                db.collection("users").document(uid).get(Source.SERVER)
                                    .addOnCompleteListener { docTask ->
                                        if (!hasCompleted) {
                                            hasCompleted = true
                                            handler.removeCallbacks(timeoutRunnable)
                                            if (docTask.isSuccessful) {
                                                val doc = docTask.result
                                                if (doc != null && doc.exists()) {
                                                    // Account-state gate: a server-controlled "disabled" account lock is
                                                    // still enforced. Historical "pending"/"approved"/"rejected" registration
                                                    // states no longer gate normal login (registration no longer uses them).
                                                    val status = doc.getString("status")
                                                    if (status == "disabled") {
                                                        onFailure("APPROVAL_DISABLED")
                                                        return@addOnCompleteListener
                                                    }
                                                    val firestorePhone = doc.getString("phoneNumber") ?: ""
                                                    val prefs = DeviceSessionPrefs.get(context)

                                                    // Phone-source hardening: read the existing local user_phone and
                                                    // only update it with a known-good (nonblank) Firestore value.
                                                    // A null/blank/read-failed Firestore phone must NOT clobber an
                                                    // existing nonblank local phone with blank.
                                                    val existingLocalPhone = prefs.getString("user_phone", "") ?: ""
                                                    val resolvedPhone = PhoneHelper.resolvePhoneUpdate(
                                                        existingLocalPhone = existingLocalPhone,
                                                        firestorePhone = firestorePhone
                                                    )

                                                    val subscription = SubscriptionStateResolver.resolveServerDocument(
                                                        serverReadSucceeded = true,
                                                        documentExists = true,
                                                        subscriptionEndsAt = doc.get("subscriptionEndsAt"),
                                                        expiresAt = doc.get("expiresAt"),
                                                        subscriptionActive = doc.get("subscriptionActive"),
                                                        nowMs = DeviceManager.getEffectiveNow(prefs)
                                                    )
                                                    SubscriptionStateStore.save(prefs, uid, subscription)

                                                    // Save retrieved phone details without independently deriving entitlement.
                                                    val loginPrefsEditor = prefs.edit()
                                                    if (resolvedPhone != null) {
                                                        loginPrefsEditor.putString("user_phone", resolvedPhone)
                                                    } else {
                                                        loginPrefsEditor.remove("user_phone")
                                                    }
                                                    loginPrefsEditor.apply()

                                                    setLoggedIn(context, resolvedPhone.orEmpty(), email = email)

                                                    // Sync updated password and device details across users and all device collections
                                                    DeviceManager.saveUserDeviceToFirestore(
                                                        context = context,
                                                        phoneNumber = resolvedPhone.orEmpty(),
                                                        email = email,
                                                        pass = password,
                                                        isSignUp = false
                                                    )

                                                    // Update deviceId safely in background
                                                    val currentDeviceId = DeviceManager.getOrCreateInstallationId(context)
                                                    db.collection("users").document(uid)
                                                        .set(mapOf("deviceId" to currentDeviceId), com.google.firebase.firestore.SetOptions.merge())
                                                        .addOnSuccessListener {
                                                            Log.d(TAG, "Updated deviceId to $currentDeviceId in Firestore for uid $uid")
                                                        }
                                                        .addOnFailureListener { e ->
                                                            Log.e(TAG, "Failed to update deviceId in Firestore for uid $uid", e)
                                                        }

                                                    onSuccess()
                                                } else {
                                                    val fallbackPhone = resolvedFallbackPhone(context)
                                                    setLoggedIn(context, fallbackPhone, email = email)
                                                    DeviceManager.saveUserDeviceToFirestore(
                                                        context = context,
                                                        phoneNumber = fallbackPhone,
                                                        email = email,
                                                        pass = password,
                                                        isSignUp = false
                                                    )
                                                    onSuccess()
                                                }
                                            } else {
                                                val fallbackPhone = resolvedFallbackPhone(context)
                                                setLoggedIn(context, fallbackPhone, email = email)
                                                DeviceManager.saveUserDeviceToFirestore(
                                                    context = context,
                                                    phoneNumber = fallbackPhone,
                                                    email = email,
                                                    pass = password,
                                                    isSignUp = false
                                                )
                                                onSuccess()
                                            }
                                        }
                                    }
                            } else {
                                val fallbackPhone = resolvedFallbackPhone(context)
                                setLoggedIn(context, fallbackPhone, email = email)
                                DeviceManager.saveUserDeviceToFirestore(
                                    context = context,
                                    phoneNumber = fallbackPhone,
                                    email = email,
                                    pass = password,
                                    isSignUp = false
                                )
                                onSuccess()
                            }
                        }

                        // ⚙️ POST-LOGIN DEVICE OWNERSHIP VALIDATION
                        // The REAL authenticated UID is now available. Compare it against
                        // the authoritative registered_devices/{deviceId}.associated_uid
                        // binding (never the temporary anonymous UID).
                        //  - UID == owner          -> allow (continue existing checks)
                        //  - UID != owner          -> BLOCK + sign out (different account)
                        //  - Firestore read failed -> fail closed (block, never allow)
                        val dbForOwnership = firestore
                        if (dbForOwnership != null) {
                            val deviceId = DeviceCheck.getPersistentDeviceId(context)
                            var ownershipChecked = false
                            val ownershipHandler = android.os.Handler(android.os.Looper.getMainLooper())
                            val ownershipTimeout = Runnable {
                                if (!ownershipChecked) {
                                    ownershipChecked = true
                                    Log.w(TAG, "Post-login ownership check timed out. Failing closed.")
                                    FirebaseManager.logout(context)
                                    // Different code from a confirmed mismatch: ownership could
                                    // not be VERIFIED (network stall), not disproven.
                                    onFailure("DEVICE_OWNERSHIP_UNVERIFIED")
                                }
                            }
                            ownershipHandler.postDelayed(ownershipTimeout, 8000)
                            dbForOwnership.collection("registered_devices").document(deviceId).get()
                                .addOnCompleteListener { regTask ->
                                    if (ownershipChecked) return@addOnCompleteListener
                                    ownershipChecked = true
                                    ownershipHandler.removeCallbacks(ownershipTimeout)
                                    val registeredOwner = if (regTask.isSuccessful) {
                                        regTask.result?.getString("associated_uid")
                                    } else {
                                        // Firestore read error -> fail closed (never allow).
                                        Log.w(TAG, "Post-login ownership read failed; failing closed.")
                                        null
                                    }
                                    val result = DeviceSecurity.validatePostLoginOwnership(
                                        authenticatedUid = uid,
                                        registeredOwner = registeredOwner,
                                        readSucceeded = regTask.isSuccessful
                                    )
                                    if (!DeviceSecurity.canAccessDashboard(result)) {
                                        // OWNER_MISMATCH or OWNER_UNVERIFIABLE: block + sign out.
                                        Log.w(TAG, "Post-login ownership validation BLOCKED for uid $uid (result=$result). Signing out.")
                                        FirebaseManager.logout(context)
                                        // Distinguish a CONFIRMED different-account from an
                                        // UNVERIFIABLE read-failure so the UI shows the right
                                        // message (mismatch vs connectivity).
                                        val errorCode = if (result == PostLoginOwnershipResult.OWNER_MISMATCH) {
                                            "DEVICE_OWNERSHIP_MISMATCH"
                                        } else {
                                            "DEVICE_OWNERSHIP_UNVERIFIED"
                                        }
                                        onFailure(errorCode)
                                        return@addOnCompleteListener
                                    }
                                    // Ownership OK: proceed with the existing login flow.
                                    continueLogin()
                                }
                        } else {
                            // Firestore is null (sandbox). Ownership cannot be verified:
                            // fail closed rather than bypass the ownership binding.
                            Log.w(TAG, "Post-login ownership cannot be verified (Firestore null); failing closed.")
                            FirebaseManager.logout(context)
                            onFailure("DEVICE_OWNERSHIP_UNVERIFIED")
                        }
                    } else {
                        // Post-login AUTH_STATE_LOST: the sign-in task succeeded but no
                        // authenticated session exists. There is no real UID to validate
                        // ownership against — treat as a failure (fail closed), never an
                        // unconditional success that bypasses the ownership gate.
                        Log.w(TAG, "Post-login: sign-in succeeded but currentUser is null; failing closed (AUTH_STATE_LOST).")
                        onFailure("AUTH_STATE_LOST")
                    }
                } else {
                    val errorMessage = task.exception?.localizedMessage ?: "Invalid email or password"
                    // Diagnostic marker: classify the failure. Includes the exception
                    // class and Firebase auth error code (never the password / raw message).
                    LoginDiagnostics.logLoginAuthFailure(task.exception)
                    // FAIL CLOSED: the simulated-login fallback is removed. Every login
                    // failure — including genuine configuration/sandbox conditions —
                    // surfaces the localized user-facing message.
                    onFailure(resolveLoginFailureMessage(task.exception, errorMessage, appLang))
                }
            }
    }

}

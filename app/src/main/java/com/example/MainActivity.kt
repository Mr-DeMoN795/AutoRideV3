package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.account.PublicAccountId
import com.example.account.InvitationCodeHelper
import com.example.service.ProductShellAccessibilityService
import com.example.service.KeepAliveService
import com.example.service.FirebaseManager
import com.example.service.DeviceManager
import com.example.service.DeviceCheck
import com.example.service.DeviceEligibility
import com.example.service.DeviceSecurity
import com.example.service.DeviceSessionPrefs
import com.example.service.CurrencyHelper
import com.example.service.SubscriptionWarningPolicy
import com.example.service.SubscriptionState
import com.example.service.SubscriptionStateStore
import com.example.service.SubscriptionStatus
import com.example.service.SubscriptionResiliencePolicy
import com.example.service.SubscriptionUiPolicy
import com.example.service.PhoneHelper
import com.example.service.PostAcceptNavigationPrefs
import com.example.service.DeviceProtectionHelper
import com.example.service.ProtectionHealthMonitor
import com.example.service.ProtectionIssue
import com.example.service.ProtectionIssueType
import com.example.service.SoundHelper
import com.example.service.TaxiApp
import com.example.service.TaxiAppPrefs
import com.example.service.AnnouncementSyncJobService
import com.example.service.NotificationHistoryStore
import com.example.service.NotificationRecord
import com.example.service.OrderNotificationHelper
import com.example.service.SubscriptionReminderScheduler
import com.example.settings.RejectSettings
import com.example.ui.AutoRideHomeScreen
import com.example.ui.AutoRideNotificationsScreen
import com.example.ui.AutoRideOptionsScreen
import com.example.ui.AutoRideProfileScreen
import com.example.ui.BlockedLocationsDraftDialog
import com.example.ui.OrderConditionSummary
import com.example.ui.ProtectionIssueDialog
import com.example.ui.ComparisonChoiceButton
import com.example.ui.VerticalScrollIndicator

import com.example.service.AppAnnouncement
import com.example.service.AppAnnouncementHelper
import com.example.service.AnnouncementDecision
import com.example.ui.AuthScreen
import com.example.ui.AutoClickerViewModel
import com.example.ui.theme.MyApplicationTheme
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

internal fun routeRunToggle(isActive: Boolean, stop: () -> Unit, start: () -> Unit) {
    if (isActive) stop() else start()
}

internal fun shouldEnsureKeepAliveForActiveSession(isActive: Boolean, keepAliveRunning: Boolean): Boolean =
    isActive && !keepAliveRunning

class MainActivity : ComponentActivity() {

    private var killSwitchListener: com.google.firebase.firestore.ListenerRegistration? = null

    private val viewModel: AutoClickerViewModel by lazy {
        ViewModelProvider(this)[AutoClickerViewModel::class.java]
    }

    override fun attachBaseContext(newBase: Context) {
        val prefs = newBase.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
        val defaultLang = if ((newBase.resources.configuration.locales.get(0)?.language ?: java.util.Locale.getDefault().language).startsWith("ar")) "ar" else "en"
        val lang = prefs.getString("app_lang", defaultLang) ?: defaultLang
        val locale = java.util.Locale(lang)
        java.util.Locale.setDefault(locale)
        val config = android.content.res.Configuration(newBase.resources.configuration)
        config.setLocale(locale)
        val context = newBase.createConfigurationContext(config)
        super.attachBaseContext(context)
    }

    override fun onDestroy() {
        killSwitchListener?.remove()
        killSwitchListener = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        com.example.settings.RejectSettings.migrateOnce(this)
        if (TamperDetection.isAppTampered(this)) {
            val intent = Intent(this, TamperedActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivity(intent)
            finish()
            return
        }
        SubscriptionReminderScheduler.registerAppContext(applicationContext)
        FirebaseManager.initialize(applicationContext)
// Dynamic remote check on startup
        RemoteKillSwitch.checkRemoteKillSwitch(this) { isDisabled ->
            if (isDisabled) {
                RemoteKillSwitch.triggerLockout(this)
            }
        }
        
        // Dynamic real-time listener
        killSwitchListener = RemoteKillSwitch.listenToKillSwitch(this) {
            RemoteKillSwitch.triggerLockout(this)
        }

        val prefs = getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)

        setContent {
            val defaultLang = if ((resources.configuration.locales.get(0)?.language ?: java.util.Locale.getDefault().language).startsWith("ar")) "ar" else "en"
            var appLanguageState by remember { mutableStateOf(prefs.getString("app_lang", defaultLang) ?: defaultLang) }
            var isLoggedInState by remember { mutableStateOf(FirebaseManager.isLoggedIn(applicationContext)) }

            // Startup Loading State and Rules Popup State
            var isStartupLoading by remember { mutableStateOf(true) }
            var showRulesPopup by remember { mutableStateOf(false) }
            var hasAcceptedRules by remember { mutableStateOf(prefs.getBoolean("rules_accepted", false)) }
            var startupNoInternet by remember { mutableStateOf(false) }
            var startupTimeout by remember { mutableStateOf(false) }
            var startupAccessDenied by remember { mutableStateOf(false) }
            var startupAuthError by remember { mutableStateOf(false) }
            var startupServerError by remember { mutableStateOf(false) }
            var startupBlockTrialEnded by remember { mutableStateOf(false) }
            var startupBlockSubEnded by remember { mutableStateOf(false) }
            var startupBlockDisabled by remember { mutableStateOf(false) }
            var startupSubscriptionState by remember { mutableStateOf(SubscriptionState.loading()) }
            var startupCheckTrigger by remember { mutableIntStateOf(0) }
            // Device-registration state resolved on the loading page. This makes the
            // EXISTING loading/checking page the ONE decision point for whether a
            // not-logged-in device is NEW / REGISTERED / UNKNOWN before any Auth
            // screen is shown. Stored so AuthScreen consumes the same result instead
            // of running a second competing device-check system.
            var startupDeviceEligibility by remember { mutableStateOf<DeviceEligibility?>(null) }
            var startupDeviceCheckUnknown by remember { mutableStateOf(false) }
            var startupDeviceCheckDone by remember { mutableStateOf(false) }

            // In-app announcement (admin message) state. Read-only from the main app.
            var showAnnouncementDialog by remember { mutableStateOf(false) }
            var currentAnnouncement by remember { mutableStateOf<AppAnnouncement?>(null) }
            var currentlyDisplayedAnnouncementId by remember { mutableStateOf<String?>(null) }

            // 🔐 Startup Security Checkpoint: while the loading screen shows, verify connectivity
            // and subscription/trial status against Firebase (server-anchored time) before
            // unlocking the app. Runs on every app open and on every Retry.
            LaunchedEffect(startupCheckTrigger, isLoggedInState) {
startupBlockTrialEnded = false
                startupBlockSubEnded = false
                startupNoInternet = false
                startupTimeout = false
                startupAccessDenied = false
                startupAuthError = false
                startupServerError = false
                startupSubscriptionState = SubscriptionState.loading()
                if (startupCheckTrigger == 0) {
                    kotlinx.coroutines.delay(1800)
                }
                if (!isLoggedInState) {
                    // Not logged in yet: the loading page runs the device-usage probe
                    // BEFORE showing the Auth screen. This is the single decision
                    // point for NEW vs REGISTERED vs UNKNOWN (CHECK_FAILED). A
                    // confirmed-unused device -> Create Account; a confirmed-used
                    // (registered) device -> Login only; UNKNOWN with connectivity
                    // keeps Login available with a verification Retry in AuthScreen.
startupDeviceCheckDone = false
                    startupDeviceEligibility = null
                    startupDeviceCheckUnknown = false
                    DeviceCheck.checkIfDeviceUsed(applicationContext) { eligibility ->
                        startupDeviceEligibility = eligibility
                        startupDeviceCheckUnknown = (eligibility == DeviceEligibility.UNKNOWN)
                        startupDeviceCheckDone = true
                        // UNKNOWN never enables signup. Connectivity failures stay
                        // on the loading retry screen; other UNKNOWN results allow Login.
                        val internet = runCatching {
                            val cm = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                            val net = cm?.activeNetwork
                            val caps = net?.let { cm.getNetworkCapabilities(it) }
                            caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        }.getOrDefault(false)
                        val state = DeviceSecurity.resolveStartupState(
                            isLoggedIn = false,
                            deviceEligibility = eligibility,
                            isAccountDisabled = false,
                            subscriptionActive = null,
                            hasInternet = internet
                        )
                        when (state) {
                            com.example.service.StartupState.CHECK_FAILED -> {
                                // Do not proceed to Auth; show the retry/error dialog.
                                startupNoInternet = !internet
                                startupServerError = internet
                            }
                            else -> {
                                isStartupLoading = false
                                if (!hasAcceptedRules) {
                                    showRulesPopup = true
                                }
                            }
                        }
                    }
                    return@LaunchedEffect
                }
val startupUid = FirebaseManager.currentFirestoreUid()
DeviceManager.performStartupVerification(applicationContext) { verdict ->
when (verdict) {
                        DeviceManager.STARTUP_ACTIVE -> {
                            startupSubscriptionState = SubscriptionStateStore.load(
                                DeviceSessionPrefs.get(applicationContext),
                                FirebaseManager.currentFirestoreUid(),
                                DeviceManager.getEffectiveNow(DeviceSessionPrefs.get(applicationContext))
                            )
                            startupBlockTrialEnded = false
                            startupBlockSubEnded = false
                            if (startupSubscriptionState.status != SubscriptionStatus.ACTIVE) {
                                startupServerError = true
                                return@performStartupVerification
                            }
isStartupLoading = false
                            if (!hasAcceptedRules) {
                                showRulesPopup = true
                            }
                        }
                        DeviceManager.STARTUP_NO_CONNECTION -> startupNoInternet = true
                        DeviceManager.STARTUP_TIMEOUT -> startupTimeout = true
                        DeviceManager.STARTUP_PERMISSION_DENIED -> startupAccessDenied = true
                        DeviceManager.STARTUP_AUTH_ERROR -> startupAuthError = true
                        DeviceManager.STARTUP_SERVER_UNAVAILABLE -> startupServerError = true
                        DeviceManager.STARTUP_TRIAL_ENDED -> {
                            startupSubscriptionState = SubscriptionStateStore.load(
                                DeviceSessionPrefs.get(applicationContext), FirebaseManager.currentFirestoreUid(),
                                DeviceManager.getEffectiveNow(DeviceSessionPrefs.get(applicationContext)))
                            startupBlockTrialEnded = false
                            isStartupLoading = false
                            if (!hasAcceptedRules) {
                                showRulesPopup = true
                            }
                        }
                        DeviceManager.STARTUP_SUBSCRIPTION_ENDED -> {
                            startupSubscriptionState = SubscriptionStateStore.load(
                                DeviceSessionPrefs.get(applicationContext), FirebaseManager.currentFirestoreUid(),
                                DeviceManager.getEffectiveNow(DeviceSessionPrefs.get(applicationContext)))
                            startupBlockSubEnded = false
                            isStartupLoading = false
                            if (!hasAcceptedRules) {
                                showRulesPopup = true
                            }
                        }
                        DeviceManager.STARTUP_DISABLED -> startupBlockDisabled = true
                        else -> { /* STARTUP_PENDING / STARTUP_REJECTED are no longer produced */ }
                    }
                }
            }

            // ⚠️ Startup error popup over the loading screen (strict mode: must retry).
            // Each offline / timeout / auth / server / access failure is shown with an
            // accurate message instead of labeling it all "No Internet". None of these
            // states grant access themselves — Retry only re-runs the startup checkpoint.
            val startupErrorTitle: String?
            val startupErrorMessage: String?
            when {
                startupNoInternet -> {
                    startupErrorTitle = if (appLanguageState == "ar") "لا يوجد اتصال بالإنترنت" else "No Internet Connection"
                    startupErrorMessage = if (appLanguageState == "ar") "الرجاء الاتصال بالإنترنت للمتابعة." else "Please connect to the internet to continue."
                }
                startupTimeout -> {
                    startupErrorTitle = if (appLanguageState == "ar") "انتهت مهلة الاتصال" else "Request Timed Out"
                    startupErrorMessage = if (appLanguageState == "ar") "استغرق الاتصال بالخادم وقتاً طويلاً. يرجى إعادة المحاولة." else "The request to the server timed out. Please try again."
                }
                startupAccessDenied -> {
                    startupErrorTitle = if (appLanguageState == "ar") "تم رفض الوصول" else "Access Denied"
                    startupErrorMessage = if (appLanguageState == "ar") "تعذر الوصول إلى بياناتك. يرجى إعادة المحاولة." else "Could not access your data. Please try again."
                }
                startupAuthError -> {
                    startupErrorTitle = if (appLanguageState == "ar") "مشكلة في الجلسة" else "Session Problem"
                    startupErrorMessage = if (appLanguageState == "ar") "تعذر تأكيد جلستك. يرجى تسجيل الدخول مرة أخرى." else "Could not confirm your session. Please sign in again."
                }
                startupServerError -> {
                    startupErrorTitle = if (appLanguageState == "ar") "الخادم غير متاح مؤقتاً" else "Server Temporarily Unavailable"
                    startupErrorMessage = if (appLanguageState == "ar") "الخادم غير متاح حالياً. يرجى المحاولة لاحقاً." else "The server is temporarily unavailable. Please try again later."
                }
                else -> {
                    startupErrorTitle = null
                    startupErrorMessage = null
                }
            }
            if (isStartupLoading && startupErrorTitle != null) {
                val errorDirection = if (appLanguageState == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides errorDirection) {
                    AlertDialog(
                        onDismissRequest = { /* Must retry — cannot proceed through an error */ },
                        title = {
                            Text(
                                text = startupErrorTitle,
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Text(
                                text = startupErrorMessage ?: "",
                                color = Color(0xFFB0B0B0)
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    startupNoInternet = false
                                    startupTimeout = false
                                    startupAccessDenied = false
                                    startupAuthError = false
                                    startupServerError = false
                                    startupCheckTrigger++
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8B6E45))
                            ) {
                                Text(
                                    text = if (appLanguageState == "ar") "إعادة المحاولة" else "Retry",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        },
                        containerColor = Color(0xFF1F1F26)
                    )
                }
            }


            // ⏳ Disabled-account status popover (server-controlled account lock).
            // Registration no longer has pending/rejected approval states; only an
            // intentional "disabled" account lock blocks the app.
            if (isStartupLoading && startupBlockDisabled) {
                val approvalDirection = if (appLanguageState == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides approvalDirection) {
                    AlertDialog(
                        onDismissRequest = { /* Must act via button - cannot bypass the disabled gate */ },
                        properties = androidx.compose.ui.window.DialogProperties(
                            dismissOnBackPress = false,
                            dismissOnClickOutside = false,
                            usePlatformDefaultWidth = false
                        ),
                        title = {
                            Text(
                                text = if (appLanguageState == "ar") "تم تعطيل الحساب" else "Account Disabled",
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Text(
                                text = if (appLanguageState == "ar") "تم تعطيل حسابك ولم يُسمح لك بدخول التطبيق." else "Your account has been disabled and you are not allowed into the application.",
                                color = Color(0xFFB0B0B0)
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    // Sign out back to the login/create-account screen
                                    FirebaseManager.logout(applicationContext)
                                    startupBlockDisabled = false
                                    isLoggedInState = false
                                    isStartupLoading = false
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8B6E45))
                            ) {
                                Text(
                                    text = if (appLanguageState == "ar") "تسجيل الخروج" else "Sign Out",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        },
                        containerColor = Color(0xFF1F1F26)
                    )
                }
            }

            // ⏳ Real-time disabled-account listener for the startup block.
            // If the admin flips a blocked account to enabled, re-run startup to open the app.
            DisposableEffect(isLoggedInState, startupBlockDisabled) {
                var approvalReg: com.google.firebase.firestore.ListenerRegistration? = null
                if (isLoggedInState && startupBlockDisabled) {
                    val uid = FirebaseManager.firebaseAuth?.currentUser?.uid
                    val db = FirebaseManager.firestore
                    if (uid != null && db != null) {
                        approvalReg = db.collection("users").document(uid).addSnapshotListener { snapshot, error ->
                            if (error != null) {
                                android.util.Log.e("DisabledCheck", "Startup disabled listen failed.", error)
                                return@addSnapshotListener
                            }
                            if (snapshot != null && snapshot.exists()) {
                                if (snapshot.getString("status") != "disabled") {
                                    startupBlockDisabled = false
                                    startupCheckTrigger++
                                }
                            }
                        }
                    }
                }
                onDispose { approvalReg?.remove() }
            }

            val context = LocalContext.current
            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

            DisposableEffect(isLoggedInState, lifecycleOwner) {
                var listenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
                var authStateListener: com.google.firebase.auth.FirebaseAuth.AuthStateListener? = null

                if (isLoggedInState) {
                    val auth = FirebaseManager.firebaseAuth
                    if (auth != null) {
                        // Monitor auth state changes to capture the real UID as soon as it initializes on app startup
                        authStateListener = com.google.firebase.auth.FirebaseAuth.AuthStateListener { firebaseAuth ->
                            val user = firebaseAuth.currentUser
                            if (user != null) {
                                listenerRegistration?.remove()
                                val uid = user.uid
                                val currentDeviceId = DeviceManager.getOrCreateInstallationId(context)
                                val db = FirebaseManager.firestore
                                if (db != null) {
                                    val docRef = db.collection("users").document(uid)
                                    listenerRegistration = docRef.addSnapshotListener { snapshot, error ->
                                        if (error != null) {
                                            android.util.Log.e("SessionCheck", "Listen failed.", error)
                                            return@addSnapshotListener
                                        }
                                        if (snapshot != null && snapshot.exists()) {
                                            val dbDeviceId = snapshot.getString("deviceId")
                                            if (dbDeviceId != null && dbDeviceId != currentDeviceId) {
                                                FirebaseManager.logout(context)
                                                isLoggedInState = false
                                                Toast.makeText(
                                                    context,
                                                    if (appLanguageState == "ar")
                                                        "تم تسجيل الخروج لأن هذا الحساب تم تسجيل الدخول إليه من جهاز آخر."
                                                    else
                                                        "You have been logged out because this account was logged in on another device.",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                                }
                            } else {
                                // No authenticated user. Fall back to anonymous-auth device check only if there is a
                                // real Firebase UID available (never a fabricated "sim_" UID). Without an authenticated
                                // UID there is nothing owner-scoped to listen to.
                                val uid = FirebaseManager.currentFirestoreUid()
                                if (uid != null) {
                                    listenerRegistration?.remove()
                                    val currentDeviceId = DeviceManager.getOrCreateInstallationId(context)
                                    val db = FirebaseManager.firestore
                                    if (db != null) {
                                        val docRef = db.collection("users").document(uid)
                                        listenerRegistration = docRef.addSnapshotListener { snapshot, error ->
                                            if (error != null) {
                                                android.util.Log.e("SessionCheck", "Listen failed.", error)
                                                return@addSnapshotListener
                                            }
                                            if (snapshot != null && snapshot.exists()) {
                                                val dbDeviceId = snapshot.getString("deviceId")
                                                if (dbDeviceId != null && dbDeviceId != currentDeviceId) {
                                                    FirebaseManager.logout(context)
                                                    isLoggedInState = false
                                                    Toast.makeText(
                                                        context,
                                                        if (appLanguageState == "ar")
                                                            "تم تسجيل الخروج لأن هذا الحساب تم تسجيل الدخول إليه من جهاز آخر."
                                                        else
                                                            "You have been logged out because this account was logged in on another device.",
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        auth.addAuthStateListener(authStateListener)
                    } else {
                        // FirebaseAuth is null (true sandbox) - nothing owner-scoped to listen to without a UID.
                        android.util.Log.w("SessionCheck", "FirebaseAuth is null; skipping session device listener (sandbox).")
                    }
                }

                // Dual-layer security check: manually check the device ID in the DB when the app is resumed
                val lifecycleObserver = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                        if (isLoggedInState) {
                            val uid = FirebaseManager.currentFirestoreUid()
                            val currentDeviceId = DeviceManager.getOrCreateInstallationId(context)
                            val db = FirebaseManager.firestore
                            if (uid != null && db != null) {
                                db.collection("users").document(uid).get()
                                    .addOnSuccessListener { snapshot ->
                                        if (snapshot != null && snapshot.exists()) {
                                            val dbDeviceId = snapshot.getString("deviceId")
                                            if (dbDeviceId != null && dbDeviceId != currentDeviceId) {
                                                FirebaseManager.logout(context)
                                                isLoggedInState = false
                                                Toast.makeText(
                                                    context,
                                                    if (appLanguageState == "ar")
                                                        "تم تسجيل الخروج لأن هذا الحساب تم تسجيل الدخول إليه من جهاز آخر."
                                                    else
                                                        "You have been logged out because this account was logged in on another device.",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
                            }
                        }
                    }
                }
                lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

                onDispose {
                    listenerRegistration?.remove()
                    if (authStateListener != null) {
                        FirebaseManager.firebaseAuth?.removeAuthStateListener(authStateListener)
                    }
                    lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
                }
            }

            // ── Realtime announcement listener (replaces one-time .get() polling) ──
            //
            // Uses addSnapshotListener on the SAME query the old performAnnouncementCheck()
            // used. The 60-second throttle is intentionally removed for the realtime path:
            // snapshots are delivered instantly by Firestore when the Admin app writes.
            // Pure decision logic lives in AppAnnouncementHelper.processSnapshotDocuments()
            // and is fully unit-tested; the listener wiring is guarded by duplicate-listener
            // prevention and is cleaned up on every dispose (logout / activity destruction).
            DisposableEffect(isLoggedInState, isStartupLoading) {
                var registration: com.google.firebase.firestore.ListenerRegistration? = null

                if (!isStartupLoading && isLoggedInState) {
                    AnnouncementSyncJobService.schedule(applicationContext)
                    val db = FirebaseManager.firestore
                    if (db != null) {
                        android.util.Log.i("Announcement", "ANNOUNCEMENT_LISTENER_STARTED")

                        registration = db.collection("app_announcements")
                            .whereEqualTo("active", true)
                            .orderBy("createdAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
                            .limit(5)
                            .addSnapshotListener { snapshot, error ->
                                if (error != null) {
                                    android.util.Log.e("Announcement", "ANNOUNCEMENT_LISTENER_ERROR", error)
                                    return@addSnapshotListener
                                }

                                val count = snapshot?.documents?.size ?: 0
                                android.util.Log.i("Announcement", "ANNOUNCEMENT_SNAPSHOT_RECEIVED count=$count")

                                if (snapshot == null || snapshot.isEmpty) return@addSnapshotListener

                                val announcements = snapshot.documents.map { doc ->
                                    AppAnnouncementHelper.fromFirestore(doc)
                                }
                                for (ann in announcements) {
                                    if (ann.active && (ann.title.isNotBlank() || ann.message.isNotBlank())) {
                                        OrderNotificationHelper.showAdminMessage(
                                            context = applicationContext,
                                            announcementId = ann.id,
                                            title = ann.title,
                                            message = ann.message
                                        )
                                    }
                                }
                                val prefs = context.getSharedPreferences(
                                    "taxi_clicker_prefs", android.content.Context.MODE_PRIVATE
                                )
                                val lastSeen = prefs.getString("last_seen_announcement_id", null)

                                val result = AppAnnouncementHelper.processSnapshotDocuments(
                                    announcements, lastSeen
                                )

                                if (result.decision == AnnouncementDecision.SHOW && result.announcement != null) {
                                    if (result.announcement.id != currentlyDisplayedAnnouncementId) {
                                        android.util.Log.i(
                                            "Announcement",
                                            "ANNOUNCEMENT_NEW id=${result.announcement.id.take(8)}"
                                        )
                                        currentlyDisplayedAnnouncementId = result.announcement.id
                                        currentAnnouncement = result.announcement
                                        showAnnouncementDialog = true
                                    }
                                }
                            }
                    }
                }

                onDispose {
                    AppAnnouncementHelper.prepareListenerRegistration(registration)
                    android.util.Log.i("Announcement", "ANNOUNCEMENT_LISTENER_REMOVED")
                }
            }

            val layoutDirection = LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                MyApplicationTheme {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        containerColor = Color(0xFF17191A) // Dark slate background matching the image
                    ) { innerPadding ->
                        if (isStartupLoading) {
                            // Loading Screen
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0xFF17191A))
                                    .padding(innerPadding),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    // Beautiful branding icon
                                    Card(
                                        shape = RoundedCornerShape(24.dp),
                                        border = BorderStroke(1.5.dp, Color(0xFFE5A823).copy(alpha = 0.5f)),
                                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1F1F26)),
                                        modifier = Modifier.size(110.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier.fillMaxSize(),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Image(
                                                painter = painterResource(id = R.drawable.img_taxi_logo),
                                                contentDescription = "Taxi Logo",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    }
                                    
                                    Spacer(modifier = Modifier.height(28.dp))
                                    
                                    Text(
                                        text = if (appLanguageState == "ar") "اوتو رايد" else "Auto Ride",
                                        color = Color.White,
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center
                                    )
                                    
                                    Spacer(modifier = Modifier.height(8.dp))
                                    
                                    Text(
                                        text = if (appLanguageState == "ar") "جاري تأمين وتهيئة النظام..." else "Securing and preparing the system...",
                                        color = Color.Gray,
                                        fontSize = 13.sp,
                                        textAlign = TextAlign.Center
                                    )
                                    
                                    Spacer(modifier = Modifier.height(36.dp))
                                    
                                    CircularProgressIndicator(
                                        color = Color(0xFFE5A823),
                                        strokeWidth = 3.dp,
                                        modifier = Modifier.size(32.dp)
                                    )
                                }
                            }
                        } else {
if (!isLoggedInState) {
                                AuthScreen(
                                    appLanguage = appLanguageState,
                                    onLanguageChanged = { newLang ->
                                        prefs.edit().putString("app_lang", newLang).apply()
                                        appLanguageState = newLang
                                    },
                                    onAuthSuccess = {
                                        isLoggedInState = true
                                    },
                                    startupDeviceEligibility = startupDeviceEligibility,
                                    startupDeviceCheckUnknown = startupDeviceCheckUnknown,
                                    startupDeviceCheckDone = startupDeviceCheckDone,
                                    modifier = Modifier.padding(innerPadding)
                                )
                            } else {
                                AutoClickerDashboard(
                                    viewModel = viewModel,
                                    appLanguage = appLanguageState,
                                    onLanguageChanged = { newLang ->
                                        prefs.edit().putString("app_lang", newLang).apply()
                                        appLanguageState = newLang
                                    },
                                    onLogout = {
                                        isLoggedInState = false
                                    },
                                    isLoggedIn = isLoggedInState,
                                    modifier = Modifier.padding(innerPadding)
                                )
                            }

                            // Rules & Conditions Popup Dialog
                            if (showRulesPopup) {
                                val dialogDirection = if (appLanguageState == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr
                                Dialog(
                                    onDismissRequest = {
                                        // Force user to make a choice, do not dismiss on click outside
                                    },
                                    properties = androidx.compose.ui.window.DialogProperties(
                                        dismissOnBackPress = false,
                                        dismissOnClickOutside = false,
                                        usePlatformDefaultWidth = false
                                    )
                                ) {
                                    CompositionLocalProvider(LocalLayoutDirection provides dialogDirection) {
                                        Card(
                                            shape = RoundedCornerShape(24.dp),
                                            colors = CardDefaults.cardColors(containerColor = Color(0xFF1F1F26)),
                                            border = BorderStroke(1.dp, Color(0xFFE5A823).copy(alpha = 0.3f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(24.dp)
                                                .wrapContentHeight()
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(24.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(16.dp)
                                            ) {
                                                // Language Switcher Button
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.End,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    OutlinedButton(
                                                        onClick = {
                                                            val newLang = if (appLanguageState == "ar") "en" else "ar"
                                                            prefs.edit().putString("app_lang", newLang).apply()
                                                            appLanguageState = newLang
                                                        },
                                                        border = BorderStroke(1.dp, Color(0xFFE5A823).copy(alpha = 0.5f)),
                                                        shape = RoundedCornerShape(10.dp),
                                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                        modifier = Modifier.height(34.dp),
                                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFE5A823))
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Refresh,
                                                                contentDescription = "Switch Language",
                                                                modifier = Modifier.size(14.dp)
                                                            )
                                                            Text(
                                                                text = if (appLanguageState == "ar") "English" else "العربية",
                                                                fontSize = 12.sp,
                                                                fontWeight = FontWeight.Bold
                                                            )
                                                        }
                                                    }
                                                }

                                                // Icon
                                                Icon(
                                                    imageVector = Icons.Default.Info,
                                                    contentDescription = null,
                                                    tint = Color(0xFFE5A823),
                                                    modifier = Modifier.size(40.dp)
                                                )

                                                Text(
                                                    text = if (appLanguageState == "ar") "الشروط والأحكام والمسؤولية" else "Terms, Conditions & Liability",
                                                    color = Color.White,
                                                    fontSize = 18.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    textAlign = TextAlign.Center
                                                )

                                                HorizontalDivider(color = Color(0xFF2E2E38), thickness = 1.dp)

                                                // Rules text area
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(max = 240.dp)
                                                        .background(Color(0xFF141419), shape = RoundedCornerShape(12.dp))
                                                        .border(1.dp, Color(0xFF2E2E38), shape = RoundedCornerShape(12.dp))
                                                        .padding(12.dp)
                                                ) {
                                                    val scrollState = rememberScrollState()
                                                    Column(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .verticalScroll(scrollState),
                                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                                    ) {
                                                        Text(
                                                            text = if (appLanguageState == "ar") {
                                                                "يرجى قراءة الشروط والأحكام التالية بعناية قبل استخدام التطبيق:\n\n" +
                                                                "1. إخلاء المسؤولية الكامل: نحن لسنا مسؤولين عن أي شيء يحدث مع تطبيقات التوصيل وحساباتها، وأنا مجرد تطبيق يسمى اوتو رايد وليس لدي أي علاقة بأي تطبيق آخر.\n\n" +
                                                                "2. أمن وحماية النظام: يمنع منعاً باتاً محاولة تعديل التطبيق، أو محاولة اختراقه. أي شخص يحاول اختراق التطبيق أو تعديله سيواجه عقوبات رادعة تشمل إيقاف حسابه فورياً وحظره من الخدمة وملاحقته.\n\n" +
                                                                "3. الاستخدام المسؤول: هذا التطبيق مصمم لتسهيل النقرات والجدولة لغايات المساعدة. يتحمل المستخدم المسؤولية الكاملة والقانونية عن تشغيل التطبيق وطبيعة استخدامه.\n\n" +
                                                                "4. شروط الخدمة والتعديل: يحق لإدارة التطبيق تعديل الميزات أو الشروط في أي وقت لضمان سلامة الخدمة واستقرارها."
                                                            } else {
                                                                "Please read the following Terms & Conditions carefully before using the app:\n\n" +
                                                                "1. Full Disclaimer: We aren't responsible for anything that happens with delivery apps and their accounts, and I'm just an app called Auto Ride with no relation to any other app. Any attempt to hack or modify the app will face penalties.\n\n" +
                                                                "2. System Security & Protection: Any attempt to modify, or hack the application is strictly prohibited. Anyone who tries to hack or modify the app will face penalties, including immediate account/device ban and legal action.\n\n" +
                                                                "3. Responsible Use: This application is built to schedule and automate assistant clicks. The user is fully and legally responsible for using this app on their device.\n\n" +
                                                                "4. Terms Updates: The development team reserves the right to update these terms or modify the service at any time to preserve system security."
                                                            },
                                                            color = Color.White.copy(alpha = 0.85f),
                                                            fontSize = 13.sp,
                                                            lineHeight = 18.sp,
                                                            textAlign = TextAlign.Start
                                                        )
                                                    }
                                                }

                                                HorizontalDivider(color = Color(0xFF2E2E38), thickness = 1.dp)

                                                // Buttons
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                ) {
                                                    // Decline Button (Exits App)
                                                    OutlinedButton(
                                                        onClick = {
                                                            (context as? Activity)?.finishAffinity()
                                                        },
                                                        border = BorderStroke(1.dp, Color.Red.copy(alpha = 0.7f)),
                                                        shape = RoundedCornerShape(12.dp),
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Text(
                                                            text = if (appLanguageState == "ar") "رفض وخروج" else "Decline & Exit",
                                                            color = Color.Red,
                                                            fontSize = 14.sp,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }

                                                    // Accept Button
                                                    Button(
                                                        onClick = {
                                                            prefs.edit().putBoolean("rules_accepted", true).apply()
                                                            hasAcceptedRules = true
                                                            showRulesPopup = false
                                                        },
                                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE5A823)),
                                                        shape = RoundedCornerShape(12.dp),
                                                        modifier = Modifier.weight(1.2f)
                                                    ) {
                                                        Text(
                                                            text = if (appLanguageState == "ar") "موافق ومتابعة" else "Agree & Continue",
                                                            color = Color.Black,
                                                            fontSize = 14.sp,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Admin In-App Announcement Popup (once-only, read-only)
                            if (showAnnouncementDialog) {
                                val dialogDirection = if (appLanguageState == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr
                                Dialog(
                                    onDismissRequest = {
                                        // Force the user to acknowledge via OK; do not dismiss on click outside.
                                    },
                                    properties = androidx.compose.ui.window.DialogProperties(
                                        dismissOnBackPress = false,
                                        dismissOnClickOutside = false,
                                        usePlatformDefaultWidth = false
                                    )
                                ) {
                                    CompositionLocalProvider(LocalLayoutDirection provides dialogDirection) {
                                        Card(
                                            shape = RoundedCornerShape(24.dp),
                                            colors = CardDefaults.cardColors(containerColor = Color(0xFF1F1F26)),
                                            border = BorderStroke(1.dp, Color(0xFFE5A823).copy(alpha = 0.3f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(24.dp)
                                                .wrapContentHeight()
                                        ) {
                                            val announcement = currentAnnouncement
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(24.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(16.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Info,
                                                    contentDescription = null,
                                                    tint = Color(0xFFE5A823),
                                                    modifier = Modifier.size(40.dp)
                                                )

                                                if (announcement != null && announcement.title.isNotBlank()) {
                                                    Text(
                                                        text = announcement.title,
                                                        color = Color.White,
                                                        fontSize = 18.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        textAlign = TextAlign.Center
                                                    )
                                                }

                                                HorizontalDivider(color = Color(0xFF2E2E38), thickness = 1.dp)

                                                // Message area (scrollable)
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(max = 260.dp)
                                                        .background(Color(0xFF141419), shape = RoundedCornerShape(12.dp))
                                                        .border(1.dp, Color(0xFF2E2E38), shape = RoundedCornerShape(12.dp))
                                                        .padding(12.dp)
                                                ) {
                                                    val scrollState = rememberScrollState()
                                                    Text(
                                                        text = announcement?.message ?: "",
                                                        color = Color.White.copy(alpha = 0.85f),
                                                        fontSize = 14.sp,
                                                        lineHeight = 20.sp,
                                                        textAlign = TextAlign.Start,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .verticalScroll(scrollState)
                                                    )
                                                }

                                                HorizontalDivider(color = Color(0xFF2E2E38), thickness = 1.dp)

                                                Button(
                                                    onClick = {
                                                        prefs.edit()
                                                            .putString("last_seen_announcement_id", announcement?.id)
                                                            .apply()
                                                        showAnnouncementDialog = false
                                                    },
                                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE5A823)),
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(48.dp)
                                                ) {
                                                    Text(
                                                        text = if (appLanguageState == "ar") "حسناً" else "OK",
                                                        color = Color.Black,
                                                        fontSize = 15.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Resolves a string resource in [lang] ("ar"/"en") so the in-app language
 * toggle works even though the Activity configuration was fixed at attach time.
 */
private fun localizedStringRes(context: Context, lang: String, id: Int): String {
    val locale = java.util.Locale(if (lang == "ar") "ar" else "en")
    val config = android.content.res.Configuration(context.resources.configuration).apply {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            setLocales(android.os.LocaleList(locale))
        }
        @Suppress("DEPRECATION")
        setLocale(locale)
    }
    return context.createConfigurationContext(config).getString(id)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoClickerDashboard(
    viewModel: AutoClickerViewModel,
    appLanguage: String,
    onLanguageChanged: (String) -> Unit,
    onLogout: () -> Unit,
    isLoggedIn: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isAccessibilityEnabled by viewModel.isAccessibilityEnabled.collectAsState()
    val isOverlayEnabled by viewModel.isOverlayEnabled.collectAsState()
    val isBatteryIgnoring by viewModel.isBatteryIgnoring.collectAsState()
    val areNotificationsEnabled by viewModel.areNotificationsEnabled.collectAsState()
    var waitingForNotificationResult by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        waitingForNotificationResult = false
        viewModel.checkPermissions(context)
    }

    // Preferences & Interactive UI States
    val prefs = remember { DeviceSessionPrefs.get(context) }
    val coroutineScope = rememberCoroutineScope()
    fun t(ar: String, en: String): String = if (appLanguage == "ar") ar else en

    val alignEnd = Alignment.Start
    val textEnd = TextAlign.Start

    var subscriptionState by remember {
        mutableStateOf(
            SubscriptionStateStore.load(
                prefs,
                FirebaseManager.currentFirestoreUid(),
                DeviceManager.getEffectiveNow(prefs)
            )
        )
    }
    val isSubscribed = subscriptionState.status == SubscriptionStatus.ACTIVE
    val subscriptionExpiresAtMs = subscriptionState.expiresAtMs
    var showSubscriptionWarningDialog by remember { mutableStateOf(false) }
    var hasShownSubscriptionWarningForThisExpiry by remember { mutableStateOf(0L) }

    fun formatRelativeRemainingTime(expiresAtMs: Long, appLang: String): String =
        SubscriptionWarningPolicy.formatRemainingTime(
            expiresAtMs,
            System.currentTimeMillis(),
            appLang == "ar"
        )

    // Trigger in-app warning if under 1 day remaining (no system notification)
    LaunchedEffect(subscriptionState) {
        if (subscriptionState.status != SubscriptionStatus.ACTIVE) {
            showSubscriptionWarningDialog = false
        }
        val effectiveNow = DeviceManager.getEffectiveNow(prefs)
        if (SubscriptionUiPolicy.shouldShowWarning(subscriptionState, effectiveNow) &&
            SubscriptionWarningPolicy.shouldTriggerForExpiry(
                expiresAtMs = subscriptionExpiresAtMs,
                hasShownForExpiry = hasShownSubscriptionWarningForThisExpiry,
                nowMs = effectiveNow
            )
        ) {
            showSubscriptionWarningDialog = true
            hasShownSubscriptionWarningForThisExpiry = subscriptionExpiresAtMs
        }
    }

    // Synchronize subscription status from Firestore dynamically in real-time
    DisposableEffect(isLoggedIn) {
        val listener = DeviceManager.listenToSubscriptionFromFirestore(context) { state ->
            subscriptionState = state
        }
        onDispose {
            listener?.remove()
        }
    }

// CASE B stop decision: an already-running verified overlay survives
    // temporary internet loss. The RUN button gate
    // (SubscriptionUiPolicy.canUseProtectedAutomation) is untouched; this loop
    // ONLY stops when SubscriptionResiliencePolicy — anchored on the last-known
    // authoritative verdict and the anchored clock — resolves a session that is
    // no longer entitled. Transient UNVERIFIED never stops a running protected
    // overlay; a known expiry reached while offline, or an authoritative
    // EXPIRED/INACTIVE answer after reconnect, does.
    LaunchedEffect(subscriptionState) {
        var runningMaxKnownNow = DeviceManager.getEffectiveNow(prefs)
        while (true) {
            val lastAuthoritative = SubscriptionStateStore.load(
                prefs,
                FirebaseManager.currentFirestoreUid(),
                runningMaxKnownNow
            )
            val resolved = SubscriptionResiliencePolicy.resolveForRunningSession(
                subscriptionState, lastAuthoritative, runningMaxKnownNow
            )
            if (ProductShellAccessibilityService.isOverlayActive &&
                resolved.status != SubscriptionStatus.ACTIVE
            ) {
                val intent = Intent(context, ProductShellAccessibilityService::class.java).apply {
                    action = ProductShellAccessibilityService.ACTION_STOP_OVERLAY
                }
                runCatching {
                    context.startService(intent)
                }
                if (resolved.status == SubscriptionStatus.EXPIRED) {
                    Toast.makeText(context, t("تم إيقاف التطبيق لانتهاء الاشتراك!", "App stopped because the subscription expired!"), Toast.LENGTH_LONG).show()
                }
            }
            kotlinx.coroutines.delay(5000) // Re-evaluate every 5 seconds against the anchored clock
            runningMaxKnownNow = DeviceManager.getEffectiveNow(prefs)
        }
    }

    var priceCondition by remember { mutableStateOf(prefs.getFloat("price_condition", 2.50f)) }
    var timeCondition by remember { mutableIntStateOf(prefs.getInt("time_condition", 0)) }
    var soundOnAccept by remember { mutableStateOf(prefs.getBoolean("sound_on_accept", true)) }
    var postAcceptNavigationEnabled by remember {
        mutableStateOf(PostAcceptNavigationPrefs.isEnabled(context))
    }
    var rejectWithX by remember { mutableStateOf(RejectSettings.isEnabled(context)) }

    // Taxi App chooser: exactly ONE taxi app is active at a time. Defaults to Jeeny when nothing
    // is saved yet (preserves current behavior for existing users after an update).
    var selectedTaxiApp by remember { mutableStateOf(TaxiAppPrefs.read(context)) }

    // Blocked Locations: persisted as a Set<String> in taxi_clicker_prefs. The set is always
    // read as an immutable copy so Compose never mutates storage directly.
    var blockedLocations by remember {
        mutableStateOf(
            prefs.getStringSet(com.example.location.BlockedLocationPrefs.KEY_BLOCKED_LOCATIONS, emptySet())?.toSet()
                ?: emptySet()
        )
    }
    var blockedLocationInput by remember { mutableStateOf("") }

    // Pre-redesign model: price is optional; ETA is always enabled and Less-or-Equal.
    var isPriceEnabled by remember { mutableStateOf(prefs.getBoolean("is_price_enabled", true)) }
    var isPriceGreater by remember { mutableStateOf(prefs.getBoolean("is_price_greater", true)) }

    var isPriceSet by remember { mutableStateOf(prefs.getBoolean("is_price_set", false)) }
    var isTimeSet by remember { mutableStateOf(prefs.getBoolean("is_time_set", false)) }
    var isSeparateConditionsEnabled by remember {
        mutableStateOf(prefs.getBoolean(com.example.settings.OrderConditionsPrefs.KEY_SEPARATE_CONDITIONS_ENABLED, false))
    }

    // Sync state dynamically if changed in background/bubble service
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, key ->
            when (key) {
                "price_condition" -> priceCondition = sharedPreferences.getFloat("price_condition", 2.50f)
                "time_condition" -> timeCondition = sharedPreferences.getInt("time_condition", 0)
                "sound_on_accept" -> soundOnAccept = sharedPreferences.getBoolean("sound_on_accept", true)
                PostAcceptNavigationPrefs.KEY_ENABLED ->
                    postAcceptNavigationEnabled = PostAcceptNavigationPrefs.isEnabled(context)
                "reject_order_with_x" -> rejectWithX = sharedPreferences.getBoolean("reject_order_with_x", false)
                TaxiAppPrefs.KEY_SELECTED_TAXI_APP -> selectedTaxiApp = TaxiAppPrefs.read(context)
                com.example.location.BlockedLocationPrefs.KEY_BLOCKED_LOCATIONS ->
                    blockedLocations = sharedPreferences.getStringSet(com.example.location.BlockedLocationPrefs.KEY_BLOCKED_LOCATIONS, emptySet())?.toSet() ?: emptySet()
                "is_price_greater" -> isPriceGreater = sharedPreferences.getBoolean("is_price_greater", true)
                "is_price_enabled" -> isPriceEnabled = sharedPreferences.getBoolean("is_price_enabled", true)
                "is_price_set" -> isPriceSet = sharedPreferences.getBoolean("is_price_set", false)
                "is_time_set" -> isTimeSet = sharedPreferences.getBoolean("is_time_set", false)
                com.example.settings.OrderConditionsPrefs.KEY_SEPARATE_CONDITIONS_ENABLED ->
                    isSeparateConditionsEnabled = sharedPreferences.getBoolean(com.example.settings.OrderConditionsPrefs.KEY_SEPARATE_CONDITIONS_ENABLED, false)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    // Dialog & overlay view states
    var showConditionsDialog by remember { mutableStateOf(false) }
    var showBlockedLocationsDialog by remember { mutableStateOf(false) }
    var showPermissionsDialog by remember { mutableStateOf(false) }
    var isCleaningCache by remember { mutableStateOf(false) }
    var showFullUserProfileScreen by remember { mutableStateOf(false) }
    var showNotificationsScreen by remember { mutableStateOf(false) }
    var notificationHistory by remember { mutableStateOf<List<NotificationRecord>>(emptyList()) }
    val unreadNotificationsCount by NotificationHistoryStore.unreadCountFlow.collectAsState()
    LaunchedEffect(Unit) {
        NotificationHistoryStore.refreshUnreadCount(context)
    }
    LaunchedEffect(showNotificationsScreen, unreadNotificationsCount) {
        if (showNotificationsScreen) {
            notificationHistory = NotificationHistoryStore.getAll(context)
            NotificationHistoryStore.markAllRead(context)
        }
    }
    var profileAccountId by remember { mutableStateOf("") }
    var profilePhone by remember { mutableStateOf("") }
    var profileEmail by remember { mutableStateOf("") }
    var profileInvitationCode by remember { mutableStateOf("") }

    // Sync subscription status from Firestore immediately whenever the user opens the profile screen
    LaunchedEffect(showFullUserProfileScreen) {
        if (showFullUserProfileScreen) {
            val currentUid = FirebaseManager.firebaseAuth?.currentUser?.uid
            profileAccountId = PublicAccountId.fromFirebaseUid(currentUid).orEmpty()
            profileInvitationCode = InvitationCodeHelper.fromUid(currentUid).orEmpty()
            profilePhone = prefs.getString("user_phone", "").orEmpty()
            profileEmail = FirebaseManager.firebaseAuth?.currentUser?.email
                ?: prefs.getString("user_email", "").orEmpty()
            DeviceManager.syncSubscriptionFromFirestore(context) { state ->
                subscriptionState = state
            }
        }
    }
    var hasRequestedNotifications by remember { mutableStateOf(false) }
    var hasRequestedBattery by remember { mutableStateOf(false) }
    var hasRequestedOverlay by remember { mutableStateOf(false) }
    var hasRequestedAccessibility by remember { mutableStateOf(false) }
    var showBatteryNativeDialog by remember { mutableStateOf(false) }
    var showOverlayNativeDialog by remember { mutableStateOf(false) }
    var showAccessibilityNativeDialog by remember { mutableStateOf(false) }
    val isOverlayActiveState by ProductShellAccessibilityService.isOverlayActiveFlow.collectAsState()
    val isRedBoxAdjusting by ProductShellAccessibilityService.isRedBoxAdjustingFlow.collectAsState()
    var activeProtectionIssue by remember { mutableStateOf<ProtectionIssue?>(null) }

    val currentActivity = context as? androidx.activity.ComponentActivity
    LaunchedEffect(currentActivity?.intent) {
        val actIntent = currentActivity?.intent
        if (actIntent?.action == ProductShellAccessibilityService.ACTION_SHOW_PROTECTION_ALERT) {
            val issueTypeName = actIntent.getStringExtra(ProductShellAccessibilityService.EXTRA_PROTECTION_ISSUE_TYPE)
            val issueType = issueTypeName?.let { runCatching { ProtectionIssueType.valueOf(it) }.getOrNull() }
            if (issueType != null) {
                activeProtectionIssue = ProtectionHealthMonitor.createIssue(issueType, context)
            } else {
                activeProtectionIssue = ProtectionHealthMonitor.evaluateCritical(context)
            }
            actIntent.action = null
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        viewModel.checkPermissions(context)
    }
    // Check permissions on resume and repair KeepAlive only for an already-active RUN session.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.checkPermissions(context)
        priceCondition = prefs.getFloat("price_condition", 2.50f)
        timeCondition = prefs.getInt("time_condition", 0)
        isPriceEnabled = prefs.getBoolean("is_price_enabled", true)
        isPriceGreater = prefs.getBoolean("is_price_greater", true)
        isPriceSet = prefs.getBoolean("is_price_set", false)
        isTimeSet = prefs.getBoolean("is_time_set", false)
        isSeparateConditionsEnabled = prefs.getBoolean(
            com.example.settings.OrderConditionsPrefs.KEY_SEPARATE_CONDITIONS_ENABLED,
            false
        )
        if (shouldEnsureKeepAliveForActiveSession(
                ProductShellAccessibilityService.isOverlayActiveFlow.value,
                KeepAliveService.isKeepAliveRunning
            )) {
            try {
                KeepAliveService.start(context)
            } catch (_: Throwable) {
                // Fail-open: Never disrupt app or automation
            }
        }
    }

    // Trigger native permission requests and native-looking custom dialogs sequentially
    LaunchedEffect(isAccessibilityEnabled, isOverlayEnabled, isBatteryIgnoring, areNotificationsEnabled,
                   hasRequestedNotifications, hasRequestedBattery, hasRequestedOverlay, hasRequestedAccessibility,
                   waitingForNotificationResult) {
        
        // 1. Native Notification Permission first (on API 33+)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            val hasNotificationPermission = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!hasNotificationPermission && !hasRequestedNotifications) {
                hasRequestedNotifications = true
                waitingForNotificationResult = true
                permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                return@LaunchedEffect
            }
        }

        if (waitingForNotificationResult) return@LaunchedEffect
        
        // 2. Custom Native-looking Battery Optimization Dialog
        if (!isBatteryIgnoring && !hasRequestedBattery && !showBatteryNativeDialog) {
            showBatteryNativeDialog = true
            return@LaunchedEffect
        }
        
        // 3. Custom Native-looking Overlay Dialog
        if ((isBatteryIgnoring || hasRequestedBattery) && !isOverlayEnabled && !hasRequestedOverlay && !showOverlayNativeDialog) {
            showOverlayNativeDialog = true
            return@LaunchedEffect
        }
        
        // 4. Custom Native-looking Accessibility Dialog
        if ((isOverlayEnabled || hasRequestedOverlay) && (isBatteryIgnoring || hasRequestedBattery) && !isAccessibilityEnabled && !hasRequestedAccessibility && !showAccessibilityNativeDialog) {
            showAccessibilityNativeDialog = true
            return@LaunchedEffect
        }
    }

    BackHandler(enabled = showPermissionsDialog) {
        showPermissionsDialog = false
    }
    BackHandler(enabled = showFullUserProfileScreen) {
        showFullUserProfileScreen = false
    }
    BackHandler(enabled = showNotificationsScreen) {
        showNotificationsScreen = false
    }
    BackHandler(enabled = !showPermissionsDialog && !showFullUserProfileScreen && !showNotificationsScreen && isRedBoxAdjusting) {
        runCatching {
            context.startService(Intent(context, ProductShellAccessibilityService::class.java).apply {
                action = ProductShellAccessibilityService.ACTION_STOP_OVERLAY
            })
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            showNotificationsScreen -> AutoRideNotificationsScreen(
                isArabic = appLanguage == "ar",
                notifications = notificationHistory,
                onBack = { showNotificationsScreen = false },
                onDelete = { id ->
                    NotificationHistoryStore.deleteById(context, id)
                    notificationHistory = NotificationHistoryStore.getAll(context)
                },
                onClearAll = {
                    NotificationHistoryStore.clearAll(context)
                    notificationHistory = emptyList()
                }
            )
            showFullUserProfileScreen -> AutoRideProfileScreen(
                isArabic = appLanguage == "ar",
                accountId = profileAccountId,
                phone = profilePhone,
                email = profileEmail,
                subscriptionStatus = subscriptionState.status,
                subscriptionRemaining = formatRelativeRemainingTime(subscriptionExpiresAtMs, appLanguage),
                invitationCode = profileInvitationCode,
                onBack = { showFullUserProfileScreen = false },
                onJoinGroup = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://chat.whatsapp.com/D1lKKHZyGtq5Wpu0EORDMw?s=cl&p=a&mlu=0&ilr=0")))
                    }
                },
                onSupport = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/962795998525")))
                    }
                },
                onLogoutConfirmed = {
                    showFullUserProfileScreen = false
                    if (isOverlayActiveState || viewModel.isAccessibilityServiceEnabled(context)) {
                        runCatching {
                            context.startService(Intent(context, ProductShellAccessibilityService::class.java).apply {
                                action = ProductShellAccessibilityService.ACTION_STOP_OVERLAY
                            })
                        }
                    }
                    FirebaseManager.logout(context)
                    onLogout()
                }
            )
            showPermissionsDialog -> AutoRideOptionsScreen(
                isArabic = appLanguage == "ar",
                overlayGranted = isOverlayEnabled,
                accessibilityGranted = isAccessibilityEnabled,
                batteryGranted = isBatteryIgnoring,
                notificationsGranted = areNotificationsEnabled,
                versionName = BuildConfig.VERSION_NAME,
                onBack = { showPermissionsDialog = false },
                onOverlayFix = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                    }.onFailure {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                        }
                    }
                },
                onAccessibilityFix = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }.onFailure {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                        }
                    }
                },
                onBatteryFix = {
                    DeviceProtectionHelper.requestBatteryOptimizationExemption(context)
                },
                onBrandFix = {
                    DeviceProtectionHelper.openBrandProtectionSettings(context)
                },
                onNotificationsFix = {
                    val intent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                    } else {
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    }
                    runCatching {
                        context.startActivity(intent)
                    }.onFailure {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                        }
                    }
                },
                onCleanCache = {
                    if (isCleaningCache) return@AutoRideOptionsScreen
                    isCleaningCache = true
                    coroutineScope.launch(Dispatchers.IO) {
                        var hadPartialFailure = false
                        try {
                            // 1. مسح محتويات مجلد الكاش المؤقت الداخلي دون حذف المجلد نفسه
                            context.cacheDir?.listFiles()?.forEach { file ->
                                if (!runCatching { file.deleteRecursively() }.getOrElse { false }) {
                                    hadPartialFailure = true
                                }
                            }
                            // 2. مسح محتويات كاش الأكواد المؤقت
                            context.codeCacheDir?.listFiles()?.forEach { file ->
                                if (!runCatching { file.deleteRecursively() }.getOrElse { false }) {
                                    hadPartialFailure = true
                                }
                            }
                            // 3. مسح محتويات الكاش الخارجي إن وجد
                            context.externalCacheDir?.listFiles()?.forEach { file ->
                                if (!runCatching { file.deleteRecursively() }.getOrElse { false }) {
                                    hadPartialFailure = true
                                }
                            }

                            // 4. تصفير متحكم الانتظار والاتصالات
                            try {
                                com.example.service.AllSupportedWaitingController.clear()
                                com.example.service.AllSupportedWaitingController.reset()
                            } catch (_: Throwable) {}

                            // 5. إرسال أمر تنظيف المسار والذاكرة لخدمة إمكانية الوصول فقط إذا كانت مفعّلة
                            if (viewModel.isAccessibilityServiceEnabled(context)) {
                                try {
                                    context.startService(Intent(context, ProductShellAccessibilityService::class.java).apply {
                                        action = ProductShellAccessibilityService.ACTION_CLEAN_PIPELINE
                                    })
                                } catch (_: Throwable) {}
                            }

                            System.gc()

                            // 6. تحديث الصلاحيات وإظهار الـ Toast على الـ Main Thread
                            withContext(Dispatchers.Main) {
                                viewModel.checkPermissions(context)
                                val msg = if (hadPartialFailure) {
                                    if (appLanguage == "ar") {
                                        "تم التحديث مع تعذر حذف بعض الملفات المؤقتة"
                                    } else {
                                        "Updated with some temporary files in use"
                                    }
                                } else {
                                    if (appLanguage == "ar") {
                                        "✓ تم مسح الذاكرة المؤقتة وتحديث الاتصالات بنجاح"
                                    } else {
                                        "✓ Cache cleared and connections refreshed successfully"
                                    }
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                val errMsg = if (appLanguage == "ar") {
                                    "تم التحديث مع تعذر حذف بعض الملفات المؤقتة"
                                } else {
                                    "Updated with some temporary files in use"
                                }
                                Toast.makeText(context, errMsg, Toast.LENGTH_SHORT).show()
                            }
                        } finally {
                            withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                                isCleaningCache = false
                            }
                        }
                    }
                },
            )
            else -> AutoRideHomeScreen(
                isArabic = appLanguage == "ar",
                isRunning = isOverlayActiveState,
                isAdjustingCaptureBox = isRedBoxAdjusting,
                selectedTaxi = selectedTaxiApp,
                soundEnabled = soundOnAccept,
                rejectEnabled = rejectWithX,
                navigationEnabled = postAcceptNavigationEnabled,
                conditionSummary = if (isSeparateConditionsEnabled) {
                    if (appLanguage == "ar") "شروط مخصصة (جيني • بترا)" else "Separate Rules (Jeeny • Petra)"
                } else {
                    OrderConditionSummary.format(
                        isArabic = appLanguage == "ar",
                        priceEnabled = isPriceEnabled,
                        priceGreater = isPriceGreater,
                        price = priceCondition,
                        timeMinutes = timeCondition
                    )
                },
                blockedLocations = blockedLocations.toList().sorted(),
                onProfile = { showFullUserProfileScreen = true },
                onOptions = { showPermissionsDialog = true },
                onNotifications = { showNotificationsScreen = true },
                unreadNotificationsCount = unreadNotificationsCount,
                onLanguageToggle = {
                    onLanguageChanged(if (appLanguage == "ar") "en" else "ar")
                },
                onRunToggle = {
                    routeRunToggle(
                        isActive = isOverlayActiveState,
                        stop = {
                            try {
                                context.startService(Intent(context, ProductShellAccessibilityService::class.java).apply {
                                    action = ProductShellAccessibilityService.ACTION_STOP_OVERLAY
                                })
                            } catch (_: Exception) {}
                        },
                        start = {
                            val criticalIssue = ProtectionHealthMonitor.evaluateCritical(context)
                            if (criticalIssue != null) {
                                activeProtectionIssue = criticalIssue
                                SoundHelper.playWarningAlert()
                                return@routeRunToggle
                            }
                            val conditionsIncomplete = if (isSeparateConditionsEnabled) {
                                fun isDraftIncomplete(d: com.example.settings.ProviderConditionDraft): Boolean =
                                    (!d.isPriceSet && d.isPriceEnabled) || !d.isTimeSet

                                when (selectedTaxiApp) {
                                    TaxiApp.JEENY -> isDraftIncomplete(
                                        com.example.settings.OrderConditionsPrefs.readDraft(
                                            prefs,
                                            com.example.settings.OrderConditionsPrefs.PREFIX_JEENY
                                        )
                                    )
                                    TaxiApp.PETRA_RIDE -> isDraftIncomplete(
                                        com.example.settings.OrderConditionsPrefs.readDraft(
                                            prefs,
                                            com.example.settings.OrderConditionsPrefs.PREFIX_PETRA
                                        )
                                    )
                                    TaxiApp.ALL_SUPPORTED -> {
                                        val jeenyDraft = com.example.settings.OrderConditionsPrefs.readDraft(
                                            prefs,
                                            com.example.settings.OrderConditionsPrefs.PREFIX_JEENY
                                        )
                                        val petraDraft = com.example.settings.OrderConditionsPrefs.readDraft(
                                            prefs,
                                            com.example.settings.OrderConditionsPrefs.PREFIX_PETRA
                                        )
                                        isDraftIncomplete(jeenyDraft) || isDraftIncomplete(petraDraft)
                                    }
                                }
                            } else {
                                (!isPriceSet && isPriceEnabled) || !isTimeSet
                            }
                            if (subscriptionState.status == SubscriptionStatus.EXPIRED) {
                                Toast.makeText(context, t("انتهت مدة اشتراكك", "Your subscription has expired"), Toast.LENGTH_LONG).show()
                            } else if (!SubscriptionUiPolicy.canUseProtectedAutomation(subscriptionState)) {
                                Toast.makeText(context, t("تعذر التحقق من الاشتراك", "Subscription could not be verified"), Toast.LENGTH_LONG).show()
                            } else if (conditionsIncomplete) {
                                Toast.makeText(context, t("يرجى تحديد شروط الطلبات (السعر والوقت) لبدء التشغيل", "Please configure order conditions (price and time) to run"), Toast.LENGTH_LONG).show()
                                showConditionsDialog = true
                            } else {
                                try {
                                    val targetAction = when {
                                        !isRedBoxAdjusting ->
                                            ProductShellAccessibilityService.ACTION_SHOW_RED_BOX
                                        isRedBoxAdjusting ->
                                            ProductShellAccessibilityService.ACTION_LOCK_AND_START_OVERLAY
                                        else -> ProductShellAccessibilityService.ACTION_START_OVERLAY
                                    }
                                    context.startService(Intent(context, ProductShellAccessibilityService::class.java).apply {
                                        action = targetAction
                                    })
                                } catch (e: Exception) {
                                    Toast.makeText(context, t("تعذر بدء الخدمة، يرجى إعادة المحاولة", "Could not start service, please retry"), Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )
                },
                onTaxiSelected = {
                    selectedTaxiApp = it
                    TaxiAppPrefs.write(context, it)
                    if (isRedBoxAdjusting) {
                        try {
                            context.startService(Intent(context, ProductShellAccessibilityService::class.java).apply {
                                action = ProductShellAccessibilityService.ACTION_SHOW_RED_BOX
                            })
                        } catch (_: Exception) {}
                    }
                },
                onSoundToggle = {
                    soundOnAccept = !soundOnAccept
                    prefs.edit().putBoolean("sound_on_accept", soundOnAccept).apply()
                    if (!soundOnAccept) com.example.service.SoundHelper.stopAcceptSound()
                },
                onRejectToggle = {
                    rejectWithX = !rejectWithX
                    RejectSettings.setEnabled(context, rejectWithX)
                },
                onNavigationToggle = {
                    postAcceptNavigationEnabled = !postAcceptNavigationEnabled
                    PostAcceptNavigationPrefs.write(context, postAcceptNavigationEnabled)
                },
                onOrderConditions = { showConditionsDialog = true },
                onBlockedLocations = { showBlockedLocationsDialog = true },
                batteryGranted = isBatteryIgnoring,
                onBatteryFix = {
                    DeviceProtectionHelper.requestBatteryOptimizationExemption(context)
                },
                onBrandFix = {
                    DeviceProtectionHelper.openBrandProtectionSettings(context)
                }
            )
        }

        activeProtectionIssue?.let { issue ->
            ProtectionIssueDialog(
                issue = issue,
                isArabic = appLanguage == "ar",
                onDismiss = { activeProtectionIssue = null },
                onFix = {
                    issue.executeDirectFix(context)
                    activeProtectionIssue = null
                }
            )
        }

        // 8a. Native-looking custom permission dialogs (shown sequentially)
        if (showBatteryNativeDialog) {
            NativeStylePermissionDialog(
                icon = androidx.compose.material.icons.Icons.Default.Lock,
                title = t("هل تريد السماح لـ اوتو رايد بتجاهل تحسين البطارية؟", "Allow Auto Ride to ignore battery optimizations?"),
                description = t("يسمح هذا لخدمة اوتو رايد بالعمل باستمرار في الخلفية لضمان التقاط الطلبات بدون انقطاع.", "This allows the Auto Ride service to run continuously in the background to ensure seamless order capture."),
                allowText = t("سماح", "Allow"),
                dismissText = t("عدم السماح", "Don't allow"),
                onAllow = {
                    showBatteryNativeDialog = false
                    hasRequestedBattery = true
                    DeviceProtectionHelper.requestBatteryOptimizationExemption(context)
                },
                onDismiss = {
                    showBatteryNativeDialog = false
                    hasRequestedBattery = true
                }
            )
        }

        if (showOverlayNativeDialog) {
            NativeStylePermissionDialog(
                icon = androidx.compose.material.icons.Icons.Default.AccountBox,
                title = t("هل تريد السماح لـ اوتو رايد بالظهور فوق التطبيقات الأخرى؟", "Allow Auto Ride to display over other apps?"),
                description = t("يسمح هذا لـ اوتو رايد برسم لوحة التحكم العائمة وبدء وإيقاف الخدمة فوق تطبيق التاكسي.", "This allows Auto Ride to draw the floating control bar and start/stop the service over the taxi app."),
                allowText = t("سماح", "Allow"),
                dismissText = t("عدم السماح", "Don't allow"),
                onAllow = {
                    showOverlayNativeDialog = false
                    hasRequestedOverlay = true
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                    runCatching {
                        context.startActivity(intent)
                    }.onFailure {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                            )
                        }
                    }
                },
                onDismiss = {
                    showOverlayNativeDialog = false
                    hasRequestedOverlay = true
                }
            )
        }

        if (showAccessibilityNativeDialog) {
            NativeStylePermissionDialog(
                icon = androidx.compose.material.icons.Icons.Default.Person,
                title = t("هل تريد السماح لـ اوتو رايد باستخدام خدمة إمكانية الوصول؟", "Allow Auto Ride to use Accessibility Service?"),
                description = t("يسمح هذا لـ اوتو رايد بمحاكاة النقرات التلقائية لقبول الطلبات تلقائياً وبأقصى سرعة.", "This allows Auto Ride to simulate automatic clicks to accept orders automatically and at maximum speed."),
                allowText = t("سماح", "Allow"),
                dismissText = t("عدم السماح", "Don't allow"),
                onAllow = {
                    showAccessibilityNativeDialog = false
                    hasRequestedAccessibility = true
                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    runCatching {
                        context.startActivity(intent)
                    }.onFailure {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                            )
                        }
                    }
                },
                onDismiss = {
                    showAccessibilityNativeDialog = false
                    hasRequestedAccessibility = true
                }
            )
        }

        if (showBlockedLocationsDialog) {
            BlockedLocationsDraftDialog(
                isArabic = appLanguage == "ar",
                initialLocations = blockedLocations,
                onDismiss = { showBlockedLocationsDialog = false },
                onSave = { saved ->
                    com.example.location.BlockedLocationPrefs.save(context, saved)
                    blockedLocations = saved
                    showBlockedLocationsDialog = false
                }
            )
        }

    }

    // Subscription near-expiry warning: shown as an in-app dialog at Dashboard/root
    // scope (NOT inside Profile, NOT a system notification). Rendered with the same
    // LTR layout context it previously had inside the Profile overlay to preserve
    // identical icon/text order and alignment in Arabic mode.
    if (showSubscriptionWarningDialog) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            AlertDialog(
                onDismissRequest = { showSubscriptionWarningDialog = false },
                confirmButton = {
                    Button(
                        onClick = { showSubscriptionWarningDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8B6E45))
                    ) {
                        Text(
                            text = t("إغلاق", "Close"),
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Notifications,
                            contentDescription = null,
                            tint = Color(0xFFFF5722)
                        )
                        Text(
                            text = t("تنبيه انتهاء الاشتراك!", "Subscription Expiring Soon!"),
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                },
                text = {
                    val remainingText = formatRelativeRemainingTime(subscriptionExpiresAtMs, appLanguage)
                    Text(
                        text = t(
                            "انتبه! أوشك اشتراكك على الانتهاء. الوقت المتبقي هو: $remainingText.",
                            "Attention! Your subscription is almost over. Remaining time is: $remainingText."
                        ),
                        color = Color.White,
                        fontSize = 14.sp
                    )
                },
                containerColor = Color(0xFF1E1E24),
                shape = RoundedCornerShape(24.dp)
            )
        }
    }



    // Legacy generic click-profile dialogs were removed in the core rebuild. Scanner conditions
    // remain in the dedicated Order Conditions dialog below.

    // 3. EDIT CONDITIONS DIALOG
    if (showConditionsDialog) {
        fun splitPrice(price: Float): Pair<Int, Int> {
            val totalCents = kotlin.math.round(price.coerceAtLeast(0f) * 100f).toInt()
            return Pair(totalCents / 100, totalCents % 100)
        }
        val (currentDinar, currentQuroosh) = splitPrice(priceCondition)

        var tempSeparateEnabled by remember { mutableStateOf(isSeparateConditionsEnabled) }
        var selectedProviderTab by remember { mutableStateOf(com.example.automation.Provider.JEENY) }

        // 1. Unified state
        var unifiedDinar by remember { mutableStateOf(if (isPriceSet) currentDinar.toString() else "") }
        var unifiedQuroosh by remember { mutableStateOf(if (isPriceSet) String.format(java.util.Locale.ENGLISH, "%02d", currentQuroosh) else "") }
        var unifiedTime by remember { mutableStateOf(if (isTimeSet) timeCondition.toString() else "") }
        var unifiedPriceEnabled by remember { mutableStateOf(isPriceEnabled) }
        var unifiedPriceGreater by remember { mutableStateOf(isPriceGreater) }

        // 2. Jeeny state
        val jeenyDraft = remember { com.example.settings.OrderConditionsPrefs.readDraft(prefs, com.example.settings.OrderConditionsPrefs.PREFIX_JEENY) }
        val (jeenyDinarVal, jeenyQurooshVal) = splitPrice(jeenyDraft.priceFloat)
        var jeenyDinar by remember { mutableStateOf(if (jeenyDraft.isPriceSet) jeenyDinarVal.toString() else "") }
        var jeenyQuroosh by remember { mutableStateOf(if (jeenyDraft.isPriceSet) String.format(java.util.Locale.ENGLISH, "%02d", jeenyQurooshVal) else "") }
        var jeenyTime by remember { mutableStateOf(if (jeenyDraft.isTimeSet) jeenyDraft.timeMinutes.toString() else "") }
        var jeenyPriceEnabled by remember { mutableStateOf(jeenyDraft.isPriceEnabled) }
        var jeenyPriceGreater by remember { mutableStateOf(jeenyDraft.isPriceGreater) }

        // 3. Petra state
        val petraDraft = remember { com.example.settings.OrderConditionsPrefs.readDraft(prefs, com.example.settings.OrderConditionsPrefs.PREFIX_PETRA) }
        val (petraDinarVal, petraQurooshVal) = splitPrice(petraDraft.priceFloat)
        var petraDinar by remember { mutableStateOf(if (petraDraft.isPriceSet) petraDinarVal.toString() else "") }
        var petraQuroosh by remember { mutableStateOf(if (petraDraft.isPriceSet) String.format(java.util.Locale.ENGLISH, "%02d", petraQurooshVal) else "") }
        var petraTime by remember { mutableStateOf(if (petraDraft.isTimeSet) petraDraft.timeMinutes.toString() else "") }
        var petraPriceEnabled by remember { mutableStateOf(petraDraft.isPriceEnabled) }
        var petraPriceGreater by remember { mutableStateOf(petraDraft.isPriceGreater) }

        // Active value bindings based on mode and tab
        val activePriceEnabled = when {
            !tempSeparateEnabled -> unifiedPriceEnabled
            selectedProviderTab == com.example.automation.Provider.JEENY -> jeenyPriceEnabled
            else -> petraPriceEnabled
        }
        val onPriceEnabledChange: (Boolean) -> Unit = { v ->
            when {
                !tempSeparateEnabled -> unifiedPriceEnabled = v
                selectedProviderTab == com.example.automation.Provider.JEENY -> jeenyPriceEnabled = v
                else -> petraPriceEnabled = v
            }
        }

        val activePriceGreater = when {
            !tempSeparateEnabled -> unifiedPriceGreater
            selectedProviderTab == com.example.automation.Provider.JEENY -> jeenyPriceGreater
            else -> petraPriceGreater
        }
        val onPriceGreaterChange: (Boolean) -> Unit = { v ->
            when {
                !tempSeparateEnabled -> unifiedPriceGreater = v
                selectedProviderTab == com.example.automation.Provider.JEENY -> jeenyPriceGreater = v
                else -> petraPriceGreater = v
            }
        }

        val activeDinar = when {
            !tempSeparateEnabled -> unifiedDinar
            selectedProviderTab == com.example.automation.Provider.JEENY -> jeenyDinar
            else -> petraDinar
        }
        val onDinarChange: (String) -> Unit = { v ->
            when {
                !tempSeparateEnabled -> unifiedDinar = v
                selectedProviderTab == com.example.automation.Provider.JEENY -> jeenyDinar = v
                else -> petraDinar = v
            }
        }

        val activeQuroosh = when {
            !tempSeparateEnabled -> unifiedQuroosh
            selectedProviderTab == com.example.automation.Provider.JEENY -> jeenyQuroosh
            else -> petraQuroosh
        }
        val onQurooshChange: (String) -> Unit = { v ->
            when {
                !tempSeparateEnabled -> unifiedQuroosh = v
                selectedProviderTab == com.example.automation.Provider.JEENY -> jeenyQuroosh = v
                else -> petraQuroosh = v
            }
        }

        val activeTime = when {
            !tempSeparateEnabled -> unifiedTime
            selectedProviderTab == com.example.automation.Provider.JEENY -> jeenyTime
            else -> petraTime
        }
        val onTimeChange: (String) -> Unit = { v ->
            when {
                !tempSeparateEnabled -> unifiedTime = v
                selectedProviderTab == com.example.automation.Provider.JEENY -> jeenyTime = v
                else -> petraTime = v
            }
        }

        val conditionsScrollState = rememberScrollState()
        val dialogMaxWidth = dimensionResource(R.dimen.dialog_max_width)
        val dialogMargin = dimensionResource(R.dimen.dialog_horizontal_margin)

        Dialog(
            onDismissRequest = { showConditionsDialog = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val navBarResId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
            val density = context.resources.displayMetrics.density
            val systemNavBarHeightDp = if (navBarResId > 0 && density > 0f) {
                (context.resources.getDimensionPixelSize(navBarResId) / density).dp
            } else 48.dp
            val safeBottomPadding = maxOf(systemNavBarHeightDp, 56.dp) + 28.dp

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = dialogMargin,
                        end = dialogMargin,
                        top = 24.dp,
                        bottom = safeBottomPadding
                    ),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2C30)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = dialogMaxWidth)
                        .heightIn(max = maxHeight)
                ) {
                  Box {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(conditionsScrollState)
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                    // Dialog title. X is identical to Cancel and discards the draft.
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            text = t("شروط قبول الطلب", "Order Conditions"),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        IconButton(
                            onClick = { showConditionsDialog = false },
                            modifier = Modifier.align(Alignment.CenterEnd)
                        ) {
                            Icon(Icons.Default.Close, t("إغلاق", "Close"), tint = Color.White)
                        }
                    }

                    // 0. Separate Conditions Switch Card
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1F22)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { tempSeparateEnabled = !tempSeparateEnabled }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .background(Color(0xFF26272B), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Settings,
                                        contentDescription = null,
                                        tint = if (tempSeparateEnabled) Color(0xFFD4AF37) else Color.Gray,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = t("شروط مخصصة لكل شركة", "Separate conditions per company"),
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Switch(
                                checked = tempSeparateEnabled,
                                onCheckedChange = { tempSeparateEnabled = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color(0xFFD4AF37),
                                    checkedTrackColor = Color(0xFF8B6E45).copy(alpha = 0.5f),
                                    uncheckedThumbColor = Color.LightGray,
                                    uncheckedTrackColor = Color(0xFF2C2D33)
                                )
                            )
                        }
                    }

                    // 0b. Company Tabs (Only when Separate Conditions is ON)
                    if (tempSeparateEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val jeenySelected = selectedProviderTab == com.example.automation.Provider.JEENY
                            val petraSelected = selectedProviderTab == com.example.automation.Provider.PETRA

                            // Jeeny Tab
                            Card(
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (jeenySelected) Color(0xFF8B6E45).copy(alpha = 0.25f) else Color(0xFF1E1F22)
                                ),
                                border = if (jeenySelected) BorderStroke(1.5.dp, Color(0xFFD4AF37)) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { selectedProviderTab = com.example.automation.Provider.JEENY }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(if (jeenySelected) Color(0xFFD4AF37) else Color.Gray, CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Jeeny • جيني",
                                        color = if (jeenySelected) Color(0xFFD4AF37) else Color.White,
                                        fontWeight = if (jeenySelected) FontWeight.Bold else FontWeight.Normal,
                                        fontSize = 14.sp
                                    )
                                }
                            }

                            // Petra Tab
                            Card(
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (petraSelected) Color(0xFF8B6E45).copy(alpha = 0.25f) else Color(0xFF1E1F22)
                                ),
                                border = if (petraSelected) BorderStroke(1.5.dp, Color(0xFFD4AF37)) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { selectedProviderTab = com.example.automation.Provider.PETRA }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .background(if (petraSelected) Color(0xFFD4AF37) else Color.Gray, CircleShape)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Petra • بترا",
                                        color = if (petraSelected) Color(0xFFD4AF37) else Color.White,
                                        fontWeight = if (petraSelected) FontWeight.Bold else FontWeight.Normal,
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        }
                    }

                    // 1. Price Condition Container
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1F22)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Header Row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Start
                                ) {
                                    Checkbox(
                                        checked = activePriceEnabled,
                                        onCheckedChange = { onPriceEnabledChange(it) },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = Color(0xFF10B981),
                                            uncheckedColor = Color.LightGray,
                                            checkmarkColor = Color.White
                                        )
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(t("تفعيل", "Enable"), color = Color.White, fontSize = 14.sp)
                                }
                                val priceCardTitle = if (tempSeparateEnabled) {
                                    val compName = if (selectedProviderTab == com.example.automation.Provider.JEENY) "Jeeny" else "Petra Ride"
                                    "${t("شرط السعر", "Price Condition")} • $compName"
                                } else {
                                    t("شرط السعر", "Price Condition")
                                }
                                Text(priceCardTitle, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }

                            // Price Inputs (Dinar & Quroosh with dot in between, forced LTR to keep Dinar on Left and Piastres on Right)
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Dinar (dinar) Column
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.width(60.dp)
                                    ) {
                                        BasicTextField(
                                            value = activeDinar,
                                            onValueChange = {
                                                val en = CurrencyHelper.toEnglishDigits(it)
                                                if (en.length <= 3 && en.all { c -> c.isDigit() }) onDinarChange(en)
                                            },
                                            textStyle = TextStyle(
                                                color = Color.White,
                                                fontSize = 24.sp,
                                                fontWeight = FontWeight.Bold,
                                                textAlign = TextAlign.Center
                                            ),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            cursorBrush = SolidColor(Color.White),
                                            modifier = Modifier.fillMaxWidth(),
                                            decorationBox = { innerTextField ->
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    innerTextField()
                                                }
                                            }
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(1.dp)
                                                .background(Color.White)
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(CurrencyHelper.getCurrencySymbol(context, appLanguage == "ar"), color = Color.Gray, fontSize = 12.sp)
                                    }

                                    Text(
                                        text = ".",
                                        color = Color.White,
                                        fontSize = 28.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                                    )

                                    // Quroosh (cents) Column
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.width(60.dp)
                                    ) {
                                        BasicTextField(
                                            value = activeQuroosh,
                                            onValueChange = {
                                                val en = CurrencyHelper.toEnglishDigits(it)
                                                if (en.length <= 2 && en.all { c -> c.isDigit() }) onQurooshChange(en)
                                            },
                                            textStyle = TextStyle(
                                                color = Color.White,
                                                fontSize = 24.sp,
                                                fontWeight = FontWeight.Bold,
                                                textAlign = TextAlign.Center
                                            ),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            cursorBrush = SolidColor(Color.White),
                                            modifier = Modifier.fillMaxWidth(),
                                            decorationBox = { innerTextField ->
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    innerTextField()
                                                }
                                            }
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(1.dp)
                                                .background(Color.White)
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(CurrencyHelper.getSubUnitSymbol(context, appLanguage == "ar"), color = Color.Gray, fontSize = 12.sp)
                                    }
                                }
                            }


                            // Price and ETA reuse the exact same comparison-choice component.
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ComparisonChoiceButton(
                                    label = t("أقل أو يساوي", "Less or Equal"),
                                    selected = !activePriceGreater,
                                    onClick = { onPriceGreaterChange(false) },
                                    modifier = Modifier.weight(1f),
                                )
                                ComparisonChoiceButton(
                                    label = t("أكبر أو يساوي", "Greater or Equal"),
                                    selected = activePriceGreater,
                                    onClick = { onPriceGreaterChange(true) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }

                    // 2. ETA (Time) Condition Container
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1F22)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            val timeCardTitle = if (tempSeparateEnabled) {
                                val compName = if (selectedProviderTab == com.example.automation.Provider.JEENY) "Jeeny" else "Petra Ride"
                                "${t("الوقت المقدر للوصول", "ETA Condition")} • $compName"
                            } else {
                                t("الوقت المقدر للوصول • دائماً مفعّل", "ETA Condition • Always active")
                            }
                            Text(
                                timeCardTitle,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.fillMaxWidth()
                            )

                            // Time Input
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(100.dp)
                            ) {
                                BasicTextField(
                                    value = activeTime,
                                    onValueChange = {
                                        val en = CurrencyHelper.toEnglishDigits(it)
                                        if (en.length <= 3 && en.all { c -> c.isDigit() }) onTimeChange(en)
                                    },
                                    textStyle = TextStyle(
                                        color = Color.White,
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center
                                    ),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    cursorBrush = SolidColor(Color.White),
                                    modifier = Modifier.fillMaxWidth(),
                                    decorationBox = { innerTextField ->
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            innerTextField()
                                        }
                                    }
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(Color.White)
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(t("الوقت بالدقائق", "Time in Mins"), color = Color.Gray, fontSize = 12.sp)
                            }

                            ComparisonChoiceButton(
                                label = t("أقل أو يساوي", "Less or Equal"),
                                selected = true,
                                onClick = null,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    // Bottom Buttons (Close & Save)
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFFFB72B),
                                    contentColor = Color(0xFF17191A)
                                ),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
                                onClick = {
                                    fun parsePrice(dinarStr: String, qurooshStr: String, fallbackPrice: Float): Pair<Float, Boolean> {
                                        val hasInput = dinarStr.isNotEmpty() || qurooshStr.isNotEmpty()
                                        if (!hasInput) return Pair(fallbackPrice, false)
                                        val d = dinarStr.toIntOrNull() ?: 0
                                        val q = qurooshStr.toIntOrNull() ?: 0
                                        return Pair(d + (q / 100f), true)
                                    }

                                    fun parseTime(timeStr: String, fallbackTime: Int): Pair<Int, Boolean> {
                                        if (timeStr.isEmpty()) return Pair(fallbackTime, false)
                                        val parsed = timeStr.toIntOrNull()
                                        if (parsed == null || parsed <= 0) return Pair(0, false)
                                        return Pair(parsed, true)
                                    }

                                    val (parsedUnifiedPrice, hasUnifiedPrice) = parsePrice(unifiedDinar, unifiedQuroosh, priceCondition)
                                    val (parsedUnifiedTime, hasUnifiedTime) = parseTime(unifiedTime, timeCondition)

                                    val (parsedJeenyPrice, hasJeenyPrice) = parsePrice(jeenyDinar, jeenyQuroosh, jeenyDraft.priceFloat)
                                    val (parsedJeenyTime, hasJeenyTime) = parseTime(jeenyTime, jeenyDraft.timeMinutes)

                                    val (parsedPetraPrice, hasPetraPrice) = parsePrice(petraDinar, petraQuroosh, petraDraft.priceFloat)
                                    val (parsedPetraTime, hasPetraTime) = parseTime(petraTime, petraDraft.timeMinutes)

                                    val editor = prefs.edit()
                                    editor.putBoolean(com.example.settings.OrderConditionsPrefs.KEY_SEPARATE_CONDITIONS_ENABLED, tempSeparateEnabled)

                                    // Unified
                                    editor.putFloat("price_condition", parsedUnifiedPrice)
                                    editor.putInt("time_condition", parsedUnifiedTime)
                                    editor.putBoolean("is_price_enabled", unifiedPriceEnabled)
                                    editor.putBoolean("is_price_greater", unifiedPriceGreater)
                                    editor.putBoolean("is_price_set", hasUnifiedPrice)
                                    editor.putBoolean("is_time_set", hasUnifiedTime)

                                    // Jeeny
                                    com.example.settings.OrderConditionsPrefs.saveDraft(
                                        editor,
                                        com.example.settings.OrderConditionsPrefs.PREFIX_JEENY,
                                        com.example.settings.ProviderConditionDraft(
                                            priceFloat = parsedJeenyPrice,
                                            isPriceSet = hasJeenyPrice,
                                            isPriceEnabled = jeenyPriceEnabled,
                                            isPriceGreater = jeenyPriceGreater,
                                            timeMinutes = parsedJeenyTime,
                                            isTimeSet = hasJeenyTime
                                        )
                                    )

                                    // Petra
                                    com.example.settings.OrderConditionsPrefs.saveDraft(
                                        editor,
                                        com.example.settings.OrderConditionsPrefs.PREFIX_PETRA,
                                        com.example.settings.ProviderConditionDraft(
                                            priceFloat = parsedPetraPrice,
                                            isPriceSet = hasPetraPrice,
                                            isPriceEnabled = petraPriceEnabled,
                                            isPriceGreater = petraPriceGreater,
                                            timeMinutes = parsedPetraTime,
                                            isTimeSet = hasPetraTime
                                        )
                                    )

                                    editor.apply()

                                    // Update local state in MainActivity
                                    isSeparateConditionsEnabled = tempSeparateEnabled
                                    priceCondition = parsedUnifiedPrice
                                    timeCondition = parsedUnifiedTime
                                    isPriceEnabled = unifiedPriceEnabled
                                    isPriceGreater = unifiedPriceGreater
                                    isPriceSet = hasUnifiedPrice
                                    isTimeSet = hasUnifiedTime

                                    showConditionsDialog = false
                                    Toast.makeText(context, t("تم حفظ شروط الطلبات بنجاح", "Order conditions saved successfully"), Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Text(t("حفظ", "Save"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            Button(
                                onClick = { showConditionsDialog = false },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF38393E),
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp)
                            ) {
                                Text(t("إلغاء", "Cancel"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    }
                    VerticalScrollIndicator(
                        conditionsScrollState,
                        Modifier.align(Alignment.CenterEnd).padding(vertical = 18.dp, horizontal = 5.dp)
                    )
                  }
                }
            }
        }
    }
}

@Composable
fun PermissionRow(
    title: String,
    subtitle: String,
    isGranted: Boolean,
    appLanguage: String,
    onRequest: () -> Unit
) {
    val isAr = appLanguage == "ar"
    val activeText = if (isAr) "نشط" else "Active"
    val enableText = if (isAr) "تفعيل" else "Enable"
    val textAlignment = TextAlign.Start
    val horizontalAlign = Alignment.Start

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            horizontalAlignment = horizontalAlign,
            modifier = Modifier.weight(1f)
        ) {
            Text(text = title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = textAlignment, modifier = Modifier.fillMaxWidth())
            Text(text = subtitle, fontSize = 11.sp, color = Color.White, lineHeight = 14.sp, textAlign = textAlignment, modifier = Modifier.fillMaxWidth())
        }
        Spacer(modifier = Modifier.width(12.dp))
        Button(
            onClick = onRequest,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isGranted) Color(0xFF2E7D32) else Color(0xFFFF5722)
            ),
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Icon(
                imageVector = if (isGranted) Icons.Default.CheckCircle else Icons.Default.Settings,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (isGranted) activeText else enableText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }
    }
}

@Composable
fun NativeStylePermissionDialog(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String? = null,
    allowText: String,
    dismissText: String,
    onAllow: () -> Unit,
    onDismiss: () -> Unit
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
        ) {
            Card(
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF303135)),
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Center bell-style Icon
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = Color(0xFFC4C6C9),
                        modifier = Modifier.size(36.dp)
                    )

                    // Title
                    Text(
                        text = title,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        lineHeight = 25.sp,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (description != null) {
                        Text(
                            text = description,
                            fontSize = 13.sp,
                            color = Color(0xFFC4C6C9),
                            textAlign = TextAlign.Center,
                            lineHeight = 17.sp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Buttons (stacked, rounded pills)
                    Button(
                        onClick = onAllow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFE1E2E4),
                            contentColor = Color(0xFF1C1B1F)
                        ),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Text(
                            text = allowText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFE1E2E4),
                            contentColor = Color(0xFF1C1B1F)
                        ),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Text(
                            text = dismissText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

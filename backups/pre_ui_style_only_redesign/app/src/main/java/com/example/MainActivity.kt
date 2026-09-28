package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope
import com.example.data.AppDatabase
import com.example.data.ConfigRepository
import com.example.service.AutoClickerService
import com.example.service.FirebaseManager
import com.example.service.DeviceManager
import com.example.service.DeviceCheck
import com.example.service.DeviceEligibility
import com.example.service.DeviceSecurity
import com.example.service.DeviceSessionPrefs
import com.example.service.CrashlyticsHelper
import com.example.service.CurrencyHelper
import com.example.service.SubscriptionWarningPolicy
import com.example.service.SubscriptionState
import com.example.service.SubscriptionStateStore
import com.example.service.SubscriptionStatus
import com.example.service.SubscriptionResiliencePolicy
import com.example.service.SubscriptionUiPolicy
import com.example.service.PhoneHelper
import com.example.service.PostAcceptNavigationPrefs
import com.example.service.TaxiApp
import com.example.service.TaxiAppPrefs
import com.example.settings.RejectSettings
import com.example.ui.AutoRideHomeScreen
import com.example.ui.AutoRideOptionsScreen
import com.example.ui.AutoRideProfileScreen
import com.example.ui.BlockedLocationsDraftDialog
import com.example.ui.OrderConditionSummary

import com.example.service.AppAnnouncement
import com.example.service.AppAnnouncementHelper
import com.example.service.AnnouncementDecision
import com.example.ui.AuthScreen
import com.example.ui.AutoClickerViewModel
import com.example.ui.AutoClickerViewModelFactory
import com.example.ui.theme.MyApplicationTheme
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

class MainActivity : ComponentActivity() {

    private var killSwitchListener: com.google.firebase.firestore.ListenerRegistration? = null

    private val viewModel: AutoClickerViewModel by lazy {
        val database = AppDatabase.getDatabase(applicationContext, lifecycleScope)
        val repository = ConfigRepository(database.configDao())
        ViewModelProvider(this, AutoClickerViewModelFactory(repository))[AutoClickerViewModel::class.java]
    }

    override fun attachBaseContext(newBase: Context) {
        val prefs = newBase.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
        val lang = prefs.getString("app_lang", "ar") ?: "ar"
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
        super.onCreate(savedInstanceState)
        if (TamperDetection.isAppTampered(this)) {
            val intent = Intent(this, TamperedActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivity(intent)
            finish()
            return
        }
        enableEdgeToEdge()
        FirebaseManager.initialize(applicationContext)
        CrashlyticsHelper.stage("firebase_initialized")

        if (intent?.getBooleanExtra("crashlytics_test", false) == true) {
            CrashlyticsHelper.recordTestReport()
            android.util.Log.d("CrashlyticsTest", "Non-fatal test report recorded")
        }

        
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
            var appLanguageState by remember { mutableStateOf(prefs.getString("app_lang", "ar") ?: "ar") }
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
            var startupPlansRequest by remember { mutableIntStateOf(0) }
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
                CrashlyticsHelper.stage("startup_begin")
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
                    CrashlyticsHelper.stage("startup_device_check")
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
                CrashlyticsHelper.stage("startup_security_checkpoint")
                val startupUid = FirebaseManager.currentFirestoreUid()
                CrashlyticsHelper.log("startup auth uid=${startupUid != null}")
                DeviceManager.performStartupVerification(applicationContext) { verdict ->
                    CrashlyticsHelper.log("startup verification verdict=$verdict")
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
                            CrashlyticsHelper.stage("startup_active_enter_app")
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
                            startupBlockTrialEnded = SubscriptionUiPolicy.shouldShowExpiredDialog(startupSubscriptionState)
                        }
                        DeviceManager.STARTUP_SUBSCRIPTION_ENDED -> {
                            startupSubscriptionState = SubscriptionStateStore.load(
                                DeviceSessionPrefs.get(applicationContext), FirebaseManager.currentFirestoreUid(),
                                DeviceManager.getEffectiveNow(DeviceSessionPrefs.get(applicationContext)))
                            startupBlockSubEnded = SubscriptionUiPolicy.shouldShowExpiredDialog(startupSubscriptionState)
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

            // ⛔ Trial / Subscription ended popups over the loading screen
            if (isStartupLoading && SubscriptionUiPolicy.shouldShowExpiredDialog(startupSubscriptionState)) {
                val blockDirection = if (appLanguageState == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides blockDirection) {
                    AlertDialog(
                        onDismissRequest = { /* Dismiss via buttons only */ },
                        title = {
                            Text(
                                text = if (startupBlockTrialEnded)
                                    (if (appLanguageState == "ar") "انتهت الفترة التجريبية المجانية" else "Your Free Trial Has Ended")
                                else
                                    (if (appLanguageState == "ar") "انتهى اشتراكك" else "Your Subscription Has Ended"),
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Text(
                                text = if (appLanguageState == "ar") "قم بتجديد الاشتراك للاستمرار في استخدام التطبيق." else "Renew your subscription to continue using the app.",
                                color = Color(0xFFB0B0B0)
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    startupBlockTrialEnded = false
                                    startupBlockSubEnded = false
                                    isStartupLoading = false
                                    startupPlansRequest++
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8B6E45))
                            ) {
                                Text(
                                    text = if (appLanguageState == "ar") "تجديد الاشتراك" else "Renew Subscription",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                startupBlockTrialEnded = false
                                startupBlockSubEnded = false
                                finish()
                            }) {
                                Text(text = if (appLanguageState == "ar") "إغلاق" else "Close", color = Color.Gray)
                            }
                        },
                        containerColor = Color(0xFF1F1F26)
                    )
                }
            }

            // While the verified-expired flow is visible, observe server-backed
            // renewal changes. A transition to ACTIVE dismisses the stale dialog
            // and re-runs the complete startup/ownership verification.
            DisposableEffect(isLoggedInState, startupBlockTrialEnded, startupBlockSubEnded) {
                var renewalRegistration: com.google.firebase.firestore.ListenerRegistration? = null
                if (isLoggedInState && (startupBlockTrialEnded || startupBlockSubEnded)) {
                    renewalRegistration = DeviceManager.listenToSubscriptionFromFirestore(applicationContext) { state ->
                        if (state.status == SubscriptionStatus.ACTIVE) {
                            startupSubscriptionState = state
                            startupBlockTrialEnded = false
                            startupBlockSubEnded = false
                            startupCheckTrigger++
                        }
                    }
                }
                onDispose { renewalRegistration?.remove() }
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
                    val db = FirebaseManager.firestore
                    if (db != null) {
                        android.util.Log.i("Announcement", "ANNOUNCEMENT_LISTENER_STARTED")

                        registration = db.collection("app_announcements")
                            .whereEqualTo("active", true)
                            .orderBy("createdAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
                            .limit(1)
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
                                        text = if (appLanguageState == "ar") "أوتو رايد كليكر" else "Auto Ride Clicker",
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
                            CrashlyticsHelper.stage(if (isLoggedInState) "transition_to_main" else "transition_to_auth")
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
                                    pendingPlansRequest = startupPlansRequest,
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
                                                                "1. إخلاء المسؤولية الكامل: نحن لسنا مسؤولين عن أي شيء يحدث مع تطبيقات التوصيل وحساباتها، وأنا مجرد تطبيق يسمى Auto Ride وليس لدي أي علاقة بأي تطبيق آخر.\n\n" +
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
    pendingPlansRequest: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isAccessibilityEnabled by viewModel.isAccessibilityEnabled.collectAsState()
    val isOverlayEnabled by viewModel.isOverlayEnabled.collectAsState()
    val isBatteryIgnoring by viewModel.isBatteryIgnoring.collectAsState()
    val areNotificationsEnabled by viewModel.areNotificationsEnabled.collectAsState()
    val configs by viewModel.allConfigs.collectAsState()
    val activeConfig by viewModel.activeConfig.collectAsState()
    val targets by viewModel.activeTargets.collectAsState()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.checkPermissions(context)
    }

    // Preferences & Interactive UI States
    val prefs = remember { DeviceSessionPrefs.get(context) }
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
    var showSubscriptionPlansDialog by remember { mutableStateOf(false) }
    var showCliqDetailsDialog by remember { mutableStateOf(false) }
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
            if (AutoClickerService.isOverlayActive &&
                resolved.status != SubscriptionStatus.ACTIVE
            ) {
                val intent = Intent(context, AutoClickerService::class.java).apply {
                    action = AutoClickerService.ACTION_STOP_OVERLAY
                }
                context.startService(intent)
                if (resolved.status == SubscriptionStatus.EXPIRED) {
                    Toast.makeText(context, t("تم إيقاف التطبيق لانتهاء الاشتراك!", "App stopped because the subscription expired!"), Toast.LENGTH_LONG).show()
                }
            }
            kotlinx.coroutines.delay(5000) // Re-evaluate every 5 seconds against the anchored clock
            runningMaxKnownNow = DeviceManager.getEffectiveNow(prefs)
        }
    }

    // 🔁 Consume one-shot request from the startup "Renew" button to open the plans dialog
    LaunchedEffect(pendingPlansRequest) {
        if (pendingPlansRequest > 0) {
            showSubscriptionPlansDialog = true
        }
    }
    var priceCondition by remember { mutableStateOf(prefs.getFloat("price_condition", 2.50f)) }
    var timeCondition by remember { mutableIntStateOf(prefs.getInt("time_condition", 0)) }
    var soundOnAccept by remember { mutableStateOf(prefs.getBoolean("sound_on_accept", true)) }
    var postAcceptNavigationEnabled by remember {
        mutableStateOf(PostAcceptNavigationPrefs.isEnabled(context))
    }
    var rejectWithX by remember { mutableStateOf(prefs.getBoolean("reject_order_with_x", false)) }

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

    // Price and ETA are independently optional and retain their selected comparison direction.
    var isPriceEnabled by remember { mutableStateOf(prefs.getBoolean("is_price_enabled", true)) }
    var isPriceGreater by remember { mutableStateOf(prefs.getBoolean("is_price_greater", true)) }
    var isTimeEnabled by remember { mutableStateOf(prefs.getBoolean("is_time_enabled", true)) }
    var isTimeGreater by remember { mutableStateOf(prefs.getBoolean("is_time_greater", false)) }

    var isPriceSet by remember { mutableStateOf(prefs.getBoolean("is_price_set", false)) }
    var isTimeSet by remember { mutableStateOf(prefs.getBoolean("is_time_set", false)) }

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
                "is_time_enabled" -> isTimeEnabled = sharedPreferences.getBoolean("is_time_enabled", true)
                "is_time_greater" -> isTimeGreater = sharedPreferences.getBoolean("is_time_greater", false)
                "is_price_set" -> isPriceSet = sharedPreferences.getBoolean("is_price_set", false)
                "is_time_set" -> isTimeSet = sharedPreferences.getBoolean("is_time_set", false)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    // Dialog & overlay view states
    var showAddDialog by remember { mutableStateOf(false) }
    var showEditDialog by remember { mutableStateOf(false) }
    var showConditionsDialog by remember { mutableStateOf(false) }
    var showBlockedLocationsDialog by remember { mutableStateOf(false) }
    var showPermissionsDialog by remember { mutableStateOf(false) }
    var showFullUserProfileScreen by remember { mutableStateOf(false) }
    var profileAccountId by remember { mutableStateOf("") }
    var profilePhone by remember { mutableStateOf("") }
    var profileEmail by remember { mutableStateOf("") }

    // Sync subscription status from Firestore immediately whenever the user opens the profile screen
    LaunchedEffect(showFullUserProfileScreen) {
        if (showFullUserProfileScreen) {
            profileAccountId = FirebaseManager.firebaseAuth?.currentUser?.uid.orEmpty()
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
    val isOverlayActiveState by AutoClickerService.isOverlayActiveFlow.collectAsState()

    // Check permissions on screen resume / lifecycle start
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        viewModel.checkPermissions(context)
    }

    // Trigger native permission requests and native-looking custom dialogs sequentially
    LaunchedEffect(isAccessibilityEnabled, isOverlayEnabled, isBatteryIgnoring, areNotificationsEnabled,
                   hasRequestedNotifications, hasRequestedBattery, hasRequestedOverlay, hasRequestedAccessibility) {
        
        // 1. Native Notification Permission first (on API 33+)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            val hasNotificationPermission = androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!hasNotificationPermission && !hasRequestedNotifications) {
                hasRequestedNotifications = true
                permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                return@LaunchedEffect
            }
        }
        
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

    Box(modifier = modifier.fillMaxSize()) {
        when {
            showFullUserProfileScreen -> AutoRideProfileScreen(
                isArabic = appLanguage == "ar",
                accountId = profileAccountId,
                phone = profilePhone,
                email = profileEmail,
                subscriptionStatus = subscriptionState.status,
                subscriptionRemaining = formatRelativeRemainingTime(subscriptionExpiresAtMs, appLanguage),
                onBack = { showFullUserProfileScreen = false },
                onCopyAccountId = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Account ID", profileAccountId))
                },
                onResubscribe = { showSubscriptionPlansDialog = true },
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
                    context.startService(Intent(context, AutoClickerService::class.java).apply {
                        action = AutoClickerService.ACTION_STOP_OVERLAY
                    })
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
                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                },
                onAccessibilityFix = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                onBatteryFix = {
                    val action = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
                    } else Settings.ACTION_SETTINGS
                    context.startActivity(Intent(action).apply {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) data = Uri.parse("package:${context.packageName}")
                    })
                },
                onNotificationsFix = {
                    val intent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                    } else {
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    }
                    context.startActivity(intent)
                },
                onLanguageSelected = onLanguageChanged
            )
            else -> AutoRideHomeScreen(
                isArabic = appLanguage == "ar",
                isRunning = isOverlayActiveState,
                selectedTaxi = selectedTaxiApp,
                soundEnabled = soundOnAccept,
                rejectEnabled = rejectWithX,
                navigationEnabled = postAcceptNavigationEnabled,
                conditionSummary = OrderConditionSummary.format(
                    isArabic = appLanguage == "ar",
                    priceEnabled = isPriceEnabled,
                    priceGreater = isPriceGreater,
                    price = priceCondition,
                    timeEnabled = isTimeEnabled,
                    timeGreater = isTimeGreater,
                    timeMinutes = timeCondition
                ),
                blockedLocations = blockedLocations.toList().sorted(),
                onProfile = { showFullUserProfileScreen = true },
                onOptions = { showPermissionsDialog = true },
                onRunToggle = {
                    if (subscriptionState.status == SubscriptionStatus.EXPIRED) {
                        showSubscriptionPlansDialog = true
                    } else if (!SubscriptionUiPolicy.canUseProtectedAutomation(subscriptionState)) {
                        Toast.makeText(context, t("تعذر التحقق من الاشتراك", "Subscription could not be verified"), Toast.LENGTH_LONG).show()
                    } else if (!isAccessibilityEnabled || !isOverlayEnabled) {
                        showPermissionsDialog = true
                    } else if (!isPriceSet && isPriceEnabled || !isTimeSet && isTimeEnabled) {
                        showConditionsDialog = true
                    } else {
                        val action = if (isOverlayActiveState) AutoClickerService.ACTION_STOP_OVERLAY else AutoClickerService.ACTION_START_OVERLAY
                        context.startService(Intent(context, AutoClickerService::class.java).apply { this.action = action })
                    }
                },
                onTaxiSelected = {
                    selectedTaxiApp = it
                    TaxiAppPrefs.write(context, it)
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
                onBlockedLocations = { showBlockedLocationsDialog = true }
            )
        }

        if (false) LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(bottom = 32.dp, top = 8.dp)
        ) {
            // 1. Header Bar: Profile Icon (Left), Title (Middle), Language + Menu (Right)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Left: Profile button
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF1E1E24))
                            .clickable { showFullUserProfileScreen = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = t("الملف الشخصي", "User Profile"),
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    // Middle: Auto Ride Title
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Auto Ride",
                            color = Color(0xFF8B6E45),
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Right: Language Toggle + Menu button
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Language Toggle Chip
                        Box(
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1E1E24))
                                .clickable {
                                    val newLang = if (appLanguage == "ar") "en" else "ar"
                                    try {
                                        val locale = java.util.Locale(newLang)
                                        java.util.Locale.setDefault(locale)
                                        val config = context.resources.configuration
                                        config.setLocale(locale)
                                        context.resources.updateConfiguration(config, context.resources.displayMetrics)
                                    } catch (e: Exception) {
                                        e.printStackTrace()
                                    }
                                    onLanguageChanged(newLang)
                                }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (appLanguage == "ar") "EN" else "عربي",
                                color = Color(0xFF8B6E45),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        // Menu button
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1E1E24))
                                .clickable { showPermissionsDialog = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Menu,
                                contentDescription = t("القائمة", "Settings"),
                                tint = Color.White,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
            }

            // 2. Big Run App Circular Button
            item {
                val isAccessEnabled = isAccessibilityEnabled && isOverlayEnabled
                val isOverlayActive = isOverlayActiveState

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(220.dp)
                            .clip(CircleShape)
                            .background(if (isOverlayActive) Color(0xFFEF5858) else Color(0xFF8B6E45))
                            .clickable {
                                if (subscriptionState.status == SubscriptionStatus.EXPIRED) {
                                    showSubscriptionPlansDialog = true
                                    Toast.makeText(context, t("الرجاء تفعيل الاشتراك أولاً لتشغيل التطبيق!", "Please activate your subscription first to run the app!"), Toast.LENGTH_LONG).show()
                                } else if (!SubscriptionUiPolicy.canUseProtectedAutomation(subscriptionState)) {
                                    Toast.makeText(context, t("تعذر التحقق من الاشتراك. تحقق من الاتصال ثم أعد المحاولة.", "Subscription could not be verified. Check your connection and retry."), Toast.LENGTH_LONG).show()
                                } else if (!isAccessEnabled) {
                                    showPermissionsDialog = true
                                    Toast.makeText(context, t("الرجاء تفعيل صلاحيات الوصول أولاً!", "Please enable accessibility permissions first!"), Toast.LENGTH_SHORT).show()
                                } else if (!isPriceSet || !isTimeSet) {
                                    showConditionsDialog = true
                                    Toast.makeText(context, t("الرجاء إدخال السعر والوقت المطلوبة أولاً!", "Please enter the required price and time first!"), Toast.LENGTH_LONG).show()
                                } else {
                                    if (isOverlayActive) {
                                        // Stop Overlay
                                        val intent = Intent(context, AutoClickerService::class.java).apply {
                                            action = AutoClickerService.ACTION_STOP_OVERLAY
                                        }
                                        context.startService(intent)
                                        CrashlyticsHelper.stage("service_stop_requested")
                                        Toast.makeText(context, t("تم إيقاف التطبيق", "App stopped"), Toast.LENGTH_SHORT).show()
                                    } else {
                                        // Start Overlay
                                        val intent = Intent(context, AutoClickerService::class.java).apply {
                                            action = AutoClickerService.ACTION_START_OVERLAY
                                        }
                                        context.startService(intent)
                                        CrashlyticsHelper.stage("service_start_requested")
                                        Toast.makeText(context, t("تم تشغيل التطبيق بنجاح", "App started successfully"), Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        // Inner circle stroke (clean white)
                        Box(
                            modifier = Modifier
                                .size(190.dp)
                                .border(3.dp, Color.White.copy(alpha = 0.6f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isOverlayActive) t("إيقاف التطبيق", "Stop App") else t("Run App", "Run App"),
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            // 4. Sound Checkbox Row centered horizontally
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            val newValue = !soundOnAccept
                            soundOnAccept = newValue
                            prefs.edit().putBoolean("sound_on_accept", newValue).apply()
                            if (!newValue) {
                                com.example.service.SoundHelper.stopAcceptSound()
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = t("صوت عند قبول الطلب", "Sound on Order Acceptance"),
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (soundOnAccept) t("مفعل", "Enabled") else t("غير مفعل", "Disabled"),
                            color = Color.White,
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Checkbox(
                        checked = soundOnAccept,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(
                            checkedColor = Color(0xFF8B6E45),
                            uncheckedColor = Color.LightGray,
                            checkmarkColor = Color(0xFF17191A)
                        )
                    )
                }
            }

            // Automatic provider navigation after a confirmed Accept.
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            val newValue = !postAcceptNavigationEnabled
                            postAcceptNavigationEnabled = newValue
                            PostAcceptNavigationPrefs.write(context, newValue)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = t("فتح الملاحة بعد قبول الطلب", "Open Navigation After Accept"),
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (postAcceptNavigationEnabled) t("مفعل", "Enabled") else t("غير مفعل", "Disabled"),
                            color = Color.White,
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Checkbox(
                        checked = postAcceptNavigationEnabled,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(
                            checkedColor = Color(0xFF8B6E45),
                            uncheckedColor = Color.LightGray,
                            checkmarkColor = Color(0xFF17191A)
                        )
                    )
                }
            }

            // 4a. Taxi App Chooser — exactly ONE selection mode is active (mutually exclusive
            // radio buttons). ALL_SUPPORTED intentionally maps that one mode to both production apps.
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A21)),
                    border = BorderStroke(1.dp, Color(0xFF8B6E45).copy(alpha = 0.3f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = t("تطبيق التكسي", "Taxi App"),
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = t("اختر تطبيق التكسي الذي سيكتشفه التطبيق", "Choose which taxi app Auto Ride detects."),
                            color = Color(0xFFB8B8B8),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selectedTaxiApp == TaxiApp.JEENY) Color(0xFF8B6E45).copy(alpha = 0.16f) else Color(0xFF222229))
                                .clickable {
                                    selectedTaxiApp = TaxiApp.JEENY
                                    TaxiAppPrefs.write(context, TaxiApp.JEENY)
                                }
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedTaxiApp == TaxiApp.JEENY,
                                onClick = {
                                    selectedTaxiApp = TaxiApp.JEENY
                                    TaxiAppPrefs.write(context, TaxiApp.JEENY)
                                },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = Color(0xFF8B6E45),
                                    unselectedColor = Color.LightGray
                                )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = t("جيني", "Jeeny"),
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selectedTaxiApp == TaxiApp.PETRA_RIDE) Color(0xFF8B6E45).copy(alpha = 0.16f) else Color(0xFF222229))
                                .clickable {
                                    selectedTaxiApp = TaxiApp.PETRA_RIDE
                                    TaxiAppPrefs.write(context, TaxiApp.PETRA_RIDE)
                                }
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedTaxiApp == TaxiApp.PETRA_RIDE,
                                onClick = {
                                    selectedTaxiApp = TaxiApp.PETRA_RIDE
                                    TaxiAppPrefs.write(context, TaxiApp.PETRA_RIDE)
                                },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = Color(0xFF8B6E45),
                                    unselectedColor = Color.LightGray
                                )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = t("بترا رايد", "Petra Ride"),
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selectedTaxiApp == TaxiApp.ALL_SUPPORTED) Color(0xFF8B6E45).copy(alpha = 0.16f) else Color(0xFF222229))
                                .clickable {
                                    selectedTaxiApp = TaxiApp.ALL_SUPPORTED
                                    TaxiAppPrefs.write(context, TaxiApp.ALL_SUPPORTED)
                                }
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedTaxiApp == TaxiApp.ALL_SUPPORTED,
                                onClick = {
                                    selectedTaxiApp = TaxiApp.ALL_SUPPORTED
                                    TaxiAppPrefs.write(context, TaxiApp.ALL_SUPPORTED)
                                },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = Color(0xFF8B6E45),
                                    unselectedColor = Color.LightGray
                                )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.taxi_app_all_supported),
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        if (selectedTaxiApp == TaxiApp.PETRA_RIDE) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = t("سيتم البحث عن الطلبات المطابقة في بترا رايد", "Auto Ride will scan for matching orders in Petra Ride"),
                                color = Color(0xFFB8B8B8),
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // 4b. Blocked Locations — prevents automatic acceptance for the listed locations.
            // A blocked-location match overrides both accept and reject: the order is left for the
            // user to decide manually. Supported locations persist in SharedPreferences and are
            // readable as both Arabic and English location names.
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A21)),
                    border = BorderStroke(1.dp, Color(0xFF8B6E45).copy(alpha = 0.3f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = t("المواقع المحظورة", "Blocked Locations"),
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = t("أضف أماكن لا تريد قبولها تلقائيًا", "Add places you don't want to automatically accept."),
                            color = Color(0xFFB8B8B8),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        // Location text field + Add button
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = blockedLocationInput,
                                onValueChange = { blockedLocationInput = it },
                                placeholder = {
                                    Text(
                                        text = t("اسم الموقع", "Location name"),
                                        color = Color(0xFF7A7A7A),
                                        fontSize = 14.sp
                                    )
                                },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = Color(0xFF222229),
                                    unfocusedContainerColor = Color(0xFF222229),
                                    focusedBorderColor = Color(0xFF8B6E45),
                                    unfocusedBorderColor = Color(0xFF4A4A54),
                                    cursorColor = Color(0xFF8B6E45),
                                    focusedTextColor = Color.White,
                                    unfocusedTextColor = Color.White
                                ),
                                textStyle = TextStyle(fontSize = 14.sp)
                            )
                            Button(
                                onClick = {
                                    val raw = blockedLocationInput.trim()
                                    if (raw.isEmpty()) return@Button
                                    val normalized = com.example.location.BlockedLocationMatcher.normalize(raw)
                                    val current = blockedLocations.toMutableSet()
                                    if (current.any { com.example.location.BlockedLocationMatcher.normalize(it) == normalized }) {
                                        blockedLocationInput = ""
                                        return@Button
                                    }
                                    current.add(raw)
                                    com.example.location.BlockedLocationPrefs.save(context, current)
                                    blockedLocations = current.toSet()
                                    blockedLocationInput = ""
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8B6E45)),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)
                            ) {
                                Text(
                                    text = t("إضافة", "Add"),
                                    color = Color(0xFF17191A),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        // Saved locations list
                        if (blockedLocations.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = t("المحفوظة:", "Saved:"),
                                    color = Color(0xFFB8B8B8),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            blockedLocations.forEach { loc ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF222229))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = loc,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            val current = blockedLocations.toMutableSet()
                                            current.remove(loc)
                                            com.example.location.BlockedLocationPrefs.save(context, current)
                                            blockedLocations = current.toSet()
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = t("إزالة", "Remove"),
                                            tint = Color(0xFFB8B8B8),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 5. Card 2: Order Acceptance Conditions (with centered title/text and Edit Conditions button)
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF141419)),
                    border = BorderStroke(1.dp, Color(0xFF8B6E45).copy(alpha = 0.3f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = t("شروط قبول الطلب", "Order Acceptance Conditions"),
                            color = Color(0xFF8B6E45),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        val currSym = CurrencyHelper.getCurrencySymbol(context, appLanguage == "ar")
                        val priceLabel = if (!isPriceEnabled) {
                            t("السعر: غير مفعل", "Price: Disabled")
                        } else run {
                            val comparison = if (isPriceGreater) t("أكبر من أو يساوي", "Greater than or equal to") else t("أقل من أو يساوي", "Less than or equal to")
                            if (isPriceSet) {
                                val formattedPrice = "\u200E" + String.format(java.util.Locale.ENGLISH, "%.2f", priceCondition) + "\u200E"
                                t("السعر: $comparison $formattedPrice $currSym", "Price: $comparison $formattedPrice $currSym")
                            } else {
                                t("السعر: $comparison $currSym", "Price: $comparison $currSym")
                            }
                        }
                        Text(
                            text = priceLabel,
                            color = Color.White,
                            fontSize = 17.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        val timeLabel = if (isTimeSet) {
                            val formattedTime = "\u200E" + String.format(java.util.Locale.ENGLISH, "%d", timeCondition) + "\u200E"
                            t("الوقت: أقل من أو يساوي $formattedTime دقيقة", "Time: Less than or equal to $formattedTime mins")
                        } else {
                            t("الوقت: أقل من أو يساوي دقيقة", "Time: Less than or equal to mins")
                        }
                        Text(
                            text = timeLabel,
                            color = Color.White,
                            fontSize = 17.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Button(
                            onClick = { showConditionsDialog = true },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8B6E45)),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 12.dp)
                        ) {
                            Text(
                                text = t("تعديل الشروط", "Edit Conditions"),
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // 6. Reject Non-Matching Orders Checkbox Row centered horizontally
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            val newValue = !rejectWithX
                            rejectWithX = newValue
                            prefs.edit().putBoolean("reject_order_with_x", newValue).apply()
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = t("إلغاء الطلبات غير المطابقة", "Reject Non-Matching Orders"),
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (rejectWithX) t("مفعل", "Enabled") else t("غير مفعل", "Disabled"),
                            color = Color.White,
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Checkbox(
                        checked = rejectWithX,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(
                            checkedColor = Color(0xFF8B6E45),
                            uncheckedColor = Color.LightGray,
                            checkmarkColor = Color(0xFF17191A)
                        )
                    )
                }
            }

        }

        // 8a. Native-looking custom permission dialogs (shown sequentially)
        if (showBatteryNativeDialog) {
            NativeStylePermissionDialog(
                icon = androidx.compose.material.icons.Icons.Default.Notifications,
                title = t("هل تريد السماح لـ Auto Ride بتجاهل تحسين البطارية؟", "Allow Auto Ride to ignore battery optimizations?"),
                description = t("يسمح هذا لخدمة أوتو رايد بالعمل باستمرار في الخلفية لضمان التقاط الطلبات بدون انقطاع.", "This allows the Auto Ride service to run continuously in the background to ensure seamless order capture."),
                allowText = t("سماح", "Allow"),
                dismissText = t("عدم السماح", "Don't allow"),
                onAllow = {
                    showBatteryNativeDialog = false
                    hasRequestedBattery = true
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        try {
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            try {
                                context.startActivity(fallbackIntent)
                            } catch (ex: Exception) {
                                // Ignore
                            }
                        }
                    } else {
                        val intent = Intent(Settings.ACTION_SETTINGS)
                        try {
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            // Ignore
                        }
                    }
                },
                onDismiss = {
                    showBatteryNativeDialog = false
                    hasRequestedBattery = true
                }
            )
        }

        if (showOverlayNativeDialog) {
            NativeStylePermissionDialog(
                icon = androidx.compose.material.icons.Icons.Default.Notifications,
                title = t("هل تريد السماح لـ Auto Ride بالظهور فوق التطبيقات الأخرى؟", "Allow Auto Ride to display over other apps?"),
                description = t("يسمح هذا لـ Auto Ride برسم لوحة التحكم العائمة وبدء وإيقاف الخدمة فوق تطبيق التاكسي.", "This allows Auto Ride to draw the floating control bar and start/stop the service over the taxi app."),
                allowText = t("سماح", "Allow"),
                dismissText = t("عدم السماح", "Don't allow"),
                onAllow = {
                    showOverlayNativeDialog = false
                    hasRequestedOverlay = true
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                    try {
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        // Fallback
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
                icon = androidx.compose.material.icons.Icons.Default.Notifications,
                title = t("هل تريد السماح لـ Auto Ride باستخدام خدمة إمكانية الوصول؟", "Allow Auto Ride to use Accessibility Service?"),
                description = t("يسمح هذا لـ Auto Ride بمحاكاة النقرات التلقائية لقبول الطلبات تلقائياً وبأقصى سرعة.", "This allows Auto Ride to simulate automatic clicks to accept orders automatically and at maximum speed."),
                allowText = t("سماح", "Allow"),
                dismissText = t("عدم السماح", "Don't allow"),
                onAllow = {
                    showAccessibilityNativeDialog = false
                    hasRequestedAccessibility = true
                    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    try {
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        // Fallback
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
                normalize = com.example.location.BlockedLocationMatcher::normalize,
                onDismiss = { showBlockedLocationsDialog = false },
                onSave = { saved ->
                    com.example.location.BlockedLocationPrefs.save(context, saved)
                    blockedLocations = saved
                    showBlockedLocationsDialog = false
                }
            )
        }

        // 8. Permissions settings Dialog Popup (legacy layout retained but no longer rendered)
        if (false && showPermissionsDialog) {
            Dialog(onDismissRequest = { showPermissionsDialog = false }) {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E24)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentHeight()
                        .padding(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp)
                            .navigationBarsPadding()
                            .imePadding(),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // Header of Settings
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { showPermissionsDialog = false }) {
                                Icon(imageVector = Icons.Default.Close, contentDescription = t("اغلاق", "Close"), tint = Color.White)
                            }
                            Text(
                                text = t("⚙️ إعدادات الصلاحيات", "⚙️ Permissions Settings"),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }

                        // Accessibility & Overlay Permissions checks
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF141419)),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = t("📋 الصلاحيات المطلوبة للتشغيل", "📋 Required Permissions"),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    textAlign = textEnd,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                PermissionRow(
                                    title = t("الظهور فوق التطبيقات", "Display Over Apps"),
                                    subtitle = t("مطلوب لعرض لوحة النقر العائمة", "Required for drawing overlays"),
                                    isGranted = isOverlayEnabled,
                                    appLanguage = appLanguage,
                                    onRequest = {
                                        val intent = Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                        context.startActivity(intent)
                                    }
                                )
                                HorizontalDivider(color = Color(0xFF2E2E38))
                                PermissionRow(
                                    title = t("إمكانية الوصول", "Accessibility Service"),
                                    subtitle = t("مطلوب لتنفيذ النقرات التلقائية", "Required to auto-click accept buttons"),
                                    isGranted = isAccessibilityEnabled,
                                    appLanguage = appLanguage,
                                    onRequest = {
                                        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                        context.startActivity(intent)
                                    }
                                )
                                HorizontalDivider(color = Color(0xFF2E2E38))
                                PermissionRow(
                                    title = t("إعدادات البطارية", "Battery Settings"),
                                    subtitle = t("إيقاف تحسين البطارية لضمان استمرارية العمل في الخلفية", "Disable optimization to run seamlessly in the background"),
                                    isGranted = isBatteryIgnoring,
                                    appLanguage = appLanguage,
                                    onRequest = {
                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                                            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                                data = Uri.parse("package:${context.packageName}")
                                            }
                                            try {
                                                context.startActivity(intent)
                                            } catch (e: Exception) {
                                                val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                                try {
                                                    context.startActivity(fallbackIntent)
                                                } catch (ex: Exception) {
                                                    // Ignore
                                                }
                                            }
                                        } else {
                                            val intent = Intent(Settings.ACTION_SETTINGS)
                                            try {
                                                context.startActivity(intent)
                                            } catch (e: Exception) {
                                                // Ignore
                                            }
                                        }
                                    }
                                )
                                HorizontalDivider(color = Color(0xFF2E2E38))
                                PermissionRow(
                                    title = t("إشعارات التطبيق", "App Notifications"),
                                    subtitle = t("السماح بالتنبيهات الصوتية لاستقبال الطلبات الجديدة", "Allow alerts for new orders"),
                                    isGranted = areNotificationsEnabled,
                                    appLanguage = appLanguage,
                                    onRequest = {
                                        val intent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                            }
                                        } else {
                                            Intent("android.settings.APP_NOTIFICATION_SETTINGS").apply {
                                                putExtra("app_package", context.packageName)
                                                putExtra("app_uid", context.applicationInfo.uid)
                                            }
                                        }
                                        try {
                                            context.startActivity(intent)
                                        } catch (e: Exception) {
                                            val appDetailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                data = Uri.parse("package:${context.packageName}")
                                            }
                                            try {
                                                context.startActivity(appDetailsIntent)
                                            } catch (ex: Exception) {
                                                try {
                                                    context.startActivity(Intent(Settings.ACTION_SETTINGS))
                                                } catch (anyEx: Exception) {
                                                    // Ignore
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // 8b. Full Screen User Profile & Subscription Page
        if (false && showFullUserProfileScreen) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF121314))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { /* Consume background clicks to prevent pass-through */ }
                        .padding(24.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        // Header Row with Centered Title "Profile"
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                IconButton(
                                    onClick = { showFullUserProfileScreen = false },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .background(Color(0xFF1E1F22), RoundedCornerShape(12.dp))
                                        .align(Alignment.CenterStart)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowBack,
                                        contentDescription = t("رجوع", "Back"),
                                        tint = Color.White
                                    )
                                }
                                Text(
                                    text = t("الملف الشخصي", "Profile"),
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        // Card 1: Account Login Info & Phone Number
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1F22)),
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(1.dp, Color(0xFF26272B))
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                    horizontalAlignment = Alignment.Start
                                ) {
                                    Text(
                                        text = t("🔑 معلومات الحساب", "🔑 Account Information"),
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF4DD0E1),
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = TextAlign.Start
                                    )

                                    Text(
                                        text = t("الرقم التعريفي للحساب: #TC-48209", "Account ID: #TC-48209"),
                                        color = Color.White.copy(alpha = 0.9f),
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = TextAlign.Start
                                    )

                                    HorizontalDivider(color = Color(0xFF26272B), thickness = 1.dp)

                                    val phoneDisplay = com.example.service.DeviceSessionPrefs.get(context).getString("user_phone", "") ?: ""
                                    val finalPhoneDisplay = if (phoneDisplay.isBlank() || (phoneDisplay.length <= 4 && phoneDisplay.startsWith("+"))) {
                                        "+966000"
                                    } else {
                                        phoneDisplay
                                    }

                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = Alignment.Start,
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = t("رقم الهاتف الموثق", "Verified Phone Number"),
                                            color = Color(0xFF9E9E9E),
                                            fontSize = 14.sp,
                                            textAlign = TextAlign.Start,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Text(
                                            text = finalPhoneDisplay,
                                            style = androidx.compose.ui.text.TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                                            color = Color.White,
                                            fontSize = 22.sp,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Start,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }

                                    HorizontalDivider(color = Color(0xFF26272B), thickness = 1.dp)

                                    val fbEmail = FirebaseManager.firebaseAuth?.currentUser?.email ?: ""
                                    val emailDisplay = com.example.service.DeviceSessionPrefs.get(context).getString("user_email", "") ?: ""
                                    val finalEmailDisplay = when {
                                        fbEmail.isNotBlank() -> fbEmail
                                        emailDisplay.isNotBlank() -> emailDisplay
                                        else -> "email@gmail.com"
                                    }

                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = Alignment.Start,
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = t("البريد الإلكتروني الموثق", "Verified Email Address"),
                                            color = Color(0xFF9E9E9E),
                                            fontSize = 14.sp,
                                            textAlign = TextAlign.Start,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Text(
                                            text = finalEmailDisplay,
                                            style = androidx.compose.ui.text.TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                                            color = Color.White,
                                            fontSize = 22.sp,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Start,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))
                                }
                            }
                        }

                        // Join WhatsApp Group Button
                        item {
                            Button(
                                onClick = {
                                    try {
                                        val url = "https://chat.whatsapp.com/D1lKKHZyGtq5Wpu0EORDMw?s=cl&p=a&mlu=0&ilr=0"
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                        context.startActivity(intent)
                                    } catch (e: Exception) {
                                        Toast.makeText(context, t("لا يمكن فتح الرابط تلقائياً", "Cannot open link automatically"), Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF358575)),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Send,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = t("انضم لمجموعة الواتساب", "Join WhatsApp Group"),
                                        color = Color.White,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        // Support WhatsApp Button
                        item {
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = {
                                    try {
                                        val url = "https://wa.me/962795998525"
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                        context.startActivity(intent)
                                    } catch (e: Exception) {
                                        Toast.makeText(context, t("لا يمكن فتح الرابط تلقائياً", "Cannot open link automatically"), Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366)),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Person,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = t("الدعم الفني (واتساب)", "Support (WhatsApp)"),
                                        color = Color.White,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        // Card 2: Auto Ride Subscription & Plan Selection
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1F22)),
                                border = BorderStroke(1.dp, Color(0xFF8B6E45).copy(alpha = 0.8f))
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    horizontalAlignment = Alignment.Start,
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .background(
                                                        if (isSubscribed) Color(0xFF1B3D1B) else Color(0xFF3E1F1F),
                                                        RoundedCornerShape(8.dp)
                                                    )
                                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Text(
                                                    text = when (subscriptionState.status) {
                                                        SubscriptionStatus.ACTIVE -> t("نشط", "Active")
                                                        SubscriptionStatus.EXPIRED -> t("منتهي", "Expired")
                                                        else -> t("بحاجة للتحقق", "Verification needed")
                                                    },
                                                    color = if (isSubscribed) Color(0xFF4CAF50) else Color(0xFFF44336),
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }

                                            Text(
                                                text = t("👑 اشتراك أوتو رايد", "👑 Auto Ride Subscription"),
                                                color = Color.White,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }

                                        Icon(
                                            imageVector = Icons.Default.Star,
                                            contentDescription = null,
                                            tint = Color(0xFFE5A823),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    val formattedExpiry = when (subscriptionState.status) {
                                        SubscriptionStatus.ACTIVE -> formatRelativeRemainingTime(subscriptionExpiresAtMs, appLanguage)
                                        SubscriptionStatus.EXPIRED -> t("منتهي", "Expired")
                                        else -> t("غير متحقق", "Unverified")
                                    }

                                    Text(
                                        text = t("نهاية الاشتراك : $formattedExpiry", "Subscription End : $formattedExpiry"),
                                        color = Color.White,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = TextAlign.Start,
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Button(
                                        onClick = { showSubscriptionPlansDialog = true },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8B6E45)),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text(
                                            text = t("إعادة الاشتراك", "Resubscription"),
                                            color = Color.White,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }

                        // Log out Button
                    item {
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    showFullUserProfileScreen = false
                                    // Logging out must stop automation and remove the floating
                                    // bubble; the watchdog stays suppressed for LOGOUT.
                                    val stopIntent = Intent(context, AutoClickerService::class.java).apply {
                                        action = AutoClickerService.ACTION_STOP_OVERLAY
                                    }
                                    context.startService(stopIntent)
                                    FirebaseManager.logout(context)
                                    onLogout()
                                    Toast.makeText(context, t("تم تسجيل الخروج بنجاح", "Logged out successfully"), Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF201212)),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFF5E2222))
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = null,
                                        tint = Color(0xFFE57373),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = t("تسجيل الخروج", "Log out"),
                                        color = Color(0xFFE57373),
                                        fontSize = 16.sp,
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
                        onClick = {
                            showSubscriptionWarningDialog = false
                            showSubscriptionPlansDialog = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8B6E45))
                    ) {
                        Text(
                            text = t("تجديد الاشتراك", "Resubscribe"),
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { showSubscriptionWarningDialog = false }
                    ) {
                        Text(
                            text = t("إغلاق", "Close"),
                            color = Color.White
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
                            "انتبه! أوشك اشتراكك على الانتهاء. الوقت المتبقي هو: $remainingText. يرجى تجديد اشتراكك الآن لتجنب أي انقطاع في استقبال الطلبات الذكية.",
                            "Attention! Your subscription is almost over. Remaining time is: $remainingText. Please resubscribe now to avoid any interruption in receiving smart orders."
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

    // Subscription plans / Google Play payment sheet: rendered at root scope as a
    // sibling of the warning dialog so "Resubscribe" works from the Dashboard even
    // when the Profile screen is closed (previously only rendered inside Profile).
    if (showSubscriptionPlansDialog) {
        val dialogLayoutDirection = if (appLanguage == "ar") androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr

        val billingManager = remember { com.example.service.BillingManager(context) }
        var productPrice by remember { mutableStateOf("") }
        var isBillingLoading by remember { mutableStateOf(true) }
        var billingError by remember { mutableStateOf("") }

        LaunchedEffect(Unit) {
            billingManager.onProductLoaded = { _, price ->
                productPrice = price
                isBillingLoading = false
            }
            billingManager.onPurchaseResult = { success, msgAr, msgEn ->
                Toast.makeText(context, t(msgAr, msgEn), Toast.LENGTH_LONG).show()
                if (success) {
                    subscriptionState = SubscriptionStateStore.load(
                        prefs,
                        FirebaseManager.currentFirestoreUid(),
                        DeviceManager.getEffectiveNow(prefs)
                    )
                    showSubscriptionPlansDialog = false
                }
            }
            billingManager.connect(
                onReady = { isBillingLoading = false },
                onError = {
                    isBillingLoading = false
                    billingError = t("خدمة Google Play غير متوفرة على هذا الجهاز.", "Google Play services are unavailable on this device.")
                }
            )
        }

        Dialog(
            onDismissRequest = { showSubscriptionPlansDialog = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides dialogLayoutDirection) {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF141419)),
                    border = BorderStroke(1.dp, Color(0xFFE5A823).copy(alpha = 0.3f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 24.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .heightIn(max = 560.dp)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // Star Icon
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = Color(0xFFE5A823),
                            modifier = Modifier.size(48.dp)
                        )

                        Text(
                            text = t("تجديد الاشتراك", "Resubscribe"),
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )

                        HorizontalDivider(color = Color(0xFF2E2E38), thickness = 1.dp)

                        // Price / Status area
                        when {
                            isBillingLoading -> {
                                CircularProgressIndicator(
                                    color = Color(0xFFE5A823),
                                    strokeWidth = 3.dp,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            billingError.isNotEmpty() -> {
                                Text(
                                    text = billingError,
                                    color = Color(0xFFEF5858),
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                            else -> {
                                // One month per payment: no + / - month selector
                                Text(
                                    text = t("شهر واحد", "One Month"),
                                    color = Color(0xFFE5A823),
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )

                                if (productPrice.isNotBlank()) {
                                    Text(
                                        text = t("السعر من متجر Google Play: ", "Price from Google Play: ") + productPrice,
                                        color = Color(0xFF4DD0E1),
                                        fontSize = 14.sp,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }

                        // Subscribe Button (Google Play payment sheet)
                        Button(
                            onClick = {
                                val activity = context as? Activity
                                if (activity != null) {
                                    billingManager.launchPurchase(activity)
                                } else {
                                    Toast.makeText(context, t("تعذر فتح صفحة الدفع.", "Could not open the payment sheet."), Toast.LENGTH_SHORT).show()
                                }
                            },
                            enabled = !isBillingLoading && billingError.isEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE5A823)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text(
                                text = t("الاشتراك عبر Google Play", "Subscribe via Google Play"),
                                color = Color.Black,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        // CliQ option: shown only for Jordanian phones (+962...)
                        val userPhone = com.example.service.DeviceSessionPrefs.get(context).getString("user_phone", "") ?: ""
                        if (PhoneHelper.isCliqEligible(userPhone)) {
                            Button(
                                onClick = { showCliqDetailsDialog = true },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1A7A4C)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            ) {
                                Text(
                                    text = t("CliQ", "CliQ"),
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        // Close button
                        Button(
                            onClick = { showSubscriptionPlansDialog = false },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2C2E30)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text(
                                text = t("إغلاق", "Close"),
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }

    // --- CliQ Details Dialog ---
    // This dialog only shows transfer instructions. It NEVER activates a
    // subscription, modifies expiry, or writes any entitlement.
    if (showCliqDetailsDialog) {
        val cliqLayoutDirection = if (appLanguage == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr

        Dialog(
            onDismissRequest = { showCliqDetailsDialog = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides cliqLayoutDirection) {
                val cliqMaxHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.85f).dp
                val cliqScrollState = rememberScrollState()

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = cliqMaxHeight)
                        .padding(horizontal = 24.dp, vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF141419)),
                        border = BorderStroke(1.dp, Color(0xFF1A7A4C)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .verticalScroll(cliqScrollState)
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_dialog_title),
                                    color = Color.White,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )

                                HorizontalDivider(color = Color(0xFF2E2E38), thickness = 1.dp)

                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_subscription_value_label),
                                    color = Color(0xFF9E9E9E),
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_subscription_value),
                                    color = Color(0xFFE5A823),
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )

                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_transfer_instruction),
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_id),
                                    color = Color(0xFF4DD0E1),
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = androidx.compose.ui.text.TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                                    textAlign = TextAlign.Center
                                )

                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_name_label),
                                    color = Color(0xFF9E9E9E),
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_name),
                                    color = Color.White,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                HorizontalDivider(color = Color(0xFF2E2E38), thickness = 1.dp)

                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_whatsapp_instruction),
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_free_keyword_instruction),
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_free_keyword),
                                    color = Color(0xFFE5A823),
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_free_days_note),
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Text(
                                    text = localizedStringRes(context, appLanguage, R.string.cliq_blessing),
                                    color = Color(0xFF1A7A4C),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                            }

                            HorizontalDivider(color = Color(0xFF2E2E38), thickness = 1.dp)

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                // WhatsApp button: opens support chat ONLY.
                                // It must NEVER activate subscription / modify expiry / write entitlement.
                                Button(
                                    onClick = {
                                        try {
                                            val url = "https://wa.me/962795998525"
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                            context.startActivity(intent)
                                        } catch (e: Exception) {
                                            Toast.makeText(context, localizedStringRes(context, appLanguage, R.string.cliq_link_error), Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366)),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    Text(
                                        text = localizedStringRes(context, appLanguage, R.string.cliq_send_whatsapp),
                                        color = Color.Black,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center
                                    )
                                }

                                // Close button
                                Button(
                                    onClick = { showCliqDetailsDialog = false },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2C2E30)),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    Text(
                                        text = localizedStringRes(context, appLanguage, R.string.cliq_close),
                                        color = Color.White,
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

    // --- Original Dialogs ---

    // 1. ADD CONFIG DIALOG
    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var isMulti by remember { mutableStateOf(false) }
        var intervalStr by remember { mutableStateOf("15") }

        Dialog(onDismissRequest = { showAddDialog = false }) {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF22222B)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(max = 520.dp)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = alignEnd
                ) {
                    Text(
                        text = t("📝 إنشاء ملف إعداد جديد", "📝 Create New Config Profile"),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = textEnd
                    )

                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(t("اسم ملف الإعداد", "Profile Name"), color = Color.Gray) },
                        colors = TextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = intervalStr,
                        onValueChange = { intervalStr = it },
                        label = { Text(t("الفاصل الزمني (مللي ثانية)", "Interval (ms)"), color = Color.Gray) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = TextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Quick speed presets
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(10).forEach { ms ->
                            SuggestionChip(
                                onClick = { intervalStr = ms.toString() },
                                label = { Text("${ms}ms", fontSize = 11.sp) },
                                colors = SuggestionChipDefaults.suggestionChipColors(
                                    labelColor = if (intervalStr == ms.toString()) Color(0xFF00E5FF) else Color.White,
                                    containerColor = if (intervalStr == ms.toString()) Color(0xFF00E5FF).copy(alpha = 0.2f) else Color(0xFF2E2E38)
                                ),
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (intervalStr == ms.toString()) Color(0xFF00E5FF) else Color.Gray.copy(alpha = 0.5f)
                                )
                            )
                        }
                    }

                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = alignEnd
                    ) {
                        Text(t("نمط النقر التلقائي:", "Auto-Click Mode:"), color = Color.White, fontSize = 14.sp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            FilterChip(
                                selected = !isMulti,
                                onClick = { isMulti = false },
                                label = { Text(t("نقطة واحدة", "Single Point")) }
                            )
                            FilterChip(
                                selected = isMulti,
                                onClick = { isMulti = true },
                                label = { Text(t("نقاط متعددة", "Multi-Point")) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                if (name.isNotBlank()) {
                                    val interval = intervalStr.toLongOrNull() ?: 50L
                                    viewModel.createNewConfig(name, isMulti, interval)
                                    showAddDialog = false
                                    Toast.makeText(context, t("تم إنشاء ملف الإعداد", "Profile created"), Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(context, t("الرجاء إدخال اسم صحيح", "Please enter a valid name"), Toast.LENGTH_SHORT).show()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF5722)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(t("إنشاء", "Create"), color = Color.White)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(onClick = { showAddDialog = false }) {
                            Text(t("إلغاء", "Cancel"), color = Color.White)
                        }
                    }
                }
            }
        }
    }

    // 2. EDIT CONFIG DIALOG
    if (showEditDialog && activeConfig != null) {
        val config = activeConfig!!
        var name by remember { mutableStateOf(config.name) }
        var clickInterval by remember { mutableFloatStateOf(config.clickInterval.toFloat()) }
        var clickDuration by remember { mutableFloatStateOf(config.clickDuration.toFloat()) }
        var loopCount by remember { mutableIntStateOf(config.loopCount) }

        Dialog(onDismissRequest = { showEditDialog = false }) {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF22222B)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(max = 520.dp)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = alignEnd
                ) {
                    Text(
                        text = t("🛠️ تعديل إعدادات الملف", "🛠️ Edit Profile Settings"),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = textEnd
                    )

                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(t("اسم الملف", "Profile Name"), color = Color.Gray) },
                        colors = TextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Interval slider + custom text input + presets
                    Column(horizontalAlignment = alignEnd, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${clickInterval.toInt()} ms", color = Color(0xFF00E5FF), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(t("الفاصل الزمني بين النقرات", "Interval between clicks"), color = Color.White, fontSize = 13.sp)
                        }
                        
                        // Direct input
                        OutlinedTextField(
                            value = if (clickInterval.isNaN() || clickInterval == 0f) "" else clickInterval.toInt().toString(),
                            onValueChange = {
                                val value = it.filter { char -> char.isDigit() }.toFloatOrNull()
                                if (value != null) {
                                    clickInterval = value.coerceIn(1f, 10000f)
                                } else if (it.isEmpty()) {
                                    clickInterval = 0f
                                }
                            },
                            label = { Text(t("الفاصل الزمني يدويًا (مللي ثانية)", "Manual Interval (ms)"), color = Color.Gray) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = TextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Preset chips
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(10).forEach { ms ->
                                SuggestionChip(
                                    onClick = { clickInterval = ms.toFloat() },
                                    label = { Text("${ms}ms", fontSize = 11.sp) },
                                    colors = SuggestionChipDefaults.suggestionChipColors(
                                        labelColor = if (clickInterval.toInt() == ms) Color(0xFF00E5FF) else Color.White,
                                        containerColor = if (clickInterval.toInt() == ms) Color(0xFF00E5FF).copy(alpha = 0.2f) else Color(0xFF2E2E38)
                                    ),
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = if (clickInterval.toInt() == ms) Color(0xFF00E5FF) else Color.Gray.copy(alpha = 0.5f)
                                    )
                                )
                            }
                        }

                        Slider(
                            value = if (clickInterval == 0f) 1f else clickInterval,
                            onValueChange = { clickInterval = it },
                            valueRange = 1f..1000f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFF00E5FF),
                                activeTrackColor = Color(0xFF00E5FF)
                            )
                        )
                    }

                    // Duration slider + presets
                    Column(horizontalAlignment = alignEnd, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("${clickDuration.toInt()} ms", color = Color(0xFF00E5FF), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(t("مدة ضغط الزر (اللمس)", "Click touch duration"), color = Color.White, fontSize = 13.sp)
                        }

                        // Presets for duration
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(10).forEach { ms ->
                                SuggestionChip(
                                    onClick = { clickDuration = ms.toFloat() },
                                    label = { Text("${ms}ms", fontSize = 11.sp) },
                                    colors = SuggestionChipDefaults.suggestionChipColors(
                                        labelColor = if (clickDuration.toInt() == ms) Color(0xFF00E5FF) else Color.White,
                                        containerColor = if (clickDuration.toInt() == ms) Color(0xFF00E5FF).copy(alpha = 0.2f) else Color(0xFF2E2E38)
                                    ),
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = if (clickDuration.toInt() == ms) Color(0xFF00E5FF) else Color.Gray.copy(alpha = 0.5f)
                                    )
                                )
                            }
                        }

                        Slider(
                            value = clickDuration,
                            onValueChange = { clickDuration = it },
                            valueRange = 1f..500f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFF00E5FF),
                                activeTrackColor = Color(0xFF00E5FF)
                            )
                        )
                    }

                    // Loops
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(
                                selected = loopCount == 0,
                                onClick = { loopCount = 0 },
                                label = { Text(t("لانهائي", "Infinite")) }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            FilterChip(
                                selected = loopCount > 0,
                                onClick = { loopCount = 10 },
                                label = { Text(t("محدد", "Specific")) }
                            )
                        }
                        Text(t("دورة تكرار النقر:", "Click Loop Cycle:"), color = Color.White, fontSize = 14.sp)
                    }

                    if (loopCount > 0) {
                        var loopsInput by remember { mutableStateOf(loopCount.toString()) }
                        OutlinedTextField(
                            value = loopsInput,
                            onValueChange = {
                                loopsInput = it
                                val num = it.toIntOrNull() ?: 0
                                if (num >= 0) loopCount = num
                            },
                            label = { Text(t("عدد المرات لتوقف النقر تلقائياً", "Times to repeat before stopping"), color = Color.Gray) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = TextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                val updated = config.copy(
                                    name = name,
                                    clickInterval = clickInterval.toLong(),
                                    clickDuration = clickDuration.toLong(),
                                    loopCount = loopCount
                                )
                                viewModel.updateConfig(updated)
                                showEditDialog = false
                                if (AutoClickerService.isServiceRunning) {
                                    val reloadIntent = Intent(context, AutoClickerService::class.java).apply {
                                        action = AutoClickerService.ACTION_RELOAD_CONFIG
                                    }
                                    context.startService(reloadIntent)
                                }
                                Toast.makeText(context, t("تم حفظ التعديلات", "Changes saved successfully"), Toast.LENGTH_SHORT).show()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E5FF)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(t("حفظ التغييرات", "Save Changes"), color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(onClick = { showEditDialog = false }) {
                            Text(t("إلغاء", "Cancel"), color = Color.White)
                        }
                    }
                }
            }
        }
    }

    // 3. EDIT CONDITIONS DIALOG
    if (showConditionsDialog) {
        val currentDinar = priceCondition.toInt()
        val currentQuroosh = Math.round((priceCondition - currentDinar) * 100).toInt()
        var tempDinar by remember { mutableStateOf(if (isPriceSet) currentDinar.toString() else "") }
        var tempQuroosh by remember { mutableStateOf(if (isPriceSet) String.format(java.util.Locale.ENGLISH, "%02d", currentQuroosh) else "") }
        var tempTime by remember { mutableStateOf(if (isTimeSet) timeCondition.toString() else "") }

        var tempPriceEnabled by remember { mutableStateOf(isPriceEnabled) }
        var tempPriceGreater by remember { mutableStateOf(isPriceGreater) }
        var tempTimeEnabled by remember { mutableStateOf(isTimeEnabled) }
        var tempTimeGreater by remember { mutableStateOf(isTimeGreater) }

        Dialog(onDismissRequest = { showConditionsDialog = false }) {
            Card(
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2C30)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp)
                        .navigationBarsPadding()
                        .imePadding(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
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
                                        checked = tempPriceEnabled,
                                        onCheckedChange = { tempPriceEnabled = it },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = Color(0xFF10B981),
                                            uncheckedColor = Color.LightGray,
                                            checkmarkColor = Color.White
                                        )
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(t("تفعيل", "Enable"), color = Color.White, fontSize = 14.sp)
                                }
                                Text(t("شرط السعر", "Price Condition"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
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
                                            value = tempDinar,
                                            onValueChange = {
                                                val en = CurrencyHelper.toEnglishDigits(it)
                                                if (en.length <= 3 && en.all { c -> c.isDigit() }) tempDinar = en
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
                                            value = tempQuroosh,
                                            onValueChange = {
                                                val en = CurrencyHelper.toEnglishDigits(it)
                                                if (en.length <= 2 && en.all { c -> c.isDigit() }) tempQuroosh = en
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

                            Text(
                                text = t("طريقة مقارنة السعر", "Price Comparison Method"),
                                color = Color.White,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )

                            // Price Toggle Buttons
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Button(
                                    onClick = { tempPriceGreater = false },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (!tempPriceGreater) Color(0xFF10B981) else Color(0xFF323338)
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = t("أقل أو يساوي", "Less or Equal"),
                                        color = if (!tempPriceGreater) Color.White else Color.White.copy(alpha = 0.6f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Button(
                                    onClick = { tempPriceGreater = true },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (tempPriceGreater) Color(0xFF10B981) else Color(0xFF323338)
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = t("أكبر أو يساوي", "Greater or Equal"),
                                        color = if (tempPriceGreater) Color.White else Color.White.copy(alpha = 0.6f),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = tempTimeEnabled,
                                        onCheckedChange = { tempTimeEnabled = it },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = Color(0xFFFFC247),
                                            uncheckedColor = Color.LightGray,
                                            checkmarkColor = Color(0xFF17191A)
                                        )
                                    )
                                    Text(t("تفعيل", "Enable"), color = Color.White, fontSize = 14.sp)
                                }
                                Text(t("الوقت المقدر للوصول", "ETA Condition"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }

                            // Time Input
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.width(100.dp)
                            ) {
                                        BasicTextField(
                                            value = tempTime,
                                            onValueChange = {
                                                val en = CurrencyHelper.toEnglishDigits(it)
                                                if (en.length <= 3 && en.all { c -> c.isDigit() }) tempTime = en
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

                            Text(
                                text = t("طريقة مقارنة الوقت", "Time Comparison Method"),
                                color = Color.White,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Button(
                                    onClick = { tempTimeGreater = false },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (!tempTimeGreater) Color(0xFFFFB72B) else Color(0xFF323338)
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(t("أقل أو يساوي", "Less or Equal"), color = Color.White, fontSize = 12.sp)
                                }
                                Button(
                                    onClick = { tempTimeGreater = true },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (tempTimeGreater) Color(0xFFFFB72B) else Color(0xFF323338)
                                    ),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(t("أكبر أو يساوي", "Greater or Equal"), color = Color.White, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    // Bottom Buttons (Close & Save)
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = {
                                    val hasPriceInput = tempDinar.isNotEmpty() || tempQuroosh.isNotEmpty()
                                    val hasTimeInput = tempTime.isNotEmpty()

                                    val defaultDinar = priceCondition.toInt()
                                    val defaultQuroosh = Math.round((priceCondition - defaultDinar) * 100).toInt()

                                    val parsedDinar = if (hasPriceInput) (tempDinar.toIntOrNull() ?: 0) else defaultDinar
                                    val parsedQuroosh = if (hasPriceInput) (tempQuroosh.toIntOrNull() ?: 0) else defaultQuroosh
                                    val parsedPrice = parsedDinar + (parsedQuroosh / 100f)
                                    val parsedTime = if (hasTimeInput) (tempTime.toIntOrNull() ?: 0) else timeCondition

                                    if (hasPriceInput) {
                                        priceCondition = parsedPrice
                                        isPriceSet = true
                                    } else {
                                        isPriceSet = false
                                    }

                                    if (hasTimeInput) {
                                        timeCondition = parsedTime
                                        isTimeSet = true
                                    } else {
                                        isTimeSet = false
                                    }

                                    isPriceEnabled = tempPriceEnabled
                                    isPriceGreater = tempPriceGreater
                                    isTimeEnabled = tempTimeEnabled
                                    isTimeGreater = tempTimeGreater

                                    prefs.edit()
                                        .putFloat("price_condition", priceCondition)
                                        .putInt("time_condition", timeCondition)
                                        .putBoolean("is_price_enabled", tempPriceEnabled)
                                        .putBoolean("is_price_greater", isPriceGreater)
                                        .putBoolean("is_time_enabled", tempTimeEnabled)
                                        .putBoolean("is_time_greater", tempTimeGreater)
                                        .putBoolean("is_price_set", isPriceSet)
                                        .putBoolean("is_time_set", isTimeSet)
                                        .apply()

                                    showConditionsDialog = false
                                    Toast.makeText(context, t("تم حفظ الشروط الجديدة بنجاح", "New conditions saved successfully"), Toast.LENGTH_SHORT).show()
                                }
                            ) {
                                Text(t("حفظ", "Save"), color = Color(0xFF10B981), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(modifier = Modifier.width(32.dp))
                            TextButton(onClick = { showConditionsDialog = false }) {
                                Text(t("إلغاء", "Cancel"), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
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

package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import com.example.BuildConfig
import com.example.MainActivity
import com.example.R
import com.example.RemoteKillSwitch
import com.example.accept.AcceptanceConditions
import com.example.accept.AcceptanceConditions.OrderAction
import com.example.bubble.BubbleStateMonitor
import com.example.cancel.CancelDetector
import com.example.cancel.CancelPackagePolicy
import com.example.cancel.CancelScorer
import com.example.data.AppDatabase
import com.example.data.ClickConfig
import com.example.data.ConfigRepository
import com.example.location.BlockedLocationMatcher
import com.example.location.BlockedLocationPrefs
import com.example.location.BlockedOrderWarnTracker
import com.example.overlay.OverlayController
import com.example.petra.PetraOrderEvaluator
import com.example.petra.PetraOrderScanResult
import com.example.petra.PetraOrderScanner
import com.example.scanner.OrderCardCorrelation
import com.example.scanner.OrderScanner
import com.example.service.scanner.jeeny.JeenyDetector
import com.example.service.scanner.petra.PetraDetector
import com.example.settings.RejectSettings
import com.example.util.Diagnostics
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.firstOrNull

// AutoClickerService is the Android AccessibilityService and the top-level coordinator.
//
// It wires together the focused responsibilities split out during the architecture refactor:
//   - scanner.OrderScanner        : window/order scanning (accept button + price/time evidence)
//   - accept.AcceptanceConditions : price/ETA acceptance evaluation
//   - cancel.*                    : automatic order-cancel detection/scoring/package policy
//   - overlay.OverlayController   : floating bubble + conditions dialog windows
//   - util.Diagnostics            : rate-limited diagnostics
//
// Accessibility events and lifecycle operations remain here. The coordinator does NOT perform any
// cancel/accept detection itself; it only drives the components and executes the chosen action.
class AutoClickerService : AccessibilityService() {

    companion object {
        private const val TAG = "AutoClickerService"

        const val ACTION_START_OVERLAY = "com.example.action.START_OVERLAY"
        const val ACTION_STOP_OVERLAY = "com.example.action.STOP_OVERLAY"
        const val ACTION_RELOAD_CONFIG = "com.example.action.RELOAD_CONFIG"

        var isServiceRunning = false
            private set

        val isOverlayActiveFlow = kotlinx.coroutines.flow.MutableStateFlow(false)

        var isOverlayActive: Boolean
            get() = isOverlayActiveFlow.value
            set(value) {
                isOverlayActiveFlow.value = value
            }

        // Quantization bucket (px) for the order's screen-region bounds. A few pixels of layout
        // movement stay inside the same bucket, so the fingerprint does not change for a stable order.
        const val BLOCKED_WARN_BOUNDS_BUCKET = 40

        // How long (ms) a warned blocked order may be absent before we consider it ended and forget
        // its identity. Large enough to survive a few incomplete scans, small enough that a later
        // same-location order can warn again.
        const val BLOCKED_WARN_GRACE_MS = 5_000L

        // Secondary guard: after this many consecutive scans without seeing the warned blocked
        // order, treat it as ended even if the grace window has not fully elapsed.
        const val BLOCKED_WARN_ABSENT_SCAN_LIMIT = 4

        // Short per-order window (ms) during which, if the location is still UNKNOWN, we WAIT before
        // doing any automatic ACCEPT/REJECT. Long enough for Jeeny to expose the destination after
        // the accept button/price, short enough to not delay orders in taxi apps that never expose a
        // destination. After this window, an unresolved UNKNOWN falls back to normal behavior.
        const val LOCATION_RESOLUTION_GRACE_MS = 1_200L

        // Poll interval (ms) for the FALLBACK periodic scanner loop in startPeriodicScanner().
        // Use 2 ms fallback pacing between periodic scan iterations.
        // The immediate Accessibility-event scan path remains unchanged.
        const val FALLBACK_POLL_DELAY_MS = 2L

        // Scan throttle (ms) inside scanAndAcceptOrder(). Guards against rapid-fire scans from
        // immediate Accessibility events while preserving speed. Must stay at 2 ms.
        const val SCAN_THROTTLE_MS = 2L

        private const val TIMING_TAG = "AUTO_RIDE_TIMING"

        // Cancellation constants
        private const val MAX_CANCEL_ATTEMPTS = 2
        private const val CANCEL_RETRY_DELAY_MS = 250L
        private const val CANCEL_CONFIRMATION_WINDOW_MS = 300L

        // Low-frequency interval (ms) for the bubble watchdog. Deliberately slow: it is a safety net
        // for an unexpectedly detached floating bubble, not a keep-alive loop. The grace for two
        // consecutive misses inside BubbleStateMonitor means a bubble is re-created no earlier than
        // ~10 s after it actually vanished.
        const val BUBBLE_WATCHDOG_INTERVAL_MS = 5_000L
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayController: OverlayController
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var repository: ConfigRepository
    private lateinit var scannerPrefs: SharedPreferences

private var activeConfig: ClickConfig? = null
    private var isClicking = false

    // Stage 3D restore guard: true while a restore attempt is in flight so onServiceConnected /
    // null-intent onStartCommand can never double-start restoration. Reset in the restore job's
    // finally, and never persisted (it is pure in-process runtime state).
    private var restoreAttemptInFlight = false
    private lateinit var rideHoldManager: RideHoldManager
    private lateinit var taxiActionSafety: TaxiActionSafety
private lateinit var acceptSoundScheduler: AcceptSoundScheduler
    private lateinit var allSupportedPause: AllSupportedActiveOrderPause
    private var acceptSoundEventCounter = 0L
    private val acceptedOrderGuard = AcceptedOrderGuard()
    private var actionContextVersion = 0L
    private var observedForegroundPackage: String? = null
private fun observeForegroundPackage(pkg: String?) {
        if (pkg != null && pkg != observedForegroundPackage) {
            // Foreground departure: the old package's cancelled-order tombstones expire immediately
            // (their orders have left the screen). actionContextVersion++ also aborts any in-flight
            // action/gesture/cancel tied to the old foreground.
            observedForegroundPackage?.let { CancellationTombstones.clearPackage(it) }
            observedForegroundPackage = pkg
            actionContextVersion++
        }
        acceptedOrderGuard.observeForegroundPackage(pkg)
    }
private val actionsHeld: Boolean
        get() = rideHoldManager.blocksActions(scanConfig.selectedMode)

    // Stage 3: observed, immutable snapshot of every scanner hot-path setting (selected app, reject
    // opt-in, blocked locations, and the six price/time condition keys). Loaded during onCreate and
    // refreshed by dashboardPreferenceListener whenever a relevant key changes, so the scan funnels
    // never touch SharedPreferences (no per-scan prefs reads) while a settings change made in the UI
    // is still picked up on the next scan.
    private var scanConfig = ScanConfigSnapshot.DEFAULTS
    private val dashboardPreferenceListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key != null && (key == RideHoldPresentation.LANGUAGE_PREFERENCE_KEY ||
                    key == TaxiAppPrefs.KEY_SELECTED_TAXI_APP ||
                    key == RejectSettings.KEY_REJECT_NON_MATCHING_ORDERS ||
                    key == BlockedLocationPrefs.KEY_BLOCKED_LOCATIONS ||
                    key == "is_price_enabled" || key == "is_price_greater" || key == "price_condition" ||
                    key == "is_time_enabled" || key == "is_time_greater" || key == "time_condition")
            ) {
                scanConfig = ScanConfigSnapshot.load(this@AutoClickerService)
                if (key == TaxiAppPrefs.KEY_SELECTED_TAXI_APP) {
                    actionContextVersion++
                    // A selection change toggles whether the ALL_SUPPORTED pause guard applies:
                    // re-align the hidden-bubble + popup presentation with the new mode.
                    reconcileActiveOrderPauseUi()
                }
            }
        }
    private val isCurrentlyHandlingAccept: Boolean
        get() = ::taxiActionSafety.isInitialized && taxiActionSafety.isBusy
    private var periodicScanJob: Job? = null
    private val rootScanCoalescer = ScanRequestCoalescer()
private var currentScanResult = ScanResultState.NO_ORDER
    private var currentScanIsPartialSource = false
    private var currentScanSourceLabel = "FALLBACK"
    private var currentTimingAction = "NONE"
    private var timingOrderVisible = false
    private var lastFallbackRootSupported: Boolean? = null
    private var lastFallbackAcquireElapsedRealtime: Long = 0L

    // Floating-bubble recovery state. The monitor tracks whether a bubble is EXPECTED (the service
    // owns it) and decides when a low-frequency watchdog observation warrants re-creation. An
    // intentionally removed bubble (automation off, logout, kill switch, subscription expiry,
    // permission revoked, user close) is suppressed and never re-created.
    private val bubbleStateMonitor = BubbleStateMonitor()
    private var bubbleWatchdogJob: Job? = null

    // Fingerprint of the most recently warned (blocked) order, with conservative disappearance
    // tracking. Used purely to show the "Blocked Area" warning only once per order; derived from
    // non-private structural evidence (package + quantized order-region bounds + matched blocked
    // entry + price/ETA) — never passenger names/phones/IDs. Kept even across a few incomplete
    // Accessibility scans so a same still-present blocked order does not re-popup; cleared only
    // once the order is clearly gone.
    private val blockedOrderWarnTracker = BlockedOrderWarnTracker(
        graceMs = BLOCKED_WARN_GRACE_MS,
        absentScanLimit = BLOCKED_WARN_ABSENT_SCAN_LIMIT
    )

    // Per-order location-resolution tracking. A single order may expose its price/time/accept
    // button before its destination/location text is available to Accessibility. Until we have
    // reliably resolved the location (BLOCKED or CLEAR), we must not auto-accept/reject — we WAIT.
    // Identity is a stable, non-private fingerprint (package + quantized bounds + price/ETA), so a
    // temporary missing node or a few pixels of movement do NOT reset the timer.
    private var currentOrderFirstSeenAtMs: Long = 0L
    private var currentOrderId: String? = null
    // Last reliably-read price/ETA for the current order, kept so a single transient scan that
    // fails to expose one of them does not change the order identity (and thus reset the timer).
    private var currentOrderPrice: String? = null
    private var currentOrderTime: String? = null

    // Cancellation attempt tracking per order fingerprint.
    // Ensures at most ONE active cancellation attempt for a given order.
    // If the order fingerprint changes, the old attempt is stopped immediately.
    private var activeCancelOrderId: String? = null
    private var activeCancelAttemptCount: Int = 0
    private var activeCancelJob: Job? = null
    private var cancelAttemptIdCounter: Int = 0

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val database = AppDatabase.getDatabase(applicationContext, serviceScope)
        repository = ConfigRepository(database.configDao())
scannerPrefs = DeviceSessionPrefs.get(this)
        scanConfig = ScanConfigSnapshot.load(this)
        // Stage 3F: permanently scrub legacy persisted RideHold state BEFORE constructing
        // RideHoldManager, so a stale key restored from Android Auto Backup can never be loaded
        // into memory and re-activate actionsHeld. RideHold was removed from the product.
        // Idempotent and local-only.
        LegacyRideHoldCleanup.run(applicationContext)
        rideHoldManager = RideHoldManager(SharedPreferencesRideHoldStore(applicationContext))
        taxiActionSafety = TaxiActionSafety(rideHoldManager)
        allSupportedPause = AllSupportedActiveOrderPause(SharedPreferencesAllSupportedPauseStore(applicationContext))
        acceptSoundScheduler = AcceptSoundScheduler(serviceScope) {
            SoundHelper.playAcceptSound(applicationContext)
        }
        scannerPrefs.registerOnSharedPreferenceChangeListener(dashboardPreferenceListener)
        overlayController = OverlayController(this) {
            // Restored Stage 3F bubble close X: the ONLY in-overlay stop trigger. It routes through
            // the existing explicit-user-stop path (persists desiredRunning=false -> stopClicker ->
            // removeOverlay), exactly like ACTION_STOP_OVERLAY. No RideHold behavior is involved.
            stopForExplicitUserStop()
        }
        isServiceRunning = true
        startHeartbeat()
    }

override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            when (action) {
                ACTION_START_OVERLAY -> {
                    if (RemoteKillSwitch.isAppDisabled(this)) {
                        // App is remotely disabled: never start automation or the overlay.
                        Log.d(TAG, "ACTION_START_OVERLAY blocked: app is disabled")
                    } else if (!SubscriptionUiPolicy.canUseProtectedAutomation(
                            SubscriptionRuntimeState.current(
                                FirebaseManager.currentFirestoreUid(),
                                DeviceManager.getEffectiveNow(scannerPrefs)
                            )
                        )) {
                        Log.d(TAG, "ACTION_START_OVERLAY blocked: subscription is not verified active")
                    } else {
                        // Manual RUN: all service-side start gates passed. Record the explicit
                        // USER RUN INTENT so automation can restore automatically after a future
                        // process/service recreation (persisted desiredRunning).
                        Diagnostics.logRunStateDiag("RUN_STATE desired=true source=USER_RUN")
                        AutomationRunStatePrefs.setDesiredRunning(this, true)
                        serviceScope.launch {
                            loadActiveConfigAndShowOverlay()
                        }
                    }
                }
                ACTION_STOP_OVERLAY -> {
                    // Explicit user stop (Stop button / RemoteKillSwitch stop command). Persist
                    // desiredRunning=false so this stop can never auto-resume after recreation,
                    // then stop the current runtime.
                    stopForExplicitUserStop()
                }
                ACTION_RELOAD_CONFIG -> {
                    if (RemoteKillSwitch.isAppDisabled(this)) {
                        // App is remotely disabled: do not restart automation or the overlay.
                        Log.d(TAG, "ACTION_RELOAD_CONFIG blocked: app is disabled")
                    } else {
                        // Config reload is a runtime reload, NOT a user stop: desiredRunning is
                        // deliberately preserved (still true if the user wanted automation running).
                        serviceScope.launch {
                            stopClicker(cancelPendingSounds = false)
                            loadActiveConfigAndShowOverlay()
                        }
                    }
                }
            }
        }
        // START_STICKY recreation: the system passes a null intent. The persisted desiredRunning
        // is the authority for restoring automation, not the re-delivered intent.
        if (intent == null) {
            attemptRestoreDesiredAutomation()
        }
        return START_STICKY
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isServiceRunning = true
        // Primary restore point: the AccessibilityService is actually connected and ready. If the
        // user previously pressed RUN (persisted desiredRunning=true) and all gates still pass,
        // restore the bubble + scanner through the idempotent coordinator (see Stage 3D report).
        attemptRestoreDesiredAutomation()
    }

    private var lastScanTime = 0L

    private var heartbeatJob: Job? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        // Prevent self-clicking / noise loop when interacting with our own application UI
        val eventPackage = event.packageName?.toString()
        timing("T0_EVENT_RECEIVED", timingMeta(
            eventPackage, "EVENT_SOURCE", ScanResultState.NO_ORDER, action = "NONE"
        ))
        if (eventPackage != null && eventPackage == packageName) {
            return
        }

        if (!isClicking) return

        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {

            // Only the currently-SELECTED taxi app may trigger an immediate scan. This gates only
            // this individual event (never cached, never used to disable periodic polling). Any
            // other app is returned BEFORE any parsing, price/time search, clicking, or sound.
val selected = scanConfig.selectedMode
            if (rideHoldManager.blocksActions(selected) || allSupportedPause.isPaused(selected) ||
                eventPackage == null ||
                !TaxiAppPolicy.mayReachScanner(selected, eventPackage, BuildConfig.DEBUG)
            ) {
                return
            }

            timing("T1_PACKAGE_ROUTED", timingMeta(eventPackage, "EVENT_SOURCE", ScanResultState.NO_ORDER))

            // Accessibility event subtrees are inspected synchronously so no source node is retained
            // after this callback. A shallow/incomplete subtree immediately requests a fresh full root.
            val source = event.source
            val sourceResult = if (source != null && ScanSourcePolicy.isUsable(
                    eventPackage,
                    source.packageName?.toString(),
                    source.isVisibleToUser,
                    source.parent != null
                )
            ) {
                scanAndAcceptOrder(source, sourceLabel = "EVENT_SOURCE", partialSource = true)
            } else {
                ScanResultState.INCOMPLETE
            }
            if (EventScanPolicy.afterSource(sourceResult) == EventScanFollowUp.FRESH_ROOT_NOW) {
                requestFreshRootScan(eventPackage, sourceLabel = "ROOT")
            }
        }
    }

    private fun timing(stage: String, metadata: String) {
        if (BuildConfig.DEBUG) {
            Log.d(TIMING_TAG, "NANOS=${SystemClock.elapsedRealtimeNanos()} $stage $metadata")
        }
    }

    private fun timingMeta(
        packageName: String?,
        source: String,
        result: ScanResultState,
        action: String = currentTimingAction,
        click: String = "NONE"
    ): String {
        if (!BuildConfig.DEBUG) return ""
        val packageLabel = when (TaxiAppPolicy.sourceTaxiForPackage(packageName)) {
            TaxiApp.JEENY -> "JEENY"
            TaxiApp.PETRA_RIDE -> "PETRA"
            else -> "UNKNOWN"
        }
        return "SOURCE=$source SCANNER=$packageLabel OUTCOME=${result.name} ACTION=$action CLICK=$click"
    }

    private fun requestFreshRootScan(
        packageName: String,
        sourceLabel: String,
        initialRoot: AccessibilityNodeInfo? = null
    ) {
        if (!rootScanCoalescer.request(packageName)) return
        serviceScope.launch(Dispatchers.Main.immediate) {
            var requestedPackage: String? = packageName
            var requestedSource = sourceLabel
            var suppliedRoot = initialRoot
            try {
                while (requestedPackage != null && isActive) {
                    val pkg = requestedPackage
if (isClicking && !actionsHeld && !isCurrentlyHandlingAccept &&
                        !allSupportedPause.isPaused(scanConfig.selectedMode) &&
                        TaxiAppPolicy.mayReachScanner(scanConfig.selectedMode, pkg, BuildConfig.DEBUG)
                    ) {
                        val root = suppliedRoot ?: rootInActiveWindow
                        suppliedRoot = null
                        if (root != null && root.packageName?.toString() == pkg) {
                            scanAndAcceptOrder(root, requestedSource, partialSource = false)
                        }
                    }
                    requestedPackage = rootScanCoalescer.finishAndNext()
                    requestedSource = "ROOT"
                }
            } finally {
                rootScanCoalescer.clear()
            }
        }
    }

    // Coordinator: scans the active window, evaluates acceptance conditions, and either executes
    // the accepted order action or — only for a supported cancellation package (Jeeny) — the automatic
    // rejection action.
    // Scan-duration instrumentation for the freeze investigation: the single funnel used by BOTH
    // the accessibility-event path (onAccessibilityEvent) and the fallback periodic loop. Measures
    // the full tree-walk cost and logs only when a single scan is pathologically slow. The 2ms
    // scan throttle and delay(2) fallback pacing are strictly untouched.
    private fun scanAndAcceptOrder(
        rootNode: AccessibilityNodeInfo,
        sourceLabel: String,
        partialSource: Boolean = false
    ): ScanResultState {
        currentScanResult = ScanResultState.INCOMPLETE
        currentScanIsPartialSource = partialSource
        currentScanSourceLabel = sourceLabel
        currentTimingAction = "NONE"
        val scanStart = SystemClock.elapsedRealtimeNanos()
        timing("T2_SCAN_START", timingMeta(rootNode.packageName?.toString(), sourceLabel, currentScanResult))
        timing("T3_SOURCE_OR_ROOT_SELECTED", timingMeta(rootNode.packageName?.toString(), sourceLabel, currentScanResult))
scanAndAcceptOrderInternal(rootNode)
        if (currentScanResult == ScanResultState.SUPPRESSED) return ScanResultState.SUPPRESSED
        val elapsedNanos = SystemClock.elapsedRealtimeNanos() - scanStart
        if (elapsedNanos > 250_000_000L) {
            Diagnostics.logScanDiag("slowScan", "SCAN_SLOW ms=${elapsedNanos / 1_000_000L}")
        }
        if (!partialSource && currentScanResult == ScanResultState.NO_ORDER && timingOrderVisible) {
            timingOrderVisible = false
            timing("ORDER_ENDED_OBSERVED", timingMeta(rootNode.packageName?.toString(), sourceLabel, currentScanResult))
        } else if (currentScanResult != ScanResultState.NO_ORDER) {
            timingOrderVisible = true
        }
        return currentScanResult
    }

    private fun scanAndAcceptOrderInternal(rootNode: AccessibilityNodeInfo) {
        val now = System.currentTimeMillis()
// Preserve the 2 ms suppression for event/fallback noise. A coalesced fresh-root scan must
        // not be discarded merely because its event-source preflight ran less than 2 ms earlier.
        // A skipped scan records SUPPRESSED so the event path never promotes it into a fresh-root
        // walk (which would defeat the rapid-fire CPU guard); the next event or the unthrottled
        // 2 ms fallback ROOT scan retries instead.
        if (currentScanSourceLabel != "ROOT" && now - lastScanTime < SCAN_THROTTLE_MS) {
            currentScanResult = ScanResultState.SUPPRESSED
            return
        }
        lastScanTime = now

        // Expire the warned blocked-order identity conservatively. Runs on every scan path
        // (including early returns / idle screens) so the identity is forgotten only once the order
        // has been absent for the whole grace period — a temporary incomplete Accessibility scan
        // (a scan or a few without destination text) must NOT reset it. This lets the same
        // still-present order stay silent while still allowing a later same-location order to warn.
        if (blockedOrderWarnTracker.expireIfAbsent(now) == BlockedOrderWarnTracker.Outcome.ORDER_ENDED) {
            Diagnostics.logBlockedAreaDiag("cleared", "reason=grace warning=ORDER_ENDED")
        }

        // NEVER scan or click inside our own app (dashboard, dialogs, simulated
        // order test screen). Text like "صوت عند قبول" contains the word
        // "قبول" and used to be detected as an Accept button, causing phantom
        // clicks + a non-stop accept-sound loop while the user was still in
        // the Auto Ride UI after pressing Run App.
        val rootPackage = rootNode.packageName?.toString()
        observeForegroundPackage(rootPackage)
        if (rootPackage != null && rootPackage == packageName) return

        // Package of the app currently in the active window. Used as the STRICT safety gate for
        // the automatic order-cancel/× feature: cancelling is only allowed in a known supported
        // taxi package (Jeeny / test app). Normal scanning/accepting is NOT restricted by this.
        val currentPackage = rootNode.packageName?.toString()

if (!isClicking || actionsHeld || allSupportedPause.isPaused(scanConfig.selectedMode) ||
            isCurrentlyHandlingAccept
        ) return
        // Authoritative funnel before OrderScanner: the package must be allowed for the current
        // selection/build environment AND its automation pipeline must be ready for that exact
        // package. Both real production packages are supported; test packages are DEBUG-only.
        if (currentPackage == null ||
            !TaxiAppPolicy.mayReachScanner(scanConfig.selectedMode, currentPackage, BuildConfig.DEBUG)
        ) return

        // Petra Ride dispatch: a selected Petra package (real Captain app, or the DEBUG-only Petra
        // test simulator) uses its own exact-match scanner and Double-based evaluator. This branch
        // uses Petra's existing opt-in exact reject path and returns before the Jeeny pipeline.
        if (currentPackage == TaxiAppPolicy.PETRA_RIDE_PACKAGE ||
            (BuildConfig.DEBUG && currentPackage == TaxiAppPolicy.PETRA_TEST_PACKAGE)
        ) {
            handlePetraOrder(rootNode, currentPackage)
            return
        }
try {
            val detection = JeenyDetector.detect(rootNode, scanConfig)
            timing("T4_PARSE_COMPLETE", timingMeta(currentPackage, currentScanSourceLabel, currentScanResult))
            if (detection.scan.isMainSettingsScreen) {
                currentScanResult = ScanResultState.NO_ORDER
                if (!currentScanIsPartialSource) acceptedOrderGuard.onNoActionableOrder(currentPackage)
                return
            }

            val detectedPrice = detection.scan.detectedPrice
            val detectedTime = detection.scan.detectedTime
            val acceptButtonNode = detection.acceptCandidate
            val orderEvidenceNodes = detection.scan.orderEvidenceNodes
            val hasRealOrderContext = detectedPrice != null || detectedTime != null
            val fieldsReady = detection.requiredFieldsReady
            currentScanResult = ScanResultClassifier.classify(
                isMainSettingsScreen = false,
                hasActionTarget = acceptButtonNode != null,
                hasOrderEvidence = hasRealOrderContext,
                requiredFieldsReady = fieldsReady
            )

            if (acceptButtonNode == null) {
                if (!currentScanIsPartialSource && currentScanResult == ScanResultState.NO_ORDER) {
                    acceptedOrderGuard.onNoActionableOrder(currentPackage)
                }
            }

            // If we found an accept button, check conditions
            if (acceptButtonNode != null) {
                // Require a real order context: at least a price OR an ETA must actually be
                // present in this window. Without this, a stray "قبول"-word on an idle screen
                // (menu buttons like "قبول الطلبات", terms/chat text) causes a phantom accept
                // click and sound while no order exists.
                if (!hasRealOrderContext) {
                    if (!currentScanIsPartialSource) acceptedOrderGuard.onNoActionableOrder(currentPackage)
                    return
                }

                // Stage 1: Phantom-Accept correlation gate. The accept control must share a bounded
                // order card with at least one price/ETA evidence node. An accept-word in a
                // dashboard/menu (e.g. "قبول الطلبات") plus an unrelated price/ETA elsewhere in the
                // window is NOT an order — clicking it would accept nothing and play the success
                // sound. Fail-closed: if the tree cannot be correlated, no accept is attempted.
                try {
                    if (!OrderCardCorrelation.isInSameOrderCard(rootNode, acceptButtonNode, orderEvidenceNodes)) {
                        Diagnostics.logScanDiag("corrReject", "ORDER correlation=reject pkg=$currentPackage evidence=${orderEvidenceNodes.size} fee=${detectedPrice} eta=${detectedTime}")
                        currentScanResult = ScanResultState.NO_ORDER
                        if (!currentScanIsPartialSource) acceptedOrderGuard.onNoActionableOrder(currentPackage)
                        return
                    }
                } catch (e: Exception) {
                    Diagnostics.logScanDiag("corrException", "ORDER correlation=exception pkg=$currentPackage cls=${e.javaClass.simpleName}")
                    currentScanResult = ScanResultState.NO_ORDER
                    if (!currentScanIsPartialSource) acceptedOrderGuard.onNoActionableOrder(currentPackage)
                    return
                }

if (!fieldsReady) return

                // Existing price/ETA conditions (unchanged behavior). Blocked locations are a separate
                // manual-decision gate evaluated below — they never alter this predicate. All settings
                // are read from the observed snapshot (Stage 3) — the scan funnel performs no prefs I/O.
                val existingMatch = AcceptanceConditions.matches(scanConfig, detectedPrice, detectedTime)
                val cancellationSupported = CancelPackagePolicy.supportsCancellation(currentPackage)
                val rejectEnabled = scanConfig.rejectEnabled

                // Identify the order region (accept button + price/time evidence). This is the ONLY
                // scope from which location text may be read — never the whole window — so the
                // blocked-location check operates purely on the actual order context (destination /
                // pickup), not on unrelated UI labels, passenger names, buttons, price, or ETA.
                val orderScope = try {
                    CancelDetector.findOrderContainer(rootNode, currentPackage, acceptButtonNode, orderEvidenceNodes)
                } catch (e: Exception) {
                    null // Scope failure must never break the scan; treat as unreadable location.
                }

                // Blocked Locations manual gate. Resolved from the observed snapshot (Stage 3) so no prefs I/O is
                // needed per scan, while a change made in the UI is still picked up immediately via the
                // preference listener.
                val blockedLocations = scanConfig.blockedLocations
                val orderLocationTexts = collectOrderLocationTexts(orderScope, detection.scan.visibleTextNodes)

                // --- Per-order location resolution state -------------------------------------
                // Resolve whether the blocked-location status is known for THIS order. Crucially,
                // an empty location list is NOT "not blocked" — it is UNKNOWN until the destination
                // text has actually been read. This is what prevents the race where price/time/accept
                // render before the destination and the order is auto-accepted/rejected too early.
                val locationCheck: AcceptanceConditions.LocationCheckResult
                val matchedEntry: String?
                if (orderLocationTexts.isEmpty()) {
                    // No reliable order-location text (order scope missing or destination not yet
                    // exposed). Do NOT conclude "clear"; treat as unresolved.
                    locationCheck = AcceptanceConditions.LocationCheckResult.UNKNOWN
                    matchedEntry = null
                } else if (BlockedLocationMatcher.matchesBlockedLocation(orderLocationTexts, blockedLocations)) {
                    locationCheck = AcceptanceConditions.LocationCheckResult.BLOCKED
                    matchedEntry = BlockedLocationMatcher.matchedEntry(orderLocationTexts, blockedLocations)
                } else {
                    locationCheck = AcceptanceConditions.LocationCheckResult.CLEAR
                    matchedEntry = null
                }

                // Rate-limited, privacy-safe Blocked Locations diagnostics (never part of the decision).
                val locationDiagKey = when (locationCheck) {
                    AcceptanceConditions.LocationCheckResult.BLOCKED -> "blocked-${matchedEntry ?: "?"}"
                    AcceptanceConditions.LocationCheckResult.CLEAR -> "clear-${existingMatch}-${rejectEnabled}-${cancellationSupported}"
                    AcceptanceConditions.LocationCheckResult.UNKNOWN -> "unknown-${existingMatch}-${rejectEnabled}-${cancellationSupported}"
                }
                Diagnostics.logLocationDiag(
                    locationDiagKey,
                    when (locationCheck) {
                        AcceptanceConditions.LocationCheckResult.BLOCKED ->
                            "location=${locationCheck.name} matchedEntry=${maskForDiag(matchedEntry)}"
                        else ->
                            "location=${locationCheck.name} matchedEntry=none"
                    }
                )

                // Per-order resolution timer. We identify the current order with a stable,
                // non-private fingerprint (package + quantized bounds + price/ETA). If it is clearly
                // a NEW/different order we reset the first-seen timestamp and location state; a
                // temporary missing destination node, a briefly-missing price/ETA (we blend in the
                // last-known value for continuity), a few pixels of movement, or unrelated events do
                // NOT reset it (same fingerprint -> same order -> same timer).
                val scanPrice = detectedPrice?.toString()
                val scanTime = detectedTime?.toString()
                val stablePrice = scanPrice ?: currentOrderPrice
                val stableTime = scanTime ?: currentOrderTime
val orderId = currentOrderFingerprint(currentPackage, orderScope, stablePrice, stableTime)
                if (!acceptedOrderGuard.mayProcess(currentPackage, orderId)) return

                // Stage 2 (Section F): a recently CANCELLED order must not re-enter the accept path
                // merely because its price/ETA flickered and produced a new fingerprint. The bounded
                // cancellation tombstone blocks any order at the same quantized accept-button region
                // with price/ETA within tolerance of the cancelled one (TTL-bounded, per-package).
                val acceptNodeForTombstone = acceptButtonNode
                if (acceptNodeForTombstone != null) {
                    val tombstoneBounds = Rect().also(acceptNodeForTombstone::getBoundsInScreen)
                    if (CancellationTombstones.isCancelledOrder(
                            currentPackage,
                            detectedPrice,
                            detectedTime,
                            tombstoneBounds.left / BLOCKED_WARN_BOUNDS_BUCKET,
                            tombstoneBounds.top / BLOCKED_WARN_BOUNDS_BUCKET,
                            tombstoneBounds.width() / BLOCKED_WARN_BOUNDS_BUCKET,
                            tombstoneBounds.height() / BLOCKED_WARN_BOUNDS_BUCKET
                        )
                    ) {
                        Diagnostics.logScanDiag("cancelledOrderReacceptBlocked", "pkg=$currentPackage")
                        return
                    }
                }

                // Detect surge/layout variant for this order (order-scoped, not global).
                // Check order evidence nodes for multiplier text like "1.3x", "2x".
                // This runs ONLY when a valid order context exists (hasRealOrderContext = true).
                val hasMultiplier = orderEvidenceNodes.any { node ->
                    node.text?.toString()?.let { raw ->
                        val text = CurrencyHelper.toEnglishDigits(raw).trim().lowercase()
                        OrderScanner.isSurgeMultiplier(text)
                    } ?: false
                }
                // Log layout type only when it changes for this order fingerprint (rate-limited).
                val layoutKey = "layout-$orderId"
                val layoutType = if (hasMultiplier) "surge" else "normal"
                Diagnostics.logOrderLayoutDiag(layoutKey, "layout=$layoutType multiplier=$hasMultiplier price=$detectedPrice time=$detectedTime")

                if (currentOrderId == null || orderId != currentOrderId) {
                    Diagnostics.logLocationDiag("first-seen", "ORDER_FIRST_SEEN pkg=${currentPackage ?: "?"}")
                    currentOrderId = orderId
                    currentOrderPrice = stablePrice
                    currentOrderTime = stableTime
                    currentOrderFirstSeenAtMs = now
                } else {
                    // Same order: keep the freshest evidence so a future transient null still maps
                    // back to this order.
                    if (scanPrice != null) currentOrderPrice = scanPrice
                    if (scanTime != null) currentOrderTime = scanTime
                }
                val orderAgeMs = now - currentOrderFirstSeenAtMs

                // Pure decision: applies the location-resolution guard BEFORE any automatic action.
                //   BLOCKED -> MANUAL (never accept, never reject)
                //   UNKNOWN & age < grace -> WAIT (hold, keep scanning)
                //   CLEAR, or UNKNOWN past grace -> existing price/time logic (unchanged)
                val decision = AcceptanceConditions.decideOrderWithLocation(
                    existingMatch = existingMatch,
                    locationCheck = locationCheck,
                    orderAgeMs = orderAgeMs,
                    locationResolutionGraceMs = LOCATION_RESOLUTION_GRACE_MS,
                    rejectEnabled = rejectEnabled,
                    cancellationSupported = cancellationSupported
                )
                currentScanResult = if (decision.action == OrderAction.WAIT) {
                    ScanResultState.INCOMPLETE
                } else {
                    ScanResultState.COMPLETE
                }
                currentTimingAction = decision.action.name
                timing("T5_DECISION_COMPLETE", timingMeta(currentPackage, currentScanSourceLabel, currentScanResult))

                // Rate-limited, privacy-safe diagnostic (never part of the decision).
                Diagnostics.logLocationDecision(
                    "${decision.action.name}-${locationCheck.name}-${decision.graceExpired}",
                    AcceptanceConditions.formatLocationDecision(decision)
                )

                // Track warned-order absence CONSERVATIVELY. Only a scan that has actually resolved
                // the location (ACCEPT/REJECT/NONE happen on CLEAR or grace-expired UNKNOWN) counts
                // as "not seeing a blocked order". WAIT (location still UNKNOWN within the grace
                // window) must NOT count as absence — the same order may yet reveal a blocked
                // destination, and a single/several WAIT scans must not make us forget it (which
                // would re-pop a duplicate warning).
                if (decision.action == OrderAction.ACCEPT ||
                    decision.action == OrderAction.REJECT ||
                    decision.action == OrderAction.NONE) {
                    when (blockedOrderWarnTracker.onNonBlockedScan()) {
                        BlockedOrderWarnTracker.Outcome.ORDER_ENDED ->
                            Diagnostics.logBlockedAreaDiag("cleared", "reason=scans action=${decision.action.name} warning=ORDER_ENDED")
                        BlockedOrderWarnTracker.Outcome.ORDER_TEMPORARILY_NOT_VISIBLE ->
                            Diagnostics.logBlockedAreaDiag(
                                "transient-absent",
                                "match=false action=${decision.action.name} warning=ORDER_TEMPORARILY_NOT_VISIBLE"
                            )
                        else -> {}
                    }
                }

                when (decision.action) {
                    OrderAction.ACCEPT -> {
                        val lockAcquired = acquireTaxiAction(currentPackage)
                        if (!lockAcquired) return@scanAndAcceptOrderInternal
                        var clicked = false
                        try {
                            timing("T6_VERIFY_START", timingMeta(currentPackage, currentScanSourceLabel, currentScanResult))
                            // Defense in depth: re-verify the currently active window's package still
                            // matches the selected taxi app immediately before clicking. This protects
                            // against a stale node when the user switches apps mid-order — never click
                            // stale coordinates in another app, and never play the accept sound.
                            val liveRoot = rootInActiveWindow ?: return@scanAndAcceptOrderInternal
                            val activePkg = liveRoot.packageName?.toString()
                            if (activePkg != currentPackage || !mayPerformTaxiAction(currentPackage)) {
                                return@scanAndAcceptOrderInternal
                            }
// Stage 3B — the immediate Jeeny live re-verification reuses the SAME
                            // ID-aware detector as the initial funnel (JeenyDetector.detect performs
                            // exactly one OrderScanner.scan internally). This closes the Stage 3A
                            // gap where the initial scan was ID-aware but the live re-scan reverted
                            // to text-only; the accept candidate, price, ETA, and evidence now come
                            // from one consistent detection. All guards below are unchanged.
                            val liveDetection = JeenyDetector.detect(liveRoot, scanConfig)
                            val liveScan = liveDetection.scan
                            val freshAccept = liveDetection.acceptCandidate ?: return@scanAndAcceptOrderInternal
if (liveScan.isMainSettingsScreen ||
                                !OrderActionChecks.fieldsReady(scanConfig, liveScan.detectedPrice, liveScan.detectedTime) ||
                                !AcceptanceConditions.matches(scanConfig, liveScan.detectedPrice, liveScan.detectedTime)
                            ) return@scanAndAcceptOrderInternal
                            // Stage 1: Re-check phantom-accept correlation on the LIVE tree. The order
                            // must still show accept + evidence inside the same bounded card at click
                            // time; a mid-pipeline change to a dashboard/menu (accept-word elsewhere)
                            // must abort before the click. Fail-closed on scan exceptions.
                            try {
                                if (!OrderCardCorrelation.isInSameOrderCard(liveRoot, freshAccept, liveScan.orderEvidenceNodes)) {
                                    return@scanAndAcceptOrderInternal
                                }
                            } catch (e: Exception) {
                                return@scanAndAcceptOrderInternal
                            }
                            val liveScope = CancelDetector.findOrderContainer(liveRoot, currentPackage, freshAccept, liveScan.orderEvidenceNodes)
                            val liveId = currentOrderFingerprint(currentPackage, liveScope,
                                liveScan.detectedPrice?.toString() ?: stablePrice, liveScan.detectedTime?.toString() ?: stableTime)
                            if (liveId != orderId || acceptedOrderGuard.isHandled(currentPackage, orderId) ||
                                !jeenyLocationAllows(liveScope, true, liveScan.visibleTextNodes)
                            ) return@scanAndAcceptOrderInternal
                            timing("T7_LIVE_TARGET_FOUND", timingMeta(currentPackage, currentScanSourceLabel, currentScanResult))
                            // Perform the accept click. The success sound must ONLY be played once the
                            // accessibility click has been positively confirmed as performed — never merely
                            // because an accept button or price/time text was found, and never when the
                            // click failed or could not be verified (fail-safe).
                            clicked = clickNode(
                                freshAccept,
                                currentPackage,
                                startsHoldOnGesture = true,
                                acceptedEventId = orderId
                            )
                        } finally {
                            finishAcceptAction(clicked, currentPackage, orderId)
                        }
                    }

                    OrderAction.REJECT -> {
                        // The order did NOT match. Automatic rejection/cancellation is a strict
                        // opt-in feature gated on RejectSettings (already decided above). Cancellation
                        // is restricted to Jeeny only.
                        val cancelPackageLabel = when (currentPackage) {
                            CancelPackagePolicy.JEENY_PACKAGE -> "JEENY"
                            else -> "OTHER"
                        }

                        // STAGE: REJECT_RECEIVED
                        Diagnostics.logCancelDiag("$cancelPackageLabel-reject", CancelDetector.STAGE_REJECT_RECEIVED)

                        // Check if another cancellation is already active for a different order
                        synchronized(this@AutoClickerService) {
                            if (activeCancelOrderId != null && activeCancelOrderId != currentOrderId) {
                                // Different order being cancelled - cancel the old job
                                Diagnostics.logCancelDiag("$cancelPackageLabel-lock", "different order active, clearing old cancel state")
                                activeCancelJob?.cancel()
                                activeCancelOrderId = null
                                activeCancelAttemptCount = 0
                                activeCancelJob = null
                            }
                        }

                        // If a cancellation is already active for THIS order, skip (one active attempt per order)
                        val currentCancelJob = activeCancelJob
                        if (activeCancelOrderId == currentOrderId && currentCancelJob != null && currentCancelJob.isActive) {
                            Diagnostics.logCancelDiag("$cancelPackageLabel-lock", CancelDetector.STAGE_CANCEL_ATTEMPT_ALREADY_ACTIVE)
                            return@scanAndAcceptOrderInternal
                        }

                        // Assign new attempt ID for this cancellation attempt
                        val attemptId = synchronized(this@AutoClickerService) {
                            cancelAttemptIdCounter++
                            cancelAttemptIdCounter
                        }

                        // Start cancellation attempt in a coroutine to handle retry/confirmation
                        activeCancelOrderId = currentOrderId
                        activeCancelAttemptCount = 0
                        val queuedMode = TaxiAppPrefs.read(this)
                        val queuedVersion = actionContextVersion
                        activeCancelJob = serviceScope.launch(Dispatchers.Main) {
                            attemptCancellation(
                                expectedMode = queuedMode,
                                expectedVersion = queuedVersion,
                                attemptId = attemptId,
                                cancelPackageLabel = cancelPackageLabel,
                                currentPackage = currentPackage,
                                orderId = currentOrderId,
                                detectedPrice = detectedPrice,
                                detectedTime = detectedTime
                            )
                        }
                    }

                    OrderAction.MANUAL -> {
                        // The order matches a user-configured blocked location. This distinct state
                        // takes priority over BOTH acceptance and auto-reject: do NOT accept, do NOT
                        // reject, do NOT click anything — leave the order on screen for the user.
                        val fp = blockedOrderFingerprint(
                            currentPackage, orderScope, matchedEntry, detectedPrice, detectedTime
                        )
                        when (blockedOrderWarnTracker.onBlockedOrderSeen(now, fp)) {
                            BlockedOrderWarnTracker.Outcome.ALREADY_SHOWN ->
                                // Same blocked order already warned (stable fingerprint: same location +
                                // price/ETA + quantized bounds, even if it moved a few pixels). Stay
                                // silent regardless of how long it remains on screen.
                                Diagnostics.logBlockedAreaDiag("already-shown", "match=true action=MANUAL warning=ALREADY_SHOWN")
                            BlockedOrderWarnTracker.Outcome.NEW_BLOCKED_ORDER -> {
                                // A genuinely different (clearly new) blocked order. Allow the new
                                // warning immediately without waiting for any grace period.
                                showBlockedAreaWarningOnce(matchedEntry)
                                Diagnostics.logBlockedAreaDiag("different-order", "match=true action=MANUAL warning=NEW_BLOCKED_ORDER")
                            }
                            BlockedOrderWarnTracker.Outcome.SHOWN -> {
                                // First time this blocked order is seen: show the warning.
                                showBlockedAreaWarningOnce(matchedEntry)
                                Diagnostics.logBlockedAreaDiag("new-order", "match=true action=MANUAL warning=SHOWN")
                            }
                            else -> {}
                        }
                    }

                    OrderAction.NONE -> {
                        // Non-matching order and rejection is disabled / not supported: do nothing
                        // and leave the order visible.
                    }

                    OrderAction.WAIT -> {
                        // The order's location is still UNKNOWN and we are inside the short
                        // location-resolution window. True no-op: do NOT accept, do NOT reject, do NOT
                        // click, do NOT show the blocked popup, and do NOT touch order tracking. The
                        // next scan simply re-evaluates once the destination text appears (BLOCKED ->
                        // MANUAL) or the grace expires (fall back to existing logic).
                    }
                }
}
    } catch (e: Exception) {
        e.printStackTrace()
    }
}
// Petra Ride order pipeline: exact-match scanner + Double-based evaluator. Reaching this branch
// means a PETRA package (real Captain app, or the DEBUG-only test simulator) passed the
// TaxiAppPolicy gate. A matching order is accepted; a NON-matching order is rejected ONLY when the
// user has explicitly opted in via RejectSettings (key reject_order_with_x, default off) – it is
// otherwise left on screen untouched. Every click (accept or reject) is guarded by a fresh live
// re-verification immediately before clicking: the active window must still belong to the same
// selected taxi package, its CURRENT tree must still contain the exact node plus a matching (or
// still non-matching) order context, and the decision must be unchanged for that live node — a
// stale node or a mid-order app switch is never clicked, and no success sound is played for a
// reject.
private fun handlePetraOrder(rootNode: AccessibilityNodeInfo, currentPackage: String) {
        if (!isClicking || actionsHeld || allSupportedPause.isPaused(scanConfig.selectedMode) ||
            isCurrentlyHandlingAccept
        ) return
        try {
            val detection = PetraDetector.detect(rootNode, scanConfig, currentPackage)
            timing("T4_PARSE_COMPLETE", timingMeta(currentPackage, currentScanSourceLabel, currentScanResult))
            auditScanSnapshot(detection.scan, currentPackage)
            if (detection.scan.isMainSettingsScreen) {
                currentScanResult = ScanResultState.NO_ORDER
                if (!currentScanIsPartialSource) acceptedOrderGuard.onNoActionableOrder(currentPackage)
                return
            }

            currentScanResult = ScanResultClassifier.classify(
                isMainSettingsScreen = false,
                hasActionTarget = detection.scan.acceptButtonNode != null,
                hasOrderEvidence = detection.hasOrderEvidence,
                requiredFieldsReady = detection.requiredFieldsReady
            )

            // Require a real order context: at least a price or an ETA (time) must be present. A
            // stray exact "قبول" on a non-order screen must never be clicked.
            if (!detection.hasOrderEvidence) {
                if (!currentScanIsPartialSource && currentScanResult == ScanResultState.NO_ORDER) {
                    acceptedOrderGuard.onNoActionableOrder(currentPackage)
                }
                return
            }

            // An actionable Petra order must ALSO carry an exact "قبول" node in this same scan.
            // This keeps dashboard/stat screens (which can contain price/ETA sample text but no
            // accept button) from ever locking the click funnel or spinning the re-verification.
            val acceptButton = detection.scan.acceptButtonNode
            if (acceptButton == null) {
                return
            }

            val orderId = detection.orderFingerprint ?: return
            if (!acceptedOrderGuard.mayProcess(currentPackage, orderId)) return

            if (!detection.requiredFieldsReady) return
            val matched = detection.matched
            currentScanResult = ScanResultState.COMPLETE
            currentTimingAction = if (matched) "ACCEPT" else if (scanConfig.rejectEnabled) "REJECT" else "NONE"
            timing("T5_DECISION_COMPLETE", timingMeta(currentPackage, currentScanSourceLabel, currentScanResult))
            Diagnostics.logPetraDiag(
                "candidate",
                "pkg=$currentPackage price=${detection.scan.detectedPrice} time=${detection.scan.detectedTimeMinutes} match=$matched"
            )
            if (!matched) {
                handlePetraReject(detection.scan, scanConfig, currentPackage, orderId)
                return
            }

            val lockAcquired = acquireTaxiAction(currentPackage)
            if (!lockAcquired) return
            var clicked = false
            try {
                timing("T6_VERIFY_START", timingMeta(currentPackage, currentScanSourceLabel, currentScanResult))
                // Live re-verification (defense in depth against stale nodes and app switches
                // between the last scan and this click). The live root is still acquired by the
                // coordinator; PetraDetector only reviews the supplied live root.
                val liveRoot = rootInActiveWindow ?: return
                val activePkg = liveRoot.packageName?.toString()
                if (activePkg != currentPackage || !mayPerformTaxiAction(currentPackage)) {
                    Diagnostics.logPetraDiag("abort", "pkgChanged activePkg=${activePkg ?: "?"}")
                    return
                }
                val review = PetraDetector.reVerifyAccept(
                    liveRoot,
                    scanConfig,
                    currentPackage,
                    orderId,
                    detection.scan.detectedPrice,
                    detection.scan.detectedTimeMinutes
                )
                if (!review.valid) {
                    logPetraReVerifyAbort(
                        review.reason,
                        tag = "abort",
                        handled = acceptedOrderGuard.isHandled(currentPackage, orderId),
                        conditionChangedLog = "conditionsChanged"
                    )
                    return
                }
                if (acceptedOrderGuard.isHandled(currentPackage, orderId)) return

                // The success sound is played ONLY after the accessibility click has been positively
                // confirmed as performed (sound_on_accept preference still applies).
                timing("T7_LIVE_TARGET_FOUND", timingMeta(currentPackage, currentScanSourceLabel, currentScanResult))
                clicked = clickNode(
                    review.freshAccept ?: return,
                    currentPackage,
                    startsHoldOnGesture = true,
                    acceptedEventId = orderId
                )
            } finally {
                finishAcceptAction(clicked, currentPackage, orderId)
            }
            auditRecordClick(detection.scan.acceptButtonNode ?: return, "accept", clicked)
            auditWatchDriverArrived()
            Diagnostics.logPetraDiag("click", if (clicked) "action=CLICK_OK" else "action=CLICK_NOT_CONFIRMED")
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    // Petra REJECT path (opt-in). Only reached when the SAME scan contained an actionable order
    // card (exact قبول present, price/ETA present) whose conditions FAILED to match. Mirrors the
    // accept funnel's lock + live re-verification so a reject never races an accept and never hits
    // a stale tree. The reject signal is the EXACT word رفض (never a substring) located anywhere
    // in the Petra window; on the test simulator and the real Captain app it lives in the top
    // header as a non-clickable TextView whose clickable ANCESTOR performs the reject.
private fun handlePetraReject(
        scan: PetraOrderScanResult,
        scanConfig: ScanConfigSnapshot,
        currentPackage: String,
        orderId: String
    ) {
        if (!RejectSettings.isEnabled(this@AutoClickerService)) return
        if (scan.rejectButtonNode == null) return

        Diagnostics.logPetraDiag("reject", "pkg=$currentPackage price=${scan.detectedPrice} time=${scan.detectedTimeMinutes}")

        val lockAcquired = acquireTaxiAction(currentPackage)
        if (!lockAcquired) return
        try {
            timing("T6_VERIFY_START", timingMeta(currentPackage, currentScanSourceLabel, currentScanResult))
            val liveRoot = rootInActiveWindow ?: return
            val activePkg = liveRoot.packageName?.toString()
            if (activePkg != currentPackage || !mayPerformTaxiAction(currentPackage)) {
                Diagnostics.logPetraDiag("rejectAbort", "pkgChanged activePkg=${activePkg ?: "?"}")
                return
            }
            val review = PetraDetector.reVerifyReject(
                liveRoot,
                scanConfig,
                currentPackage,
                orderId,
                scan.detectedPrice,
                scan.detectedTimeMinutes
            )
            auditScanSnapshot(review.liveScan, currentPackage)
            if (!review.valid) {
                logPetraReVerifyAbort(
                    review.reason,
                    tag = "rejectAbort",
                    handled = acceptedOrderGuard.isHandled(currentPackage, orderId),
                    conditionChangedLog = "conditionsChangedToMatch"
                )
                return
            }
            if (acceptedOrderGuard.isHandled(currentPackage, orderId)) return

            // Reject is destructive: ACTION_CLICK on the exact رفض node or its first clickable
            // ancestor, and NOTHING else. There is deliberately no coordinate/gesture fallback — a
            // blind tap could land on a different control — and never a success sound.
            if (rootInActiveWindow?.packageName?.toString() != currentPackage ||
                !mayPerformTaxiAction(currentPackage)
            ) return
            timing("T7_LIVE_TARGET_FOUND", timingMeta(currentPackage, currentScanSourceLabel, currentScanResult))
            val freshReject = review.freshReject ?: return
            val clicked = clickNodeRejectOnly(freshReject, currentPackage)
            if (clicked) acceptedOrderGuard.markHandled(currentPackage, orderId)
            auditRecordClick(freshReject, "reject", clicked)
            auditWatchDriverArrived()
            Diagnostics.logPetraDiag("rejectClick", if (clicked) "action=CLICK_OK" else "action=CLICK_NOT_CONFIRMED")
        } finally {
            taxiActionSafety.finishNonAccept()
        }
    }

    // Faithful reproduction of the old inline live re-verification abort diagnostics. Silent
    // branches (MAIN_SETTINGS_SCREEN, FIELDS_OR_FINGERPRINT, and every branch that the old
    // composite short-circuited for a handled order) stay silent exactly as before: the guard's
    // isHandled state is consulted where the old composite was, so a handled order returns
    // silently even when the evaluator flipped or the reject node went stale.
    private fun logPetraReVerifyAbort(
        reason: PetraDetector.PetraAbortReason?,
        tag: String,
        handled: Boolean,
        conditionChangedLog: String
    ) {
        if (reason == null) return
        when (reason) {
            PetraDetector.PetraAbortReason.MAIN_SETTINGS_SCREEN -> Unit
            PetraDetector.PetraAbortReason.FIELDS_OR_FINGERPRINT -> Unit
            PetraDetector.PetraAbortReason.ORDER_CONTEXT_LOST ->
                Diagnostics.logPetraDiag(tag, "orderContextLost")
            PetraDetector.PetraAbortReason.ACCEPT_NODE_STALE ->
                Diagnostics.logPetraDiag(tag, "acceptNodeStale")
            PetraDetector.PetraAbortReason.REJECT_NODE_STALE -> {
                if (handled) return
                Diagnostics.logPetraDiag(tag, "rejectNodeStale")
            }
            PetraDetector.PetraAbortReason.CONDITION_CHANGED -> {
                if (handled) return
                Diagnostics.logPetraDiag(tag, conditionChangedLog)
            }
        }
    }

    private fun clickNodeRejectOnly(node: AccessibilityNodeInfo, expectedPackage: String): Boolean {
        if (!node.refresh() || !com.example.petra.PetraOrderParser.isExactReject(node.text?.toString().orEmpty())) return false
        return clickResolvedNative(node, expectedPackage, accepting = false)
    }

    // --- TEST-ONLY SAFETY AUDIT diagnostics (TEMPORARY, DEBUG-only, observation-only) ---
    // These hooks only OBSERVE the existing flow — no sleeps, cooldowns, dedup, or extra clicks.
    // They emit a dedicated, unrate-limited tag so the double-click "Driver Arrived" report can be
    // proven or refuted on-device (Phase 5 of the audit). Removed before the final audit build.
    private var auditRecentClickRealtimeMs = 0L
    private var auditScanCounter = 0L

    private fun auditDiagnose(action: String, detail: String) {
        if (!BuildConfig.DEBUG) return
        android.util.Log.i(
            "ARCLICK_DIAG",
            "up=${SystemClock.elapsedRealtime()} cnt=${auditScanCounter} $action | $detail"
        )
    }

    private fun auditNodeDepth(node: AccessibilityNodeInfo): Int {
        var depth = 0
        var cur = node.parent
        while (cur != null) {
            depth++
            cur = cur.parent
        }
        return depth
    }

    private fun auditNodeSummary(node: AccessibilityNodeInfo): String {
        val text = node.text?.toString()?.replace("\n", "\\n") ?: "?"
        val cls = node.className?.toString() ?: "?"
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return "target=\"$text\" class=$cls clickable=${node.isClickable} " +
            "depth=${auditNodeDepth(node)} clickAt=${bounds.centerX()},${bounds.centerY()}"
    }

    private fun auditScanSnapshot(scan: PetraOrderScanResult, pkg: String) {
        if (!BuildConfig.DEBUG) return
        auditScanCounter++
        val recentClick = SystemClock.elapsedRealtime() - auditRecentClickRealtimeMs < 2000L
        val orderLike = scan.acceptButtonNode != null || scan.rejectButtonNode != null
        if (orderLike || recentClick) {
            auditDiagnose(
                "scanwatch",
                "pkg=$pkg accept=${scan.acceptButtonNode != null} reject=${scan.rejectButtonNode != null} " +
                    "p=${scan.detectedPrice} t=${scan.detectedTimeMinutes} orderNodes=${scan.orderEvidenceNodes.size}"
            )
        }
    }

    private fun auditRecordClick(node: AccessibilityNodeInfo, action: String, confirmed: Boolean) {
        if (!BuildConfig.DEBUG) return
        if (confirmed) auditRecentClickRealtimeMs = SystemClock.elapsedRealtime()
        auditDiagnose("click", "act=$action confirmed=$confirmed ${auditNodeSummary(node)}")
    }

    private fun auditWatchDriverArrived() {
        if (!BuildConfig.DEBUG) return
        val now = SystemClock.elapsedRealtime()
        val sinceClickMs = now - auditRecentClickRealtimeMs
        if (sinceClickMs >= 2000L) return
        val root = rootInActiveWindow ?: return
        val phrases = listOf("وصل السائق", "Driver Arrived", "driver arrived", "انتهت الرحلة", "أنت في الطريق")
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen: String? = null
        while (queue.isNotEmpty() && seen == null) {
            val n = queue.removeFirst()
            val t = n.text?.toString()
            if (t != null && seen == null) {
                for (phrase in phrases) {
                    if (phrase in t) {
                        seen = phrase
                        break
                    }
                }
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        if (seen != null) {
            auditDiagnose("ride", "seen=$seen afterClickMs=$sinceClickMs")
        }
    }

// Attempts cancellation with retry, confirmation, and proper lock handling.
// This runs as a separate coroutine to avoid blocking the scan loop.
private suspend fun attemptCancellation(
    expectedMode: TaxiApp,
    expectedVersion: Long,
    attemptId: Int,
    cancelPackageLabel: String,
    currentPackage: String?,
    orderId: String?,
    detectedPrice: Float?,
    detectedTime: Int?
) {
    // Helper to log with unique key per stage to avoid rate-limiter collisions
    fun logDiag(stage: String, message: String = ""): Unit {
        val key = "$cancelPackageLabel-attempt$attemptId-$stage"
        val msg = if (message.isEmpty()) stage else "$stage $message"
        Diagnostics.logCancelDiag(key, msg)
    }

    // Coroutine lifecycle: STARTED
    logDiag(CancelDetector.STAGE_CANCEL_JOB_STARTED)

    var attempt = 0
    var finalStageLogged = false

    try {
        while (attempt < MAX_CANCEL_ATTEMPTS) {
            attempt++
            activeCancelAttemptCount = attempt

            // STAGE: RETRY_STARTED (for attempt > 1)
            if (attempt > 1) {
                logDiag(CancelDetector.STAGE_RETRY_STARTED, "attempt=$attempt")
                delay(CANCEL_RETRY_DELAY_MS)
            }

            // RE-SCAN: Obtain current Accessibility tree, identify current package, find order scope again
            val currentRoot = rootInActiveWindow ?: break
            val currentPkg = currentRoot.packageName?.toString()
if (actionContextVersion != expectedVersion || TaxiAppPrefs.read(this) != expectedMode ||
                currentPkg != currentPackage || !isClicking || actionsHeld ||
                allSupportedPause.isPaused(expectedMode)
            ) break

            // Verify we're still in a supported cancellation package
            if (!CancelPackagePolicy.supportsCancellation(currentPkg)) {
                logDiag("PACKAGE_NOT_SUPPORTED", "package=$currentPkg")
                break
            }

            // Re-evaluate action before retry: ensure order is still eligible for REJECT
            val currentScan = OrderScanner.scan(currentRoot)
            if (currentScan.isMainSettingsScreen) break

            val currentDetectedPrice = currentScan.detectedPrice
            val currentDetectedTime = currentScan.detectedTime
            val currentAcceptButtonNode = currentScan.acceptButtonNode
            val currentOrderEvidenceNodes = currentScan.orderEvidenceNodes

            // Require real order context
            val hasRealOrderContext = currentDetectedPrice != null || currentDetectedTime != null
            if (!hasRealOrderContext) {
                logDiag("NO_REAL_ORDER_CONTEXT")
                break
            }

            val prefs = scannerPrefs
            if (currentAcceptButtonNode == null ||
                !OrderActionChecks.fieldsReady(prefs, currentDetectedPrice, currentDetectedTime)
            ) break
            val existingMatch = AcceptanceConditions.matches(prefs, currentDetectedPrice, currentDetectedTime)
            val cancellationSupported = CancelPackagePolicy.supportsCancellation(currentPkg)
            val rejectEnabled = RejectSettings.isEnabled(this@AutoClickerService)

            // Find order scope again (fresh)
            val currentOrderScope = try {
                CancelDetector.findOrderContainer(currentRoot, currentPkg, currentAcceptButtonNode, currentOrderEvidenceNodes)
            } catch (e: Exception) {
                null
            }

            if (currentOrderScope == null) {
                logDiag(CancelDetector.STAGE_ORDER_SCOPE_MISSING)
                break
            }

            // Check if order fingerprint changed (different order now)
            val stablePrice = currentDetectedPrice?.toString() ?: detectedPrice?.toString()
            val stableTime = currentDetectedTime?.toString() ?: detectedTime?.toString()
            val newOrderId = currentOrderFingerprint(currentPkg, currentOrderScope, stablePrice, stableTime)
            if (orderId != null && orderId != newOrderId) {
                logDiag("ORDER_FINGERPRINT_CHANGED", "aborting")
                break
            }
            if (acceptedOrderGuard.isHandled(currentPkg ?: break, newOrderId)) break

            // Re-evaluate decision for the current order state
            val blockedLocations = try {
                BlockedLocationPrefs.load(this@AutoClickerService)
            } catch (e: Exception) {
                emptySet<String>()
            }
            val orderLocationTexts = collectOrderLocationTexts(currentOrderScope, currentScan.visibleTextNodes)
            val locationCheck: AcceptanceConditions.LocationCheckResult
            val matchedEntry: String?
            if (orderLocationTexts.isEmpty()) {
                locationCheck = AcceptanceConditions.LocationCheckResult.UNKNOWN
                matchedEntry = null
            } else if (BlockedLocationMatcher.matchesBlockedLocation(orderLocationTexts, blockedLocations)) {
                locationCheck = AcceptanceConditions.LocationCheckResult.BLOCKED
                matchedEntry = BlockedLocationMatcher.matchedEntry(orderLocationTexts, blockedLocations)
            } else {
                locationCheck = AcceptanceConditions.LocationCheckResult.CLEAR
                matchedEntry = null
            }

            val orderAgeMs = System.currentTimeMillis() - currentOrderFirstSeenAtMs
            val decision = AcceptanceConditions.decideOrderWithLocation(
                existingMatch = existingMatch,
                locationCheck = locationCheck,
                orderAgeMs = orderAgeMs,
                locationResolutionGraceMs = LOCATION_RESOLUTION_GRACE_MS,
                rejectEnabled = rejectEnabled,
                cancellationSupported = cancellationSupported
            )

            // MANUAL/WAIT protection: if decision changed, abort retry
            if (decision.action == AcceptanceConditions.OrderAction.MANUAL) {
                logDiag("DECISION_CHANGED", "action=MANUAL aborting")
                break
            }
            if (decision.action == AcceptanceConditions.OrderAction.WAIT) {
                logDiag("DECISION_CHANGED", "action=WAIT aborting")
                break
            }
            if (decision.action != AcceptanceConditions.OrderAction.REJECT) {
                logDiag("DECISION_CHANGED", "action=${decision.action.name} aborting")
                break
            }

            // Detect cancel candidate again (fresh scan) - PRIMARY scoped search
            var cancel = CancelDetector.detectCancelButton(currentOrderScope, currentPkg)

            // JEENY-ONLY EXPANDED FALLBACK: if primary search failed and we're on Jeeny, run fallback
            if ((cancel == null || cancel.score < CancelScorer.MIN_CANCEL_SCORE) &&
                currentPkg == CancelPackagePolicy.JEENY_PACKAGE) {

                logDiag("PRIMARY_NO_CANDIDATE", "running Jeeny fallback")
                val fallbackCancel = findCancelCandidateFallback(
                    rootNode = currentRoot,
                    currentPkg = currentPkg,
                    orderScope = currentOrderScope,
                    attemptId = attemptId,
                    cancelPackageLabel = cancelPackageLabel,
                    logDiag = { stage, msg -> logDiag(stage, msg) }
                )
                if (fallbackCancel != null && fallbackCancel.score >= CancelScorer.MIN_CANCEL_SCORE) {
                    cancel = fallbackCancel
                    logDiag("FALLBACK_CANDIDATE_USED", "score=${cancel.score}")
                }
            }

            if (cancel == null || cancel.score < CancelScorer.MIN_CANCEL_SCORE) {
                logDiag(CancelDetector.STAGE_RETRY_TARGET_NOT_FOUND, "attempt=$attempt")
                if (attempt >= MAX_CANCEL_ATTEMPTS) {
                    logDiag(CancelDetector.STAGE_MAX_ATTEMPTS_REACHED)
                }
                continue
            }

            val targetNode = cancel.clickNode

            // FINAL package validation immediately before clicking
            val targetPackage = targetNode.packageName?.toString()
            val blockedOwnApp = targetPackage == CancelPackagePolicy.OWN_APP_PACKAGE
            // Selected-app check (defense in depth): the cancel target must also belong to the
            // currently-SELECTED taxi app, so a stale order detected before the user switched apps
            // is never clicked in the other app.
            val isSelectedPackage = TaxiAppPolicy.isTargetAllowed(
                TaxiAppPrefs.read(this@AutoClickerService),
                currentPkg,
                BuildConfig.DEBUG
            )
            if (currentPkg !in CancelPackagePolicy.CANCEL_PACKAGES ||
                targetPackage != currentPkg ||
                blockedOwnApp ||
                !isSelectedPackage) {
                logDiag(CancelDetector.STAGE_FINAL_PACKAGE_VALIDATION_FAILED)
                break
            }
            logDiag(CancelDetector.STAGE_FINAL_PACKAGE_VALIDATION_PASSED)
            val actionPackage = currentPkg ?: break

            // Acquire action lock with try/finally guarantee
            val lockAcquired = acquireTaxiAction(actionPackage)

            if (!lockAcquired) {
                if (attempt >= MAX_CANCEL_ATTEMPTS) {
                    logDiag(CancelDetector.STAGE_MAX_ATTEMPTS_REACHED)
                }
                continue
            }

            // Perform click with result tracking - LOG ACTION_CLICK RESULT BEFORE CONFIRMATION
            var clicked = false
            try {
                val foregroundPackage = rootInActiveWindow?.packageName?.toString()
                if (foregroundPackage != actionPackage || !mayPerformTaxiAction(actionPackage)) {
                    logDiag(CancelDetector.STAGE_FINAL_PACKAGE_VALIDATION_FAILED, "preClickHoldOrPackage")
                    break
                }
                if (acceptedOrderGuard.isHandled(actionPackage, newOrderId) ||
                    actionContextVersion != expectedVersion || TaxiAppPrefs.read(this) != expectedMode
                ) break
                // The detector already resolved the fresh Reject target. No queued coordinate tap.
                clicked = clickResolvedNative(targetNode, actionPackage, accepting = false)
                if (clicked) acceptedOrderGuard.markHandled(actionPackage, newOrderId)
                // This MUST be logged before CANCEL_CONFIRMING
                logDiag(if (clicked) CancelDetector.STAGE_ACTION_CLICK_TRUE else CancelDetector.STAGE_ACTION_CLICK_FALSE)
            } finally {
                taxiActionSafety.finishNonAccept()
            }

            if (!clicked) {
                logDiag(if (attempt > 1) CancelDetector.STAGE_RETRY_ACTION_CLICK_FALSE else CancelDetector.STAGE_ACTION_CLICK_FALSE)
                if (attempt >= MAX_CANCEL_ATTEMPTS) {
                    logDiag(CancelDetector.STAGE_MAX_ATTEMPTS_REACHED)
                }
                continue
            } else if (attempt > 1) {
                logDiag(CancelDetector.STAGE_RETRY_ACTION_CLICK_TRUE)
            }

            // STAGE: CANCEL_CONFIRMING (only after ACTION_CLICK_TRUE/FALSE logged)
            logDiag(CancelDetector.STAGE_CANCEL_CONFIRMING)

            // Confirm cancellation (Section D): cancellation is CONFIRMED only on POSITIVE evidence —
            // a real, scannable order screen whose identity is now different from the cancelled order
            // (price/ETA changed => the cancelled order card is no longer showing). NULL root, our own
            // settings UI, an unscannable hierarchy, or missing accept/price/ETA evidence are NOT
            // positive proof and must NOT jump to "confirmed" (they leave the state unresolved so the
            // bounded retry can attempt again safely).
            val preClickOrderId = newOrderId
            delay(CANCEL_CONFIRMATION_WINDOW_MS)
            val confirmRoot = rootInActiveWindow ?: continue
            // Positive evidence must be about the SAME package being cancelled, never a different
            // app's window (a mid-window foreground switch must NOT be read as "cancelled").
            val confirmPkg = confirmRoot.packageName?.toString()
            if (confirmPkg != currentPkg) continue
            val confirmScan = OrderScanner.scan(confirmRoot)
            var confirmed = false
            if (!confirmScan.isMainSettingsScreen &&
                confirmScan.acceptButtonNode != null &&
                (confirmScan.detectedPrice != null || confirmScan.detectedTime != null)
            ) {
                val confirmPrice = confirmScan.detectedPrice?.toString()
                val confirmTime = confirmScan.detectedTime?.toString()
                val confirmOrderId = currentOrderFingerprint(
                    confirmRoot.packageName?.toString(), null, confirmPrice, confirmTime
                )
                if (preClickOrderId != confirmOrderId) confirmed = true
            }

            if (confirmed) {
                logDiag(CancelDetector.STAGE_CANCEL_CONFIRMED)
                CrashlyticsHelper.log("Order did not meet conditions; tapped close button to decline")
                // Section F: record a bounded cancellation tombstone so a price/ETA flicker cannot
                // turn this cancelled order into a "new" order that gets re-accepted. Uses the same
                // quantized accept-button region + price/ETA buckets the accept path checks.
                try {
                    val tombstoneNode = currentAcceptButtonNode
                    if (tombstoneNode != null) {
                        val tb = Rect().also(tombstoneNode::getBoundsInScreen)
                        CancellationTombstones.record(
                            currentPkg,
                            currentDetectedPrice,
                            currentDetectedTime,
                            tb.left / BLOCKED_WARN_BOUNDS_BUCKET,
                            tb.top / BLOCKED_WARN_BOUNDS_BUCKET,
                            tb.width() / BLOCKED_WARN_BOUNDS_BUCKET,
                            tb.height() / BLOCKED_WARN_BOUNDS_BUCKET
                        )
                    }
                } catch (e: Exception) {
                    // Tombstone recording is best-effort; never fail the confirmed cancel.
                }
                finalStageLogged = true
                break // Success - exit retry loop
            } else {
                logDiag(CancelDetector.STAGE_CANCEL_NOT_CONFIRMED)
                if (attempt >= MAX_CANCEL_ATTEMPTS) {
                    logDiag(CancelDetector.STAGE_MAX_ATTEMPTS_REACHED)
                }
                // Continue to retry if attempts remain
            }
        }
    } catch (e: Exception) {
        // Log exception stage for diagnostics
        logDiag(CancelDetector.STAGE_CANCEL_EXCEPTION, "type=${e.javaClass.simpleName}")
        CrashlyticsHelper.log("Cancellation attempt failed: ${e.localizedMessage ?: e.javaClass.simpleName}")
        throw e // Re-throw to mark coroutine as failed
    } finally {
        // Coroutine lifecycle: FINALLY (always runs)
        logDiag(CancelDetector.STAGE_CANCEL_JOB_FINALLY)
if (!finalStageLogged) {
            // If we didn't log a terminal stage (CONFIRMED/NOT_CONFIRMED), log completion
            logDiag(CancelDetector.STAGE_CANCEL_JOB_COMPLETED)
        }
    }

    // Clear active cancellation state
    synchronized(this@AutoClickerService) {
        if (activeCancelOrderId == orderId) {
            activeCancelOrderId = null
            activeCancelAttemptCount = 0
            activeCancelJob = null
        }
    }
}
    // Jeeny-only expanded fallback cancel search.
    // Runs ONLY when:
    // - current package is Jeeny (me.com.easytaxista)
    // - a valid order has been detected (hasRealOrderContext)
    // - finalAction == REJECT
    // - primary scoped CancelDetector found no valid cancel candidate
    // - location state is not BLOCKED, not WAIT/UNKNOWN-within-grace
    // - cancellation attempt belongs to the current order fingerprint
    // Searches the current Jeeny accessibility tree for cancel candidates with strong evidence,
    // still enforcing package ownership, scoring >= MIN_CANCEL_SCORE, and final package validation.
    private fun findCancelCandidateFallback(
        rootNode: AccessibilityNodeInfo,
        currentPkg: String,
        orderScope: CancelDetector.OrderScope,
        attemptId: Int,
        cancelPackageLabel: String,
        logDiag: (String, String) -> Unit
    ): CancelDetector.CancelCandidate? {
        logDiag("FALLBACK_SEARCH_STARTED", "attemptId=$attemptId")

        // Collect all nodes from the Jeeny root (not full window - Jeeny root only)
        val candidateNodes = mutableListOf<AccessibilityNodeInfo>()
        CancelDetector.getAllNodes(rootNode, candidateNodes)

        val acceptRect = Rect()
        orderScope.acceptNode?.getBoundsInScreen(acceptRect)
        val containerRect = Rect()
        orderScope.scopeRect?.let { containerRect.set(it) }

        val currentOrderId = orderScope.currentPackage ?: currentPkg
        var rawCandidateCount = 0
        var best: CancelDetector.CancelCandidate? = null
        var bestScore = 0

        for (node in candidateNodes) {
            if (orderScope.acceptNode != null && node === orderScope.acceptNode) continue

            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() <= 0 || rect.height() <= 0) continue
            if (rect.centerX() <= 0 || rect.centerY() <= 0) continue

            // PACKAGE OWNERSHIP - strict: must belong to Jeeny, never our own app
            val nodePkg = node.packageName?.toString()
            if (nodePkg == CancelPackagePolicy.OWN_APP_PACKAGE) continue
            if (nodePkg != currentPkg) continue

            // Exclude accept button and substantial overlaps
            if (orderScope.acceptNode != null) {
                if (CancelDetector.overlapsAccept(rect, acceptRect)) continue
            }

            // Semantic and structural scoring
            val semantic = CancelScorer.semanticCloseSignals(node)
            val structural = CancelScorer.structuralAndPositionScore(
                node, rect, containerRect, semantic.hasStrong
            )

            // Huge-node penalty
            val nodeArea = rect.width().toLong() * rect.height().toLong()
            val containerArea = containerRect.width().toLong() * containerRect.height().toLong()
            val penalty =
                if (containerArea > 0 && (nodeArea * 100L / containerArea) > 70L) -50 else 0

            val total = semantic.score + structural + penalty

            if (CancelDetector.overlapsAccept(rect, acceptRect)) continue

            // Resolve clickable parent
            val clickTargetNode = CancelDetector.resolveClickableParent(node, currentPkg, 4)
            if (!CancelDetector.belongsToCurrentPackage(clickTargetNode, currentPkg)) {
                if (clickTargetNode.packageName?.toString() == CancelPackagePolicy.OWN_APP_PACKAGE) continue
                continue
            }

            val isUsable =
                (clickTargetNode.isClickable && clickTargetNode.isEnabled) ||
                    (semantic.hasStrong && (node.isClickable || CancelDetector.isClickableNodeOrParent(node)))

            if (!isUsable) continue

            // For icon-only (no strong semantic), require plausible corner position
            val hasSignal = semantic.hasStrong
            if (!hasSignal && !CancelScorer.inLikelyCloseCorner(rect, containerRect)) continue

            rawCandidateCount++

            logDiag("FALLBACK_RAW_CANDIDATES", "count=$rawCandidateCount candidateScore=$total")

            if (total < CancelScorer.MIN_CANCEL_SCORE) {
                logDiag("FALLBACK_CANDIDATE_REJECTED", "reason=below_threshold score=$total")
                continue
            }

            logDiag("FALLBACK_CANDIDATE_SELECTED", "score=$total")
            if (total > bestScore) {
                bestScore = total
                best = CancelDetector.CancelCandidate(clickTargetNode, total)
            }
        }

        if (best == null) {
            logDiag("FALLBACK_NO_VALID_CANDIDATE", "rawCandidates=$rawCandidateCount")
        } else {
            logDiag("FALLBACK_CANDIDATE_SELECTED", "bestScore=$bestScore")
        }
        return best
    }

    // Collects the location-bearing text of a single order, strictly within the order scope
    // identified by CancelDetector (the accept button + price/time evidence define the card bounds).
    // This keeps the blocked-location matcher operating only on the actual order context, never on
    // unrelated global UI. If no order scope/region is available it returns an empty list so the
    // matcher safely reports no match and normal acceptance proceeds (no blanket blocking).
    private fun collectOrderLocationTexts(
        scope: CancelDetector.OrderScope?,
        scanTextNodes: List<AccessibilityNodeInfo>? = null
    ): List<String> {
        val result = mutableListOf<String>()
        if (scope == null) return result
        try {
            val container = scope.containerNode
            if (container != null) {
                val nodes = scanTextNodes?.filter { isNodeInsideContainer(it, container) } ?: run {
                    val traversed = mutableListOf<AccessibilityNodeInfo>()
                    OrderScanner.getAllTextNodes(container, traversed)
                    traversed
                }
                for (n in nodes) {
                    n.text?.toString()?.takeIf { it.isNotBlank() }?.let { result.add(it) }
                    n.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { result.add(it) }
                }
            } else {
                // No reliable ancestor node: fall back to a bounded geometric scope using order
                // nodes only (never the full window), filtered by region.
                val root = scope.rootNode
                val rect = scope.scopeRect
                if (root != null && rect != null) {
                    val nodes = scanTextNodes ?: run {
                        val traversed = mutableListOf<AccessibilityNodeInfo>()
                        OrderScanner.getAllTextNodes(root, traversed)
                        traversed
                    }
                    for (n in nodes) {
                        val r = Rect()
                        n.getBoundsInScreen(r)
                        if (r.width() <= 0 || r.height() <= 0) continue
                        if (!Rect.intersects(rect, r)) continue
                        n.text?.toString()?.takeIf { it.isNotBlank() }?.let { result.add(it) }
                        n.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { result.add(it) }
                    }
                }
            }
        } catch (e: Exception) {
            // Never break the scan flow; treat as no readable location.
        }
        return result
    }

    private fun isNodeInsideContainer(node: AccessibilityNodeInfo, container: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 64) {
            if (current == container) return true
            current = current.parent
            depth++
        }
        return false
    }

    // Privacy helper: truncates a user-configured blocked-location entry used in LOCATION_DIAG so
    // diagnostics stay short and don't echo a long full string. The diagnostics never include rider
    // names, phone numbers, full addresses, or trip IDs.
    private fun maskForDiag(entry: String?): String {
        if (entry == null) return "?"
        return if (entry.length > 18) entry.take(15) + "…" else entry
    }

    // Short-lived, non-private identity for a blocked order, derived from stable, non-private
    // evidence: the package, the normalized matched blocked entry, the normalized price/ETA (when
    // present), and the order's screen-region bounds QUANTIZED to a coarse grid. Same order ->
    // same fingerprint even if it shifts a few pixels (buckets absorb tiny movement) or briefly
    // loses one piece of evidence; a genuinely different order -> different fingerprint. Never uses
    // rider data (no passenger name/phone/address). Delegates the pure string building to
    // AcceptanceConditions.blockedOrderFingerprint so the dedup identity logic is unit-testable.
    private fun blockedOrderFingerprint(
        currentPackage: String?,
        scope: CancelDetector.OrderScope?,
        matchedEntry: String?,
        detectedPrice: Float?,
        detectedTime: Int?
    ): String {
        val r = scope?.scopeRect
        return AcceptanceConditions.blockedOrderFingerprint(
            pkg = currentPackage,
            matched = BlockedLocationMatcher.normalize(matchedEntry),
            price = detectedPrice?.toString(),
            time = detectedTime?.toString(),
            boundsLeft = r?.let { it.left / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsTop = r?.let { it.top / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsWidth = r?.let { it.width() / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsHeight = r?.let { it.height() / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1
        )
    }

    // Stable, non-private identity of the CURRENT order being scanned, used to drive the per-order
    // location-resolution timer. Deliberately EXCLUDES the location text / matched blocked entry (the
    // destination may still be loading while we WAIT) and any rider data. Reuses the same quantized
    // bounds + price/ETA evidence as the blocked-order fingerprint so a few pixels of movement or a
    // temporary missing destination node do not create a spurious "new order". Delegates the pure
    // string building to AcceptanceConditions.orderIdentityFingerprint for unit-testability.
    private fun currentOrderFingerprint(
        currentPackage: String?,
        scope: CancelDetector.OrderScope?,
        price: String?,
        time: String?
    ): String {
        val r = scope?.scopeRect
        return AcceptanceConditions.orderIdentityFingerprint(
            pkg = currentPackage,
            price = price,
            time = time,
            boundsLeft = r?.let { it.left / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsTop = r?.let { it.top / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsWidth = r?.let { it.width() / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsHeight = r?.let { it.height() / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1
        )
    }

    // Shows the red "Blocked Area" warning once for the current blocked order (dedup handled by
    // BlockedOrderWarnTracker). Informational only: Okay merely dismisses it; the order
    // is never accepted/rejected/clicked. If overlay permission is unavailable, it logs a safe
    // diagnostic, stays MANUAL, and does not crash.
    private fun showBlockedAreaWarningOnce(matchedEntry: String?) {
        if (Settings.canDrawOverlays(this)) {
            overlayController.showBlockedAreaWarning(
                onOkay = {
                    overlayController.dismissBlockedAreaWarning()
                    Diagnostics.logBlockedAreaDiag("dismissed", "match=true action=MANUAL warning=DISMISSED")
                },
                matchedLocation = matchedEntry
            )
            if (overlayController.isBlockedAreaWarningVisible()) {
                Diagnostics.logBlockedAreaDiag("shown", "match=true action=MANUAL warning=SHOWN")
            } else {
                Diagnostics.logBlockedAreaDiag("unavailable", "match=true action=MANUAL warning=OVERLAY_PERMISSION_UNAVAILABLE")
            }
        } else {
            Diagnostics.logBlockedAreaDiag("unavailable", "match=true action=MANUAL warning=OVERLAY_PERMISSION_UNAVAILABLE")
        }
    }

private fun acquireTaxiAction(expectedPackage: String): Boolean =
        taxiActionSafety.tryAcquire(
            automationActive = isClicking,
            selected = TaxiAppPrefs.read(this),
            packageName = expectedPackage,
            isDebug = BuildConfig.DEBUG
        )

    private fun mayPerformTaxiAction(expectedPackage: String): Boolean =
        taxiActionSafety.mayPerformWhileAcquired(
            automationActive = isClicking,
            selected = TaxiAppPrefs.read(this),
            packageName = expectedPackage,
            isDebug = BuildConfig.DEBUG
        )

    private fun finishAcceptAction(clicked: Boolean, sourcePackage: String, acceptedEventId: String) {
        val result = taxiActionSafety.finishAccept(clicked, sourcePackage, TaxiAppPrefs.read(this))
        if (result.accepted) {
            acceptedOrderGuard.markAccepted(sourcePackage, acceptedEventId)
            acceptSoundEventCounter += 1L
acceptSoundScheduler.schedule(
                eventId = "accept-$acceptSoundEventCounter",
                confirmedAccept = true,
                soundEnabled = getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
                    .getBoolean("sound_on_accept", true)
            )
            // Stage 3F: RideHold is removed — a successful Accept never shows a hold overlay,
            // never pauses the scanner, and never removes the bubble.
            // ALL_SUPPORTED active-order pause: entered ONLY after a positively confirmed Accept
            // while the ALL_SUPPORTED selection is active. The provider label comes from the
            // accepted order's actual source package (not the selection, which is ALL_SUPPORTED).
            // JEENY-only / PETRA_RIDE-only selections never enter the pause.
            if (TaxiAppPrefs.read(this) == TaxiApp.ALL_SUPPORTED) {
                TaxiAppPolicy.sourceTaxiForPackage(sourcePackage)?.let(::enterActiveOrderPause)
            }
        }
    }

    // ---- ALL_SUPPORTED active-order manual pause -------------------------------------------
    //
    // The pause is entered ONLY after a positively confirmed Accept (result.accepted) while
    // ALL_SUPPORTED is selected. While paused: the scan funnels / reject retry / gesture hot paths
    // are gated, the floating bubble is hidden, and a small popup is shown. Resuming is ALWAYS an
    // explicit user action (the popup's إكمال button); there is no timer and no ride-end inference.
    // desiredRunning stays true while paused — pause is a runtime state, not a stop.

    private fun enterActiveOrderPause(source: TaxiApp) {
        if (source == TaxiApp.ALL_SUPPORTED) return
        allSupportedPause.enter(source)
        reconcileActiveOrderPauseUi()
    }

    private fun resumeFromActiveOrderPause() {
        allSupportedPause.clear()
        reconcileActiveOrderPauseUi()
    }

    // Aligns the overlay presentation (bubble hidden + popup, vs bubble visible + no popup) with
    // the current pause state. Also called on selection changes and after loadActiveConfigAnd
    // ShowOverlay so a persisted pause is correctly re-shown after service/process recreation.
    // Never touches desiredRunning / stopClicker / isClicking.
    private fun reconcileActiveOrderPauseUi() {
        if (!::allSupportedPause.isInitialized) return
        if (allSupportedPause.isPaused(scanConfig.selectedMode)) {
            // The bubble watchdog must never recreate a bubble hidden by the pause.
            bubbleStateMonitor.suppressFor(BubbleStateMonitor.HideReason.PAUSED)
            overlayController.hideBubbleForPause()
            if (!overlayController.isActiveOrderPauseVisible()) {
                overlayController.showActiveOrderPause(activeOrderPauseProviderName(allSupportedPause.sourceTaxi)) {
                    resumeFromActiveOrderPause()
                }
            }
        } else {
            overlayController.dismissActiveOrderPause()
            if (!overlayController.isBubbleAttached()) {
                bubbleStateMonitor.expectBubble()
                overlayController.showBubble()
            }
        }
    }

    private fun activeOrderPauseProviderName(source: TaxiApp?): String = when (source) {
        TaxiApp.JEENY -> getString(R.string.active_order_pause_provider_jeeny)
        TaxiApp.PETRA_RIDE -> getString(R.string.active_order_pause_provider_petra)
        TaxiApp.ALL_SUPPORTED, null -> ""
    }

    private fun jeenyLocationAllows(
        scope: CancelDetector.OrderScope?,
        matching: Boolean,
        scanTextNodes: List<AccessibilityNodeInfo>? = null
    ): Boolean {
        val locations = collectOrderLocationTexts(scope, scanTextNodes)
        val blocked = BlockedLocationPrefs.load(this)
        val check = when {
            locations.isEmpty() -> AcceptanceConditions.LocationCheckResult.UNKNOWN
            BlockedLocationMatcher.matchesBlockedLocation(locations, blocked) -> AcceptanceConditions.LocationCheckResult.BLOCKED
            else -> AcceptanceConditions.LocationCheckResult.CLEAR
        }
        return AcceptanceConditions.decideOrderWithLocation(
            existingMatch = matching, locationCheck = check,
            orderAgeMs = System.currentTimeMillis() - currentOrderFirstSeenAtMs,
            locationResolutionGraceMs = LOCATION_RESOLUTION_GRACE_MS,
            rejectEnabled = RejectSettings.isEnabled(this), cancellationSupported = true
        ).action == OrderAction.ACCEPT
    }

    private fun clickResolvedNative(node: AccessibilityNodeInfo, expectedPackage: String, accepting: Boolean): Boolean {
        val clickKind = "ACTION_CLICK"
        timing("T8_CLICK_REQUESTED", timingMeta(
            expectedPackage, currentScanSourceLabel, currentScanResult, click = clickKind
        ))
        val clicked = TaxiClickTargetSafety.clickNative(node, expectedPackage, accepting,
            mayAct = { mayPerformTaxiAction(expectedPackage) && rootInActiveWindow?.packageName?.toString() == expectedPackage })
        timing("T9_CLICK_RETURNED", timingMeta(
            expectedPackage, currentScanSourceLabel, currentScanResult, click = clickKind
        ) + " CLICKED=$clicked")
return clicked
    }

    // Performs a click on the given node. Returns true only when the accessibility ACTION_CLICK
    // was synchronously confirmed as performed. If that primary path fails, an asynchronous gesture
    // fallback may be dispatched, but we cannot verify its result synchronously, so it returns
    // false (callers must treat failure as "not confirmed" rather than playing a success sound).
    private fun clickNode(
        node: AccessibilityNodeInfo,
        expectedPackage: String,
        startsHoldOnGesture: Boolean,
        acceptedEventId: String = ""
    ): Boolean {
        // Try performing the native accessibility click action first as it is instantaneous and 100% reliable
        if (!node.refresh() || !mayPerformTaxiAction(expectedPackage) ||
            acceptedOrderGuard.isHandled(expectedPackage, acceptedEventId)
        ) return false
        if (TaxiAppPolicy.sourceTaxiForPackage(expectedPackage) == TaxiApp.PETRA_RIDE &&
            !com.example.petra.PetraOrderParser.isExactAccept(node.text?.toString().orEmpty())
        ) return false
        val clicked = clickResolvedNative(node, expectedPackage, accepting = true)
        if (clicked) return true

        // If the accessibility click didn't go through, fallback to a single fast gesture click (with a 10ms hold duration)
        if (!clicked) {
            try {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val x = rect.centerX()
                val y = rect.centerY()
                if (x > 0 && y > 0) {
                    val queuedSelection = TaxiAppPrefs.read(this)
                    val queuedVersion = actionContextVersion
                    serviceScope.launch(Dispatchers.Main) {
                        if (TaxiAppPrefs.read(this@AutoClickerService) != queuedSelection || actionContextVersion != queuedVersion) return@launch
                        // Stage 2 (Section C/H): a queued gesture must never fire after the user
                        // stopped the automation. isClicking flips false in stopClicker() before any
                        // job is cancelled, so this is the authoritative late-STOP gate.
if (!isClicking || allSupportedPause.isPaused(scanConfig.selectedMode)) return@launch
                        if (acceptedOrderGuard.isHandled(expectedPackage, acceptedEventId)) return@launch
                        if (!acquireTaxiAction(expectedPackage)) return@launch
                        val token = taxiActionSafety.attemptToken
                        var dispatched = false
                        try {
                            val activePackage = rootInActiveWindow?.packageName?.toString()
                            if (activePackage == expectedPackage && mayPerformTaxiAction(expectedPackage)) {
                              if (startsHoldOnGesture) {
                                // A queued gesture must still address the same exact Accept target.
                                // Reuse production scanners; never infer a post-Accept action from coordinates.
                                val liveRoot = rootInActiveWindow ?: return@launch
                                val prefs = getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
                                val freshAccept = if (TaxiAppPolicy.sourceTaxiForPackage(expectedPackage) == TaxiApp.PETRA_RIDE) {
                                    val live = PetraOrderScanner.scan(liveRoot)
                                    if (live.isMainSettingsScreen ||
                                        !OrderActionChecks.fieldsReady(prefs, live.detectedPrice, live.detectedTimeMinutes) ||
                                        !PetraOrderEvaluator.matches(prefs, live.detectedPrice, live.detectedTimeMinutes)
                                    ) return@launch
                                    val candidate = live.acceptButtonNode ?: return@launch
if (!OrderActionChecks.sameOrder(queuedSelection, TaxiAppPrefs.read(this@AutoClickerService),
                                            expectedPackage, liveRoot.packageName?.toString(), acceptedEventId,
                                            PetraDetector.orderFingerprint(expectedPackage, candidate,
                                                live.detectedPrice?.toString(), live.detectedTimeMinutes?.toString()))
                                    ) return@launch
                                    candidate
                                } else {
val live = OrderScanner.scan(liveRoot)
                                    if (live.isMainSettingsScreen ||
                                        !OrderActionChecks.fieldsReady(prefs, live.detectedPrice, live.detectedTime) ||
                                        !AcceptanceConditions.matches(prefs, live.detectedPrice, live.detectedTime)
                                    ) return@launch
                                    // Stage 1: a queued accept gesture must still face a correlated
                                    // order card — never a dashboard/menu accept-word with unrelated
                                    // price/ETA. Fail-closed on scan exceptions.
                                    val candidate = live.acceptButtonNode ?: return@launch
                                    try {
                                        if (!OrderCardCorrelation.isInSameOrderCard(liveRoot, candidate, live.orderEvidenceNodes)) {
                                            return@launch
                                        }
                                    } catch (e: Exception) {
                                        return@launch
                                    }
                                    val scope = CancelDetector.findOrderContainer(liveRoot, expectedPackage, candidate, live.orderEvidenceNodes)
                                    if (!OrderActionChecks.sameOrder(queuedSelection, TaxiAppPrefs.read(this@AutoClickerService),
                                            expectedPackage, liveRoot.packageName?.toString(), acceptedEventId,
                                            currentOrderFingerprint(expectedPackage, scope,
                                            live.detectedPrice?.toString() ?: currentOrderPrice,
                                            live.detectedTime?.toString() ?: currentOrderTime)) ||
                                        !jeenyLocationAllows(scope, true, live.visibleTextNodes)
                                    ) return@launch
                                    candidate
                                } ?: return@launch
                                val freshBounds = Rect()
                                freshAccept.getBoundsInScreen(freshBounds)
                                if (freshAccept.packageName?.toString() != expectedPackage || freshBounds != rect) return@launch
                                if (!freshAccept.refresh() || TaxiClickTargetSafety.resolve(freshAccept, expectedPackage, true) == null) return@launch
                              }
                                timing("T8_CLICK_REQUESTED", timingMeta(
                                    expectedPackage, currentScanSourceLabel, currentScanResult, click = "GESTURE"
                                ))
                                dispatched = performClickAt(x, y, 10L) { completed ->
                                    if (taxiActionSafety.isCurrentAttempt(token)) {
                                        val confirmed = completed && actionContextVersion == queuedVersion &&
                                            TaxiAppPrefs.read(this@AutoClickerService) == queuedSelection &&
                                            rootInActiveWindow?.packageName?.toString() == expectedPackage
                                        finishAcceptAction(confirmed, expectedPackage, acceptedEventId)
                                    }
                                }
                                timing("T9_CLICK_RETURNED", timingMeta(
                                    expectedPackage, currentScanSourceLabel, currentScanResult, click = "GESTURE"
                                ) + " CLICKED=$dispatched")
                            }
                        } finally {
                            if (!dispatched && taxiActionSafety.isCurrentAttempt(token)) taxiActionSafety.finishNonAccept()
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        return false
    }

    private fun performClickAt(x: Int, y: Int, duration: Long, onResult: (Boolean) -> Unit): Boolean {
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()

        return dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { onResult(true) }
            override fun onCancelled(gestureDescription: GestureDescription?) { onResult(false) }
        }, null)
    }

    override fun onInterrupt() {
        isServiceRunning = false
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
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
        getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(dashboardPreferenceListener)
        super.onDestroy()
        stopClicker()
        heartbeatJob?.cancel()
        heartbeatJob = null
        removeOverlay(BubbleStateMonitor.HideReason.SERVICE_STOPPED)
        serviceScope.cancel()
        isServiceRunning = false
    }

    private val NOTIFICATION_ID = 88209
    private val CHANNEL_ID = "taxi_clicker_channel"

    private fun showServiceNotification() {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Auto Ride Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows status of the Auto Ride auto-clicker service."
            }
            notificationManager.createNotificationChannel(channel)
        }

        val mainIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            mainIntent,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
        )

        val title = getString(R.string.notification_title_active)
        val text = getString(R.string.notification_text_active)

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            notificationManager.notify(NOTIFICATION_ID, notification)
        }
        CrashlyticsHelper.stage("foreground_service_started")
    }

    private suspend fun loadActiveConfigAndShowOverlay() {
        var config = repository.activeConfigFlow.firstOrNull() ?: repository.getActiveConfig()
        if (config == null) {
            // Safe resilient fallback config
            config = ClickConfig(
                id = 1,
                name = "Auto Ride",
                clickInterval = 50L,
                clickDuration = 2L,
                isMultiTarget = false,
                loopCount = 0,
                isActive = true
            )
        }
        activeConfig = config

withContext(Dispatchers.Main) {
            removeOverlay()
            isClicking = false
            // Stage 3D review fix (MAJOR-1): the Room read above is a suspension point. A user STOP
            // (bubble close / ACTION_STOP_OVERLAY), RemoteKillSwitch lockout, or subscription expiry
            // can land while the config is loading. Re-check the persisted intent and the SAME
            // gates as before launch so an explicit stop can never be overridden by the in-flight
            // start resuming unconditionally.
            if (!AutomationRunStatePrefs.isDesiredRunning(this@AutoClickerService) ||
                RemoteKillSwitch.isAppDisabled(this@AutoClickerService) ||
                !SubscriptionUiPolicy.canUseProtectedAutomation(
                    SubscriptionStateStore.load(
                        scannerPrefs,
                        FirebaseManager.currentFirestoreUid(),
                        DeviceManager.getEffectiveNow(scannerPrefs)
                    )
                ) ||
                !Settings.canDrawOverlays(this@AutoClickerService)
            ) {
                isOverlayActive = false
                Diagnostics.logRunStateDiag("START_SUPPRESSED reason=intent_or_gate_stale")
                return@withContext
            }
isOverlayActive = true
            showServiceNotification()
            startClicker()
            overlayController.showBubble()
            bubbleStateMonitor.expectBubble()
            // Watchdog MUST start only after isClicking=true, otherwise the while condition in
            // startBubbleWatchdog exits immediately and the bubble is never repaired.
startBubbleWatchdog()
            // Restore may arrive while a persisted ALL_SUPPORTED active-order pause is active
            // (service/process died during a ride): re-apply the hidden bubble + popup so scanning
            // stays gated until the user resumes via the popup's إكمال button.
            reconcileActiveOrderPauseUi()
        }
    }

    // Stage 3D: idempotent restore coordinator for the desired-running state. Triggered from
    // onServiceConnected (primary) and null-intent onStartCommand (START_STICKY recreation). It
    // never starts a second automation if one is already running, never duplicates a concurrent
    // restore, and never invents weaker gates than manual RUN: the kill switch, subscription, and
    // overlay permission are all re-checked before any restore. If a gate blocks the restore, the
    // scanner stays stopped, the intent is left intact (desiredRunning stays true), and a later
    // explicit lifecycle event may retry safely.
    private fun attemptRestoreDesiredAutomation() {
        // Fast path: no persisted user intent -> nothing to restore.
        if (!AutomationRunStatePrefs.isDesiredRunning(this)) return

        // Already running (manual start or a previous restore won the race) -> nothing to do.
        if (isClicking) {
            Diagnostics.logRunStateDiag("RESTORE_ALREADY_RUNNING")
            return
        }

        // Duplicate-concurrent-restore guard. onServiceConnected and null-intent onStartCommand can
        // both fire around the same moment; only one restore attempt may be active.
        if (restoreAttemptInFlight) {
            Diagnostics.logRunStateDiag("RESTORE_ALREADY_IN_FLIGHT")
            return
        }

        Diagnostics.logRunStateDiag("RESTORE_CHECK desired=true runtime=false")

        // Stage 3D review fix (MAJOR-2): read the subscription through the PERSISTED store, exactly
        // as MainActivity does. SubscriptionRuntimeState is process-local volatile memory filled only
        // by UI/login flows, so after a real process kill the restart would be permanently blocked
        // (verifiedUid == null) even when the subscription is valid. SubscriptionStateStore.load()
        // is uid-scoped and expiry-checked, and survives process death.
        val decision = RestoreEligibility.decide(
            desiredRunning = true,
            isClicking = false,
            restoreInFlight = false,
            killSwitchDisabled = RemoteKillSwitch.isAppDisabled(this),
            subscriptionActive = SubscriptionUiPolicy.canUseProtectedAutomation(
                SubscriptionStateStore.load(
                    scannerPrefs,
                    FirebaseManager.currentFirestoreUid(),
                    DeviceManager.getEffectiveNow(scannerPrefs)
                )
            ),
            overlayPermissionGranted = Settings.canDrawOverlays(this)
        )

        when (decision) {
            RestoreDecision.RESTORE -> {
                Diagnostics.logRunStateDiag("RESTORE_STARTED")
                restoreAttemptInFlight = true
                serviceScope.launch {
                    try {
                        loadActiveConfigAndShowOverlay()
                        Diagnostics.logRunStateDiag("RESTORE_SUCCESS")
                    } catch (e: Exception) {
                        // Stage 3D review fix (MINOR-4): a persistent fault (e.g. corrupt Room fallback)
                        // must not crash-loop the recreate/restore cycle.
                        Diagnostics.logRunStateDiag(
                            "RESTORE_FAILED type=${e.javaClass.simpleName}"
                        )
                        restoreAttemptInFlight = false
                        stopSelf()
                    } finally {
                        restoreAttemptInFlight = false
                    }
                }
            }
            RestoreDecision.BLOCKED_KILL_SWITCH ->
                Diagnostics.logRunStateDiag("RESTORE_BLOCKED reason=KILL_SWITCH")
            RestoreDecision.BLOCKED_SUBSCRIPTION ->
                Diagnostics.logRunStateDiag("RESTORE_BLOCKED reason=SUBSCRIPTION")
            RestoreDecision.BLOCKED_OVERLAY_PERMISSION ->
                Diagnostics.logRunStateDiag("RESTORE_BLOCKED reason=OVERLAY_PERMISSION")
            // The fast paths already returned in these cases; they are handled here only for
            // completeness of the decision table.
            RestoreDecision.NOOP_DESIRED_FALSE,
            RestoreDecision.NOOP_ALREADY_RUNNING,
            RestoreDecision.NOOP_DUPLICATE_REQUEST -> Unit
        }
    }

    // Stage 3D: EXPLICIT USER STOP. Only this path (bubble close control / ACTION_STOP_OVERLAY)
    // persists desiredRunning=false, so process-death cleanup, onDestroy, stopClicker, and config
    // reload never erase the user's RUN intent. Ordering per the Stage 3D plan:
    //   desiredRunning=false -> stopClicker() -> removeOverlay()
    private fun stopForExplicitUserStop() {
        Diagnostics.logRunStateDiag("RUN_STATE desired=false source=USER_STOP")
        AutomationRunStatePrefs.setDesiredRunning(this, false)
        // Explicit user stop must also clear any ALL_SUPPORTED active-order pause: the service is
        // stopping, so a persisted pause must not linger and re-gate the next cold start.
        allSupportedPause.clear()
        stopClicker()
        removeOverlay()
    }

    // Low-frequency watchdog for the floating bubble. It only ever re-creates a bubble that the
    // service STILL expects to be visible (the monitor suppresses after any intentional removal),
    // and it never interrupts an in-flight accept click. A failed re-create (permission revoked,
    // WindowManager failure) is logged and retried on a later cycle — it never crashes the service.
    private fun startBubbleWatchdog() {
        bubbleWatchdogJob?.cancel()
        bubbleWatchdogJob = serviceScope.launch(Dispatchers.Main) {
            while (isActive && isClicking) {
                delay(BUBBLE_WATCHDOG_INTERVAL_MS)
val expectedOverlay = bubbleStateMonitor.expectedOverlay
                val decision = when (expectedOverlay) {
                    BubbleStateMonitor.ExpectedOverlay.NORMAL ->
                        bubbleStateMonitor.reportBubbleObserved(overlayController.isBubbleHealthy())
                    BubbleStateMonitor.ExpectedOverlay.NONE -> BubbleStateMonitor.WatchdogDecision.NO_ACTION
                }
                when (decision) {
                    BubbleStateMonitor.WatchdogDecision.RECREATE -> {
                        if (!bubbleStateMonitor.isExpected || !isClicking || isCurrentlyHandlingAccept) {
                            continue
                        }
                        val config = activeConfig
                        if (config == null || !Settings.canDrawOverlays(this@AutoClickerService)) {
                            Diagnostics.logBubbleDiag(
                                "recreate-failed",
                                "BUBBLE_RECREATE_FAILED reason=${if (config == null) "no_active_config" else "no_overlay_permission"}"
                            )
                        } else {
                            try {
                                overlayController.showBubble()
                                if (overlayController.isBubbleAttached()) {
                                    Diagnostics.logBubbleDiag("recreate", "BUBBLE_RECREATE success")
                                } else {
                                    Diagnostics.logBubbleDiag("recreate-failed", "BUBBLE_RECREATE_FAILED reason=add_failed")
                                }
                            } catch (e: Exception) {
                                Diagnostics.logBubbleDiag("recreate-failed", "BUBBLE_RECREATE_FAILED type=${e.javaClass.simpleName}")
                            }
                        }
                    }
                    BubbleStateMonitor.WatchdogDecision.NO_ACTION -> {
                        // Expected + healthy or suppressed: nothing to do.
                    }
                }
            }
        }
    }

private fun startClicker() {
        if (isClicking) return
        isClicking = true
        taxiActionSafety.forceRelease()
        lastFallbackRootSupported = null
        lastFallbackAcquireElapsedRealtime = 0L

        startPeriodicScanner()
        overlayController.updateBubbleUI()
    }

    // The single fallback polling loop. This is the ONLY polling loop in the app.
        private fun startPeriodicScanner() {
        periodicScanJob?.cancel()
        periodicScanJob = serviceScope.launch(Dispatchers.Main) {
while (isActive && isClicking) {
            if (!actionsHeld && !allSupportedPause.isPaused(scanConfig.selectedMode) &&
                !isCurrentlyHandlingAccept
            ) {
                // Stage 3 acquisition budget: gate the acquisition ITSELF. Supported/unknown stays
                // at the 2 ms floor; a known-unsupported foreground only rechecks on the slow
                // interval instead of walking its huge unrelated root every 2 ms.
                if (FallbackAcquisitionPolicy.shouldAcquire(
                        lastFallbackRootSupported,
                        lastFallbackAcquireElapsedRealtime,
                        SystemClock.elapsedRealtime()
                    )
                ) {
                    lastFallbackAcquireElapsedRealtime = SystemClock.elapsedRealtime()
                    val rootNode = rootInActiveWindow
                    if (rootNode != null) {
                        val rootPkg = rootNode.packageName?.toString()
                        observeForegroundPackage(rootPkg)
                        lastFallbackRootSupported = rootPkg?.let {
                            TaxiAppPolicy.mayReachScanner(scanConfig.selectedMode, it, BuildConfig.DEBUG)
                        }
                        if (rootPkg != null && lastFallbackRootSupported == true) {
                            requestFreshRootScan(rootPkg, sourceLabel = "FALLBACK", initialRoot = rootNode)
                        }
                    }
                }
            }
            delay(FALLBACK_POLL_DELAY_MS)
        }
    }
    }
private fun stopPeriodicScanner() {
        periodicScanJob?.cancel()
        periodicScanJob = null
    }

    // Freeze-investigation heartbeat: logs every 5s while the service lives. A GAP in heartbeat
    // lines marks a main-thread stall window; rss_kb flags unbounded memory growth; scan_stall_ms
    // shows how long the scanner loop went without actually running. Runs even while idle.
    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = serviceScope.launch(Dispatchers.Main) {
            while (isActive) {
                val sinceLastScan =
                    if (lastScanTime == 0L) -1L else System.currentTimeMillis() - lastScanTime
                Diagnostics.logHeartbeatDiag(
                    "hb",
                    "HB up_s=${SystemClock.elapsedRealtime() / 1000L} " +
                        "clicking=$isClicking handling=$isCurrentlyHandlingAccept " +
                        "scan_stall_ms=$sinceLastScan rss_kb=${readProcessRssKb()}"
                )
                delay(5000)
            }
        }
    }

    private fun readProcessRssKb(): Long {
        return try {
            val fields = File("/proc/self/statm").readText().trim().split(' ')
            if (fields.size >= 2) fields[1].toLong() * 4096L / 1024L else -1L
        } catch (e: Exception) {
            -1L
        }
    }

    private fun stopClicker(cancelPendingSounds: Boolean = true) {
        actionContextVersion++
        isClicking = false
        rootScanCoalescer.clear()
        if (cancelPendingSounds && ::acceptSoundScheduler.isInitialized) {
            acceptSoundScheduler.cancelAll()
            acceptedOrderGuard.clear()
        }
        taxiActionSafety.forceRelease()
        stopPeriodicScanner()
        synchronized(this@AutoClickerService) {
            activeCancelJob?.cancel()
            activeCancelJob = null
            activeCancelOrderId = null
            activeCancelAttemptCount = 0
        }
        CancellationTombstones.clear()
        overlayController.updateBubbleUI()
    }

    private fun removeOverlay(reason: BubbleStateMonitor.HideReason = BubbleStateMonitor.HideReason.MANUAL) {
        CrashlyticsHelper.stage("overlay_remove_requested")
        isOverlayActive = false
        // Intentional removal: the watchdog must never re-create this bubble.
        bubbleStateMonitor.suppressFor(reason)
        bubbleWatchdogJob?.cancel()
        bubbleWatchdogJob = null
        overlayController.removeWindows()
        blockedOrderWarnTracker.reset()
        currentOrderId = null
        currentOrderFirstSeenAtMs = 0L
        currentOrderPrice = null
        currentOrderTime = null
        try {
            stopForeground(true)
        } catch (e: Exception) {
            try {
                val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                notificationManager.cancel(NOTIFICATION_ID)
            } catch (ex: Exception) {
                // Ignore
            }
        }
CrashlyticsHelper.stage("overlay_removed")
    }
}
    

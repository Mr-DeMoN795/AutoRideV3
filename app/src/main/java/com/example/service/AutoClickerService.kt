package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.example.BuildConfig
import com.example.bubble.BubbleStateMonitor
import com.example.cancel.CancelPackagePolicy
import com.example.overlay.OverlayController
import com.example.rebuild.automation.RebuildAutomationEngine
import com.example.rebuild.automation.click.RebuildClickExecutor
import com.example.util.Diagnostics
import kotlinx.coroutines.*
// Android service shell for Auto Ride 2.0.
//
// The order hot path lives in RebuildAutomationEngine. This class owns only Android service
// lifecycle, foreground notification/overlay presentation, entitlement gates, provider event
// scoping and post-accept side effects. Native/gesture clicking lives in RebuildClickExecutor.
class AutoClickerService : AccessibilityService() {

    companion object {
        private const val TAG = "AutoClickerService"

        const val ACTION_START_OVERLAY = "com.example.action.START_OVERLAY"
        const val ACTION_STOP_OVERLAY = "com.example.action.STOP_OVERLAY"
        var isServiceRunning = false
            private set

        val isOverlayActiveFlow = kotlinx.coroutines.flow.MutableStateFlow(false)

        var isOverlayActive: Boolean
            get() = isOverlayActiveFlow.value
            set(value) {
                isOverlayActiveFlow.value = value
            }

        // Post-click confirmation window (ms) for the accept path: bounded polling budget during
        // which the action lock stays held after a successfully dispatched accept click while
        // re-reading a FRESH provider root on a fixed interval to confirm the offer really
        // disappeared. 1500 ms/150 ms (up to ~10 observations) is a real-device-friendly window
        // that tolerates a slow offer-card teardown and brief transient transitions (screen-off,
        // shade, permission/system overlay) WITHOUT widening the scan-gate closure beyond a single
        // bounded attempt. Every observation reads a new root; the last observation is recorded so
        // the outcome is diagnosable even when the window simply expires.
        private const val ACCEPT_CONFIRMATION_WINDOW_MS = 1_500L

        // Interval (ms) between bounded accept-confirmation observations. Deliberately paced so
        // the whole window stays ~1.5 s of natural action-lock hold time and never busy-polls.
        private const val ACCEPT_CONFIRMATION_OBSERVATION_INTERVAL_MS = 150L

        // Consecutive CONFIRMED_GONE observations required before a confirmed accept may run its
        // side effects (mark handled, acceptance sound, navigation, pause). A blank teardown or
        // mid-redraw frame reads at the policy level exactly like an offer that "went gone" (no
        // accept target and no order evidence), so a single both-absent observation must never
        // confirm. CONFIRMED_REPLACED needs no extra sample: it is only produced after fully
        // parsing a genuinely different, correlated order card.
        private const val ACCEPT_CONFIRMATION_STABLE_REQUIRED = 2

        // Bounds unconfirmed post-click accept confirmations per order fingerprint (mirrors
        // MAX_CANCEL_ATTEMPTS). An accept click that dispatches but never takes effect leaves the
        // same order visible; without a budget the scan gate would re-open and re-click that order
        // at cadence forever. Exhaustion is observer-only for this fingerprint: the order is never
        // marked handled and never suppressed by the handled guard — it stays visible and
        // retryable, because only a confirmed accept (offer really gone or replaced) may ever be
        // treated as handled.
        private const val MAX_ACCEPT_CONFIRM_ATTEMPTS = 2

        // Low-frequency interval (ms) for the bubble watchdog. Deliberately slow: it is a safety net
        // for an unexpectedly detached floating bubble, not a keep-alive loop. The grace for two
        // consecutive misses inside BubbleStateMonitor means a bubble is re-created no earlier than
        // ~10 s after it actually vanished.
        const val BUBBLE_WATCHDOG_INTERVAL_MS = 5_000L
    }

    private lateinit var rootResolver: AccessibilityRootResolver
    private lateinit var rebuildEngine: RebuildAutomationEngine
    private lateinit var rebuildClickExecutor: RebuildClickExecutor
    private lateinit var rebuildLatency: ServiceRebuildLatency
    private lateinit var overlayController: OverlayController
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var scannerPrefs: SharedPreferences

    private var isClicking = false

    // Runtime restore guard: true while a restore attempt is in flight so onServiceConnected /
    // null-intent onStartCommand can never double-start restoration. Reset in the restore job's
    // finally, and never persisted (it is pure in-process runtime state).
    private var restoreAttemptInFlight = false
    private lateinit var taxiActionSafety: TaxiActionSafety
private lateinit var acceptSoundScheduler: AcceptSoundScheduler
    private lateinit var postAcceptFlowController: PostAcceptFlowController
    private lateinit var acceptConfirmationCoordinator: AcceptConfirmationCoordinator
    private lateinit var allSupportedPause: AllSupportedActiveOrderPause
    private lateinit var activeOrderPauseController: ActiveOrderPauseController
    private val acceptLatencyTracker = AcceptLatencyTracker()
    private val navigationLatencyTracker = NavigationLatencyTracker()
    private val acceptedOrderGuard = AcceptedOrderGuard()
    private var actionContextVersion = 0L
    private var observedForegroundPackage: String? = null
private fun observeForegroundPackage(pkg: String?) {
        if (pkg == observedForegroundPackage) return

        val previousPackage = observedForegroundPackage
        observedForegroundPackage = pkg
        actionContextVersion++

        if (::acceptConfirmationCoordinator.isInitialized) {
            acceptConfirmationCoordinator.resetAttempts()
        }
        if (::postAcceptFlowController.isInitialized &&
            postAcceptFlowController.scheduler.pendingSourcePackage != null &&
            postAcceptFlowController.scheduler.pendingSourcePackage != pkg
        ) {
            postAcceptFlowController.cancelPending("FOREGROUND_PACKAGE_CHANGED")
        }

        // null is emitted only after the rebuilt recovery loop confirms a stable departure from all
        // supported taxi roots. This is safe to treat as real disappearance; a single missing root
        // never reaches this method as null.
        acceptedOrderGuard.observeForegroundPackage(pkg)
    }
    // Observed, immutable snapshot of every scanner hot-path setting (selected app, reject
    // opt-in, blocked locations, and the six price/time condition keys). Loaded during onCreate and
    // refreshed by AutomationSettingsObserver whenever a relevant key changes, so the scan funnels
    // never touch SharedPreferences (no per-scan prefs reads) while a settings change made in the UI
    // is still picked up on the next scan.
    private var scanConfig = ScanConfigSnapshot.DEFAULTS
    private lateinit var settingsObserver: AutomationSettingsObserver

    private fun onTaxiSelectionChanged() {
        actionContextVersion++
        postAcceptFlowController.cancelPending("TAXI_SELECTION_CHANGED")
        configureAccessibilityServiceScope()
        if (isClicking) {
            activeOrderPauseController.reconcile()
            if (::rebuildEngine.isInitialized) rebuildEngine.requestImmediate()
        }
    }

    private fun onNavigationDisabled() {
        val cancelled = postAcceptFlowController.cancelPending("SETTING_DISABLED")
        if (cancelled?.selectedMode == TaxiApp.ALL_SUPPORTED) {
            activeOrderPauseController.enter(cancelled.provider)
            Diagnostics.logPostAcceptNav(
                "ALL_SUPPORTED_PAUSE_ENTERED provider=${cancelled.provider} navigation=DISABLED"
            )
        }
    }

    private val isCurrentlyHandlingAccept: Boolean
        get() = ::taxiActionSafety.isInitialized && taxiActionSafety.isBusy
    // Floating-bubble recovery state. The monitor tracks whether a bubble is EXPECTED (the service
    // owns it) and decides when a low-frequency watchdog observation warrants re-creation. An
    // intentionally removed bubble (automation off, logout, kill switch, subscription expiry,
    // permission revoked, user close) is suppressed and never re-created.
    private val bubbleStateMonitor = BubbleStateMonitor()
    private lateinit var bubbleWatchdogController: BubbleWatchdogController

    override fun onCreate() {
        super.onCreate()
        rootResolver = AccessibilityRootResolver(this)
scannerPrefs = DeviceSessionPrefs.get(this)
        scanConfig = ScanConfigSnapshot.load(this)
        // Remove keys that old 1.x installs/Auto Backup may restore; there is no live RideHold
        // runtime in Auto Ride 2.0.
        LegacyRideHoldCleanup.run(applicationContext)
        taxiActionSafety = TaxiActionSafety()
        rebuildLatency = ServiceRebuildLatency(acceptLatencyTracker)
        rebuildClickExecutor = RebuildClickExecutor(
            service = this,
            rootResolver = rootResolver,
            mayAct = ::mayPerformTaxiAction,
            latency = rebuildLatency
        )
        allSupportedPause = AllSupportedActiveOrderPause(
            SharedPreferencesAllSupportedPauseStore(applicationContext)
        )
        SoundHelper.preload(applicationContext)
        acceptSoundScheduler = AcceptSoundScheduler(serviceScope) {
            SoundHelper.playAcceptSound(applicationContext)
        }

        // Presentation controllers are initialized before any callback that can enter a pause.
        overlayController = OverlayController(this) {
            stopForExplicitUserStop()
        }
        bubbleWatchdogController = BubbleWatchdogController(
            context = this,
            scope = serviceScope,
            monitor = bubbleStateMonitor,
            overlay = overlayController,
            automationActive = { isClicking },
            actionBusy = { isCurrentlyHandlingAccept },
            intervalMs = BUBBLE_WATCHDOG_INTERVAL_MS
        )
        activeOrderPauseController = ActiveOrderPauseController(
            context = this,
            pause = allSupportedPause,
            overlay = overlayController,
            bubbleMonitor = bubbleStateMonitor,
            selectedMode = { TaxiAppPrefs.read(this) },
            automationActive = { isClicking },
            requestImmediateScan = {
                if (::rebuildEngine.isInitialized) rebuildEngine.requestImmediate()
            }
        )

        postAcceptFlowController = PostAcceptFlowController(
            context = this,
            scope = serviceScope,
            rootResolver = rootResolver,
            navigationLatencyTracker = navigationLatencyTracker,
            automationActive = { isClicking },
            actionContextVersion = { actionContextVersion },
            selectedMode = { TaxiAppPrefs.read(this) },
            enterActiveOrderPause = { activeOrderPauseController.enter(it) },
            gestureClick = rebuildClickExecutor::performGesture
        )
        acceptConfirmationCoordinator = AcceptConfirmationCoordinator(
            context = this,
            scope = serviceScope,
            rootResolver = rootResolver,
            taxiActionSafety = taxiActionSafety,
            acceptedOrderGuard = acceptedOrderGuard,
            acceptLatencyTracker = acceptLatencyTracker,
            acceptSoundScheduler = acceptSoundScheduler,
            postAcceptNavigationScheduler = postAcceptFlowController.scheduler,
            navigationLatencyTracker = navigationLatencyTracker,
            scanConfig = { scanConfig },
            automationActive = { isClicking },
            actionContextVersion = { actionContextVersion },
            enterActiveOrderPause = { activeOrderPauseController.enter(it) },
            confirmationWindowMs = ACCEPT_CONFIRMATION_WINDOW_MS,
            observationIntervalMs = ACCEPT_CONFIRMATION_OBSERVATION_INTERVAL_MS,
            stableRequired = ACCEPT_CONFIRMATION_STABLE_REQUIRED,
            maxAttempts = MAX_ACCEPT_CONFIRM_ATTEMPTS
        )

        // Preferences stay outside the event scanner. One observer refreshes the immutable
        // ScanConfigSnapshot and emits lifecycle callbacks only when relevant settings change.
        settingsObserver = AutomationSettingsObserver(
            context = this,
            prefs = scannerPrefs,
            onSnapshotChanged = { scanConfig = it },
            onTaxiSelectionChanged = ::onTaxiSelectionChanged,
            onNavigationDisabled = ::onNavigationDisabled
        )
        settingsObserver.start()

        // Auto Ride 2.0 scanner: live order automation is isolated from Firebase/UI/telemetry.
        // Session diagnostics are injected through a tiny adapter rather than imported by the engine.
        val rebuildDiagnostics = ServiceRebuildDiagnostics()
        rebuildEngine = RebuildAutomationEngine(
            scope = serviceScope,
            rootResolver = rootResolver,
            configProvider = { scanConfig },
            automationActive = { isClicking },
            paused = { mode -> allSupportedPause.isPaused(mode) },
            isDebug = BuildConfig.DEBUG,
            diagnostics = rebuildDiagnostics,
            latency = rebuildLatency,
            acquireAction = ::acquireTaxiAction,
            mayAct = ::mayPerformTaxiAction,
            clickNode = rebuildClickExecutor::click,
            finishAccept = { clicked, pkg, orderId, price, eta, trace ->
                finishAcceptAction(
                    clicked = clicked,
                    sourcePackage = pkg,
                    acceptedEventId = orderId,
                    fallbackPrice = price,
                    fallbackTime = eta,
                    traceHandle = rebuildDiagnostics.unwrap(trace)
                )
            },
            releaseNonAccept = { taxiActionSafety.finishNonAccept() },
            mayProcessOrder = { pkg, orderId -> acceptedOrderGuard.mayProcess(pkg, orderId) },
            markHandled = { pkg, orderId -> acceptedOrderGuard.markHandled(pkg, orderId) },
            forgetHandled = { pkg -> acceptedOrderGuard.forget(pkg) },
            onForegroundPackageObserved = ::observeForegroundPackage,
            showBlockedLocation = ::showBlockedAreaWarningOnce
        )
        isServiceRunning = true
    }

override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            when (action) {
                ACTION_START_OVERLAY -> {
                    if (!AutomationEligibilityGate.canStartFromVerifiedRuntime(this, scannerPrefs)) {
                        Log.d(TAG, "ACTION_START_OVERLAY blocked: entitlement/kill-switch gate")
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
        configureAccessibilityServiceScope()
        isServiceRunning = true
        // Primary restore point: the AccessibilityService is actually connected and ready. If the
        // user previously pressed RUN (persisted desiredRunning=true) and all gates still pass,
        // restore the bubble + scanner through the idempotent coordinator (use the shared idempotent restore coordinator).
        attemptRestoreDesiredAutomation()
    }

    /**
     * Keep Android's own Accessibility delivery scoped to the currently selected provider BEFORE
     * events enter this process. ALL_SUPPORTED listens to both production providers; single-provider
     * mode listens only to that provider. Debug builds add only the simulator that belongs to the
     * same selected provider. This is stricter than filtering later in Kotlin and reduces Binder
     * event noise without changing any scanner/business rule.
     */
    private fun configureAccessibilityServiceScope() {
        AccessibilityDeliveryScope.apply(this, scanConfig.selectedMode, BuildConfig.DEBUG)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !isClicking) return

        val eventPackage = event.packageName?.toString()
        // Package filtering means unsupported apps cannot deliver a departure event here. Non-null
        // provider events update immediately; stable null departure is supplied by rebuild recovery.
        eventPackage?.let(::observeForegroundPackage)

        if (::postAcceptFlowController.isInitialized &&
            postAcceptFlowController.onProviderEvent(eventPackage)
        ) {
            return
        }

        if (::rebuildEngine.isInitialized) {
            rebuildEngine.onAccessibilityEvent(event)
        }
    }

    // Legacy Jeeny/Petra scan funnels were removed in the core rebuild. Live Accessibility
    // events are owned by RebuildAutomationEngine; only the shared action/overlay helpers below
    // remain in this Android service shell.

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

    private fun finishAcceptAction(
        clicked: Boolean,
        sourcePackage: String,
        acceptedEventId: String,
        fallbackPrice: String? = null,
        fallbackTime: String? = null,
        traceHandle: OrderDiagnosticBridge.OrderTraceHandle? = null
    ) {
        acceptConfirmationCoordinator.finish(
            clicked = clicked,
            sourcePackage = sourcePackage,
            acceptedEventId = acceptedEventId,
            fallbackPrice = fallbackPrice,
            fallbackTime = fallbackTime,
            traceHandle = traceHandle
        )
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
        postAcceptFlowController.cancelPending("SERVICE_DESTROYED")
        if (::settingsObserver.isInitialized) settingsObserver.stop()
        super.onDestroy()
        stopClicker()
        SoundHelper.release()
        removeOverlay(BubbleStateMonitor.HideReason.SERVICE_STOPPED)
        serviceScope.cancel()
        isServiceRunning = false
    }

    private fun showServiceNotification() {
        ForegroundServiceController.show(this)
    }

    private suspend fun loadActiveConfigAndShowOverlay() {
        // The rebuilt engine starts from the already-cached ScanConfigSnapshot. Account,
        // subscription, kill-switch, and overlay checks are resolved by AutomationEligibilityGate
        // outside the order scanner; no database/network call is performed by the hot path.
        withContext(Dispatchers.Main.immediate) {
            removeOverlay()
            isClicking = false
            if (!AutomationEligibilityGate.canEnterRunningState(
                    this@AutoClickerService,
                    scannerPrefs
                )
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
            bubbleWatchdogController.start()
            activeOrderPauseController.reconcile()
        }
    }

    // Idempotent restore coordinator for the desired-running state. Triggered from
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

        // Restore uses the persisted, UID-scoped entitlement through AutomationEligibilityGate.
        // This survives a real process death without pulling Firebase/account logic into the
        // Accessibility scanner itself.
        val decision = AutomationEligibilityGate.restoreDecision(
            context = this,
            prefs = scannerPrefs,
            desiredRunning = true,
            isClicking = false,
            restoreInFlight = false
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
                        // A persistent restore fault must not crash-loop service recreation.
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

    // EXPLICIT USER STOP. Only this path (bubble close control / ACTION_STOP_OVERLAY)
    // persists desiredRunning=false, so process-death cleanup, onDestroy, stopClicker, and config
    // reload never erase the user's RUN intent. Ordering:
    //   desiredRunning=false -> stopClicker() -> removeOverlay()
    private fun stopForExplicitUserStop() {
        Diagnostics.logRunStateDiag("RUN_STATE desired=false source=USER_STOP")
        AutomationRunStatePrefs.setDesiredRunning(this, false)
        postAcceptFlowController.cancelPending("EXPLICIT_USER_STOP")
        // Explicit user stop must also clear any ALL_SUPPORTED active-order pause: the service is
        // stopping, so a persisted pause must not linger and re-gate the next cold start.
        activeOrderPauseController.clearForStop()
        stopClicker()
        DiagnosticReporter.endAutomationRun(this)
        removeOverlay()
    }

private fun startClicker() {
        if (isClicking) return
        isClicking = true
        DiagnosticReporter.startAutomationRun(this)
        taxiActionSafety.forceRelease()
        if (::rebuildEngine.isInitialized) rebuildEngine.start()
        overlayController.updateBubbleUI()
    }

    private fun stopClicker(cancelPendingSounds: Boolean = true) {
        postAcceptFlowController.cancelPending("CLICKER_STOPPED")
        if (::rebuildLatency.isInitialized) rebuildLatency.clear()
        navigationLatencyTracker.clear()
        actionContextVersion++
        isClicking = false
        if (::rebuildEngine.isInitialized) rebuildEngine.stop()
        if (cancelPendingSounds && ::acceptSoundScheduler.isInitialized) {
            acceptSoundScheduler.cancelAll()
            acceptedOrderGuard.clear()
        }
        taxiActionSafety.forceRelease()
        if (::acceptConfirmationCoordinator.isInitialized) acceptConfirmationCoordinator.resetAttempts()
        overlayController.updateBubbleUI()
    }

    private fun removeOverlay(reason: BubbleStateMonitor.HideReason = BubbleStateMonitor.HideReason.MANUAL) {
        isOverlayActive = false
        // Intentional removal: the watchdog must never re-create this bubble.
        bubbleStateMonitor.suppressFor(reason)
        if (::bubbleWatchdogController.isInitialized) bubbleWatchdogController.stop()
        overlayController.removeWindows()
        acceptLatencyTracker.clear()
        navigationLatencyTracker.clear()
        ForegroundServiceController.stop(this)
    }
}
    

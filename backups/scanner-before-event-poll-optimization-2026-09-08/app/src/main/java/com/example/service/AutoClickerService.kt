package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.RemoteKillSwitch
import com.example.accept.AcceptanceConditions
import com.example.accept.AcceptanceConditions.OrderAction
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
import com.example.scanner.OrderScanner
import com.example.settings.RejectSettings
import com.example.util.Diagnostics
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

        // Cancellation constants
        private const val MAX_CANCEL_ATTEMPTS = 2
        private const val CANCEL_RETRY_DELAY_MS = 250L
        private const val CANCEL_CONFIRMATION_WINDOW_MS = 300L
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayController: OverlayController
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var repository: ConfigRepository

    private var activeConfig: ClickConfig? = null
    private var isClicking = false
    private var isCurrentlyHandlingAccept = false
    private var periodicScanJob: Job? = null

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
        overlayController = OverlayController(this) {
            stopClicker()
            removeOverlay()
        }
        isServiceRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            when (action) {
                ACTION_START_OVERLAY -> {
                    if (RemoteKillSwitch.isAppDisabled(this)) {
                        // App is remotely disabled: never start automation or the overlay.
                        Log.d(TAG, "ACTION_START_OVERLAY blocked: app is disabled")
                    } else {
                        serviceScope.launch {
                            loadActiveConfigAndShowOverlay()
                        }
                    }
                }
                ACTION_STOP_OVERLAY -> {
                    stopClicker()
                    removeOverlay()
                }
                ACTION_RELOAD_CONFIG -> {
                    if (RemoteKillSwitch.isAppDisabled(this)) {
                        // App is remotely disabled: do not restart automation or the overlay.
                        Log.d(TAG, "ACTION_RELOAD_CONFIG blocked: app is disabled")
                    } else {
                        serviceScope.launch {
                            stopClicker()
                            loadActiveConfigAndShowOverlay()
                        }
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isServiceRunning = true
    }

    private var lastScanTime = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        // Prevent self-clicking / noise loop when interacting with our own application UI
        val eventPackage = event.packageName?.toString()
        if (eventPackage != null && eventPackage == packageName) {
            return
        }

        if (!isClicking) return // Only scan when play button is active

        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {

            // Only supported taxi apps may trigger an immediate scan. This gates only this
            // individual event (never cached, never used to disable periodic polling).
            if (eventPackage == null || eventPackage !in SupportedTaxiPackages.packages) {
                return
            }

            // Instantly scan the root window without delay for absolute speed
            serviceScope.launch(Dispatchers.Main) {
                if (!isClicking) return@launch
                val rootNode = rootInActiveWindow ?: return@launch
                scanAndAcceptOrder(rootNode)
            }
        }
    }

    // Coordinator: scans the active window, evaluates acceptance conditions, and either executes
    // the accepted order action or — only for a supported cancellation package (Jeeny) — the automatic
    // rejection action.
    private fun scanAndAcceptOrder(rootNode: AccessibilityNodeInfo) {
        val now = System.currentTimeMillis()
        if (now - lastScanTime < 2) return // Throttle scans to 2ms to prevent CPU saturation while preserving speed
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
        if (rootPackage != null && rootPackage == packageName) return

        // Package of the app currently in the active window. Used as the STRICT safety gate for
        // the automatic order-cancel/× feature: cancelling is only allowed in a known supported
        // taxi package (Jeeny / test app). Normal scanning/accepting is NOT restricted by this.
        val currentPackage = rootNode.packageName?.toString()

        if (!isClicking || isCurrentlyHandlingAccept) return
        // Authoritative allowlist gate: only supported taxi apps may run the expensive traversal.
        if (currentPackage == null || currentPackage !in SupportedTaxiPackages.packages) return
        try {
            val scan = OrderScanner.scan(rootNode)
            if (scan.isMainSettingsScreen) return

            val detectedPrice = scan.detectedPrice
            val detectedTime = scan.detectedTime
            val acceptButtonNode = scan.acceptButtonNode
            val orderEvidenceNodes = scan.orderEvidenceNodes

            // If we found an accept button, check conditions
            if (acceptButtonNode != null) {
                // Require a real order context: at least a price OR an ETA must actually be
                // present in this window. Without this, a stray "قبول"-word on an idle screen
                // (menu buttons like "قبول الطلبات", terms/chat text) causes a phantom accept
                // click and sound while no order exists.
                val hasRealOrderContext = detectedPrice != null || detectedTime != null
                if (!hasRealOrderContext) return

                val prefs = getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)

                // Existing price/ETA conditions (unchanged behavior). Blocked locations are a separate
                // manual-decision gate evaluated below — they never alter this predicate.
                val existingMatch = AcceptanceConditions.matches(prefs, detectedPrice, detectedTime)
                val cancellationSupported = CancelPackagePolicy.supportsCancellation(currentPackage)
                val rejectEnabled = RejectSettings.isEnabled(this)

                // Identify the order region (accept button + price/time evidence). This is the ONLY
                // scope from which location text may be read — never the whole window — so the
                // blocked-location check operates purely on the actual order context (destination /
                // pickup), not on unrelated UI labels, passenger names, buttons, price, or ETA.
                val orderScope = try {
                    CancelDetector.findOrderContainer(rootNode, currentPackage, acceptButtonNode, orderEvidenceNodes)
                } catch (e: Exception) {
                    null // Scope failure must never break the scan; treat as unreadable location.
                }

                // Blocked Locations manual gate. Read directly from the shared prefs every scan so a
                // change made in the UI is picked up immediately without any restart/logout.
                val blockedLocations = try {
                    BlockedLocationPrefs.load(this)
                } catch (e: Exception) {
                    emptySet<String>()
                }
                val orderLocationTexts = collectOrderLocationTexts(orderScope)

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
                        val lockAcquired = synchronized(this@AutoClickerService) {
                            if (!isClicking || isCurrentlyHandlingAccept) false else { isCurrentlyHandlingAccept = true; true }
                        }
                        if (!lockAcquired) return@scanAndAcceptOrder
                        try {
                            // Perform the accept click. The success sound must ONLY be played once the
                            // accessibility click has been positively confirmed as performed — never merely
                            // because an accept button or price/time text was found, and never when the
                            // click failed or could not be verified (fail-safe).
                            val clicked = clickNode(acceptButtonNode)
                            val soundOnAccept = prefs.getBoolean("sound_on_accept", true)
                            if (clicked && soundOnAccept) {
                                SoundHelper.playAcceptSound(this@AutoClickerService)
                            }
                        } finally {
                            // GUARANTEE lock release
                            isCurrentlyHandlingAccept = false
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
                            return@scanAndAcceptOrder
                        }

                        // Assign new attempt ID for this cancellation attempt
                        val attemptId = synchronized(this@AutoClickerService) {
                            cancelAttemptIdCounter++
                            cancelAttemptIdCounter
                        }

                        // Start cancellation attempt in a coroutine to handle retry/confirmation
                        activeCancelOrderId = currentOrderId
                        activeCancelAttemptCount = 0
                        activeCancelJob = serviceScope.launch(Dispatchers.Main) {
                            attemptCancellation(
                                attemptId = attemptId,
                                cancelPackageLabel = cancelPackageLabel,
                                currentPackage = currentPackage,
                                orderId = currentOrderId,
                                orderScope = orderScope,
                                acceptButtonNode = acceptButtonNode,
                                detectedPrice = detectedPrice,
                                detectedTime = detectedTime,
                                orderEvidenceNodes = orderEvidenceNodes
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

// Attempts cancellation with retry, confirmation, and proper lock handling.
// This runs as a separate coroutine to avoid blocking the scan loop.
private suspend fun attemptCancellation(
    attemptId: Int,
    cancelPackageLabel: String,
    currentPackage: String?,
    orderId: String?,
    orderScope: CancelDetector.OrderScope?,
    acceptButtonNode: AccessibilityNodeInfo?,
    detectedPrice: Float?,
    detectedTime: Int?,
    orderEvidenceNodes: List<AccessibilityNodeInfo>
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
        val rootNode = rootInActiveWindow ?: return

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

            val prefs = getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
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

            // Re-evaluate decision for the current order state
            val blockedLocations = try {
                BlockedLocationPrefs.load(this@AutoClickerService)
            } catch (e: Exception) {
                emptySet<String>()
            }
            val orderLocationTexts = collectOrderLocationTexts(currentOrderScope)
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
            if (currentPkg !in CancelPackagePolicy.CANCEL_PACKAGES ||
                targetPackage != currentPkg ||
                blockedOwnApp) {
                logDiag(CancelDetector.STAGE_FINAL_PACKAGE_VALIDATION_FAILED)
                break
            }
            logDiag(CancelDetector.STAGE_FINAL_PACKAGE_VALIDATION_PASSED)

            // Acquire action lock with try/finally guarantee
            val lockAcquired = synchronized(this@AutoClickerService) {
                if (!isClicking || isCurrentlyHandlingAccept) {
                    logDiag(CancelDetector.STAGE_ACTION_LOCK_BUSY)
                    false
                } else {
                    isCurrentlyHandlingAccept = true
                    true
                }
            }

            if (!lockAcquired) {
                if (attempt >= MAX_CANCEL_ATTEMPTS) {
                    logDiag(CancelDetector.STAGE_MAX_ATTEMPTS_REACHED)
                }
                continue
            }

            // Perform click with result tracking - LOG ACTION_CLICK RESULT BEFORE CONFIRMATION
            var clicked = false
            try {
                clicked = clickNode(targetNode)
                // This MUST be logged before CANCEL_CONFIRMING
                logDiag(if (clicked) CancelDetector.STAGE_ACTION_CLICK_TRUE else CancelDetector.STAGE_ACTION_CLICK_FALSE)
            } finally {
                // GUARANTEE lock release
                isCurrentlyHandlingAccept = false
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

            // Confirm cancellation: wait briefly and check if SAME order still exists
            val preClickOrderId = newOrderId
            delay(CANCEL_CONFIRMATION_WINDOW_MS)

            // Check if order disappeared (confirmation)
            val confirmRoot = rootInActiveWindow
            var confirmed = false
            if (confirmRoot != null) {
                val confirmScan = OrderScanner.scan(confirmRoot)
                if (confirmScan.isMainSettingsScreen) {
                    confirmed = true // App UI, order gone
                } else {
                    val confirmAcceptNode = confirmScan.acceptButtonNode
                    val confirmEvidence = confirmScan.orderEvidenceNodes
                    val confirmScope = try {
                        CancelDetector.findOrderContainer(confirmRoot, confirmRoot.packageName?.toString(), confirmAcceptNode, confirmEvidence)
                    } catch (e: Exception) {
                        null
                    }
                    if (confirmScope == null) {
                        confirmed = true // Order scope gone
                    } else {
                        val confirmPrice = confirmScan.detectedPrice?.toString()
                        val confirmTime = confirmScan.detectedTime?.toString()
                        val confirmOrderId = currentOrderFingerprint(confirmRoot.packageName?.toString(), confirmScope, confirmPrice, confirmTime)
                        if (preClickOrderId != confirmOrderId) {
                            confirmed = true // Different order (or no order)
                        }
                    }
                }
            } else {
                confirmed = true // No root = order likely gone
            }

            if (confirmed) {
                logDiag(CancelDetector.STAGE_CANCEL_CONFIRMED)
                CrashlyticsHelper.log("Order did not meet conditions; tapped close button to decline")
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
    private fun collectOrderLocationTexts(scope: CancelDetector.OrderScope?): List<String> {
        val result = mutableListOf<String>()
        if (scope == null) return result
        try {
            val container = scope.containerNode
            if (container != null) {
                val nodes = mutableListOf<AccessibilityNodeInfo>()
                OrderScanner.getAllTextNodes(container, nodes)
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
                    val nodes = mutableListOf<AccessibilityNodeInfo>()
                    OrderScanner.getAllTextNodes(root, nodes)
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

    // Performs a click on the given node. Returns true only when the accessibility ACTION_CLICK
    // was synchronously confirmed as performed. If that primary path fails, an asynchronous gesture
    // fallback may be dispatched, but we cannot verify its result synchronously, so it returns
    // false (callers must treat failure as "not confirmed" rather than playing a success sound).
    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        // Try performing the native accessibility click action first as it is instantaneous and 100% reliable
        var clicked = false
        var tempNode: AccessibilityNodeInfo? = node
        while (tempNode != null && !clicked) {
            if (tempNode.isClickable) {
                clicked = tempNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (clicked) return true
            }
            tempNode = tempNode.parent
        }

        // If the accessibility click didn't go through, fallback to a single fast gesture click (with a 10ms hold duration)
        if (!clicked) {
            try {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val x = rect.centerX()
                val y = rect.centerY()
                if (x > 0 && y > 0) {
                    serviceScope.launch(Dispatchers.Main) {
                        performClickAt(x, y, 10L) // 10ms hold duration for fast fallback tap gesture
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        return false
    }

    private fun performClickAt(x: Int, y: Int, duration: Long) {
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()

        dispatchGesture(gesture, null, null)
    }

    override fun onInterrupt() {
        isServiceRunning = false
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
        super.onDestroy()
        stopClicker()
        removeOverlay()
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

        val prefs = getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
        val lang = prefs.getString("app_lang", "ar") ?: "ar"
        val title = if (lang == "ar") "أوتو رايد نشط" else "Auto Ride Active"
        val text = if (lang == "ar") "تطبيق أوتو رايد يبحث عن طلبات مطابقة لشروطك." else "Auto Ride is scanning for matching orders."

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
            isOverlayActive = true
            showServiceNotification()
            overlayController.showBubble(config)
            startClicker()
        }
    }

    private fun startClicker() {
        if (isClicking) return
        isClicking = true
        isCurrentlyHandlingAccept = false

        startPeriodicScanner()
        overlayController.updateBubbleUI()
    }

    // The single fallback polling loop. This is the ONLY polling loop in the app.
    private fun startPeriodicScanner() {
        periodicScanJob?.cancel()
        periodicScanJob = serviceScope.launch(Dispatchers.Main) {
            while (isActive && isClicking) {
                if (!isCurrentlyHandlingAccept) {
                    val rootNode = rootInActiveWindow
                    if (rootNode != null) {
                        scanAndAcceptOrder(rootNode)
                    }
                }
                delay(2)
            }
        }
    }

    private fun stopPeriodicScanner() {
        periodicScanJob?.cancel()
        periodicScanJob = null
    }

    private fun stopClicker() {
        isClicking = false
        isCurrentlyHandlingAccept = false
        stopPeriodicScanner()
        activeCancelJob?.cancel()
        activeCancelJob = null
        overlayController.updateBubbleUI()
    }

    private fun removeOverlay() {
        CrashlyticsHelper.stage("overlay_remove_requested")
        isOverlayActive = false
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

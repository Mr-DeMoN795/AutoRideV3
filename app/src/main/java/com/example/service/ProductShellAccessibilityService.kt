package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.automation.OrderMatcher
import com.example.automation.OrderSnapshot
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.Provider
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import com.example.location.BlockedLocationPrefs
import com.example.overlay.JeenyCaptureBoxManager
import com.example.overlay.OverlayController
import com.example.petra.PetraFastPath
import com.example.petra.PetraOrderParser
import com.example.settings.OrderConditionsPrefs
import com.example.settings.RejectSettings
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.ArrayDeque
import java.util.IdentityHashMap

/**
 * Accessibility service hosting the permissions screen, floating bubble, and bounded Jeeny/Petra scan pipeline.
 */
class ProductShellAccessibilityService : AccessibilityService() {
    private lateinit var overlayController: OverlayController
    private lateinit var jeenyCaptureBoxManager: JeenyCaptureBoxManager
    private lateinit var automationPrefs: SharedPreferences
    internal var currentSettings: SettingsSnapshot = SettingsSnapshot(
        providerMode = ProviderMode.ALL_SUPPORTED,
        priceCondition = PriceCondition(isEnabled = false, comparison = PriceComparison.GREATER_OR_EQUAL, thresholdMinorUnits = null),
        timeCondition = TimeCondition(thresholdMinutes = null),
        blockedLocations = emptySet(),
        rejectNonMatching = false,
        soundOnAccept = true,
        autoOpenMap = false
    )

    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in RELEVANT_PREF_KEYS) {
            val previousSound = currentSettings.soundOnAccept
            currentSettings = buildSettingsSnapshot()
            if (key == "sound_on_accept") {
                handleSoundPreferenceChanged(applicationContext, previousSound, currentSettings.soundOnAccept)
            }
        }
    }

    internal fun handleSoundOnServiceCreated(context: Context, soundOnAccept: Boolean) {
        if (soundOnAccept) SoundHelper.preload(context)
    }

    internal fun handleSoundPreferenceChanged(context: Context, previousSound: Boolean, currentSound: Boolean) {
        if (!previousSound && currentSound) SoundHelper.preload(context)
        else if (previousSound && !currentSound) SoundHelper.stopAcceptSound()
    }

    internal fun handleSoundOnServiceDestroyed() = SoundHelper.release()

    internal fun clearAllTransientState() {
        pendingJeenyAction = null
        expiredJeenyAcceptFingerprint = null
        activeBlockedOrderFingerprint = null
        activeBlockedConfiguredText = null
        lastPetraBlockedFingerprint = null
        lastJeenyActionKey = null
        lastJeenyActionAtMs = 0L
        lastJeenyAttemptOutcome = null
        lastPetraActionKey = null
        lastPetraActionAtMs = 0L
        lastPetraAttemptOutcome = null
        pendingPetraAccept = null
        cancelPostAcceptCallbacks()
    }

    override fun onCreate() {
        super.onCreate()
        overlayController = OverlayController(this, ::fullStopAutoRide) { attached -> isOverlayActive = attached }
        jeenyCaptureBoxManager = JeenyCaptureBoxManager(
            context = this,
            onOrderRectChanged = { JeenyCaptureBoxManager.saveRect(this, it) },
            onRejectRectChanged = { JeenyCaptureBoxManager.saveRejectRect(this, it) }
        )
        automationPrefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        currentSettings = buildSettingsSnapshot()
        automationPrefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
        handleSoundOnServiceCreated(applicationContext, currentSettings.soundOnAccept)
    }

    public override fun onServiceConnected() {
        super.onServiceConnected()
        clearAllTransientState()
        isServiceRunning = true
        runCatching { ServiceHealth.recordServiceConnected(SystemClock.elapsedRealtime()) }
        val waitingState = AllSupportedWaitingController.current
        if (waitingState.isWaiting && waitingState.acceptedProvider != null) {
            showAllSupportedWaitingPopup(waitingState.acceptedProvider)
            Log.d(ALL_SUPPORTED_WAIT_TAG, "WAIT_RESTORED_AFTER_SERVICE_CONNECT")
        }
        runCatching {
            serviceInfo = serviceInfo?.apply {
                eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                flags = flags or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                notificationTimeout = 0L
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_OVERLAY -> showOverlay()
            ACTION_SHOW_RED_BOX -> showRedBoxForAdjustment()
            ACTION_LOCK_AND_START_OVERLAY -> lockRedBoxAndStartOverlay()
            ACTION_STOP_OVERLAY -> fullStopAutoRide()
            ACTION_CLEAN_PIPELINE -> cleanPipelineAndReset()
        }
        return START_NOT_STICKY
    }

    private fun walkTree(node: AccessibilityNodeInfo?, visitor: (AccessibilityNodeInfo) -> Boolean) {
        if (node == null || !visitor(node)) return
        for (i in 0 until node.childCount) walkTree(node.getChild(i), visitor)
    }

    internal fun inspectHuaweiAppLaunchEvent(event: AccessibilityEvent?) {
        try {
            val root = rootInActiveWindow ?: event?.source ?: return
            var autoChecked = false; var autoFound = false
            var autoLaunchChecked = false; var secondaryLaunchChecked = false; var backgroundLaunchChecked = false
            walkTree(root) { node ->
                val combined = "${node.text ?: ""} ${node.contentDescription ?: ""}".lowercase()
                if (combined.contains("إدارة تلقائية") || combined.contains("manage automatically")) {
                    autoFound = true
                    if (node.isCheckable && node.isChecked) autoChecked = true
                }
                if (node.isCheckable && node.isChecked) {
                    if (combined.contains("التشغيل التلقائي") || combined.contains("auto-launch") || combined.contains("auto launch")) autoLaunchChecked = true
                    if (combined.contains("التشغيل الثانوي") || combined.contains("secondary launch")) secondaryLaunchChecked = true
                    if (combined.contains("التشغيل في الخلفية") || combined.contains("run in background")) backgroundLaunchChecked = true
                }
                if (node.isCheckable) {
                    val p = node.parent
                    val parentText = "${p?.text} ${p?.contentDescription}".lowercase()
                    if (parentText.contains("إدارة تلقائية") || parentText.contains("manage automatically")) {
                        autoFound = true
                        if (node.isChecked) autoChecked = true
                    }
                    if (node.isChecked) {
                        if (parentText.contains("التشغيل التلقائي") || parentText.contains("auto-launch")) autoLaunchChecked = true
                        if (parentText.contains("التشغيل الثانوي") || parentText.contains("secondary launch")) secondaryLaunchChecked = true
                        if (parentText.contains("التشغيل في الخلفية") || parentText.contains("run in background")) backgroundLaunchChecked = true
                    }
                }
                true
            }
            if (autoFound && !autoChecked && (backgroundLaunchChecked || autoLaunchChecked || secondaryLaunchChecked)) {
                DeviceProtectionHelper.setBrandProtectionConfigured(applicationContext, true)
                Log.d("ProductShellService", "Huawei/Honor manual launch verified via accessibility inspection")
            }
        } catch (_: Throwable) {}
    }

    internal fun handleSettingsBatteryEvent(event: AccessibilityEvent?) {
        try {
            if (!DeviceProtectionHelper.isBatteryAutoSelectArmed()) return
            val root = rootInActiveWindow ?: event?.source ?: return
            checkAndClickBatteryDialog(root)
            checkAndSelectUnrestrictedOption(root)
        } catch (_: Throwable) {}
    }

    private fun checkAndClickBatteryDialog(root: AccessibilityNodeInfo): Boolean {
        var allowButton: AccessibilityNodeInfo? = null
        var isBatteryDialog = false
        val batteryKeywords = listOf("always run in background", "run in background", "battery", "الخلفية", "بطارية", "توفير الطاقة")
        walkTree(root) { node ->
            if (allowButton != null) return@walkTree false
            val text = (node.text?.toString() ?: "").trim()
            val combined = "$text ${(node.contentDescription?.toString() ?: "").trim()}".lowercase()
            if (batteryKeywords.any { combined.contains(it) }) isBatteryDialog = true
            val tLower = text.lowercase()
            if (tLower == "allow" || tLower == "سماح" || tLower == "السماح") allowButton = node
            true
        }
        val target = allowButton ?: return false
        if (!isBatteryDialog) return false
        val clicked = if (target.isClickable) target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        else target.parent?.takeIf { it.isClickable }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
        if (clicked) Log.d("ProductShellService", "Battery dialog 'Allow' clicked automatically")
        return clicked
    }

    private fun checkAndSelectUnrestrictedOption(root: AccessibilityNodeInfo): Boolean {
        var unrestrictedNode: AccessibilityNodeInfo? = null
        var isAlreadySelected = false
        val unrestrictedKeywords = listOf("unrestricted", "غير مقيد", "غير مقيّد", "بدون قيود", "بلا قيود")

        walkTree(root) { node ->
            if (unrestrictedNode != null) return@walkTree false
            val textLower = (node.text?.toString() ?: "").trim().lowercase()
            val descLower = (node.contentDescription?.toString() ?: "").trim().lowercase()
            val matches = unrestrictedKeywords.any { textLower.contains(it) || descLower.contains(it) } &&
                !textLower.startsWith("restricted") && !descLower.startsWith("restricted")
            if (matches) {
                unrestrictedNode = node
                val p = node.parent
                isAlreadySelected = node.isChecked || p?.isChecked == true ||
                    (p != null && (0 until p.childCount).any { p.getChild(it)?.isChecked == true })
                return@walkTree false
            }
            true
        }

        val node = unrestrictedNode ?: return false
        if (isAlreadySelected) {
            DeviceProtectionHelper.disarmBatteryAutoSelect()
            return true
        }

        var clicked = false
        val parent = node.parent
        if (parent != null) {
            for (i in 0 until parent.childCount) {
                val child = parent.getChild(i) ?: continue
                if (child.isCheckable || child.className == "android.widget.RadioButton") {
                    if (child.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { clicked = true; break }
                }
            }
        }
        if (!clicked && node.isClickable) clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (!clicked) {
            var curr: AccessibilityNodeInfo? = node.parent; var depth = 0
            while (curr != null && depth < 3) {
                if (curr.isClickable) { clicked = curr.performAction(AccessibilityNodeInfo.ACTION_CLICK); break }
                curr = curr.parent; depth++
            }
        }
        if (!clicked) return false

        DeviceProtectionHelper.disarmBatteryAutoSelect()
        Log.d("ProductShellService", "Unrestricted battery mode clicked successfully")
        val isArabic = try {
            val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val defaultLang = if ((applicationContext.resources.configuration.locales.get(0)?.language ?: java.util.Locale.getDefault().language).startsWith("ar")) "ar" else "en"
            (prefs.getString("app_lang", defaultLang) ?: defaultLang) == "ar"
        } catch (_: Throwable) { false }
        val msg = if (isArabic) "✓ تم تفعيل وضع البطارية (غير مقيد) لـ Auto Ride بنجاح" else "✓ 'Unrestricted' battery mode enabled for Auto Ride"
        Handler(Looper.getMainLooper()).apply {
            post { runCatching { android.widget.Toast.makeText(applicationContext, msg, android.widget.Toast.LENGTH_SHORT).show() } }
            postDelayed({ runCatching { performGlobalAction(GLOBAL_ACTION_BACK) } }, 800L)
        }
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            val nowMs = SystemClock.elapsedRealtime()
            runCatching { ServiceHealth.recordAccessibilityEvent(nowMs) }

            val rawPackage = event?.packageName?.toString()
            if (rawPackage == "com.huawei.systemmanager" || rawPackage == "com.hihonor.systemmanager") {
                inspectHuaweiAppLaunchEvent(event); return
            }
            if (rawPackage in SETTINGS_BATTERY_PACKAGES) {
                handleSettingsBatteryEvent(event); return
            }
            val provider = TaxiTestIdentity.resolveProvider(rawPackage) ?: return

            runCatching { ServiceHealth.recordRelevantTaxiEvent(nowMs) }
            if (AllSupportedWaitingController.current.isWaiting) return
            if (!isOverlayActive) return

            if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                pendingJeenyAction == null &&
                pendingPetraAccept == null
            ) {
                val src = runCatching { event.source }.getOrNull()
                if (src != null && isMapCanvasOrControlNode(src)) return
            }

            val settings = currentSettings
            when (provider) {
                TaxiProviderIdentity.JEENY -> if (settings.providerMode != ProviderMode.PETRA) {
                    handleJeenyEventCycle(event, resolveProviderSettings(settings, Provider.JEENY), nowMs)
                }
                TaxiProviderIdentity.PETRA -> if (settings.providerMode != ProviderMode.JEENY) {
                    handlePetraEventCycle(event, resolveProviderSettings(settings, Provider.PETRA), nowMs)
                }
            }
        } catch (t: Throwable) {
            Log.e("AutoRideService", "Unhandled exception in onAccessibilityEvent caught to prevent service unbind/crash", t)
        }
    }

    private val defaultServiceGestureDispatcher: (GestureDescription) -> Boolean = { dispatchGesture(it, null, null) }

    internal fun handleJeenyEventCycle(
        event: AccessibilityEvent?,
        settings: SettingsSnapshot,
        nowMs: Long = SystemClock.elapsedRealtime(),
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        getSource: () -> AccessibilityNodeInfo? = { event?.source }
    ): Boolean {
        if (AllSupportedWaitingController.current.isWaiting) return false
        pendingJeenyAction?.let { pending ->
            if ((nowMs - pending.dispatchedAtMs) > 6000L) pendingJeenyAction = null
        }
        if (pendingJeenyAction != null) {
            handleJeenyPendingAccept(event, settings, nowMs, getRoot, getWindows, getChildren, getParent)
            return false
        }
        checkAndClearSuppressionOnOfferAbsent(getRoot, getWindows, getChildren)
        val result = acquireAndScanJeeny(event, settings, getRoot, getWindows, getChildren, getParent, getSource) ?: return false
        processJeenyScanResult(result, settings, nowMs)
        return true
    }

    internal fun handlePetraEventCycle(
        event: AccessibilityEvent?,
        settings: SettingsSnapshot,
        nowMs: Long = SystemClock.elapsedRealtime(),
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        getSource: () -> AccessibilityNodeInfo? = { event?.source },
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        dispatchGestureAction: (GestureDescription) -> Boolean = defaultServiceGestureDispatcher
    ): PetraScanResult? {
        if (AllSupportedWaitingController.current.isWaiting) return null
        pendingPetraAccept?.let { pending ->
            if ((nowMs - pending.dispatchedAtMs) > 6000L) pendingPetraAccept = null
        }
        if (pendingPetraAccept != null) {
            handlePetraPendingAccept(event, settings, nowMs, getRoot, getWindows, getChildren, getParent, performNodeClick, dispatchGestureAction)
            return null
        }
        val result = acquireAndScanPetra(event, settings, getRoot, getWindows, getChildren, getParent, getSource) ?: return null
        return processPetraScanResult(result, settings, nowMs, performNodeClick, getParent, getRoot, getWindows, getChildren, dispatchGestureAction)
    }

    internal data class PetraAttemptOutcome(
        val targetVisible: Boolean,
        val targetEnabled: Boolean,
        val targetBoundsValid: Boolean,
        val directClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED,
        val ancestorClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED,
        val gestureClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED,
        val finalAction: FinalTaxiActionDiagnostic = FinalTaxiActionDiagnostic.NONE,
        val failureReason: TaxiScanFailureReason = TaxiScanFailureReason.NONE
    )

    private var lastPetraAttemptOutcome: PetraAttemptOutcome? = null

    private fun safeServiceContext(): Context? {
        val appCtx = runCatching { applicationContext }.getOrNull()
        if (appCtx != null) return appCtx
        return runCatching { baseContext }.getOrNull()
    }

    private inline fun postAsyncAfterTap(crossinline block: () -> Unit) {
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull() ?: return
        Handler(mainLooper).post { runCatching { block() } }
    }

    private fun formatPriceForNotification(context: Context, priceMinorUnits: Int?): String? =
        priceMinorUnits?.let { minor ->
            val pattern = if (OrderNotificationHelper.isArabic(context)) "%.2f د.أ" else "%.2f JOD"
            String.format(java.util.Locale.US, pattern, minor / 100.0)
        }

    private fun formatEtaForNotification(context: Context, etaMinutes: Int?): String? =
        etaMinutes?.takeIf { it > 0 }?.let { mins ->
            if (OrderNotificationHelper.isArabic(context)) "$mins د" else "$mins min"
        }

    private fun formatLiveOrderSummary(context: Context, order: OrderSnapshot, speedMs: Long? = null): String? {
        val ar = OrderNotificationHelper.isArabic(context)
        val speedPart = speedMs?.takeIf { it >= 0L }?.let { ms ->
            if (ar) "${ms} مللي" else "${ms} ms"
        }
        val parts = listOfNotNull(
            formatPriceForNotification(context, order.priceMinorUnits),
            formatEtaForNotification(context, order.etaMinutes),
            speedPart
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" • ")
    }

    private fun updatePinnedLiveStatusAsync(
        providerName: String,
        actionAr: String,
        actionEn: String,
        order: OrderSnapshot? = null,
        speedMs: Long? = null
    ) {
        if (!isOverlayActive) return
        val ctx = safeServiceContext() ?: return
        val ar = OrderNotificationHelper.isArabic(ctx)
        val prefix = if (ar) actionAr else actionEn
        val details = if (order != null) {
            formatLiveOrderSummary(ctx, order, speedMs)
        } else {
            speedMs?.takeIf { it >= 0L }?.let { ms -> if (ar) "${ms} مللي" else "${ms} ms" }
        }
        val statusText = if (details != null) "$prefix • $details" else prefix
        OrderNotificationHelper.updatePinnedRunStatus(ctx, providerName, statusText)
    }

    private fun recordPetraDiagnosticAsync(
        result: PetraScanResult,
        settings: SettingsSnapshot,
        outcome: PetraAttemptOutcome?
    ) {
        val base = TaxiScanDiagnosticFactory.fromOrder(
            provider = TaxiDiagnosticProvider.PETRA, packageName = result.packageName, order = result.order, settings = settings,
            acceptFound = result.acceptNode != null, rejectFound = result.rejectNode != null, containerFound = true,
            blocked = result.blocked, paymentMethod = result.paymentMethod, readDurationMs = result.readDurationMs,
            nodeType = result.nodeType, rejectScope = result.rejectScope
        )
        LastTaxiScanDiagnostics.record(
            if (outcome != null) base.copy(
                targetVisible = outcome.targetVisible, targetEnabled = outcome.targetEnabled, targetBoundsValid = outcome.targetBoundsValid,
                directClick = outcome.directClick, ancestorClick = outcome.ancestorClick, gestureClick = outcome.gestureClick,
                finalAction = outcome.finalAction, failureReason = outcome.failureReason
            ) else base
        )
    }

    internal fun processPetraScanResult(
        result: PetraScanResult,
        settings: SettingsSnapshot,
        nowMs: Long = SystemClock.elapsedRealtime(),
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        dispatchGestureAction: (GestureDescription) -> Boolean = defaultServiceGestureDispatcher
    ): PetraScanResult {
        if (AllSupportedWaitingController.current.isWaiting) return result

        val blockedMatch = result.blockedMatch
        if (blockedMatch != null) {
            val fp = buildPetraOrderFingerprint(result.order)
            val shouldNotify = lastPetraBlockedFingerprint != fp
            if (shouldNotify) lastPetraBlockedFingerprint = fp
            postAsyncAfterTap {
                recordPetraDiagnosticAsync(result, settings, null)
                if (shouldNotify) {
                    safeServiceContext()?.let { ctx ->
                        OrderNotificationHelper.notifyBlockedLocation(ctx, blockedMatch.configuredBlockedText, blockedMatch.matchedOrderText)
                    }
                }
                updatePinnedLiveStatusAsync("Petra Ride", "تم التخطي (محظور)", "Skipped (Blocked)", result.order, result.readDurationMs)
            }
            return result
        }
        if (lastPetraBlockedFingerprint != null) lastPetraBlockedFingerprint = null

        if (!OrderMatcher.canEvaluate(result.order, settings)) {
            postAsyncAfterTap {
                recordPetraDiagnosticAsync(result, settings, null)
                updatePinnedLiveStatusAsync("Petra Ride", "جاري الفحص", "Scanning", result.order, result.readDurationMs)
            }
            return result
        }

        if (OrderMatcher.matches(result.order, settings)) {
            lastPetraAttemptOutcome = null
            val accepted = attemptPetraAccept(result, performNodeClick, getParent, nowMs, settings, getRoot, getWindows, getChildren, dispatchGestureAction)
            val outcomeSnapshot = lastPetraAttemptOutcome
            postAsyncAfterTap {
                recordPetraDiagnosticAsync(result, settings, outcomeSnapshot)
                if (accepted) {
                    safeServiceContext()?.let { ctx ->
                        OrderNotificationHelper.notifyOrderAccepted(
                            ctx,
                            "Petra Ride",
                            formatPriceForNotification(ctx, result.order.priceMinorUnits),
                            formatEtaForNotification(ctx, result.order.etaMinutes)
                        )
                    }
                    updatePinnedLiveStatusAsync("Petra Ride", "تم القبول", "Accepted", result.order, result.readDurationMs)
                }
            }
        } else if (settings.rejectNonMatching && result.rejectNode != null) {
            lastPetraAttemptOutcome = null
            val rejected = attemptPetraReject(result, performNodeClick, getParent, nowMs, settings, getRoot, getWindows, getChildren, dispatchGestureAction)
            val outcomeSnapshot = lastPetraAttemptOutcome
            postAsyncAfterTap {
                recordPetraDiagnosticAsync(result, settings, outcomeSnapshot)
                if (rejected) {
                    safeServiceContext()?.let { ctx ->
                        OrderNotificationHelper.notifyOrderRejected(
                            ctx,
                            "Petra Ride",
                            formatPriceForNotification(ctx, result.order.priceMinorUnits),
                            formatEtaForNotification(ctx, result.order.etaMinutes)
                        )
                    }
                    updatePinnedLiveStatusAsync("Petra Ride", "تم الرفض", "Rejected", result.order, result.readDurationMs)
                }
            }
        } else {
            postAsyncAfterTap {
                recordPetraDiagnosticAsync(result, settings, null)
                updatePinnedLiveStatusAsync("Petra Ride", "جاري الفحص", "Scanning", result.order, result.readDurationMs)
            }
        }
        return result
    }

    internal fun attemptPetraAccept(
        result: PetraScanResult,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        nowMs: Long = SystemClock.elapsedRealtime(),
        settings: SettingsSnapshot? = null,
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        dispatchGestureAction: (GestureDescription) -> Boolean = defaultServiceGestureDispatcher
    ): Boolean = attemptPetraAction(true, result, performNodeClick, getParent, nowMs, settings, getRoot, getWindows, getChildren, dispatchGestureAction)

    internal fun attemptPetraReject(
        result: PetraScanResult,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        nowMs: Long = SystemClock.elapsedRealtime(),
        settings: SettingsSnapshot? = null,
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        dispatchGestureAction: (GestureDescription) -> Boolean = defaultServiceGestureDispatcher
    ): Boolean = attemptPetraAction(false, result, performNodeClick, getParent, nowMs, settings, getRoot, getWindows, getChildren, dispatchGestureAction)

    private fun attemptPetraAction(
        isAccept: Boolean,
        result: PetraScanResult,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        nowMs: Long,
        settings: SettingsSnapshot?,
        getRoot: () -> AccessibilityNodeInfo?,
        getWindows: () -> List<AccessibilityWindowInfo>?,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)?,
        dispatchGestureAction: (GestureDescription) -> Boolean
    ): Boolean {
        if (AllSupportedWaitingController.current.isWaiting) return false
        val target = (if (isAccept) result.acceptNode else result.rejectNode) ?: return false
        val initialBounds = Rect().also { target.getBoundsInScreen(it) }
        val targetBoundsValid = initialBounds.width() > 0 && initialBounds.height() > 0
        val targetInvalidReason = if (!isAccept) TaxiScanFailureReason.NONE else when {
            !target.isVisibleToUser -> TaxiScanFailureReason.ACCEPT_TARGET_NOT_VISIBLE
            !target.isEnabled -> TaxiScanFailureReason.ACCEPT_TARGET_DISABLED
            !targetBoundsValid -> TaxiScanFailureReason.ACCEPT_TARGET_INVALID_BOUNDS
            else -> TaxiScanFailureReason.NONE
        }
        var trackedOutcome = PetraAttemptOutcome(target.isVisibleToUser, target.isEnabled, targetBoundsValid, failureReason = targetInvalidReason)
        lastPetraAttemptOutcome = trackedOutcome
        if (result.order.provider != Provider.PETRA ||
            TaxiTestIdentity.packageName(target.packageName?.toString()) != PETRA_PACKAGE ||
            !target.isVisibleToUser || !target.isEnabled
        ) return false

        val container = result.orderContainer
        if (isAccept) {
            if (!isPetraAcceptNode(target)) return false
            if (TaxiTestIdentity.packageName(container.packageName?.toString()) != PETRA_PACKAGE) return false
            if (!isPetraOrderContainerNode(container) && !result.semanticContainerEvidence) return false
            if (!isDescendantOf(target, container, getParent) && !result.semanticContainerEvidence) return false
        } else {
            if (!isPetraRejectNode(target) && !result.allowStructuralCloseReject) return false
        }

        val actionTypeStr = if (isAccept) ACTION_TYPE_ACCEPT else ACTION_TYPE_REJECT
        val finalDiagAction = if (isAccept) FinalTaxiActionDiagnostic.ACCEPT else FinalTaxiActionDiagnostic.REJECT
        val actionKey = buildPetraActionKey(actionTypeStr, result.order, target)
        if (actionKey == lastPetraActionKey && (nowMs - lastPetraActionAtMs) in 0 until PETRA_DUPLICATE_WINDOW_MS) return false

        fun recordSuccess(
            key: String,
            orderForFingerprint: OrderSnapshot,
            direct: ClickDiagnosticResult = trackedOutcome.directClick,
            ancestor: ClickDiagnosticResult = trackedOutcome.ancestorClick,
            gesture: ClickDiagnosticResult = trackedOutcome.gestureClick
        ): Boolean {
            lastPetraActionKey = key
            lastPetraActionAtMs = nowMs
            if (isAccept) pendingPetraAccept = PendingPetraAccept(buildPetraOrderFingerprint(orderForFingerprint), nowMs)
            lastPetraAttemptOutcome = trackedOutcome.copy(directClick = direct, ancestorClick = ancestor, gestureClick = gesture, finalAction = finalDiagAction, failureReason = TaxiScanFailureReason.NONE)
            return true
        }

        fun tapCenterBestEffort(bounds: Rect) {
            if (bounds.width() > 0 && bounds.height() > 0) {
                val gesture = createTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat(), 20L)
                runCatching {
                    if (dispatchGestureAction === defaultServiceGestureDispatcher) {
                        dispatchServiceGestureWithFallback(gesture, target, { false }, getParent, PETRA_PACKAGE)
                    } else {
                        dispatchGestureAction(gesture)
                    }
                }
            }
        }

        if (::jeenyCaptureBoxManager.isInitialized && jeenyCaptureBoxManager.isShowing()) {
            val redBox = if (isAccept) {
                jeenyCaptureBoxManager.currentCaptureRect() ?: JeenyCaptureBoxManager.loadSavedRect(this)
            } else {
                jeenyCaptureBoxManager.currentRejectRect() ?: JeenyCaptureBoxManager.loadSavedRejectRect(this)
                    ?: jeenyCaptureBoxManager.currentCaptureRect() ?: JeenyCaptureBoxManager.loadSavedRect(this)
            }
            if (fastHumanTap(target, redBox, performNodeClick, dispatchGestureAction)) {
                return recordSuccess(actionKey, result.order, gesture = ClickDiagnosticResult.SUCCESS)
            }
        }

        if (performNodeClick(target)) {
            if (isAccept) {
                if (!target.isClickable) findClickablePetraAncestor(target, container, getParent)?.let(performNodeClick)
                tapCenterBestEffort(initialBounds)
            }
            return recordSuccess(actionKey, result.order, direct = ClickDiagnosticResult.SUCCESS)
        }
        trackedOutcome = trackedOutcome.copy(directClick = ClickDiagnosticResult.FAILED)
        lastPetraAttemptOutcome = trackedOutcome

        var current: AccessibilityNodeInfo? = target
        var depth = 0
        while (depth < MAX_PETRA_ANCESTOR_DEPTH) {
            val parent = current?.let(getParent) ?: break
            depth++; current = parent
            if (isAccept && (parent == container || !isDescendantOf(parent, container, getParent))) break
            if (TaxiTestIdentity.packageName(parent.packageName?.toString()) != PETRA_PACKAGE) break
            if (!parent.isVisibleToUser || !parent.isEnabled || !parent.isClickable) continue
            if (performNodeClick(parent)) {
                if (isAccept) {
                    val parentBounds = Rect().also { parent.getBoundsInScreen(it) }
                    tapCenterBestEffort(if (parentBounds.width() > 0 && parentBounds.height() > 0) parentBounds else initialBounds)
                }
                return recordSuccess(actionKey, result.order, ancestor = ClickDiagnosticResult.SUCCESS)
            }
        }
        trackedOutcome = trackedOutcome.copy(ancestorClick = ClickDiagnosticResult.FAILED)
        lastPetraAttemptOutcome = trackedOutcome

        fun failGestureDiagnostic(): Boolean {
            lastPetraAttemptOutcome = trackedOutcome.copy(gestureClick = ClickDiagnosticResult.FAILED, finalAction = FinalTaxiActionDiagnostic.NONE, failureReason = TaxiScanFailureReason.GESTURE_CLICK_FAILED)
            return false
        }
        fun failFreshEarly(): Boolean = if (isAccept) failGestureDiagnostic() else false

        val resolvedSettings = settings ?: currentSettings
        val fresh = freshRescanPetraForGesture(resolvedSettings, getRoot, getWindows, getChildren, getParent) ?: return failFreshEarly()
        if (fresh.blocked || !OrderMatcher.canEvaluate(fresh.order, resolvedSettings)) return failFreshEarly()
        val matcherMatches = OrderMatcher.matches(fresh.order, resolvedSettings)
        if (if (isAccept) !matcherMatches else (matcherMatches || !resolvedSettings.rejectNonMatching)) return failFreshEarly()
        if (buildPetraOrderFingerprint(result.order) != buildPetraOrderFingerprint(fresh.order)) return failFreshEarly()

        val freshTarget = (if (isAccept) fresh.acceptNode else fresh.rejectNode) ?: return failFreshEarly()
        if (TaxiTestIdentity.packageName(freshTarget.packageName?.toString()) != PETRA_PACKAGE || !freshTarget.isVisibleToUser || !freshTarget.isEnabled) return failFreshEarly()
        if (isAccept) {
            if (!isPetraAcceptNode(freshTarget)) return failFreshEarly()
            val freshContainer = fresh.orderContainer
            if (TaxiTestIdentity.packageName(freshContainer.packageName?.toString()) != PETRA_PACKAGE) return failFreshEarly()
            if (!isPetraOrderContainerNode(freshContainer) && !fresh.semanticContainerEvidence) return failFreshEarly()
            if (!isDescendantOf(freshTarget, freshContainer, getParent)) return failFreshEarly()
        } else if (!isPetraRejectNode(freshTarget) && !fresh.allowStructuralCloseReject) {
            return false
        }

        val freshBounds = Rect().also { freshTarget.getBoundsInScreen(it) }
        if (freshBounds.width() <= 0 || freshBounds.height() <= 0) return failFreshEarly()
        val freshActionKey = buildPetraActionKey(actionTypeStr, fresh.order, freshTarget)
        if (freshActionKey == lastPetraActionKey && (nowMs - lastPetraActionAtMs) in 0 until PETRA_DUPLICATE_WINDOW_MS) return failFreshEarly()

        val gesture = createTapGesture(freshBounds.centerX().toFloat(), freshBounds.centerY().toFloat(), 20L)
        val dispatched = try {
            if (dispatchGestureAction === defaultServiceGestureDispatcher) {
                dispatchServiceGestureWithFallback(gesture, freshTarget, performNodeClick, getParent, PETRA_PACKAGE)
            } else {
                dispatchGestureAction(gesture)
            }
        } catch (_: Exception) { false }
        return if (dispatched) recordSuccess(freshActionKey, fresh.order, gesture = ClickDiagnosticResult.SUCCESS) else failGestureDiagnostic()
    }

    internal fun freshRescanPetraForGesture(
        settings: SettingsSnapshot,
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): PetraScanResult? {
        if (settings.providerMode == ProviderMode.JEENY) return null
        val hasBlockedLocations = settings.blockedLocations.any { it.isNotBlank() }

        val activeRoot = getRoot()
        if (activeRoot != null && TaxiTestIdentity.packageName(activeRoot.packageName?.toString()) == PETRA_PACKAGE) {
            scanPetra(activeRoot, settings, MAX_PETRA_VISITED_NODES, getChildren, getParent, isSourceScan = false)?.let {
                if (!hasBlockedLocations || it.blocked || it.scanComplete) return it
            }
        }
        val windowsList = getWindows()
        if (!windowsList.isNullOrEmpty()) {
            var inspected = 0
            for (window in windowsList) {
                if (!window.isActive && !window.isFocused) continue
                if (inspected >= MAX_PETRA_FALLBACK_WINDOWS) break
                inspected++
                val windowRoot = window.root ?: continue
                if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == PETRA_PACKAGE && windowRoot != activeRoot) {
                    scanPetra(windowRoot, settings, MAX_PETRA_VISITED_NODES, getChildren, getParent, isSourceScan = false)?.let {
                        if (!hasBlockedLocations || it.blocked || it.scanComplete) return it
                    }
                    break
                }
            }
        }
        return null
    }

    private fun acquireAuthoritativeRoots(
        targetPkg: String,
        maxFallbackWindows: Int,
        getRoot: () -> AccessibilityNodeInfo?,
        getWindows: () -> List<AccessibilityWindowInfo>?
    ): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        val activeRoot = getRoot()
        if (activeRoot != null && TaxiTestIdentity.packageName(activeRoot.packageName?.toString()) == targetPkg) {
            roots.add(activeRoot)
        }
        val windowsList = getWindows()
        if (!windowsList.isNullOrEmpty()) {
            var inspected = 0
            for (window in windowsList) {
                if (!window.isActive && !window.isFocused) continue
                if (inspected >= maxFallbackWindows) break
                inspected++
                val windowRoot = window.root ?: continue
                if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == targetPkg && !roots.contains(windowRoot)) {
                    roots.add(windowRoot)
                }
            }
            if (roots.isEmpty()) {
                for (window in windowsList) {
                    val windowRoot = window.root ?: continue
                    if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == targetPkg && !roots.contains(windowRoot)) {
                        roots.add(windowRoot); break
                    }
                }
            }
        }
        return roots
    }

    internal fun acquireAuthoritativePetraRoots(
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } }
    ): List<AccessibilityNodeInfo> = acquireAuthoritativeRoots(PETRA_PACKAGE, MAX_PETRA_FALLBACK_WINDOWS, getRoot, getWindows)

    internal fun isPetraActiveTripAnchor(node: AccessibilityNodeInfo): Boolean {
        if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE || !node.isVisibleToUser || !node.isEnabled) return false
        val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
        if (id == ID_PETRA_CANCEL_TRIP_CARD || id == ID_PETRA_TRIP_HELP_LAYOUT || id == ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON) return true
        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        return isPetraNavigationLabel(text) || isPetraNavigationLabel(desc) ||
            text?.contains("الوصول") == true || desc?.contains("الوصول") == true ||
            text?.contains("طلب الموقع المباشر") == true || desc?.contains("طلب الموقع المباشر") == true
    }

    internal fun isPetraIncomingOfferIndicator(node: AccessibilityNodeInfo): Boolean {
        if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE || !node.isVisibleToUser || !node.isEnabled) return false
        if (TaxiTestIdentity.resourceId(node.viewIdResourceName) == ID_PETRA_ACCEPT_REJECT_LAYOUT || isPetraAcceptNode(node)) return true
        return node.text?.toString()?.trim() == "قبول" || node.contentDescription?.toString()?.trim() == "قبول"
    }

    internal fun scanPetraPostAcceptConfirmation(
        root: AccessibilityNodeInfo,
        maxNodes: Int = MAX_PETRA_POST_ACCEPT_NODES,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): PetraPostAcceptScanResult {
        if (TaxiTestIdentity.packageName(root.packageName?.toString()) != PETRA_PACKAGE) {
            return PetraPostAcceptScanResult(offerPresent = false, anchorPresent = false, visitedCount = 0, scanComplete = true)
        }
        var offerPresent = false; var anchorPresent = false
        val (visited, complete) = visitBfs(root, maxNodes, getChildren) { node ->
            if (TaxiTestIdentity.packageName(node.packageName?.toString()) == PETRA_PACKAGE) {
                if (!offerPresent && isPetraIncomingOfferIndicator(node)) offerPresent = true
                if (!anchorPresent && isPetraActiveTripAnchor(node)) anchorPresent = true
            }
        }
        return PetraPostAcceptScanResult(offerPresent, anchorPresent, visited, complete)
    }

    internal fun scanAuthoritativePetraConfirmation(
        roots: List<AccessibilityNodeInfo>,
        maxNodesPerRoot: Int = MAX_PETRA_POST_ACCEPT_NODES,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): PetraMultiRootConfirmationResult {
        if (roots.isEmpty()) return PetraMultiRootConfirmationResult(false, false, false, 0)
        var anyOffer = false; var anyAnchor = false; var allComplete = true
        for (root in roots) {
            val scan = scanPetraPostAcceptConfirmation(root, maxNodesPerRoot, getChildren)
            if (scan.offerPresent) anyOffer = true
            if (scan.anchorPresent) anyAnchor = true
            if (!scan.scanComplete) allComplete = false
        }
        return PetraMultiRootConfirmationResult(anyOffer, anyAnchor, allComplete, roots.size)
    }

    internal fun handlePetraPendingAccept(
        event: AccessibilityEvent? = null,
        settings: SettingsSnapshot,
        nowMs: Long = SystemClock.elapsedRealtime(),
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        dispatchGestureAction: (GestureDescription) -> Boolean = defaultServiceGestureDispatcher
    ): PetraPendingAcceptOutcome? {
        val pending = pendingPetraAccept ?: return null
        val elapsed = nowMs - pending.dispatchedAtMs
        if (elapsed > PETRA_POST_ACCEPT_CONFIRMATION_WINDOW_MS || elapsed < 0L) {
            pendingPetraAccept = null
            return PetraPendingAcceptOutcome.EXPIRED_CLEARED
        }
        val roots = acquireAuthoritativePetraRoots(getRoot, getWindows)
        if (roots.isEmpty()) return PetraPendingAcceptOutcome.NO_USABLE_ROOT_RETAINED

        val confirmScan = scanAuthoritativePetraConfirmation(roots, MAX_PETRA_POST_ACCEPT_NODES, getChildren)
        if (confirmScan.offerPresent) {
            val orderScan = roots.firstNotNullOfOrNull {
                scanPetra(it, settings, MAX_PETRA_VISITED_NODES, getChildren, getParent, isSourceScan = false)
            } ?: return PetraPendingAcceptOutcome.SAME_OFFER_RETAINED
            return if (buildPetraOrderFingerprint(orderScan.order) != pending.orderFingerprint) {
                pendingPetraAccept = null
                processPetraScanResult(orderScan, settings, nowMs, performNodeClick, getParent, getRoot, getWindows, getChildren, dispatchGestureAction)
                PetraPendingAcceptOutcome.NEW_OFFER_PROCESSED
            } else {
                PetraPendingAcceptOutcome.SAME_OFFER_RETAINED
            }
        }
        return if (confirmScan.allScansComplete && confirmScan.anchorPresent) {
            confirmPetraAccept(pending, nowMs)
            PetraPendingAcceptOutcome.CONFIRMED
        } else {
            PetraPendingAcceptOutcome.AWAITING_CONFIRMATION
        }
    }

    internal fun confirmPetraAccept(pending: PendingPetraAccept, confirmedAtMs: Long): Boolean {
        val orderKey = pending.orderFingerprint; val dispatchedAtMs = pending.dispatchedAtMs
        pendingPetraAccept = null
        lastConfirmedPetraOrderKey = orderKey
        petraAcceptConfirmationCount++
        onPetraAcceptConfirmed(orderKey, confirmedAtMs, dispatchedAtMs)
        return true
    }

    internal fun onPetraAcceptConfirmed(orderFingerprint: String, confirmedAtMs: Long, dispatchedAtMs: Long) {
        enterAllSupportedWaitingMode(AcceptedTaxiProvider.PETRA, orderFingerprint)
        val token = ++currentPetraPostAcceptToken
        isPetraPostAcceptSoundExecuted = false
        isPetraPostAcceptNavigationExecuted = false
        val elapsed = maxOf(0L, confirmedAtMs - dispatchedAtMs)
        val soundRemainingMs = maxOf(0L, PETRA_POST_ACCEPT_SOUND_DELAY_MS - elapsed)
        val navigationRemainingMs = maxOf(0L, PETRA_POST_ACCEPT_NAVIGATION_DELAY_MS - elapsed)
        lastScheduledPetraSoundDelayMs = soundRemainingMs
        lastScheduledPetraNavigationDelayMs = navigationRemainingMs
        schedulePetraPostAcceptSound(token, soundRemainingMs)
        schedulePetraPostAcceptNavigation(token, navigationRemainingMs)
    }

    private fun scheduleDelayedCallback(
        customScheduler: ((Long, Runnable) -> Unit)?,
        isPetra: Boolean,
        delayMs: Long,
        block: () -> Unit
    ) {
        val action = Runnable { block() }
        if (customScheduler != null) customScheduler(delayMs, action)
        else ensurePostAcceptHandlerFor(isPetra)?.postDelayed(action, delayMs)
    }

    private fun ensurePostAcceptHandlerFor(isPetra: Boolean): Handler? {
        val existing = if (isPetra) petraPostAcceptHandler else postAcceptHandler
        if (existing != null) return existing
        val created = try { Looper.getMainLooper()?.let { Handler(it) } } catch (_: Exception) { null }
        if (isPetra) petraPostAcceptHandler = created else postAcceptHandler = created
        return created
    }

    internal fun schedulePetraPostAcceptSound(token: Long, delayMs: Long) =
        scheduleDelayedCallback(petraPostAcceptScheduler, true, delayMs) { executePetraPostAcceptSound(token) }

    internal fun schedulePetraPostAcceptNavigation(token: Long, delayMs: Long) =
        scheduleDelayedCallback(petraPostAcceptScheduler, true, delayMs) { executePetraPostAcceptNavigation(token) }

    internal fun executePetraPostAcceptSound(token: Long) {
        if (token != currentPetraPostAcceptToken || isPetraPostAcceptSoundExecuted || !currentSettings.soundOnAccept) return
        isPetraPostAcceptSoundExecuted = true
        petraSoundPlayCount++
        runCatching { SoundHelper.playAcceptSound(runCatching { applicationContext }.getOrNull() ?: this) }
    }

    internal fun executePetraPostAcceptNavigation(
        token: Long,
        getRoot: () -> AccessibilityNodeInfo? = { freshPetraNavigationRootProvider?.invoke() ?: rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { petraNavigationNodeClickPerformer?.invoke(it) ?: it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        dispatchGestureAction: (GestureDescription) -> Boolean = defaultServiceGestureDispatcher
    ): PetraNavigationResult? {
        if (token != currentPetraPostAcceptToken || isPetraPostAcceptNavigationExecuted || !currentSettings.autoOpenMap) return null
        isPetraPostAcceptNavigationExecuted = true
        val node = findFreshPetraNavigationNode(getRoot, getWindows, getChildren) ?: run {
            lastPetraNavigationResult = PetraNavigationResult.FAILED
            return PetraNavigationResult.FAILED
        }
        return executePetraNavigationClick(node, performNodeClick, getParent, dispatchGestureAction)
    }

    internal fun findFreshPetraNavigationNode(
        getRoot: () -> AccessibilityNodeInfo? = { freshPetraNavigationRootProvider?.invoke() ?: rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): AccessibilityNodeInfo? = acquireAuthoritativePetraRoots(getRoot, getWindows)
        .firstNotNullOfOrNull { findFirstNodeBfs(it, MAX_PETRA_POST_ACCEPT_NAVIGATION_NODES, getChildren, ::isPetraNavigationNode) }

    private enum class PostAcceptTapOutcome { DIRECT, ANCESTOR, GESTURE, FAILED }

    private fun executePostAcceptTap(
        target: AccessibilityNodeInfo,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean,
        findAncestor: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        dispatchGesture: (AccessibilityNodeInfo) -> Boolean
    ): PostAcceptTapOutcome {
        if (performNodeClick(target)) return PostAcceptTapOutcome.DIRECT
        val ancestor = findAncestor(target)
        if (ancestor != null && performNodeClick(ancestor)) return PostAcceptTapOutcome.ANCESTOR
        if (dispatchGesture(target)) return PostAcceptTapOutcome.GESTURE
        return PostAcceptTapOutcome.FAILED
    }

    internal fun executePetraNavigationClick(
        target: AccessibilityNodeInfo,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        dispatchGestureAction: (GestureDescription) -> Boolean
    ): PetraNavigationResult {
        val outcome = executePostAcceptTap(
            target = target,
            performNodeClick = performNodeClick,
            findAncestor = { findClickableAncestor(it, null, PETRA_PACKAGE, MAX_PETRA_ANCESTOR_DEPTH, requireBounds = false, stopOnPkgMismatch = true, getParent = getParent) },
            dispatchGesture = { node ->
                val bounds = Rect().also { node.getBoundsInScreen(it) }
                if (bounds.width() <= 0 || bounds.height() <= 0) false
                else try {
                    val gesture = createTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat(), 20L)
                    if (dispatchGestureAction === defaultServiceGestureDispatcher) {
                        dispatchServiceGestureWithFallback(gesture, node, performNodeClick, getParent, PETRA_PACKAGE)
                    } else {
                        dispatchGestureAction(gesture)
                    }
                } catch (_: Exception) { false }
            }
        )
        val result = when (outcome) {
            PostAcceptTapOutcome.DIRECT -> PetraNavigationResult.SUCCESS_DIRECT
            PostAcceptTapOutcome.ANCESTOR -> PetraNavigationResult.SUCCESS_ANCESTOR
            PostAcceptTapOutcome.GESTURE -> PetraNavigationResult.SUCCESS_GESTURE
            PostAcceptTapOutcome.FAILED -> PetraNavigationResult.FAILED
        }
        if (result != PetraNavigationResult.FAILED) petraNavigationClickCount++
        lastPetraNavigationResult = result
        return result
    }

    internal fun isPetraNavigationNode(node: AccessibilityNodeInfo): Boolean {
        if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE || !node.isVisibleToUser || !node.isEnabled) return false
        if (TaxiTestIdentity.resourceId(node.viewIdResourceName) == ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON) return true
        return isPetraNavigationLabel(node.text?.toString()?.trim()) || isPetraNavigationLabel(node.contentDescription?.toString()?.trim())
    }

    internal fun isPetraNavigationLabel(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val trimmed = raw.trim()
        return trimmed.equals("Navigate With google", ignoreCase = true) ||
            trimmed.contains("التنقل بإستخدام جوجل") ||
            trimmed.contains("التنقل باستخدام جوجل")
    }

    internal fun collectMergedNodesForPackage(
        targetPkg: String,
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        maxNodesTotal: Int = 450,
        skipLocationContainers: Boolean = false,
        eventSource: AccessibilityNodeInfo? = null
    ): List<AccessibilityNodeInfo> {
        val combined = mutableListOf<AccessibilityNodeInfo>()
        val visitedWindowIds = HashSet<Int>()
        val visitedRoots = IdentityHashMap<AccessibilityNodeInfo, Boolean>()

        fun collectFromRoot(rootNode: AccessibilityNodeInfo) {
            if (combined.size >= maxNodesTotal || visitedRoots.containsKey(rootNode)) return
            visitedRoots[rootNode] = true
            val pending = ArrayDeque<AccessibilityNodeInfo>().apply { add(rootNode) }
            while (pending.isNotEmpty() && combined.size < maxNodesTotal) {
                val node = pending.removeLast()
                if (isMapCanvasOrControlNode(node)) continue
                if (skipLocationContainers && targetPkg == PETRA_PACKAGE &&
                    TaxiTestIdentity.resourceId(node.viewIdResourceName) in PETRA_LOCATION_CONTAINER_IDS
                ) continue
                if (TaxiTestIdentity.packageName(node.packageName?.toString()) == targetPkg) combined.add(node)
                if (getChildren != null) {
                    val children = getChildren(node)
                    for (i in children.size - 1 downTo 0) pending.add(children[i])
                } else {
                    for (i in 0 until node.childCount) node.getChild(i)?.let { pending.add(it) }
                }
            }
        }

        val windowsList = try { getWindows() } catch (_: Exception) { null }
        if (!windowsList.isNullOrEmpty()) {
            for (window in prioritizeTopLayerWindows(windowsList)) {
                if (combined.size >= maxNodesTotal) break
                val windowRoot = try { window.root } catch (_: Exception) { null } ?: continue
                if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == targetPkg) {
                    try { visitedWindowIds.add(window.id) } catch (_: Exception) {}
                    collectFromRoot(windowRoot)
                }
            }
        }
        val activeRoot = try { getRoot() } catch (_: Exception) { null }
        if (activeRoot != null && combined.size < maxNodesTotal) {
            val activeWindowId = try { activeRoot.windowId } catch (_: Exception) { -1 }
            if (TaxiTestIdentity.packageName(activeRoot.packageName?.toString()) == targetPkg &&
                (activeWindowId == -1 || !visitedWindowIds.contains(activeWindowId))
            ) {
                if (activeWindowId != -1) visitedWindowIds.add(activeWindowId)
                collectFromRoot(activeRoot)
            }
        }
        if (eventSource != null && combined.size < maxNodesTotal &&
            TaxiTestIdentity.packageName(eventSource.packageName?.toString()) == targetPkg &&
            !isMapCanvasOrControlNode(eventSource)
        ) {
            val sourceWindowId = try { eventSource.windowId } catch (_: Exception) { -1 }
            if (sourceWindowId == -1 || !visitedWindowIds.contains(sourceWindowId)) {
                collectFromRoot(eventSource)
            }
        }
        return combined
    }

    private inline fun <T> scanRedBoxIfActive(
        redBoxActive: Boolean,
        targetPkg: String,
        hasBlockedLocations: Boolean,
        noinline getRoot: () -> AccessibilityNodeInfo?,
        noinline getWindows: () -> List<AccessibilityWindowInfo>?,
        noinline getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)?,
        noinline getSource: (() -> AccessibilityNodeInfo?)? = null,
        crossinline runScan: (AccessibilityNodeInfo, List<AccessibilityNodeInfo>) -> T?
    ): T? {
        if (!redBoxActive) return null
        val src = getSource?.invoke()?.takeIf {
            TaxiTestIdentity.packageName(it.packageName?.toString()) == targetPkg && !isMapCanvasOrControlNode(it)
        }
        val mergedNodes = collectMergedNodesForPackage(
            targetPkg = targetPkg,
            getRoot = getRoot,
            getWindows = getWindows,
            getChildren = getChildren,
            skipLocationContainers = !hasBlockedLocations,
            eventSource = src
        )
        val mergedRoot = mergedNodes.firstOrNull() ?: return null
        return runScan(mergedRoot, mergedNodes)
    }

    private fun isRedBoxShowingFor(mode: ProviderMode, vararg targetModes: ProviderMode): Boolean =
        (mode == ProviderMode.ALL_SUPPORTED || mode in targetModes) &&
            ::jeenyCaptureBoxManager.isInitialized && jeenyCaptureBoxManager.isShowing()

    private fun currentOrderBoxRect(redBoxActive: Boolean): Rect? =
        if (redBoxActive) jeenyCaptureBoxManager.currentCaptureRect() ?: JeenyCaptureBoxManager.loadSavedRect(this) else null

    private fun currentRejectBoxRect(redBoxActive: Boolean): Rect? =
        if (redBoxActive) jeenyCaptureBoxManager.currentRejectRect() ?: JeenyCaptureBoxManager.loadSavedRejectRect(this) else null

    internal fun acquireAndScanPetra(
        event: AccessibilityEvent?,
        settings: SettingsSnapshot,
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        getSource: () -> AccessibilityNodeInfo? = { event?.source }
    ): PetraScanResult? {
        if (settings.providerMode == ProviderMode.JEENY) return null
        val hasBlockedLocations = settings.blockedLocations.any { it.isNotBlank() }
        val redBoxActive = isRedBoxShowingFor(settings.providerMode, ProviderMode.PETRA)

        scanRedBoxIfActive(redBoxActive, PETRA_PACKAGE, hasBlockedLocations, getRoot, getWindows, getChildren, getSource) { root, nodes ->
            scanPetra(root, settings, MAX_PETRA_VISITED_NODES, getChildren, getParent, isSourceScan = false, preCollectedNodes = nodes)
        }?.let { return it }

        var fallbackSourceResult: PetraScanResult? = null
        val source = getSource()
        if (source != null && TaxiTestIdentity.packageName(source.packageName?.toString()) == PETRA_PACKAGE) {
            val container = findPetraOrderContainer(source, getParent)
            if (container != null) {
                val sourceResult = scanPetra(container, settings, MAX_PETRA_SOURCE_VISITED_NODES, getChildren, getParent, isSourceScan = true)
                if (sourceResult != null && isPetraSourceResultSufficient(sourceResult, settings)) {
                    if (!settings.rejectNonMatching || sourceResult.rejectNode != null) return sourceResult
                    fallbackSourceResult = sourceResult
                }
            }
        }

        val activeRoot = getRoot()
        if (activeRoot != null && TaxiTestIdentity.packageName(activeRoot.packageName?.toString()) == PETRA_PACKAGE) {
            scanPetra(activeRoot, settings, MAX_PETRA_VISITED_NODES, getChildren, getParent, isSourceScan = false)?.let {
                if (!hasBlockedLocations || it.blocked || it.scanComplete) return it
            }
        }

        val windowsList = getWindows()
        if (!windowsList.isNullOrEmpty()) {
            var inspected = 0
            for (window in prioritizeTopLayerWindows(windowsList)) {
                if (inspected >= MAX_PETRA_FALLBACK_WINDOWS) break
                val windowRoot = window.root ?: continue
                inspected++
                if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == PETRA_PACKAGE && windowRoot != activeRoot) {
                    scanPetra(windowRoot, settings, MAX_PETRA_VISITED_NODES, getChildren, getParent, isSourceScan = false)?.let {
                        if (!hasBlockedLocations || it.blocked || it.scanComplete) return it
                    }
                }
            }
        }
        return fallbackSourceResult
    }

    internal fun scanPetra(
        root: AccessibilityNodeInfo,
        settings: SettingsSnapshot,
        maxNodes: Int,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        isSourceScan: Boolean,
        preCollectedNodes: List<AccessibilityNodeInfo>? = null
    ): PetraScanResult? {
        if (TaxiTestIdentity.packageName(root.packageName?.toString()) != PETRA_PACKAGE) return null
        val scanStartNs = System.nanoTime()
        val hasBlockedLocations = settings.blockedLocations.any { it.isNotBlank() }
        val validBlockedPairs = if (hasBlockedLocations) parseBlockedPairs(settings.blockedLocations) else emptyList()
        val redBoxActive = isRedBoxShowingFor(settings.providerMode, ProviderMode.PETRA)

        if (!redBoxActive && !hasBlockedLocations && preCollectedNodes == null) {
            PetraFastPath.probe(root)?.let { fast ->
                val fastContainer = fast.acceptNode.parent ?: root
                return PetraScanResult(
                    order = OrderSnapshot(Provider.PETRA, Math.round(fast.price * 100.0).toInt(), Math.round(fast.etaMinutes).toInt(), null, null, null, true, fast.rejectNode != null),
                    blockedMatch = null, acceptNode = fast.acceptNode, rejectNode = fast.rejectNode, orderContainer = fastContainer,
                    scanComplete = true, semanticContainerEvidence = true, packageName = root.packageName?.toString() ?: PETRA_PACKAGE,
                    paymentMethod = PaymentMethodDiagnostic.NOT_FOUND,
                    readDurationMs = ((System.nanoTime() - scanStartNs) / 1_000_000L).coerceAtLeast(1L),
                    nodeType = resolveMatchedNodeType(fast.acceptNode, fast.rejectNode, fastContainer),
                    rejectScope = resolveRejectScope(fast.rejectNode, null, null, fastContainer, getParent)
                )
            }
        }

        val pending = ArrayDeque<AccessibilityNodeInfo>().apply { if (preCollectedNodes == null) add(root) }
        var visited = 0
        var orderContainer: AccessibilityNodeInfo? = if (isSourceScan) root else null
        var acceptCandidate: AccessibilityNodeInfo? = null
        var rejectCandidate: AccessibilityNodeInfo? = null
        var priceMinorUnits: Int? = null
        var etaMinutes: Int? = null
        var pickupText: String? = null
        var destinationText: String? = null
        var blockedMatch: BlockedLocationMatch? = null
        var semanticContainerEvidence = false
        val paymentMethod = PaymentMethodAccumulator()
        val locationScopeNodes = mutableListOf<AccessibilityNodeInfo>()
        val approvedNodes = mutableListOf<AccessibilityNodeInfo>()

        fun processPetraNode(node: AccessibilityNodeInfo): Boolean {
            if (isMapCanvasOrControlNode(node)) return false
            val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
            if (!hasBlockedLocations && getChildren == null && id in PETRA_LOCATION_CONTAINER_IDS) return false
            if (TaxiTestIdentity.packageName(node.packageName?.toString()) == PETRA_PACKAGE) {
                approvedNodes.add(node)
                val rawNodeText = node.text?.toString()
                val rawNodeDesc = node.contentDescription?.toString()
                paymentMethod.observe(PaymentMethodDiagnostics.detect(node.viewIdResourceName, rawNodeText, rawNodeDesc))
                val signal = OfferSignalResolver.resolve(node.viewIdResourceName, rawNodeText, rawNodeDesc)

                if (!isSourceScan && orderContainer == null && (id == ID_PETRA_ACCEPT_REJECT_LAYOUT || signal == OfferSignal.ORDER_CONTAINER)) {
                    orderContainer = node
                }
                if (rejectCandidate == null && isPetraRejectNode(node)) rejectCandidate = node

                val inContainer = orderContainer != null && (node == orderContainer || isDescendantOf(node, orderContainer!!, getParent))
                if (inContainer) {
                    val rawTextOrDesc = rawNodeText?.takeIf { it.isNotBlank() } ?: rawNodeDesc
                    if (acceptCandidate == null && !isPastTenseOrNonOfferLabel(rawTextOrDesc) && !isOrderTakenBannerText(rawTextOrDesc) && isPetraAcceptNode(node)) {
                        acceptCandidate = node
                    }
                    if (priceMinorUnits == null && !isOrderTakenBannerText(rawTextOrDesc) && (id == ID_PETRA_ESTIMATED_TRIP_PRICE || signal == OfferSignal.PRICE)) {
                        priceMinorUnits = parsePriceMinorUnits(rawTextOrDesc)
                    }
                    if (etaMinutes == null && (id == ID_PETRA_ESTIMATED_TIME_TO_PICK_UP || signal == OfferSignal.ETA)) {
                        etaMinutes = parseEtaMinutes(rawTextOrDesc)
                    }
                    if (pickupText == null && (id == ID_PETRA_PICK_UP_LOCATION_TITLE_TEXT || signal == OfferSignal.PICKUP)) {
                        pickupText = rawTextOrDesc?.trim()
                    }
                    if (destinationText == null && (id == ID_PETRA_DROP_OFF_LOCATION_TITLE_LABEL || id == ID_PETRA_DROP_OFF_LOCATION_DESCRIPTION_LABEL || id == ID_PETRA_DROP_OFF_CONTENT_LAYOUT || signal == OfferSignal.DESTINATION)) {
                        destinationText = rawTextOrDesc?.trim()
                    }
                    if (hasBlockedLocations && isPetraLocationScopeNode(node, getParent)) {
                        locationScopeNodes.add(node)
                        if (blockedMatch == null && node.isVisibleToUser && node.isEnabled) {
                            blockedMatch = matchBlockedTextInNode(node, validBlockedPairs)
                        }
                    }
                }
            }
            return true
        }

        val petraPriceRequired = settings.priceCondition.isEnabled && settings.priceCondition.thresholdMinorUnits != null
        val petraOrderRect = currentOrderBoxRect(redBoxActive)
        val petraRejectRect = currentRejectBoxRect(redBoxActive)

        if (preCollectedNodes != null) {
            var earlyReady = false
            for (node in preCollectedNodes) {
                if (earlyReady) {
                    if (petraOrderRect != null) {
                        val t = node.text?.toString()
                        val d = node.contentDescription?.toString()
                        if (isOrderTakenBannerText(t) || isOrderTakenBannerText(d)) {
                            approvedNodes.add(node)
                            break
                        }
                    }
                    continue
                }
                processPetraNode(node)
                if (!hasBlockedLocations &&
                    acceptCandidate != null &&
                    etaMinutes != null &&
                    (!petraPriceRequired || priceMinorUnits != null) &&
                    (!settings.rejectNonMatching || rejectCandidate != null)
                ) {
                    if (petraOrderRect == null) break
                    val acceptBounds = Rect().also { acceptCandidate!!.getBoundsInScreen(it) }
                    if (acceptBounds.isEmpty || Rect.intersects(petraOrderRect, acceptBounds)) {
                        earlyReady = true
                    }
                }
            }
        } else {
            while (pending.isNotEmpty() && visited < maxNodes) {
                val node = pending.removeFirst(); visited++
                if (!processPetraNode(node)) continue
                enqueueChildrenTopLayerFirst(pending, node, getChildren)
            }
        }
        val scanComplete = pending.isEmpty()

        var allowStructuralCloseReject = false
        if (redBoxActive && petraOrderRect != null) {
            JeenyRedBoxExtractor.extractPetra(approvedNodes, petraOrderRect, petraRejectRect, getParent)?.let { extracted ->
                if (extracted.acceptNode != null) acceptCandidate = extracted.acceptNode
                if (extracted.etaMinutes != null) etaMinutes = extracted.etaMinutes
                if (extracted.priceMinorUnits != null) priceMinorUnits = extracted.priceMinorUnits
                if (extracted.rejectNode != null) {
                    rejectCandidate = extracted.rejectNode
                    if (!isPetraRejectNode(extracted.rejectNode)) allowStructuralCloseReject = true
                }
            }
        }

        if (orderContainer == null) {
            val semanticAccept = approvedNodes.firstOrNull { isPetraAcceptNode(it) }
                ?: approvedNodes.firstOrNull { it.text?.toString()?.trim() == "قبول" || it.contentDescription?.toString()?.trim() == "قبول" }
            val semanticEvidence = approvedNodes.firstOrNull {
                val s = OfferSignalResolver.resolve(it.viewIdResourceName, it.text?.toString(), it.contentDescription?.toString())
                s == OfferSignal.ETA || s == OfferSignal.PRICE
            }
            if (semanticAccept != null && semanticEvidence != null) {
                orderContainer = findSharedPetraOrderContainer(semanticAccept, semanticEvidence, getParent)
                semanticContainerEvidence = orderContainer != null
            } else if (semanticAccept != null) {
                orderContainer = getParent(semanticAccept) ?: root
                semanticContainerEvidence = true
            }
            orderContainer?.let { inferred ->
                for (node in approvedNodes) {
                    if (inferred != root && !isDescendantOf(node, inferred, getParent)) continue
                    val signal = OfferSignalResolver.resolve(node.viewIdResourceName, node.text?.toString(), node.contentDescription?.toString())
                    val raw = node.text?.toString() ?: node.contentDescription?.toString()
                    if (acceptCandidate == null && !isPastTenseOrNonOfferLabel(raw) && !isOrderTakenBannerText(raw) && (isPetraAcceptNode(node) || node.text?.toString()?.trim() == "قبول")) acceptCandidate = node
                    if (rejectCandidate == null && (isPetraRejectNode(node) || node.text?.toString()?.trim() == "رفض")) rejectCandidate = node
                    if (priceMinorUnits == null && signal == OfferSignal.PRICE && !isOrderTakenBannerText(raw)) priceMinorUnits = parsePriceMinorUnits(raw)
                    if (etaMinutes == null && signal == OfferSignal.ETA) etaMinutes = parseEtaMinutes(raw)
                    if (hasBlockedLocations) {
                        if (pickupText == null && signal == OfferSignal.PICKUP) pickupText = raw?.trim()
                        if (destinationText == null && signal == OfferSignal.DESTINATION) destinationText = raw?.trim()
                    }
                }
            }
        }

        if (acceptCandidate == null) {
            acceptCandidate = approvedNodes.firstOrNull {
                val raw = it.text?.toString()?.trim() ?: it.contentDescription?.toString()?.trim()
                !isPastTenseOrNonOfferLabel(raw) && !isOrderTakenBannerText(raw) && (raw == "قبول" || isPetraAcceptNode(it))
            }
        }
        if (rejectCandidate == null) {
            rejectCandidate = approvedNodes.firstOrNull {
                it.text?.toString()?.trim() == "رفض" || it.contentDescription?.toString()?.trim() == "رفض" || isPetraRejectNode(it)
            }
        }
        if (priceMinorUnits == null) {
            for (node in approvedNodes) {
                val raw = node.text?.toString() ?: node.contentDescription?.toString() ?: continue
                if (isOrderTakenBannerText(raw)) continue
                PetraOrderParser.parsePrice(raw)?.let { priceMinorUnits = Math.round(it * 100.0).toInt(); break }
            }
        }
        if (etaMinutes == null) {
            for (node in approvedNodes) {
                val raw = node.text?.toString() ?: node.contentDescription?.toString() ?: continue
                PetraOrderParser.parseTimeDistance(raw)?.let { etaMinutes = Math.round(it.time).toInt(); break }
            }
        }
        if (acceptCandidate == null || rejectCandidate == null || priceMinorUnits == null || etaMinutes == null) {
            PetraFastPath.probe(root)?.let { fast ->
                if (acceptCandidate == null) acceptCandidate = fast.acceptNode
                if (rejectCandidate == null && fast.rejectNode != null) rejectCandidate = fast.rejectNode
                if (priceMinorUnits == null) priceMinorUnits = Math.round(fast.price * 100.0).toInt()
                if (etaMinutes == null) etaMinutes = Math.round(fast.etaMinutes).toInt()
            }
        }
        if (orderContainer == null && acceptCandidate != null) {
            orderContainer = getParent(acceptCandidate!!) ?: root
            semanticContainerEvidence = true
        }

        fun recordFailedScan(containerFound: Boolean) {
            LastTaxiScanDiagnostics.recordIfMeaningful(
                TaxiScanDiagnosticFactory.failedScan(
                    provider = TaxiDiagnosticProvider.PETRA, packageName = root.packageName?.toString(), settings = settings,
                    acceptFound = acceptCandidate != null, rejectFound = rejectCandidate != null,
                    priceMinorUnits = priceMinorUnits, etaMinutes = etaMinutes, containerFound = containerFound,
                    paymentMethod = paymentMethod.value,
                    readDurationMs = ((System.nanoTime() - scanStartNs) / 1_000_000L).coerceAtLeast(1L),
                    nodeType = resolveMatchedNodeType(acceptCandidate, rejectCandidate, orderContainer),
                    rejectScope = resolveRejectScope(rejectCandidate, petraOrderRect, petraRejectRect, orderContainer, getParent)
                )
            )
        }

        val finalContainer = orderContainer ?: run { recordFailedScan(false); return null }
        val hasTakenBannerInCard = approvedNodes.any { node ->
            ((node == finalContainer) || isDescendantOf(node, finalContainer, getParent)) &&
                (isOrderTakenBannerText(node.text?.toString()) || isOrderTakenBannerText(node.contentDescription?.toString()))
        }
        if (hasTakenBannerInCard) { recordFailedScan(true); return null }

        if (isSourceScan && !isPetraOrderContainerNode(finalContainer) && acceptCandidate != null && etaMinutes != null) {
            semanticContainerEvidence = true
        }
        if (priceMinorUnits == null) {
            approvedNodes.firstOrNull {
                OfferSignalResolver.isCurrencyBackedPriceCandidate(it, finalContainer, TaxiProviderIdentity.PETRA, getParent, getChildren)
            }?.let { priceMinorUnits = parsePriceMinorUnits(it.text?.toString() ?: it.contentDescription?.toString()) }
        }

        val validAccept = acceptCandidate ?: run { recordFailedScan(true); return null }
        if (validAccept != finalContainer && !isDescendantOf(validAccept, finalContainer, getParent) && !isPetraAcceptNode(validAccept)) {
            recordFailedScan(false); return null
        }
        val validEta = etaMinutes ?: (if (settings.timeCondition.thresholdMinutes == null) 0 else null) ?: run { recordFailedScan(true); return null }
        if (settings.priceCondition.isEnabled && settings.priceCondition.thresholdMinorUnits != null && priceMinorUnits == null) {
            recordFailedScan(true); return null
        }

        if (blockedMatch == null && hasBlockedLocations) {
            blockedMatch = findPetraBlockedLocationMatch(locationScopeNodes, settings.blockedLocations, getParent)
        }
        if (blockedMatch == null && hasBlockedLocations && redBoxActive && petraOrderRect != null) {
            val boxLocationNodes = approvedNodes.filter { node ->
                if (!node.isVisibleToUser || !node.isEnabled) return@filter false
                if (node == validAccept || node == rejectCandidate || isPetraAcceptNode(node) || isPetraRejectNode(node)) return@filter false
                val b = Rect().also { node.getBoundsInScreen(it) }
                !b.isEmpty && (Rect.intersects(petraOrderRect, b) || petraOrderRect.contains(b.centerX(), b.centerY()))
            }
            blockedMatch = findBlockedLocationMatch(boxLocationNodes, settings.blockedLocations)
        }

        return PetraScanResult(
            order = OrderSnapshot(Provider.PETRA, priceMinorUnits, validEta, pickupText, destinationText, null, true, rejectCandidate != null),
            blockedMatch = blockedMatch, acceptNode = validAccept, rejectNode = rejectCandidate, orderContainer = finalContainer,
            scanComplete = scanComplete, semanticContainerEvidence = semanticContainerEvidence, packageName = root.packageName?.toString(),
            paymentMethod = paymentMethod.value, allowStructuralCloseReject = allowStructuralCloseReject,
            readDurationMs = ((System.nanoTime() - scanStartNs) / 1_000_000L).coerceAtLeast(1L),
            nodeType = resolveMatchedNodeType(validAccept, rejectCandidate, finalContainer),
            rejectScope = resolveRejectScope(rejectCandidate, petraOrderRect, petraRejectRect, finalContainer, getParent)
        )
    }

    internal fun acquireAndScanJeeny(
        event: AccessibilityEvent?,
        settings: SettingsSnapshot,
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        getSource: () -> AccessibilityNodeInfo? = { event?.source }
    ): JeenyScanResult? {
        val hasBlockedLocations = settings.blockedLocations.any { it.isNotBlank() }
        val redBoxActive = isRedBoxShowingFor(settings.providerMode, ProviderMode.JEENY)

        scanRedBoxIfActive(redBoxActive, JEENY_PACKAGE, hasBlockedLocations, getRoot, getWindows, getChildren, getSource) { root, nodes ->
            scanJeeny(root, settings, MAX_JEENY_VISITED_NODES, getChildren, getParent, preCollectedNodes = nodes)
        }?.let { return it }

        var fallbackProbeResult: JeenyScanResult? = null
        var bestFallbackResult: JeenyScanResult? = null
        fun jeenyScore(r: JeenyScanResult): Int =
            listOf(r.acceptNode != null, r.order.priceMinorUnits != null, r.order.etaMinutes != null, r.rejectNode != null).count { it }
        fun isComplete(r: JeenyScanResult): Boolean =
            r.order.priceMinorUnits != null && r.order.etaMinutes != null && r.acceptNode != null

        val source = getSource()
        if (source != null && TaxiTestIdentity.packageName(source.packageName?.toString()) == JEENY_PACKAGE) {
            scanJeeny(source, settings, MAX_JEENY_SOURCE_VISITED_NODES, getChildren, getParent)?.let { probe ->
                val needsRejectFallback = settings.rejectNonMatching && OrderMatcher.canEvaluate(probe.order, settings) &&
                    !OrderMatcher.matches(probe.order, settings) && probe.rejectNode == null
                if (needsRejectFallback) fallbackProbeResult = probe
                else if (probe.blocked || !hasBlockedLocations || probe.hasCompleteLocationAnchors) return probe
            }
        }

        val activeRoot = getRoot()
        if (activeRoot != null && TaxiTestIdentity.packageName(activeRoot.packageName?.toString()) == JEENY_PACKAGE) {
            scanJeeny(activeRoot, settings, MAX_JEENY_VISITED_NODES, getChildren, getParent)?.let {
                if (isComplete(it)) return it
                bestFallbackResult = it
            }
        }

        val windowsList = getWindows()
        if (!windowsList.isNullOrEmpty()) {
            var inspected = 0
            for (window in prioritizeTopLayerWindows(windowsList)) {
                if (inspected >= MAX_JEENY_FALLBACK_WINDOWS) break
                val windowRoot = window.root ?: continue
                inspected++
                if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == JEENY_PACKAGE && windowRoot != activeRoot) {
                    scanJeeny(windowRoot, settings, MAX_JEENY_VISITED_NODES, getChildren, getParent)?.let {
                        if (isComplete(it)) return it
                        if (bestFallbackResult == null || jeenyScore(it) > jeenyScore(bestFallbackResult!!)) bestFallbackResult = it
                    }
                }
            }
        }
        return bestFallbackResult ?: fallbackProbeResult
    }

    internal fun scanJeeny(
        root: AccessibilityNodeInfo,
        settings: SettingsSnapshot,
        maxNodes: Int,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        preCollectedNodes: List<AccessibilityNodeInfo>? = null
    ): JeenyScanResult? {
        if (TaxiTestIdentity.packageName(root.packageName?.toString()) != JEENY_PACKAGE) return null
        val scanStartNs = System.nanoTime()

        val pending = ArrayDeque<AccessibilityNodeInfo>().apply { if (preCollectedNodes == null) add(root) }
        var visited = 0
        var acceptCandidate: AccessibilityNodeInfo? = null
        var etaCandidate: AccessibilityNodeInfo? = null
        var priceCandidate: AccessibilityNodeInfo? = null
        var rejectCandidate: AccessibilityNodeInfo? = null
        var pickupAnchorCandidate: AccessibilityNodeInfo? = null
        var destinationAnchorCandidate: AccessibilityNodeInfo? = null

        var etaMinutes: Int? = null
        var priceMinorUnits: Int? = null
        var directPriceCandidate: AccessibilityNodeInfo? = null
        var directPriceMinorUnits: Int? = null
        var priceSource = PriceSourceDiagnostic.NOT_FOUND
        val paymentMethod = PaymentMethodAccumulator()
        val approvedNodes = mutableListOf<AccessibilityNodeInfo>()

        val hasBlockedLocations = settings.blockedLocations.any { it.isNotBlank() }
        val candidateTextNodes = if (hasBlockedLocations) mutableListOf<AccessibilityNodeInfo>() else null
        val priceRequired = settings.priceCondition.isEnabled && settings.priceCondition.thresholdMinorUnits != null
        val boundsRect = Rect()
        var coreConditionsMatch: Boolean? = null
        var provisionalOrderContainerFound = false
        val redBoxActive = isRedBoxShowingFor(settings.providerMode, ProviderMode.JEENY)

        fun processJeenyNode(node: AccessibilityNodeInfo): Boolean {
            if (isMapCanvasOrControlNode(node)) return false
            if (isUsableJeenyNode(node)) {
                approvedNodes.add(node)
                val text = node.text?.toString()?.trim()
                val desc = node.contentDescription?.toString()?.trim()
                paymentMethod.observe(PaymentMethodDiagnostics.detect(node.viewIdResourceName, text, desc))
                val signal = OfferSignalResolver.resolve(node.viewIdResourceName, text, desc)
                val isTakenOrPastAccept = isPastTenseOrNonOfferLabel(text) || isPastTenseOrNonOfferLabel(desc) ||
                    isOrderTakenBannerText(text) || isOrderTakenBannerText(desc)

                var checkedBounds = false
                var hasNonEmptyBounds = false
                fun verifyBounds(): Boolean {
                    if (!checkedBounds) {
                        node.getBoundsInScreen(boundsRect)
                        hasNonEmptyBounds = !boundsRect.isEmpty
                        checkedBounds = true
                    }
                    return hasNonEmptyBounds
                }

                if (acceptCandidate == null && signal == OfferSignal.ACCEPT && !isTakenOrPastAccept && verifyBounds()) acceptCandidate = node
                if (rejectCandidate == null && signal == OfferSignal.REJECT && verifyBounds()) rejectCandidate = node
                if (hasBlockedLocations && pickupAnchorCandidate == null && signal == OfferSignal.PICKUP && verifyBounds()) pickupAnchorCandidate = node
                if (hasBlockedLocations && destinationAnchorCandidate == null && signal == OfferSignal.DESTINATION && verifyBounds()) destinationAnchorCandidate = node

                for (label in listOfNotNull(text, desc)) {
                    if (label.isEmpty()) continue
                    if (acceptCandidate == null && !isTakenOrPastAccept && (isJeenyAcceptLabel(label) || signal == OfferSignal.ACCEPT) && verifyBounds()) acceptCandidate = node
                    if (rejectCandidate == null && (isJeenyRejectLabel(label) || signal == OfferSignal.REJECT) && verifyBounds()) rejectCandidate = node
                    if (etaMinutes == null && (isJeenyEtaLabel(label) || signal == OfferSignal.ETA) && verifyBounds()) {
                        parseEtaMinutes(label)?.let { etaMinutes = it; etaCandidate = node }
                    }
                    if (hasBlockedLocations) {
                        if (pickupAnchorCandidate == null && (isJeenyPickupAnchor(label) || signal == OfferSignal.PICKUP) && verifyBounds()) pickupAnchorCandidate = node
                        if (destinationAnchorCandidate == null && (isJeenyDestinationAnchor(label) || signal == OfferSignal.DESTINATION) && verifyBounds()) destinationAnchorCandidate = node
                    }
                }
                if (hasBlockedLocations && (!text.isNullOrEmpty() || !desc.isNullOrEmpty())) candidateTextNodes?.add(node)

                if (directPriceCandidate == null) {
                    val rawForPrice = text ?: desc
                    if (!rawForPrice.isNullOrBlank() && !isOrderTakenBannerText(rawForPrice)) {
                        val isCurrencyBacked = OfferSignalResolver.isCurrencyBackedAmount(rawForPrice)
                        val isPriceHint = OfferSignalResolver.isPriceResourceId(node.viewIdResourceName) || signal == OfferSignal.PRICE
                        if (isCurrencyBacked || (isPriceHint && OfferSignalResolver.isStandaloneAmount(rawForPrice))) {
                            val parsed = parsePriceMinorUnits(rawForPrice)
                            if (parsed != null && verifyBounds() && !isInsideJeenyHeaderScope(node, getParent)) {
                                directPriceCandidate = node; directPriceMinorUnits = parsed
                                if (priceCandidate == null) { priceCandidate = node; priceMinorUnits = parsed }
                            }
                        }
                    }
                }
            }

            if (preCollectedNodes != null) return false

            val coreReady = isCoreOrderReady(acceptCandidate != null, etaMinutes, priceRequired, priceMinorUnits)
            var rejectValid = false
            val curAccept = acceptCandidate; val curEta = etaCandidate; val curReject = rejectCandidate
            if (coreReady && curReject != null && curAccept != null && curEta != null) {
                val container = findOrderContainer(curAccept, curEta, if (priceRequired) priceCandidate else null, priceRequired, pickupAnchorCandidate, destinationAnchorCandidate, getParent)
                if (validateRejectCandidate(curReject, container, getParent) != null) rejectValid = true else rejectCandidate = null
            }

            if (coreReady && !hasBlockedLocations && !redBoxActive) {
                if (coreConditionsMatch == null) {
                    coreConditionsMatch = OrderMatcher.matches(OrderSnapshot(Provider.JEENY, priceMinorUnits, etaMinutes, null, null, null, true, false), settings)
                }
                if (shouldEarlyExit(true, false, coreConditionsMatch == true, settings.rejectNonMatching, rejectValid)) {
                    val acceptForParent = acceptCandidate
                    if (rejectCandidate == null && acceptForParent != null) {
                        val acceptParent = getParent(acceptForParent)
                        if (acceptParent != null) {
                            var checkedSiblings = 0
                            for (queued in pending) {
                                if (checkedSiblings >= 8) break
                                if (getParent(queued) != acceptParent) continue
                                checkedSiblings++
                                if (!isUsableJeenyNode(queued)) continue
                                val qText = queued.text?.toString()?.trim(); val qDesc = queued.contentDescription?.toString()?.trim()
                                val qSignal = OfferSignalResolver.resolve(queued.viewIdResourceName, qText, qDesc)
                                if (qSignal == OfferSignal.REJECT || (!qText.isNullOrEmpty() && isJeenyRejectLabel(qText)) || (!qDesc.isNullOrEmpty() && isJeenyRejectLabel(qDesc))) {
                                    queued.getBoundsInScreen(boundsRect)
                                    if (!boundsRect.isEmpty) { approvedNodes.add(queued); rejectCandidate = queued; break }
                                }
                            }
                        }
                    }
                    return true
                }
            }
            return false
        }

        val jeenyCaptureRect = currentOrderBoxRect(redBoxActive)
        val jeenyRejectRect = currentRejectBoxRect(redBoxActive)
        if (preCollectedNodes != null) {
            var earlyReady = false
            for (node in preCollectedNodes) {
                if (earlyReady) {
                    if (jeenyCaptureRect != null) {
                        val t = node.text?.toString()
                        val d = node.contentDescription?.toString()
                        if (isOrderTakenBannerText(t) || isOrderTakenBannerText(d)) {
                            approvedNodes.add(node)
                            break
                        }
                    }
                    continue
                }
                processJeenyNode(node)
                if (!hasBlockedLocations &&
                    acceptCandidate != null &&
                    etaCandidate != null && etaMinutes != null &&
                    (!priceRequired || (priceCandidate != null && priceMinorUnits != null)) &&
                    (!settings.rejectNonMatching || rejectCandidate != null)
                ) {
                    if (jeenyCaptureRect == null) break
                    acceptCandidate!!.getBoundsInScreen(boundsRect)
                    if (boundsRect.isEmpty || Rect.intersects(jeenyCaptureRect, boundsRect)) {
                        earlyReady = true
                    }
                }
            }
        } else {
            while (pending.isNotEmpty() && visited < maxNodes) {
                val node = pending.removeFirst()
                if (isMapCanvasOrControlNode(node)) continue
                visited++
                if (processJeenyNode(node)) break
                enqueueChildrenTopLayerFirst(pending, node, getChildren)
            }
        }

        var redBoxMatchedPrice = false
        var redBoxMatchedReject: AccessibilityNodeInfo? = null
        if (redBoxActive && jeenyCaptureRect != null) {
            JeenyRedBoxExtractor.extract(approvedNodes, jeenyCaptureRect, getParent, jeenyRejectRect)?.let { extracted ->
                if (extracted.acceptNode != null) acceptCandidate = extracted.acceptNode
                if (extracted.etaNode != null && extracted.etaMinutes != null) { etaCandidate = extracted.etaNode; etaMinutes = extracted.etaMinutes }
                if (extracted.priceNode != null && extracted.priceMinorUnits != null) {
                    priceCandidate = extracted.priceNode; priceMinorUnits = extracted.priceMinorUnits
                    directPriceCandidate = extracted.priceNode; directPriceMinorUnits = extracted.priceMinorUnits
                    priceSource = PriceSourceDiagnostic.EXACT_FARE_ID; redBoxMatchedPrice = true
                }
                if (extracted.rejectNode != null) { rejectCandidate = extracted.rejectNode; redBoxMatchedReject = extracted.rejectNode }
            }
        }

        if (acceptCandidate != null && !redBoxMatchedPrice) {
            val resolvedPrice = JeenyPriceCandidateResolver.resolveNearestToAccept(
                scanRoot = root,
                approvedNodes = approvedNodes,
                acceptNode = acceptCandidate!!,
                etaNode = etaCandidate,
                getParent = getParent
            )
            if (resolvedPrice != null) {
                priceMinorUnits = resolvedPrice.minorUnits; priceCandidate = resolvedPrice.node; priceSource = resolvedPrice.source
            } else if (directPriceCandidate != null && directPriceMinorUnits != null) {
                priceMinorUnits = directPriceMinorUnits; priceCandidate = directPriceCandidate; priceSource = PriceSourceDiagnostic.EXACT_FARE_ID
            } else if (etaCandidate != null) {
                provisionalOrderContainerFound = findOrderContainer(acceptCandidate!!, etaCandidate, null, false, pickupAnchorCandidate, destinationAnchorCandidate, getParent) != null
            }
        }

        fun recordJeenyFailedScan(acceptFound: Boolean, containerFound: Boolean, diagCandidates: List<String>) {
            LastTaxiScanDiagnostics.recordIfMeaningful(
                TaxiScanDiagnosticFactory.failedScan(
                    provider = TaxiDiagnosticProvider.JEENY, packageName = root.packageName?.toString(), settings = settings,
                    acceptFound = acceptFound, rejectFound = rejectCandidate != null, priceMinorUnits = priceMinorUnits,
                    etaMinutes = etaMinutes, containerFound = containerFound, paymentMethod = paymentMethod.value,
                    priceSource = priceSource, topCardCandidates = diagCandidates,
                    readDurationMs = ((System.nanoTime() - scanStartNs) / 1_000_000L).coerceAtLeast(1L),
                    nodeType = resolveMatchedNodeType(acceptCandidate, rejectCandidate, priceCandidate, etaCandidate),
                    rejectScope = resolveRejectScope(rejectCandidate, jeenyCaptureRect, jeenyRejectRect, null, getParent)
                )
            )
        }

        if (!isCoreOrderReady(acceptCandidate != null, etaMinutes, priceRequired, priceMinorUnits)) {
            val diag = if (acceptCandidate != null) JeenyRejectCandidateResolver.collectTopCardDiagnosticCandidates(approvedNodes, acceptCandidate!!, etaCandidate, getParent) else emptyList()
            recordJeenyFailedScan(acceptCandidate != null, provisionalOrderContainerFound, diag)
            return null
        }

        val acceptNode = acceptCandidate!!; val etaNode = etaCandidate!!
        val priceNode = if (priceRequired) priceCandidate else null
        val orderContainer = findOrderContainer(acceptNode, etaNode, priceNode, priceRequired, pickupAnchorCandidate, destinationAnchorCandidate, getParent)
            ?: if (preCollectedNodes != null) {
                findOrderContainer(acceptNode, etaNode, null, false, null, null, getParent) ?: getParent(acceptNode) ?: root
            } else {
                val diag = JeenyRejectCandidateResolver.collectTopCardDiagnosticCandidates(approvedNodes, acceptNode, etaNode, getParent)
                recordJeenyFailedScan(true, false, diag)
                return null
            }

        var blockedMatch: BlockedLocationMatch? = null
        if (hasBlockedLocations && candidateTextNodes != null) {
            val relevantTextNodes = if (preCollectedNodes != null) {
                candidateTextNodes.filter { !isInsideJeenyHeaderScope(it, getParent) && it != acceptNode && it != rejectCandidate }
            } else {
                filterLocationCandidates(candidateTextNodes, orderContainer, getParent = getParent)
            }
            blockedMatch = findBlockedLocationMatch(relevantTextNodes, settings.blockedLocations)
        }

        var validatedRejectNode = validateRejectCandidate(rejectCandidate, orderContainer, getParent)
        var finalOrderContainer = orderContainer
        var allowStructuralCloseReject = false
        if (validatedRejectNode == null) {
            val resolvedReject = JeenyRejectCandidateResolver.resolveForOrderCard(root, approvedNodes, orderContainer, acceptNode, etaNode, priceCandidate, pickupAnchorCandidate, destinationAnchorCandidate, getParent)
            if (resolvedReject != null) {
                validatedRejectNode = resolvedReject.node; finalOrderContainer = resolvedReject.container; allowStructuralCloseReject = resolvedReject.isStructuralClose
            } else if (redBoxMatchedReject != null) {
                validatedRejectNode = redBoxMatchedReject; allowStructuralCloseReject = true
                if (!isDescendantOf(redBoxMatchedReject!!, finalOrderContainer, getParent)) {
                    finalOrderContainer = findSharedPetraOrderContainer(finalOrderContainer, redBoxMatchedReject!!, getParent) ?: root
                }
            }
        }
        val hasTakenBannerInCard = approvedNodes.any { node ->
            ((node == finalOrderContainer) || isDescendantOf(node, finalOrderContainer, getParent)) &&
                (isOrderTakenBannerText(node.text?.toString()) || isOrderTakenBannerText(node.contentDescription?.toString()))
        }
        if (hasTakenBannerInCard) return null

        val rejectAvailable = validatedRejectNode != null
        val orderSnapshot = OrderSnapshot(Provider.JEENY, priceMinorUnits, etaMinutes, null, null, null, true, rejectAvailable)
        val willAutoAccept = blockedMatch == null && OrderMatcher.canEvaluate(orderSnapshot, settings) && OrderMatcher.matches(orderSnapshot, settings)
        val topCardCandidates = if (!willAutoAccept && (!rejectAvailable || settings.rejectNonMatching)) {
            JeenyRejectCandidateResolver.collectTopCardDiagnosticCandidates(approvedNodes, acceptNode, etaNode, getParent)
        } else emptyList()

        return JeenyScanResult(
            order = orderSnapshot, blockedMatch = blockedMatch, acceptNode = acceptNode, rejectNode = validatedRejectNode,
            orderContainer = finalOrderContainer, packageName = root.packageName?.toString(), paymentMethod = paymentMethod.value,
            priceSource = priceSource, allowStructuralCloseReject = allowStructuralCloseReject,
            hasCompleteLocationAnchors = pickupAnchorCandidate != null && destinationAnchorCandidate != null,
            topCardCandidates = topCardCandidates,
            readDurationMs = ((System.nanoTime() - scanStartNs) / 1_000_000L).coerceAtLeast(1L),
            nodeType = resolveMatchedNodeType(acceptNode, validatedRejectNode, priceCandidate, etaNode, finalOrderContainer),
            rejectScope = resolveRejectScope(validatedRejectNode, jeenyCaptureRect, jeenyRejectRect, finalOrderContainer, getParent)
        )
    }

    private fun isComposeIndicatorNode(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        return (node.className?.toString()?.contains("compose", ignoreCase = true) == true) ||
            (node.viewIdResourceName?.contains("compose", ignoreCase = true) == true)
    }

    private fun resolveMatchedNodeType(vararg nodes: AccessibilityNodeInfo?): String =
        if (nodes.any(::isComposeIndicatorNode)) "JETPACK_NODE" else "TEXT"

    private fun resolveRejectScope(
        rejectNode: AccessibilityNodeInfo?,
        orderRect: Rect?,
        rejectRect: Rect?,
        orderContainer: AccessibilityNodeInfo? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): String? {
        if (rejectNode == null) return null
        val bounds = Rect().also { rejectNode.getBoundsInScreen(it) }
        if (!bounds.isEmpty) {
            if (rejectRect != null && (Rect.intersects(rejectRect, bounds) || rejectRect.contains(bounds.centerX(), bounds.centerY()))) return "REJECT_BOX"
            if (orderRect != null && (Rect.intersects(orderRect, bounds) || orderRect.contains(bounds.centerX(), bounds.centerY()))) return "INSIDE_BOX"
            if (rejectRect != null || orderRect != null) return "EXTERNAL_TO_BOX"
        }
        if (orderContainer != null && isDescendantOf(rejectNode, orderContainer, getParent)) return "INSIDE_BOX"
        return if (rejectRect == null && orderRect == null && orderContainer == null) null else "EXTERNAL_TO_BOX"
    }

    private fun isUsableJeenyNode(node: AccessibilityNodeInfo): Boolean {
        val pkg = node.packageName?.toString()
        if (pkg != null && TaxiTestIdentity.packageName(pkg) != JEENY_PACKAGE) return false
        return node.isVisibleToUser
    }

    private fun buildSettingsSnapshot(): SettingsSnapshot {
        val priceThreshold = if (automationPrefs.getBoolean("is_price_set", false)) convertPriceToMinorUnits(automationPrefs.getFloat("price_condition", 2.50f)) else null
        val comparison = if (automationPrefs.getBoolean("is_price_greater", true)) PriceComparison.GREATER_OR_EQUAL else PriceComparison.LESS_OR_EQUAL
        val timeVal = automationPrefs.getInt("time_condition", 0)
        val timeThreshold = if (automationPrefs.getBoolean("is_time_set", false) && timeVal > 0) timeVal else null
        val providerMode = when (TaxiAppPolicy.resolve(automationPrefs.getString(TaxiAppPrefs.KEY_SELECTED_TAXI_APP, null))) {
            TaxiApp.JEENY -> ProviderMode.JEENY
            TaxiApp.PETRA_RIDE -> ProviderMode.PETRA
            TaxiApp.ALL_SUPPORTED -> ProviderMode.ALL_SUPPORTED
        }
        return SettingsSnapshot(
            providerMode = providerMode,
            priceCondition = PriceCondition(automationPrefs.getBoolean("is_price_enabled", true), comparison, priceThreshold),
            timeCondition = TimeCondition(timeThreshold),
            blockedLocations = automationPrefs.getStringSet(BlockedLocationPrefs.KEY_BLOCKED_LOCATIONS, emptySet())?.toSet() ?: emptySet(),
            rejectNonMatching = automationPrefs.getBoolean(RejectSettings.KEY_REJECT_NON_MATCHING_ORDERS, false),
            soundOnAccept = automationPrefs.getBoolean("sound_on_accept", true),
            autoOpenMap = automationPrefs.getBoolean(PostAcceptNavigationPrefs.KEY_ENABLED, PostAcceptNavigationPrefs.DEFAULT_ENABLED)
        )
    }

    internal fun resolveProviderSettings(base: SettingsSnapshot, provider: Provider): SettingsSnapshot {
        if (!automationPrefs.getBoolean(OrderConditionsPrefs.KEY_SEPARATE_CONDITIONS_ENABLED, false)) return base
        val prefix = if (provider == Provider.JEENY) OrderConditionsPrefs.PREFIX_JEENY else OrderConditionsPrefs.PREFIX_PETRA
        val draft = OrderConditionsPrefs.readDraft(automationPrefs, prefix)
        return SettingsSnapshot(
            providerMode = base.providerMode,
            priceCondition = PriceCondition(
                isEnabled = draft.isPriceEnabled,
                comparison = if (draft.isPriceGreater) PriceComparison.GREATER_OR_EQUAL else PriceComparison.LESS_OR_EQUAL,
                thresholdMinorUnits = if (draft.isPriceSet) convertPriceToMinorUnits(draft.priceFloat) else null
            ),
            timeCondition = TimeCondition(if (draft.isTimeSet && draft.timeMinutes > 0) draft.timeMinutes else null),
            blockedLocations = base.blockedLocations,
            rejectNonMatching = base.rejectNonMatching,
            soundOnAccept = base.soundOnAccept,
            autoOpenMap = base.autoOpenMap
        )
    }

    override fun onInterrupt() {
        runCatching { ServiceHealth.recordServiceInterrupted(SystemClock.elapsedRealtime()) }
        clearAllTransientState()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        clearAllTransientState()
        stopPollingFallback()
        stopProtectionWatchdog()
        isServiceRunning = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        runCatching { ServiceHealth.recordServiceDestroyed(SystemClock.elapsedRealtime()) }
        requestKeepAliveStop()
        clearAllTransientState()
        AllSupportedWaitingController.clear()
        handleSoundOnServiceDestroyed()
        if (::automationPrefs.isInitialized) automationPrefs.unregisterOnSharedPreferenceChangeListener(prefChangeListener)
        if (::overlayController.isInitialized) overlayController.removeWindows()
        if (::jeenyCaptureBoxManager.isInitialized) jeenyCaptureBoxManager.hide()
        isRedBoxAdjustingFlow.value = false
        stopProtectionWatchdog()
        stopPollingFallback()
        isOverlayActive = false
        isServiceRunning = false
        super.onDestroy()
    }

    internal var keepAliveStarter: (Context) -> Unit = { KeepAliveService.start(it) }
    internal var keepAliveStopper: (Context) -> Unit = { KeepAliveService.stop(it) }
    internal fun requestKeepAliveStart() { runCatching { keepAliveStarter(this) } }
    internal fun requestKeepAliveStop() { runCatching { keepAliveStopper(this) } }

    private fun showRedBoxForAdjustment() {
        if (isServiceRunning && (Settings.canDrawOverlays(this) || this is AccessibilityService)) {
            currentSettings = buildSettingsSnapshot()
            if (::jeenyCaptureBoxManager.isInitialized) {
                jeenyCaptureBoxManager.show(
                    savedOrderRect = JeenyCaptureBoxManager.loadSavedRect(this),
                    savedRejectRect = JeenyCaptureBoxManager.loadSavedRejectRect(this),
                    showRejectBox = currentSettings.providerMode != ProviderMode.JEENY,
                    locked = false
                )
            }
            isRedBoxAdjustingFlow.value = true
        }
    }

    private fun lockRedBoxAndStartOverlay() {
        isRedBoxAdjustingFlow.value = false
        currentSettings = buildSettingsSnapshot()
        val showRejectBox = currentSettings.providerMode != ProviderMode.JEENY
        if (isServiceRunning && ::jeenyCaptureBoxManager.isInitialized) {
            val orderRect = (jeenyCaptureBoxManager.currentCaptureRect() ?: JeenyCaptureBoxManager.loadSavedRect(this))
                ?.also { JeenyCaptureBoxManager.saveRect(this, it) }
            val rejectRect = (if (showRejectBox) jeenyCaptureBoxManager.currentRejectRect() ?: JeenyCaptureBoxManager.loadSavedRejectRect(this) else null)
                ?.also { JeenyCaptureBoxManager.saveRejectRect(this, it) }
            jeenyCaptureBoxManager.show(orderRect, rejectRect, showRejectBox, locked = true)
        }
        showOverlay()
    }

    private fun showOverlay() {
        if (!isServiceRunning || !Settings.canDrawOverlays(this)) { isOverlayActive = false; return }
        isOverlayActive = false
        requestKeepAliveStart()
        val bubbleOwned = overlayController.showBubble()
        if (overlayController.isBubbleAttached() || bubbleOwned) {
            isOverlayActive = true
            startProtectionWatchdog()
            startPollingFallback()
        }
        if (!bubbleOwned) {
            if (::jeenyCaptureBoxManager.isInitialized) jeenyCaptureBoxManager.hide()
            isRedBoxAdjustingFlow.value = false
            requestKeepAliveStop()
            isOverlayActive = false
            stopProtectionWatchdog()
            stopPollingFallback()
            safeServiceContext()?.let { OrderNotificationHelper.clearPinnedRunStatus(it) }
        }
    }

    private fun fullStopAutoRide() {
        isOverlayActive = false
        isRedBoxAdjustingFlow.value = false
        stopProtectionWatchdog()
        stopPollingFallback()
        cleanPipelineAndReset()
        if (AllSupportedWaitingController.current.isWaiting) {
            AllSupportedWaitingController.clear()
            Log.d(ALL_SUPPORTED_WAIT_TAG, "WAIT_CLEARED_BY_STOP")
        }
        if (::overlayController.isInitialized) overlayController.removeWindows()
        if (::jeenyCaptureBoxManager.isInitialized) jeenyCaptureBoxManager.hide()
        requestKeepAliveStop()
        safeServiceContext()?.let { OrderNotificationHelper.clearPinnedRunStatus(it) }
    }

    private val protectionWatchdogHandler = Handler(Looper.getMainLooper())
    private val protectionWatchdogRunnable = object : Runnable {
        override fun run() {
            if (isOverlayActive) {
                val issue = ProtectionHealthMonitor.evaluateCritical(applicationContext)
                if (issue != null) { stopAutomationAndAlert(issue); return }
                protectionWatchdogHandler.postDelayed(this, 3500L)
            }
        }
    }

    private fun isScreenInteractive(): Boolean {
        val pm = try { getSystemService(Context.POWER_SERVICE) as? PowerManager } catch (_: Throwable) { null }
        return try { pm?.isInteractive ?: true } catch (_: Throwable) { true }
    }

    private val pollingFallbackHandler = Handler(Looper.getMainLooper())
    private val pollingFallbackRunnable = object : Runnable {
        override fun run() {
            try {
                if (isOverlayActive && isServiceRunning && !AllSupportedWaitingController.current.isWaiting && isScreenInteractive()) {
                    val nowMs = SystemClock.elapsedRealtime()
                    val settings = currentSettings
                    if (settings.providerMode != ProviderMode.PETRA) {
                        handleJeenyEventCycle(null, resolveProviderSettings(settings, Provider.JEENY), nowMs)
                    }
                    if (settings.providerMode != ProviderMode.JEENY && isOverlayActive && !AllSupportedWaitingController.current.isWaiting) {
                        handlePetraEventCycle(null, resolveProviderSettings(settings, Provider.PETRA), nowMs)
                    }
                }
            } catch (t: Throwable) {
                Log.e("AutoRideService", "Error in periodic polling fallback", t)
            } finally {
                if (isOverlayActive && isServiceRunning) pollingFallbackHandler.postDelayed(this, 750L)
            }
        }
    }

    private fun startProtectionWatchdog() {
        protectionWatchdogHandler.removeCallbacks(protectionWatchdogRunnable)
        protectionWatchdogHandler.postDelayed(protectionWatchdogRunnable, 3500L)
    }
    private fun stopProtectionWatchdog() = protectionWatchdogHandler.removeCallbacks(protectionWatchdogRunnable)
    private fun startPollingFallback() {
        pollingFallbackHandler.removeCallbacks(pollingFallbackRunnable)
        pollingFallbackHandler.postDelayed(pollingFallbackRunnable, 750L)
    }
    private fun stopPollingFallback() = pollingFallbackHandler.removeCallbacks(pollingFallbackRunnable)

    internal fun stopAutomationAndAlert(issue: ProtectionIssue) {
        Log.w("AutoRideWatchdog", "Critical protection lost: ${issue.type}, stopping automation")
        fullStopAutoRide()
        SoundHelper.playWarningAlert()
        safeServiceContext()?.let { ctx ->
            runCatching {
                OrderNotificationHelper.notifyProtectionStopped(
                    ctx,
                    issue.localizedTitle(OrderNotificationHelper.isArabic(ctx))
                )
            }
        }
        try {
            val intent = Intent(applicationContext, Class.forName("com.example.MainActivity")).apply {
                action = ACTION_SHOW_PROTECTION_ALERT
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_PROTECTION_ISSUE_TYPE, issue.type.name)
            }
            applicationContext.startActivity(intent)
        } catch (e: Exception) {
            Log.e("AutoRideWatchdog", "Could not launch MainActivity for protection alert", e)
        }
    }

    internal fun cleanPipelineAndReset() {
        clearAllTransientState()
        lastConfirmedAcceptOrderKey = null; acceptConfirmationCount = 0
        lastConfirmedPetraOrderKey = null; petraAcceptConfirmationCount = 0
        lastPetraNavigationResult = null; lastDirectionsClickResult = null
        runCatching { SoundHelper.stopAcceptSound() }
        runCatching { AllSupportedWaitingController.clear() }
        System.gc()
    }

    internal var activeBlockedOrderFingerprint: String? = null
    internal var activeBlockedConfiguredText: String? = null
    internal var activeBlockedOrderKey: String?
        get() = activeBlockedOrderFingerprint
        set(value) { activeBlockedOrderFingerprint = value }
    private var lastPetraBlockedFingerprint: String? = null
    internal var expiredJeenyAcceptFingerprint: String? = null
    internal var lastPetraActionKey: String? = null
    internal var lastPetraActionAtMs: Long = 0L
    internal var blockedNotificationListener: ((match: BlockedLocationMatch, orderKey: String) -> Unit)? = null

    internal fun showBlockedLocationNotification(match: BlockedLocationMatch, orderKey: String) {
        blockedNotificationListener?.invoke(match, orderKey)
        postAsyncAfterTap {
            if (::overlayController.isInitialized) {
                overlayController.showBlockedLocationPopup(match.configuredBlockedText, match.matchedOrderText)
            }
            safeServiceContext()?.let { ctx ->
                OrderNotificationHelper.notifyBlockedLocation(ctx, match.configuredBlockedText, match.matchedOrderText)
            }
        }
    }

    internal fun buildBlockedOrderFingerprint(order: OrderSnapshot, configuredBlockedText: String): String =
        "${buildJeenyOrderFingerprint(order)}|${normalizeLocationText(configuredBlockedText)}"

    private data class JeenyAttemptOutcome(
        val targetVisible: Boolean,
        val targetEnabled: Boolean,
        val targetBoundsValid: Boolean,
        val directClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED,
        val ancestorClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED,
        val gestureClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED,
        val finalAction: FinalTaxiActionDiagnostic = FinalTaxiActionDiagnostic.NONE,
        val failureReason: TaxiScanFailureReason = TaxiScanFailureReason.NONE
    )

    private var lastJeenyAttemptOutcome: JeenyAttemptOutcome? = null

    private fun buildJeenyBaseDiagnostic(result: JeenyScanResult, settings: SettingsSnapshot): LastTaxiScanDiagnostic =
        TaxiScanDiagnosticFactory.fromOrder(
            provider = TaxiDiagnosticProvider.JEENY, packageName = result.packageName, order = result.order, settings = settings,
            acceptFound = result.acceptNode != null, rejectFound = result.rejectNode != null, containerFound = true,
            blocked = result.blocked, paymentMethod = result.paymentMethod, priceSource = result.priceSource,
            topCardCandidates = result.topCardCandidates, readDurationMs = result.readDurationMs,
            nodeType = result.nodeType, rejectScope = result.rejectScope
        )

    private fun recordJeenyDiagnosticAsync(
        result: JeenyScanResult,
        settings: SettingsSnapshot,
        outcome: JeenyAttemptOutcome?,
        dispatchResult: ActionDispatchResult? = null
    ) {
        val base = buildJeenyBaseDiagnostic(result, settings)
        LastTaxiScanDiagnostics.record(
            if (outcome != null) base.copy(
                targetVisible = outcome.targetVisible,
                targetEnabled = outcome.targetEnabled,
                targetBoundsValid = outcome.targetBoundsValid,
                directClick = outcome.directClick,
                ancestorClick = outcome.ancestorClick,
                gestureClick = outcome.gestureClick,
                finalAction = if (dispatchResult != ActionDispatchResult.FAILED) outcome.finalAction else FinalTaxiActionDiagnostic.NONE,
                failureReason = if (dispatchResult != ActionDispatchResult.FAILED) TaxiScanFailureReason.NONE else outcome.failureReason
            ) else base
        )
    }

    internal fun processJeenyScanResult(result: JeenyScanResult, settings: SettingsSnapshot, nowMs: Long) {
        if (AllSupportedWaitingController.current.isWaiting) return

        val blockedMatch = result.blockedMatch
        if (blockedMatch != null) {
            val fp = buildJeenyOrderFingerprint(result.order)
            if (activeBlockedOrderFingerprint != fp) {
                activeBlockedOrderFingerprint = fp
                activeBlockedConfiguredText = normalizeLocationText(blockedMatch.configuredBlockedText)
                showBlockedLocationNotification(blockedMatch, fp)
            }
            postAsyncAfterTap {
                LastTaxiScanDiagnostics.record(buildJeenyBaseDiagnostic(result, settings))
                updatePinnedLiveStatusAsync("Jeeny", "تم التخطي (محظور)", "Skipped (Blocked)", result.order, result.readDurationMs)
            }
            return
        }
        if (activeBlockedOrderFingerprint != null && isClearlyDifferentOrder(buildJeenyOrderFingerprint(result.order), activeBlockedOrderFingerprint)) {
            activeBlockedOrderFingerprint = null; activeBlockedConfiguredText = null
        }
        if (expiredJeenyAcceptFingerprint != null) {
            if (isClearlyDifferentOrder(buildJeenyOrderFingerprint(result.order), expiredJeenyAcceptFingerprint)) {
                expiredJeenyAcceptFingerprint = null
            } else {
                postAsyncAfterTap { LastTaxiScanDiagnostics.record(buildJeenyBaseDiagnostic(result, settings)) }
                return
            }
        }
        if (!OrderMatcher.canEvaluate(result.order, settings)) {
            postAsyncAfterTap {
                LastTaxiScanDiagnostics.record(buildJeenyBaseDiagnostic(result, settings))
                updatePinnedLiveStatusAsync("Jeeny", "جاري الفحص", "Scanning", result.order, result.readDurationMs)
            }
            return
        }
        if (OrderMatcher.matches(result.order, settings)) {
            lastJeenyAttemptOutcome = null
            val dispatchResult = executeJeenyAction(result.acceptNode, JeenyActionType.ACCEPT, result.order, result.orderContainer, nowMs)
            val outcomeSnapshot = lastJeenyAttemptOutcome
            postAsyncAfterTap {
                recordJeenyDiagnosticAsync(result, settings, outcomeSnapshot, dispatchResult)
                if (dispatchResult != ActionDispatchResult.FAILED) {
                    safeServiceContext()?.let { ctx ->
                        OrderNotificationHelper.notifyOrderAccepted(
                            ctx,
                            "Jeeny",
                            formatPriceForNotification(ctx, result.order.priceMinorUnits),
                            formatEtaForNotification(ctx, result.order.etaMinutes)
                        )
                    }
                    updatePinnedLiveStatusAsync("Jeeny", "تم القبول", "Accepted", result.order, result.readDurationMs)
                }
            }
            return
        }
        if (!settings.rejectNonMatching) {
            postAsyncAfterTap {
                LastTaxiScanDiagnostics.record(buildJeenyBaseDiagnostic(result, settings))
                updatePinnedLiveStatusAsync("Jeeny", "جاري الفحص", "Scanning", result.order, result.readDurationMs)
            }
            return
        }
        if (!result.order.rejectAvailable || result.rejectNode == null) {
            postAsyncAfterTap {
                val base = buildJeenyBaseDiagnostic(result, settings)
                LastTaxiScanDiagnostics.record(if (base.failureReason == TaxiScanFailureReason.CONDITIONS_NOT_MATCHED) base.copy(failureReason = TaxiScanFailureReason.REJECT_NOT_FOUND) else base)
                updatePinnedLiveStatusAsync("Jeeny", "جاري الفحص", "Scanning", result.order, result.readDurationMs)
            }
            return
        }
        lastJeenyAttemptOutcome = null
        val dispatchResult = executeJeenyAction(
            result.rejectNode, JeenyActionType.REJECT, result.order, result.orderContainer, nowMs,
            allowStructuralCloseTarget = result.allowStructuralCloseReject
        )
        val outcomeSnapshot = lastJeenyAttemptOutcome
        postAsyncAfterTap {
            recordJeenyDiagnosticAsync(result, settings, outcomeSnapshot, dispatchResult)
            if (dispatchResult != ActionDispatchResult.FAILED) {
                safeServiceContext()?.let { ctx ->
                    OrderNotificationHelper.notifyOrderRejected(
                        ctx,
                        "Jeeny",
                        formatPriceForNotification(ctx, result.order.priceMinorUnits),
                        formatEtaForNotification(ctx, result.order.etaMinutes)
                    )
                }
                updatePinnedLiveStatusAsync("Jeeny", "تم الرفض", "Rejected", result.order, result.readDurationMs)
            }
        }
    }

    internal var pendingJeenyAction: PendingJeenyAction? = null
    internal var lastConfirmedAcceptOrderKey: String? = null
    internal var acceptConfirmationCount: Int = 0

    internal var pendingPetraAccept: PendingPetraAccept? = null
    internal var lastConfirmedPetraOrderKey: String? = null
    internal var petraAcceptConfirmationCount: Int = 0

    internal var currentPetraPostAcceptToken: Long = 0L
    internal var isPetraPostAcceptSoundExecuted: Boolean = false
    internal var isPetraPostAcceptNavigationExecuted: Boolean = false
    internal var petraSoundPlayCount: Int = 0
    internal var petraNavigationClickCount: Int = 0
    internal var lastScheduledPetraSoundDelayMs: Long? = null
    internal var lastScheduledPetraNavigationDelayMs: Long? = null
    internal var lastPetraNavigationResult: PetraNavigationResult? = null
    internal var freshPetraNavigationRootProvider: (() -> AccessibilityNodeInfo?)? = null
    internal var petraNavigationNodeClickPerformer: ((AccessibilityNodeInfo) -> Boolean)? = null
    internal var petraPostAcceptScheduler: ((delayMs: Long, action: Runnable) -> Unit)? = null
    internal var petraPostAcceptHandler: Handler? = null

    private var lastJeenyActionKey: String? = null
    private var lastJeenyActionAtMs: Long = 0L

    internal fun handleAcceptTimeout(pending: PendingJeenyAction, nowMs: Long) {
        expiredJeenyAcceptFingerprint = pending.orderFingerprint
        pendingJeenyAction = null
    }

    internal fun confirmAccept(pending: PendingJeenyAction, confirmedAtMs: Long): Boolean {
        val orderKey = pending.orderFingerprint; val dispatchedAtMs = pending.dispatchedAtMs
        pendingJeenyAction = null; expiredJeenyAcceptFingerprint = null
        lastConfirmedAcceptOrderKey = orderKey; acceptConfirmationCount++
        onJeenyAcceptConfirmed(orderKey, confirmedAtMs, dispatchedAtMs)
        return true
    }

    internal var currentPostAcceptToken: Long = 0L
    internal var isPostAcceptSoundExecuted: Boolean = false
    internal var isPostAcceptDirectionsExecuted: Boolean = false
    internal var soundPlayCount: Int = 0
    internal var directionsClickCount: Int = 0
    internal var lastScheduledSoundDelayMs: Long? = null
    internal var lastScheduledDirectionsDelayMs: Long? = null
    internal var lastDirectionsClickResult: DirectionsClickResult? = null
    internal var freshDirectionsRootProvider: (() -> AccessibilityNodeInfo?)? = null
    internal var directionsNodeClickPerformer: ((AccessibilityNodeInfo) -> Boolean)? = null
    internal var postAcceptScheduler: ((delayMs: Long, action: Runnable) -> Unit)? = null
    internal var postAcceptHandler: Handler? = null

    internal fun cancelPostAcceptCallbacks() {
        currentPostAcceptToken++
        isPostAcceptSoundExecuted = false; isPostAcceptDirectionsExecuted = false
        lastScheduledSoundDelayMs = null; lastScheduledDirectionsDelayMs = null
        postAcceptHandler?.removeCallbacksAndMessages(null)
        cancelPetraPostAcceptCallbacks()
    }

    internal fun cancelPetraPostAcceptCallbacks() {
        currentPetraPostAcceptToken++
        isPetraPostAcceptSoundExecuted = false; isPetraPostAcceptNavigationExecuted = false
        lastScheduledPetraSoundDelayMs = null; lastScheduledPetraNavigationDelayMs = null
        petraPostAcceptHandler?.removeCallbacksAndMessages(null)
    }

    internal fun onJeenyAcceptConfirmed(orderKey: String, confirmedAtMs: Long, dispatchedAtMs: Long = confirmedAtMs) {
        enterAllSupportedWaitingMode(AcceptedTaxiProvider.JEENY, orderKey)
        val token = ++currentPostAcceptToken
        isPostAcceptSoundExecuted = false; isPostAcceptDirectionsExecuted = false
        val elapsed = maxOf(0L, confirmedAtMs - dispatchedAtMs)
        val soundRemainingMs = maxOf(0L, POST_ACCEPT_SOUND_DELAY_MS - elapsed)
        val directionsRemainingMs = maxOf(0L, POST_ACCEPT_DIRECTIONS_DELAY_MS - elapsed)
        lastScheduledSoundDelayMs = soundRemainingMs
        lastScheduledDirectionsDelayMs = directionsRemainingMs
        schedulePostAcceptSound(token, soundRemainingMs)
        schedulePostAcceptDirections(token, directionsRemainingMs)
    }

    internal fun schedulePostAcceptSound(token: Long, delayMs: Long) =
        scheduleDelayedCallback(postAcceptScheduler, false, delayMs) { executePostAcceptSound(token) }

    internal fun schedulePostAcceptDirections(token: Long, delayMs: Long) =
        scheduleDelayedCallback(postAcceptScheduler, false, delayMs) { executePostAcceptDirections(token) }

    internal fun executePostAcceptSound(token: Long) {
        if (token != currentPostAcceptToken || isPostAcceptSoundExecuted || !currentSettings.soundOnAccept) return
        isPostAcceptSoundExecuted = true
        soundPlayCount++
        runCatching { SoundHelper.playAcceptSound(runCatching { applicationContext }.getOrNull() ?: this) }
    }

    internal fun executePostAcceptDirections(
        token: Long,
        getRoot: () -> AccessibilityNodeInfo? = { freshDirectionsRootProvider?.invoke() ?: rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { directionsNodeClickPerformer?.invoke(it) ?: it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        dispatchGestureAction: (AccessibilityNodeInfo) -> Boolean = { defaultDirectionsGestureDispatch(it) }
    ): DirectionsClickResult? {
        if (token != currentPostAcceptToken || isPostAcceptDirectionsExecuted || !currentSettings.autoOpenMap) return null
        isPostAcceptDirectionsExecuted = true
        val node = findFreshDirectionsNode(getRoot, getWindows, getChildren) ?: run {
            lastDirectionsClickResult = DirectionsClickResult.FAILED
            return DirectionsClickResult.FAILED
        }
        val result = executeDirectionsClick(node, performNodeClick, getParent, dispatchGestureAction)
        lastDirectionsClickResult = result
        if (result != DirectionsClickResult.FAILED) directionsClickCount++
        return result
    }

    private fun defaultDirectionsGestureDispatch(node: AccessibilityNodeInfo): Boolean {
        val bounds = Rect()
        if (!isDirectionsTargetValidForGesture(node, bounds)) return false
        val performClick: (AccessibilityNodeInfo) -> Boolean = {
            directionsNodeClickPerformer?.invoke(it) ?: it.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        return dispatchServiceGestureWithFallback(
            gesture = createTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat(), 20L),
            target = node,
            performNodeClick = performClick,
            expectedPkg = JEENY_PACKAGE
        )
    }

    internal fun findFreshDirectionsNode(
        getRoot: () -> AccessibilityNodeInfo? = { freshDirectionsRootProvider?.invoke() ?: rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): AccessibilityNodeInfo? = acquireAuthoritativeJeenyRoots(getRoot, getWindows)
        .firstNotNullOfOrNull { searchDirectionsInTree(it, MAX_POST_ACCEPT_CONFIRMATION_NODES, getChildren) }

    internal fun searchDirectionsInTree(
        root: AccessibilityNodeInfo,
        maxNodes: Int = MAX_POST_ACCEPT_CONFIRMATION_NODES,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): AccessibilityNodeInfo? {
        if (TaxiTestIdentity.packageName(root.packageName?.toString()) != JEENY_PACKAGE) return null
        return findFirstNodeBfs(root, maxNodes, getChildren) { node ->
            TaxiTestIdentity.packageName(node.packageName?.toString()) == JEENY_PACKAGE &&
                node.isEnabled && node.isVisibleToUser &&
                (isJeenyDirectionsLabel(node.text?.toString()) || isJeenyDirectionsLabel(node.contentDescription?.toString()))
        }
    }

    internal fun findClickableDirectionsAncestor(
        target: AccessibilityNodeInfo,
        maxDepth: Int = 4,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): AccessibilityNodeInfo? = findClickableAncestor(target, null, JEENY_PACKAGE, maxDepth, requireDescendant = false, getParent = getParent)

    internal fun isDirectionsTargetValidForGesture(target: AccessibilityNodeInfo?, boundsOut: Rect? = null): Boolean {
        if (target == null || TaxiTestIdentity.packageName(target.packageName?.toString()) != JEENY_PACKAGE || !target.isEnabled || !target.isVisibleToUser) return false
        val bounds = (boundsOut ?: Rect()).also { target.getBoundsInScreen(it) }
        if (bounds.isEmpty || bounds.width() <= 0 || bounds.height() <= 0) return false
        val text = target.text?.toString()?.trim(); val desc = target.contentDescription?.toString()?.trim()
        if (!((!text.isNullOrEmpty() && isJeenyDirectionsLabel(text)) || (!desc.isNullOrEmpty() && isJeenyDirectionsLabel(desc)))) return false
        val (sw, sh) = getRealScreenBounds()
        if (!isCoordinateInsideScreen(bounds.centerX().toFloat(), bounds.centerY().toFloat(), sw, sh)) return false
        return true
    }

    internal fun executeDirectionsClick(
        target: AccessibilityNodeInfo,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        dispatchGestureAction: (AccessibilityNodeInfo) -> Boolean = { defaultDirectionsGestureDispatch(it) }
    ): DirectionsClickResult = when (
        executePostAcceptTap(target, performNodeClick, { findClickableDirectionsAncestor(it, 4, getParent) }, dispatchGestureAction)
    ) {
        PostAcceptTapOutcome.DIRECT -> DirectionsClickResult.DIRECT_CLICK
        PostAcceptTapOutcome.ANCESTOR -> DirectionsClickResult.CLICKABLE_ANCESTOR
        PostAcceptTapOutcome.GESTURE -> DirectionsClickResult.GESTURE_DISPATCHED
        PostAcceptTapOutcome.FAILED -> DirectionsClickResult.FAILED
    }

    internal enum class DirectionsClickResult { DIRECT_CLICK, CLICKABLE_ANCESTOR, GESTURE_DISPATCHED, FAILED }
    internal enum class PendingAcceptOutcome { SAME_OFFER_RETAINED, NEW_OFFER_PROCESSED, CONFIRMED, AWAITING_CONFIRMATION, NO_USABLE_ROOT_RETAINED, EXPIRED_CLEARED }

    internal fun acquireAuthoritativeJeenyRoots(
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } }
    ): List<AccessibilityNodeInfo> = acquireAuthoritativeRoots(JEENY_PACKAGE, MAX_JEENY_FALLBACK_WINDOWS, getRoot, getWindows)

    internal fun acquireFullJeenyRoot(
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } }
    ): AccessibilityNodeInfo? = acquireAuthoritativeJeenyRoots(getRoot, getWindows).firstOrNull()

    internal fun scanAuthoritativeConfirmation(
        roots: List<AccessibilityNodeInfo>,
        maxNodesPerRoot: Int = MAX_POST_ACCEPT_CONFIRMATION_NODES,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): MultiRootConfirmationResult {
        if (roots.isEmpty()) return MultiRootConfirmationResult(false, false, false, 0)
        var anyDirections = false; var allComplete = true
        for (root in roots) {
            val scan = scanPostAcceptConfirmation(root, maxNodesPerRoot, getChildren)
            if (scan.offerPresent) return MultiRootConfirmationResult(true, scan.directionsPresent, false, roots.size)
            if (scan.directionsPresent) anyDirections = true
            if (!scan.scanComplete) allComplete = false
        }
        return MultiRootConfirmationResult(false, anyDirections, allComplete, roots.size)
    }

    internal fun checkAndClearSuppressionOnOfferAbsent(
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ) {
        if (expiredJeenyAcceptFingerprint == null && activeBlockedOrderFingerprint == null) return
        val roots = acquireAuthoritativeJeenyRoots(getRoot, getWindows)
        if (roots.isEmpty()) return
        val multiScan = scanAuthoritativeConfirmation(roots, MAX_POST_ACCEPT_CONFIRMATION_NODES, getChildren)
        if (!multiScan.offerPresent && multiScan.allScansComplete) {
            expiredJeenyAcceptFingerprint = null
            activeBlockedOrderFingerprint = null
            activeBlockedConfiguredText = null
        }
    }

    internal fun handleJeenyPendingAccept(
        event: AccessibilityEvent?,
        settings: SettingsSnapshot,
        nowMs: Long,
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        dispatchGestureRetry: (AccessibilityNodeInfo) -> Boolean = { performGestureClick(it, JeenyActionType.ACCEPT) }
    ): PendingAcceptOutcome? {
        val pending = pendingJeenyAction ?: return null
        if (pending.actionType != JeenyActionType.ACCEPT) { pendingJeenyAction = null; return PendingAcceptOutcome.EXPIRED_CLEARED }
        val elapsed = nowMs - pending.dispatchedAtMs
        if (elapsed > POST_ACCEPT_CONFIRMATION_WINDOW_MS || elapsed < 0) {
            handleAcceptTimeout(pending, nowMs); return PendingAcceptOutcome.EXPIRED_CLEARED
        }
        val roots = acquireAuthoritativeJeenyRoots(getRoot, getWindows)
        if (roots.isEmpty()) return PendingAcceptOutcome.NO_USABLE_ROOT_RETAINED

        val confirmScan = scanAuthoritativeConfirmation(roots, MAX_POST_ACCEPT_CONFIRMATION_NODES, getChildren)
        if (confirmScan.offerPresent) {
            val orderScan = roots.firstNotNullOfOrNull { scanJeeny(it, settings, MAX_JEENY_VISITED_NODES, getChildren, getParent) }
            if (orderScan != null && orderScan.acceptNode != null) {
                val currentFp = buildJeenyOrderFingerprint(orderScan.order)
                if (isClearlyDifferentOrder(currentFp, pending.orderFingerprint)) {
                    pendingJeenyAction = null
                    processJeenyScanResult(orderScan, settings, nowMs)
                    return PendingAcceptOutcome.NEW_OFFER_PROCESSED
                } else if (pending.dispatchedViaNodeClick && !pending.gestureRetryDispatched && elapsed >= JEENY_ACCEPT_GESTURE_RETRY_DELAY_MS) {
                    if (dispatchGestureRetry(orderScan.acceptNode)) {
                        pendingJeenyAction = pending.copy(gestureRetryDispatched = true)
                        LastTaxiScanDiagnostics.update { it.copy(gestureClick = ClickDiagnosticResult.SUCCESS) }
                    }
                }
            }
            return PendingAcceptOutcome.SAME_OFFER_RETAINED
        }
        return if (confirmScan.directionsPresent && confirmScan.allScansComplete) {
            confirmAccept(pending, nowMs); PendingAcceptOutcome.CONFIRMED
        } else {
            PendingAcceptOutcome.AWAITING_CONFIRMATION
        }
    }

    internal fun processJeenyConfirmation(scanResult: PostAcceptScanResult, nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val pending = pendingJeenyAction ?: return false
        return when (evaluateAcceptConfirmation(pending, scanResult, nowMs)) {
            AcceptConfirmationDecision.CONFIRMED -> confirmAccept(pending, nowMs)
            AcceptConfirmationDecision.EXPIRED -> { handleAcceptTimeout(pending, nowMs); false }
            else -> false
        }
    }

    internal fun acquireAndCheckConfirmation(
        event: AccessibilityEvent?,
        nowMs: Long = SystemClock.elapsedRealtime(),
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): Boolean {
        val pending = pendingJeenyAction ?: return false
        if (pending.actionType != JeenyActionType.ACCEPT) { pendingJeenyAction = null; return false }
        val elapsed = nowMs - pending.dispatchedAtMs
        if (elapsed > POST_ACCEPT_CONFIRMATION_WINDOW_MS || elapsed < 0) { handleAcceptTimeout(pending, nowMs); return false }
        val roots = acquireAuthoritativeJeenyRoots(getRoot, getWindows)
        if (roots.isEmpty()) return false
        val multiScan = scanAuthoritativeConfirmation(roots, MAX_POST_ACCEPT_CONFIRMATION_NODES, getChildren)
        if (!multiScan.offerPresent && multiScan.directionsPresent && multiScan.allScansComplete) return confirmAccept(pending, nowMs)
        return false
    }

    internal fun onActionDispatched(actionType: JeenyActionType, order: OrderSnapshot, nowMs: Long, dispatchedViaNodeClick: Boolean = false) {
        if (actionType == JeenyActionType.ACCEPT) {
            cancelPostAcceptCallbacks()
            pendingJeenyAction = PendingJeenyAction(actionType, buildJeenyOrderFingerprint(order), nowMs, dispatchedViaNodeClick)
        }
    }

    private fun getRealScreenBounds(): Pair<Int, Int> {
        try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (wm != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bounds = wm.currentWindowMetrics.bounds
                    if (bounds.width() > 0 && bounds.height() > 0) return bounds.width() to bounds.height()
                } else {
                    @Suppress("DEPRECATION")
                    val metrics = DisplayMetrics()
                    @Suppress("DEPRECATION")
                    wm.defaultDisplay?.getRealMetrics(metrics)
                    if (metrics.widthPixels > 0 && metrics.heightPixels > 0) return metrics.widthPixels to metrics.heightPixels
                }
            }
        } catch (_: Throwable) {}
        try {
            val dm = resources?.displayMetrics
            if (dm != null && dm.widthPixels > 0 && dm.heightPixels > 0) return dm.widthPixels to dm.heightPixels
        } catch (_: Throwable) {}
        return 1080 to 2400
    }

    private fun performClickWithAncestorFallback(
        target: AccessibilityNodeInfo?,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        expectedPkg: String? = null
    ): Boolean {
        if (target == null) return false
        runCatching { target.refresh() }
        val targetReady = try { target.isVisibleToUser && target.isEnabled } catch (_: Exception) { false }
        if (targetReady && try { performNodeClick(target) } catch (_: Exception) { false }) return true
        var current: AccessibilityNodeInfo? = try { getParent(target) } catch (_: Exception) { null }
        var depth = 0
        while (current != null && depth < MAX_ORDER_ANCESTOR_DEPTH) {
            val usable = try {
                (expectedPkg == null || TaxiTestIdentity.packageName(current.packageName?.toString()) == expectedPkg) &&
                    current.isVisibleToUser && current.isEnabled && current.isClickable
            } catch (_: Exception) { false }
            if (usable && try { performNodeClick(current) } catch (_: Exception) { false }) return true
            current = try { getParent(current) } catch (_: Exception) { null }
            depth++
        }
        return false
    }

    private fun dispatchServiceGestureWithFallback(
        gesture: GestureDescription,
        target: AccessibilityNodeInfo?,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        expectedPkg: String? = null
    ): Boolean {
        val callback = if (target != null) {
            object : GestureResultCallback() {
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    runCatching {
                        target.refresh()
                        if (target.isVisibleToUser && target.isEnabled) {
                            performClickWithAncestorFallback(target, performNodeClick, getParent, expectedPkg)
                        }
                    }
                }
            }
        } else null
        return try {
            dispatchGesture(gesture, callback, null)
        } catch (_: Exception) {
            false
        }
    }

    internal fun performGestureClick(
        target: AccessibilityNodeInfo,
        actionType: JeenyActionType,
        allowStructuralCloseTarget: Boolean = false,
        dispatch: (GestureDescription) -> Boolean = defaultServiceGestureDispatcher
    ): Boolean {
        val bounds = Rect()
        if (!isTargetValidForAction(target, actionType, bounds, allowStructuralCloseTarget)) return false
        val cx = bounds.centerX().toFloat(); val cy = bounds.centerY().toFloat()
        val (sw, sh) = getRealScreenBounds()
        if (!isCoordinateInsideScreen(cx, cy, sw, sh)) return false
        val gesture = createTapGesture(cx, cy)
        return if (dispatch === defaultServiceGestureDispatcher) {
            dispatchServiceGestureWithFallback(gesture, target, expectedPkg = JEENY_PACKAGE)
        } else {
            dispatch(gesture)
        }
    }

    internal fun fastHumanTap(
        target: AccessibilityNodeInfo,
        redBox: Rect? = null,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        dispatchGestureAction: (GestureDescription) -> Boolean = defaultServiceGestureDispatcher
    ): Boolean {
        val bounds = Rect().also { target.getBoundsInScreen(it) }
        if (!bounds.isEmpty) {
            val (sw, sh) = getRealScreenBounds()
            JeenyRedBoxExtractor.computeHumanTapPoint(bounds, sw, sh, redBox)?.let { (x, y) ->
                val gesture = createTapGesture(x, y, (18..22).random().toLong())
                val dispatched = try {
                    if (dispatchGestureAction === defaultServiceGestureDispatcher) {
                        dispatchServiceGestureWithFallback(gesture, target, performNodeClick)
                    } else {
                        dispatchGestureAction(gesture)
                    }
                } catch (_: Exception) { false }
                if (dispatched) return true
            }
        }
        if (performNodeClick(target)) return true
        var current: AccessibilityNodeInfo? = target.parent; var depth = 0
        while (current != null && depth < MAX_ORDER_ANCESTOR_DEPTH) {
            if (current.isVisibleToUser && current.isEnabled && current.isClickable && performNodeClick(current)) return true
            current = current.parent; depth++
        }
        return false
    }

    internal fun executeJeenyAction(
        target: AccessibilityNodeInfo?,
        actionType: JeenyActionType,
        order: OrderSnapshot,
        orderContainer: AccessibilityNodeInfo,
        nowMs: Long = SystemClock.elapsedRealtime(),
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        dispatchGestureAction: ((AccessibilityNodeInfo, JeenyActionType) -> Boolean)? = null,
        allowStructuralCloseTarget: Boolean = false
    ): ActionDispatchResult {
        if (AllSupportedWaitingController.current.isWaiting) return ActionDispatchResult.FAILED
        val isRedBoxTapPrimary = ::jeenyCaptureBoxManager.isInitialized && jeenyCaptureBoxManager.isShowing()
        val allowCrossWindowReject = actionType == JeenyActionType.REJECT && isRedBoxTapPrimary && allowStructuralCloseTarget
        if (target == null || (!isDescendantOf(target, orderContainer, getParent) && !allowCrossWindowReject)) {
            lastJeenyAttemptOutcome = JeenyAttemptOutcome(false, false, false, failureReason = TaxiScanFailureReason.UNKNOWN)
            return ActionDispatchResult.FAILED
        }
        val bounds = Rect()
        val targetValid = isTargetValidForAction(target, actionType, bounds, allowStructuralCloseTarget)
        val boundsValid = bounds.width() > 0 && bounds.height() > 0
        if (!targetValid) {
            lastJeenyAttemptOutcome = JeenyAttemptOutcome(
                targetVisible = target.isVisibleToUser,
                targetEnabled = target.isEnabled,
                targetBoundsValid = boundsValid,
                failureReason = when {
                    !target.isVisibleToUser -> TaxiScanFailureReason.ACCEPT_TARGET_NOT_VISIBLE
                    !target.isEnabled -> TaxiScanFailureReason.ACCEPT_TARGET_DISABLED
                    !boundsValid -> TaxiScanFailureReason.ACCEPT_TARGET_INVALID_BOUNDS
                    else -> TaxiScanFailureReason.UNKNOWN
                }
            )
            return ActionDispatchResult.FAILED
        }
        val actionKey = buildJeenyActionKey(actionType, order, bounds)
        if (isDuplicateAction(actionKey, lastJeenyActionKey, nowMs, lastJeenyActionAtMs)) return ActionDispatchResult.FAILED

        fun recordSuccess(
            result: ActionDispatchResult,
            dispatchedViaNodeClick: Boolean,
            directClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED,
            ancestorClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED,
            gestureClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED
        ): ActionDispatchResult {
            lastJeenyActionKey = actionKey
            lastJeenyActionAtMs = nowMs
            onActionDispatched(actionType, order, nowMs, dispatchedViaNodeClick)
            lastJeenyAttemptOutcome = JeenyAttemptOutcome(
                targetVisible = target.isVisibleToUser,
                targetEnabled = target.isEnabled,
                targetBoundsValid = boundsValid,
                directClick = directClick,
                ancestorClick = ancestorClick,
                gestureClick = gestureClick,
                finalAction = if (actionType == JeenyActionType.ACCEPT) FinalTaxiActionDiagnostic.ACCEPT else FinalTaxiActionDiagnostic.REJECT,
                failureReason = TaxiScanFailureReason.NONE
            )
            return result
        }

        if (isRedBoxTapPrimary) {
            val redBox = if (actionType == JeenyActionType.REJECT) {
                jeenyCaptureBoxManager.currentRejectRect() ?: JeenyCaptureBoxManager.loadSavedRejectRect(this)
                    ?: jeenyCaptureBoxManager.currentCaptureRect() ?: JeenyCaptureBoxManager.loadSavedRect(this)
            } else {
                jeenyCaptureBoxManager.currentCaptureRect() ?: JeenyCaptureBoxManager.loadSavedRect(this)
            }
            val fastDispatched = fastHumanTap(target, redBox, performNodeClick) { gesture ->
                dispatchGestureAction?.invoke(target, actionType)
                    ?: dispatchServiceGestureWithFallback(gesture, target, performNodeClick, getParent, JEENY_PACKAGE)
            }
            if (fastDispatched) return recordSuccess(ActionDispatchResult.GESTURE_DISPATCHED, false, gestureClick = ClickDiagnosticResult.SUCCESS)
        }

        if (performNodeClick(target)) return recordSuccess(ActionDispatchResult.DIRECT_NODE, true, directClick = ClickDiagnosticResult.SUCCESS)

        val ancestor = findClickableAncestor(target, orderContainer, getParent)
        if (ancestor != null && performNodeClick(ancestor)) {
            return recordSuccess(ActionDispatchResult.CLICKABLE_ANCESTOR, true, directClick = ClickDiagnosticResult.FAILED, ancestorClick = ClickDiagnosticResult.SUCCESS)
        }

        val gestureSucceeded = dispatchGestureAction?.invoke(target, actionType)
            ?: performGestureClick(target, actionType, allowStructuralCloseTarget = allowStructuralCloseTarget)
        if (gestureSucceeded) {
            return recordSuccess(
                ActionDispatchResult.GESTURE_DISPATCHED,
                false,
                directClick = ClickDiagnosticResult.FAILED,
                ancestorClick = ClickDiagnosticResult.FAILED,
                gestureClick = ClickDiagnosticResult.SUCCESS
            )
        }

        lastJeenyAttemptOutcome = JeenyAttemptOutcome(
            targetVisible = target.isVisibleToUser,
            targetEnabled = target.isEnabled,
            targetBoundsValid = boundsValid,
            directClick = ClickDiagnosticResult.FAILED,
            ancestorClick = ClickDiagnosticResult.FAILED,
            gestureClick = ClickDiagnosticResult.FAILED,
            finalAction = FinalTaxiActionDiagnostic.NONE,
            failureReason = TaxiScanFailureReason.GESTURE_CLICK_FAILED
        )
        return ActionDispatchResult.FAILED
    }

    private fun enterAllSupportedWaitingMode(provider: AcceptedTaxiProvider, orderFingerprint: String) {
        val selectedTaxi = try { TaxiAppPrefs.read(applicationContext) } catch (_: Throwable) { return }
        if (selectedTaxi != TaxiApp.ALL_SUPPORTED) return
        if (AllSupportedWaitingController.enter(provider, orderFingerprint)) {
            pendingJeenyAction = null; pendingPetraAccept = null
            Log.d(ALL_SUPPORTED_WAIT_TAG, if (provider == AcceptedTaxiProvider.JEENY) "WAIT_ENTER_JEENY" else "WAIT_ENTER_PETRA")
            showAllSupportedWaitingPopup(provider)
        }
    }

    private fun showAllSupportedWaitingPopup(provider: AcceptedTaxiProvider) {
        if (!::overlayController.isInitialized) return
        val isArabic = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString("app_lang", "ar") == "ar"
        overlayController.showAllSupportedWaitingPopup(provider, isArabic) {
            Log.d(ALL_SUPPORTED_WAIT_TAG, "WAIT_CONTINUE")
            AllSupportedWaitingController.clear()
        }
    }

    internal fun isWaitingPopupShowingOrActive(): Boolean =
        AllSupportedWaitingController.current.isWaiting || (::overlayController.isInitialized && overlayController.isWaitingPopupOwned())

    internal data class PendingJeenyAction(
        val actionType: JeenyActionType, val orderFingerprint: String, val dispatchedAtMs: Long,
        val dispatchedViaNodeClick: Boolean = false, val gestureRetryDispatched: Boolean = false
    ) { val orderKey: String get() = orderFingerprint }

    internal data class PostAcceptScanResult(val offerPresent: Boolean, val directionsPresent: Boolean, val visitedCount: Int = 0, val scanComplete: Boolean = true)
    internal data class MultiRootConfirmationResult(val offerPresent: Boolean, val directionsPresent: Boolean, val allScansComplete: Boolean, val rootsInspected: Int)
    internal enum class AcceptConfirmationDecision { NO_PENDING, NOT_ACCEPT, EXPIRED, OFFER_STILL_PRESENT, CONFIRMED, AWAITING_DIRECTIONS }
    internal enum class JeenyActionType { ACCEPT, REJECT }
    internal enum class ActionDispatchResult { DIRECT_NODE, CLICKABLE_ANCESTOR, GESTURE_DISPATCHED, FAILED }
    data class BlockedLocationMatch(val configuredBlockedText: String, val matchedOrderText: String)

    internal data class JeenyScanResult(
        val order: OrderSnapshot, val blockedMatch: BlockedLocationMatch?, val acceptNode: AccessibilityNodeInfo?,
        val rejectNode: AccessibilityNodeInfo?, val orderContainer: AccessibilityNodeInfo, val packageName: String? = null,
        val paymentMethod: PaymentMethodDiagnostic = PaymentMethodDiagnostic.NOT_FOUND,
        val priceSource: PriceSourceDiagnostic = PriceSourceDiagnostic.NOT_FOUND,
        val allowStructuralCloseReject: Boolean = false, val hasCompleteLocationAnchors: Boolean = false,
        val topCardCandidates: List<String> = emptyList(), val readDurationMs: Long? = null,
        val nodeType: String? = null, val rejectScope: String? = null
    ) { val blocked: Boolean get() = blockedMatch != null }

    data class PetraScanResult(
        val order: OrderSnapshot, val blockedMatch: BlockedLocationMatch?, val acceptNode: AccessibilityNodeInfo?,
        val rejectNode: AccessibilityNodeInfo?, val orderContainer: AccessibilityNodeInfo, val scanComplete: Boolean = true,
        val semanticContainerEvidence: Boolean = false, val packageName: String? = null,
        val paymentMethod: PaymentMethodDiagnostic = PaymentMethodDiagnostic.NOT_FOUND,
        val allowStructuralCloseReject: Boolean = false, val readDurationMs: Long? = null,
        val nodeType: String? = null, val rejectScope: String? = null
    ) { val blocked: Boolean get() = blockedMatch != null }

    internal data class PendingPetraAccept(val orderFingerprint: String, val dispatchedAtMs: Long)
    internal enum class PetraPendingAcceptOutcome { CONFIRMED, EXPIRED_CLEARED, SAME_OFFER_RETAINED, NEW_OFFER_PROCESSED, NO_USABLE_ROOT_RETAINED, AWAITING_CONFIRMATION }
    internal data class PetraPostAcceptScanResult(val offerPresent: Boolean, val anchorPresent: Boolean, val visitedCount: Int, val scanComplete: Boolean)
    internal data class PetraMultiRootConfirmationResult(val offerPresent: Boolean, val anchorPresent: Boolean, val allScansComplete: Boolean, val rootsInspected: Int)
    internal enum class PetraNavigationResult { SUCCESS_DIRECT, SUCCESS_ANCESTOR, SUCCESS_GESTURE, FAILED }

    companion object {
        const val ACTION_SHOW_PROTECTION_ALERT = "com.example.ACTION_SHOW_PROTECTION_ALERT"
        const val EXTRA_PROTECTION_ISSUE_TYPE = "extra_protection_issue_type"
        private const val ALL_SUPPORTED_WAIT_TAG = "ALL_SUPPORTED_WAIT"
        private const val PREFS_NAME = "taxi_clicker_prefs"

        const val JEENY_PACKAGE = "me.com.easytaxista"
        const val JEENY_BACKGROUND_ACTIVITY = "me.com.easytaxista.ui.ride.backgroundRideOffer.RideBackgroundActivity"
        const val PETRA_PACKAGE = "com.PetraRide_Captain"

        private val SETTINGS_BATTERY_PACKAGES = setOf(
            "com.android.settings", "com.google.android.settings", "com.samsung.android.lool",
            "com.samsung.android.sm", "com.miui.securitycenter", "com.coloros.safecenter"
        )

        internal fun isRideBackgroundActivityNode(node: AccessibilityNodeInfo): Boolean =
            node.className?.toString()?.contains("RideBackgroundActivity", ignoreCase = true) == true

        internal fun prioritizeTopLayerWindows(windowsList: List<AccessibilityWindowInfo>): List<AccessibilityWindowInfo> =
            if (windowsList.size <= 1) windowsList else windowsList.asReversed().sortedByDescending { try { it.layer } catch (_: Exception) { 0 } }

        internal fun isMapCanvasOrControlNode(node: AccessibilityNodeInfo): Boolean {
            val cls = node.className?.toString()?.lowercase() ?: ""
            if (cls.contains("glsurfaceview") || cls.contains("mapview") || cls.contains("mapbox") ||
                cls.contains("gms.maps") || cls.contains("hms.maps") || cls.contains("osmdroid")
            ) return true
            val resId = node.viewIdResourceName?.lowercase() ?: ""
            return resId.isNotEmpty() && (resId.endsWith("/map") || resId.contains("map_view") ||
                resId.contains("mapview") || resId.contains("google_map") || resId.contains("mapbox"))
        }

        private val ORDER_TAKEN_BANNER_REGEX = Regex(
            "already\\s+taken|order\\s+taken|ride\\s+taken|no\\s+longer\\s+available|trip\\s+history|ride\\s+history|completed\\s+trip|تم\\s+قبول\\s+الطلب|تم\\s+أخذ\\s+الطلب|الطلب\\s+لم\\s+يعد\\s+متاح|طلب\\s+مكتمل|سجل\\s+الرحلات",
            RegexOption.IGNORE_CASE
        )
        private val PAST_TENSE_OR_NON_OFFER_LABEL_REGEX = Regex(
            "\\b(?:accepted|taken|completed|cancelled|canceled|expired)\\b|تم\\s+القبول|تم\\s+أخذ|مكتمل",
            RegexOption.IGNORE_CASE
        )

        internal fun isOrderTakenBannerText(raw: String?): Boolean =
            !raw.isNullOrBlank() && ORDER_TAKEN_BANNER_REGEX.containsMatchIn(raw.trim())

        internal fun isPastTenseOrNonOfferLabel(raw: String?): Boolean =
            !raw.isNullOrBlank() && PAST_TENSE_OR_NON_OFFER_LABEL_REGEX.containsMatchIn(raw.trim())

        const val MAX_JEENY_SOURCE_VISITED_NODES = 128
        const val MAX_JEENY_VISITED_NODES = 384
        const val MAX_JEENY_FARE_SCOPE_EXPANSIONS = 2
        const val MAX_JEENY_FALLBACK_WINDOWS = 8
        const val MAX_ORDER_ANCESTOR_DEPTH = 12
        const val MAX_LOCATION_SCOPE_ANCESTOR_DEPTH = 4
        const val MAX_CLICKABLE_ANCESTOR_DEPTH = 6
        const val PETRA_DUPLICATE_WINDOW_MS = 750L
        const val MAX_PETRA_ANCESTOR_DEPTH = 6
        const val ACTION_TYPE_ACCEPT = "ACCEPT"
        const val ACTION_TYPE_REJECT = "REJECT"
        const val JEENY_DUPLICATE_ACTION_WINDOW_MS = 750L
        const val JEENY_ACCEPT_GESTURE_RETRY_DELAY_MS = 200L
        const val POST_ACCEPT_CONFIRMATION_WINDOW_MS = 3000L
        const val POST_ACCEPT_SOUND_DELAY_MS = 2000L
        const val POST_ACCEPT_DIRECTIONS_DELAY_MS = 3000L
        const val MAX_POST_ACCEPT_CONFIRMATION_NODES = 128
        const val PETRA_POST_ACCEPT_CONFIRMATION_WINDOW_MS = 3000L
        const val PETRA_POST_ACCEPT_SOUND_DELAY_MS = 2000L
        const val PETRA_POST_ACCEPT_NAVIGATION_DELAY_MS = 3000L
        const val MAX_PETRA_POST_ACCEPT_NODES = 128
        const val MAX_PETRA_POST_ACCEPT_NAVIGATION_NODES = 128
        const val MAX_PETRA_SOURCE_VISITED_NODES = 128
        const val MAX_PETRA_VISITED_NODES = 256
        const val MAX_PETRA_FALLBACK_WINDOWS = 8
        const val MAX_PETRA_ORDER_ANCESTOR_DEPTH = 12

        const val ID_PETRA_CANCEL_TRIP_CARD = "com.PetraRide_Captain:id/cancel_trip_card"
        const val ID_PETRA_TRIP_HELP_LAYOUT = "com.PetraRide_Captain:id/trip_help_layout"
        const val ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON = "com.PetraRide_Captain:id/navigate_with_google_button"
        const val ID_PETRA_ACCEPT_REJECT_LAYOUT = "com.PetraRide_Captain:id/accept_reject_layout"
        const val ID_PETRA_ESTIMATED_TRIP_PRICE = "com.PetraRide_Captain:id/estimated_trip_price"
        const val ID_PETRA_ESTIMATED_TIME_TO_PICK_UP = "com.PetraRide_Captain:id/estimated_time_to_pick_up"
        const val ID_PETRA_LOCATION_DETAILS_CARD_VIEW = "com.PetraRide_Captain:id/location_details_card_view"
        const val ID_PETRA_PICK_UP_LOCATION_TITLE_TEXT = "com.PetraRide_Captain:id/pick_up_location_title_text"
        const val ID_PETRA_STOP_POINTS_RECYCLER = "com.PetraRide_Captain:id/stop_points_recycler"
        const val ID_PETRA_DROP_OFF_CONTENT_LAYOUT = "com.PetraRide_Captain:id/drop_off_content_layout"
        const val ID_PETRA_DROP_OFF_LOCATION_TITLE_LABEL = "com.PetraRide_Captain:id/drop_off_location_title_label"
        const val ID_PETRA_DROP_OFF_LOCATION_DESCRIPTION_LABEL = "com.PetraRide_Captain:id/drop_off_location_description_label"
        const val ID_PETRA_ACCEPT_BUTTON = "com.PetraRide_Captain:id/accept_button"
        const val ID_PETRA_REJECT_BUTTON = "com.PetraRide_Captain:id/reject_button"

        private val RELEVANT_PREF_KEYS = setOf(
            "price_condition", "is_price_enabled", "is_price_greater", "is_price_set", "time_condition", "is_time_set",
            OrderConditionsPrefs.KEY_SEPARATE_CONDITIONS_ENABLED,
            "jeeny_price_condition", "jeeny_is_price_enabled", "jeeny_is_price_greater", "jeeny_is_price_set", "jeeny_time_condition", "jeeny_is_time_set",
            "petra_price_condition", "petra_is_price_enabled", "petra_is_price_greater", "petra_is_price_set", "petra_time_condition", "petra_is_time_set",
            "sound_on_accept", RejectSettings.KEY_REJECT_NON_MATCHING_ORDERS, TaxiAppPrefs.KEY_SELECTED_TAXI_APP,
            BlockedLocationPrefs.KEY_BLOCKED_LOCATIONS, PostAcceptNavigationPrefs.KEY_ENABLED
        )

        private val MIN_WORD_REGEX = Regex("""\bmin\b""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val ARABIC_DIACRITICS_REGEX = Regex("""[\u064B-\u065F\u0670\u0640]""")
        private val WALLET_TERMS_REGEX = Regex("\\b(?:wallet|balance|credit)\\b|الرصيد|المحفظة|رصيد(?:ك)?|حساب(?:ك)?", RegexOption.IGNORE_CASE)

        private fun enqueueChildrenTopLayerFirst(
            pending: ArrayDeque<AccessibilityNodeInfo>,
            node: AccessibilityNodeInfo,
            getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)?
        ) {
            if (getChildren != null) {
                for (child in getChildren(node)) pending.add(child)
            } else {
                for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let { pending.add(it) }
            }
        }

        private inline fun visitBfs(
            root: AccessibilityNodeInfo,
            maxNodes: Int,
            noinline getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)?,
            onNode: (AccessibilityNodeInfo) -> Unit
        ): Pair<Int, Boolean> {
            val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
            var visited = 0
            while (queue.isNotEmpty() && visited < maxNodes) {
                val node = queue.removeFirst()
                visited++
                onNode(node)
                val custom = getChildren?.invoke(node)
                if (custom != null) queue.addAll(custom)
                else for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            }
            return visited to queue.isEmpty()
        }

        private inline fun findFirstNodeBfs(
            root: AccessibilityNodeInfo,
            maxNodes: Int,
            noinline getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)?,
            predicate: (AccessibilityNodeInfo) -> Boolean
        ): AccessibilityNodeInfo? {
            val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
            var visited = 0
            while (queue.isNotEmpty() && visited < maxNodes) {
                val node = queue.removeFirst()
                visited++
                if (predicate(node)) return node
                val custom = getChildren?.invoke(node)
                if (custom != null) queue.addAll(custom)
                else for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
            }
            return null
        }

        internal fun isJeenyAcceptLabel(raw: String): Boolean =
            raw.trim().lowercase().let { it == "accept offer" || it == "accept" || it == "قبول" || it == "قبول العرض" }

        internal fun isJeenyRejectLabel(raw: String): Boolean =
            raw.trim().lowercase().let { it == "reject button" || it == "reject" || it == "رفض" }

        internal fun isJeenyPriceLabel(raw: String): Boolean =
            raw.trim().lowercase().contains("estimated fare")

        internal fun isJeenyEtaLabel(raw: String): Boolean {
            val lower = raw.trim().lowercase()
            if (lower.contains("estimated fare") || lower.contains("km")) return false
            val hasMinuteUnit = lower.contains("mins") || lower.contains("minutes") || lower.contains("minute") ||
                MIN_WORD_REGEX.containsMatchIn(lower) || lower.contains("دقيقة") || lower.contains("دقائق")
            return hasMinuteUnit && parseEtaMinutes(raw) != null
        }

        internal fun normalizeLocationText(text: String?): String {
            if (text == null) return ""
            var s = text.trim().lowercase()
            if (s.isEmpty()) return ""
            s = ARABIC_DIACRITICS_REGEX.replace(s, "")
            s = s.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ٱ', 'ا')
            return WHITESPACE_REGEX.replace(s, " ").trim()
        }

        internal fun isJeenyPickupAnchor(raw: String): Boolean = raw.trim().equals("pick up icon", ignoreCase = true)

        internal fun isJeenyDestinationAnchor(raw: String): Boolean {
            val t = raw.trim()
            return t.equals("destination  icon", ignoreCase = true) || t.equals("destination icon", ignoreCase = true)
        }

        internal fun isDescendantOf(
            node: AccessibilityNodeInfo?,
            ancestor: AccessibilityNodeInfo?,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): Boolean {
            if (node == null || ancestor == null) return false
            if (node == ancestor) return true
            var current: AccessibilityNodeInfo? = getParent(node); var depth = 0
            while (current != null && depth < MAX_ORDER_ANCESTOR_DEPTH) {
                if (current == ancestor) return true
                current = getParent(current); depth++
            }
            return false
        }

        internal fun findOrderContainer(
            acceptNode: AccessibilityNodeInfo,
            etaNode: AccessibilityNodeInfo?,
            priceNode: AccessibilityNodeInfo?,
            priceRequired: Boolean,
            pickupAnchor: AccessibilityNodeInfo? = null,
            destinationAnchor: AccessibilityNodeInfo? = null,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? {
            var current: AccessibilityNodeInfo? = getParent(acceptNode); var depth = 0
            val bounds = Rect()
            while (current != null && depth < MAX_ORDER_ANCESTOR_DEPTH) {
                if (TaxiTestIdentity.packageName(current.packageName?.toString()) == JEENY_PACKAGE) {
                    current.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty) {
                        val containsAll = (etaNode == null || isDescendantOf(etaNode, current, getParent)) &&
                            (!priceRequired || (priceNode != null && isDescendantOf(priceNode, current, getParent))) &&
                            (pickupAnchor == null || isDescendantOf(pickupAnchor, current, getParent)) &&
                            (destinationAnchor == null || isDescendantOf(destinationAnchor, current, getParent))
                        val cls = current.className?.toString() ?: ""
                        val isSheet = isRideBackgroundActivityNode(current) || cls.isEmpty() ||
                            listOf("BottomSheet", "ConstraintLayout", "LinearLayout", "FrameLayout", "RelativeLayout", "ViewGroup", "View").any { cls.contains(it, ignoreCase = true) }
                        if (containsAll && (isSheet || depth >= 3)) return current
                    }
                }
                current = getParent(current); depth++
            }
            return null
        }

        internal fun isCoreOrderReady(acceptFound: Boolean, etaMinutes: Int?, priceRequired: Boolean, priceMinorUnits: Int?): Boolean =
            acceptFound && etaMinutes != null && (!priceRequired || priceMinorUnits != null)

        internal fun validateRejectCandidate(
            rejectCandidate: AccessibilityNodeInfo?,
            orderContainer: AccessibilityNodeInfo?,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? =
            if (rejectCandidate != null && orderContainer != null && isDescendantOf(rejectCandidate, orderContainer, getParent)) rejectCandidate else null

        internal fun shouldEarlyExit(
            coreReady: Boolean,
            hasBlockedLocations: Boolean,
            coreConditionsMatch: Boolean,
            rejectNonMatching: Boolean,
            rejectFound: Boolean
        ): Boolean = coreReady && !hasBlockedLocations && (coreConditionsMatch || !rejectNonMatching || rejectFound)

        internal fun findLocationScope(
            anchor: AccessibilityNodeInfo?,
            orderContainer: AccessibilityNodeInfo,
            candidateTextNodes: List<AccessibilityNodeInfo>,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? {
            if (anchor == null) return null
            var current: AccessibilityNodeInfo? = getParent(anchor); var depth = 0
            val bounds = Rect()
            while (current != null && depth < MAX_LOCATION_SCOPE_ANCESTOR_DEPTH) {
                if (TaxiTestIdentity.packageName(current.packageName?.toString()) == JEENY_PACKAGE) {
                    current.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty && isDescendantOf(current, orderContainer, getParent) &&
                        candidateTextNodes.any { it != anchor && isDescendantOf(it, current, getParent) }
                    ) return current
                }
                if (current == orderContainer) break
                current = getParent(current); depth++
            }
            return null
        }

        internal fun isNonLocationControlNode(node: AccessibilityNodeInfo): Boolean =
            listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).any { raw ->
                val t = raw.trim()
                t.isNotEmpty() && (isJeenyAcceptLabel(t) || isJeenyRejectLabel(t) || isJeenyDirectionsLabel(t) ||
                    isJeenyPriceLabel(t) || isJeenyEtaLabel(t) || isJeenyPickupAnchor(t) || isJeenyDestinationAnchor(t))
            }

        internal fun filterLocationCandidates(
            candidateTextNodes: List<AccessibilityNodeInfo>,
            orderContainer: AccessibilityNodeInfo,
            pickupScope: AccessibilityNodeInfo? = null,
            destinationScope: AccessibilityNodeInfo? = null,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): List<AccessibilityNodeInfo> {
            val nonControl = candidateTextNodes.filter { !isNonLocationControlNode(it) }
            return if (pickupScope != null || destinationScope != null) {
                nonControl.filter { (pickupScope != null && isDescendantOf(it, pickupScope, getParent)) || (destinationScope != null && isDescendantOf(it, destinationScope, getParent)) }
            } else {
                nonControl.filter { it == orderContainer || isDescendantOf(it, orderContainer, getParent) }
            }
        }

        private fun parseBlockedPairs(blockedLocations: Set<String>): List<Pair<String, String>> =
            blockedLocations.mapNotNull { raw -> normalizeLocationText(raw).takeIf { it.isNotEmpty() }?.let { raw to it } }

        private fun matchBlockedTextInNode(node: AccessibilityNodeInfo, validBlocked: List<Pair<String, String>>): BlockedLocationMatch? {
            if (validBlocked.isEmpty()) return null
            for (rawText in listOfNotNull(node.text?.toString(), node.contentDescription?.toString())) {
                if (rawText.isBlank()) continue
                val normText = normalizeLocationText(rawText)
                if (normText.isNotEmpty()) {
                    for ((rawBlocked, normBlocked) in validBlocked) {
                        if (normText.contains(normBlocked)) return BlockedLocationMatch(rawBlocked, rawText)
                    }
                }
            }
            return null
        }

        private inline fun findBlockedMatchForPackage(
            nodes: List<AccessibilityNodeInfo>,
            blockedLocations: Set<String>,
            targetPkg: String,
            nodeFilter: (AccessibilityNodeInfo) -> Boolean
        ): BlockedLocationMatch? {
            val validBlocked = parseBlockedPairs(blockedLocations)
            if (validBlocked.isEmpty()) return null
            for (node in nodes) {
                if (TaxiTestIdentity.packageName(node.packageName?.toString()) != targetPkg || !node.isVisibleToUser || !node.isEnabled) continue
                if (!nodeFilter(node)) continue
                matchBlockedTextInNode(node, validBlocked)?.let { return it }
            }
            return null
        }

        internal fun findBlockedLocationMatch(nodes: List<AccessibilityNodeInfo>, blockedLocations: Set<String>): BlockedLocationMatch? =
            findBlockedMatchForPackage(nodes, blockedLocations, JEENY_PACKAGE) { !isNonLocationControlNode(it) }

        internal fun isLocationBlocked(containerTextList: List<String>, blockedLocations: Set<String>): Boolean {
            val blocked = blockedLocations.map { normalizeLocationText(it) }.filter { it.isNotEmpty() }
            if (blocked.isEmpty()) return false
            return containerTextList.any { text ->
                val norm = normalizeLocationText(text)
                norm.isNotEmpty() && blocked.any { norm.contains(it) }
            }
        }

        internal fun convertPriceToMinorUnits(priceFloat: Float): Int? {
            if (priceFloat.isNaN() || priceFloat.isInfinite() || priceFloat < 0f) return null
            val minor = Math.round(priceFloat.toDouble() * 100.0)
            return if (minor in 0..Int.MAX_VALUE) minor.toInt() else null
        }

        private fun digitValue(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in '\u0660'..'\u0669' -> c - '\u0660'
            in '\u06F0'..'\u06F9' -> c - '\u06F0'
            else -> -1
        }

        internal fun parsePriceMinorUnits(raw: String?): Int? {
            if (raw.isNullOrEmpty()) return null
            val len = raw.length; var i = 0
            while (i < len && digitValue(raw[i]) < 0) i++
            if (i >= len) return null
            var wholePart = 0L
            while (i < len) {
                val d = digitValue(raw[i]); if (d < 0) break
                wholePart = wholePart * 10 + d
                if (wholePart > 100_000) return null
                i++
            }
            var minorPart = 0
            if (i < len && (raw[i] == '.' || raw[i] == ',' || raw[i] == '٫')) {
                i++
                var frac = 0
                while (i < len) {
                    val d = digitValue(raw[i]); if (d < 0) break
                    frac++
                    if (frac == 1) minorPart += d * 10 else if (frac == 2) minorPart += d
                    i++
                }
            }
            return (wholePart * 100 + minorPart).toInt()
        }

        internal fun parseEtaMinutes(raw: String?): Int? {
            if (raw.isNullOrEmpty()) return null
            val len = raw.length; var i = 0
            while (i < len && digitValue(raw[i]) < 0) i++
            if (i >= len) return null
            var minutes = 0
            while (i < len) {
                val d = digitValue(raw[i]); if (d < 0) break
                minutes = minutes * 10 + d
                if (minutes > 1_000) return null
                i++
            }
            return minutes
        }

        internal fun isTargetValidForAction(
            target: AccessibilityNodeInfo?,
            actionType: JeenyActionType,
            boundsOut: Rect? = null,
            allowStructuralCloseTarget: Boolean = false
        ): Boolean {
            if (target == null || TaxiTestIdentity.packageName(target.packageName?.toString()) != JEENY_PACKAGE || !target.isEnabled || !target.isVisibleToUser) return false
            val bounds = (boundsOut ?: Rect()).also { target.getBoundsInScreen(it) }
            if (bounds.isEmpty || bounds.width() <= 0 || bounds.height() <= 0) return false
            val text = target.text?.toString()?.trim(); val desc = target.contentDescription?.toString()?.trim()
            val signal = OfferSignalResolver.resolve(target.viewIdResourceName, text, desc)
            val isAccept = (!text.isNullOrEmpty() && isJeenyAcceptLabel(text)) || (!desc.isNullOrEmpty() && isJeenyAcceptLabel(desc)) || signal == OfferSignal.ACCEPT
            return when (actionType) {
                JeenyActionType.ACCEPT -> isAccept
                JeenyActionType.REJECT -> {
                    val isExplicit = (!text.isNullOrEmpty() && isJeenyRejectLabel(text)) || (!desc.isNullOrEmpty() && isJeenyRejectLabel(desc)) ||
                        signal == OfferSignal.REJECT || JeenyRejectCandidateResolver.hasExplicitCloseSignal(target)
                    isExplicit || (allowStructuralCloseTarget && !isAccept && !isInsideJeenyHeaderScope(target) && JeenyRejectCandidateResolver.isCompactUnlabeledCloseNode(target, bounds))
                }
            }
        }

        internal fun isJeenyWalletOrBalanceText(raw: String?): Boolean =
            !raw.isNullOrBlank() && WALLET_TERMS_REGEX.containsMatchIn(raw)

        internal fun isInsideJeenyHeaderScope(
            node: AccessibilityNodeInfo,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): Boolean {
            if (isJeenyWalletOrBalanceText(node.text?.toString()) || isJeenyWalletOrBalanceText(node.contentDescription?.toString())) return true
            var current: AccessibilityNodeInfo? = node; var depth = 0
            while (current != null && depth <= MAX_ORDER_ANCESTOR_DEPTH) {
                val suffix = OfferSignalResolver.resourceSuffix(current.viewIdResourceName)
                if (suffix == "cl_header_bar_view_compose" || suffix == "header_bar" || suffix == "wallet_container") return true
                current = getParent(current); depth++
            }
            return false
        }

        internal fun findClickableAncestor(
            target: AccessibilityNodeInfo,
            orderContainer: AccessibilityNodeInfo?,
            expectedPkg: String,
            maxDepth: Int,
            requireBounds: Boolean = true,
            requireDescendant: Boolean = true,
            stopOnPkgMismatch: Boolean = false,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? {
            var current: AccessibilityNodeInfo? = getParent(target); var depth = 0
            val bounds = Rect()
            while (current != null && depth < maxDepth) {
                if (orderContainer != null && current == orderContainer) break
                if (requireDescendant && orderContainer != null && !isDescendantOf(current, orderContainer, getParent)) break
                val matchesPkg = TaxiTestIdentity.packageName(current.packageName?.toString()) == expectedPkg
                if (stopOnPkgMismatch && !matchesPkg) break
                if (matchesPkg && current.isEnabled && current.isVisibleToUser && current.isClickable) {
                    if (!requireBounds) return current
                    current.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0) return current
                }
                current = getParent(current); depth++
            }
            return null
        }

        internal fun findClickableAncestor(
            target: AccessibilityNodeInfo,
            orderContainer: AccessibilityNodeInfo,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? = findClickableAncestor(target, orderContainer, JEENY_PACKAGE, MAX_CLICKABLE_ANCESTOR_DEPTH, requireBounds = true, requireDescendant = true, stopOnPkgMismatch = false, getParent = getParent)

        internal fun findClickablePetraAncestor(
            target: AccessibilityNodeInfo,
            orderContainer: AccessibilityNodeInfo?,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? = findClickableAncestor(target, orderContainer, PETRA_PACKAGE, MAX_PETRA_ANCESTOR_DEPTH, requireBounds = true, requireDescendant = true, stopOnPkgMismatch = true, getParent = getParent)

        internal fun createTapGesture(centerX: Float, centerY: Float, durationMs: Long = 20L): GestureDescription {
            val path = Path().apply { moveTo(centerX, centerY) }
            return GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs)).build()
        }

        internal fun isCoordinateInsideScreen(x: Float, y: Float, screenWidth: Int, screenHeight: Int): Boolean =
            x >= 0 && x <= screenWidth && y >= 0 && y <= screenHeight

        internal fun buildJeenyActionKey(actionType: JeenyActionType, order: OrderSnapshot, bounds: Rect): String =
            "$actionType|${order.provider}|${order.priceMinorUnits}|${order.etaMinutes}|${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"

        internal fun buildJeenyOrderFingerprint(order: OrderSnapshot): String =
            "${order.provider}|${order.priceMinorUnits}|${order.etaMinutes}"

        val PETRA_LOCATION_IDS = setOf(
            ID_PETRA_PICK_UP_LOCATION_TITLE_TEXT, ID_PETRA_STOP_POINTS_RECYCLER, ID_PETRA_DROP_OFF_CONTENT_LAYOUT,
            ID_PETRA_DROP_OFF_LOCATION_TITLE_LABEL, ID_PETRA_DROP_OFF_LOCATION_DESCRIPTION_LABEL
        )
        val PETRA_LOCATION_CONTAINER_IDS = setOf(ID_PETRA_LOCATION_DETAILS_CARD_VIEW, ID_PETRA_STOP_POINTS_RECYCLER, ID_PETRA_DROP_OFF_CONTENT_LAYOUT)

        internal fun isPetraAcceptNode(node: AccessibilityNodeInfo): Boolean {
            if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE || !node.isEnabled || !node.isVisibleToUser) return false
            val text = node.text?.toString()?.trim(); val desc = node.contentDescription?.toString()?.trim()
            if (isPastTenseOrNonOfferLabel(text) || isPastTenseOrNonOfferLabel(desc) || isOrderTakenBannerText(text) || isOrderTakenBannerText(desc)) return false
            if (TaxiTestIdentity.resourceId(node.viewIdResourceName) == ID_PETRA_ACCEPT_BUTTON) return true
            return isPetraAcceptLabel(text) || isPetraAcceptLabel(desc) || OfferSignalResolver.resolve(node.viewIdResourceName, text, desc) == OfferSignal.ACCEPT
        }

        internal fun isPetraAcceptLabel(raw: String?): Boolean =
            raw?.trim()?.lowercase()?.let { it == "accept" || it == "قبول" } == true

        internal fun isPetraRejectNode(node: AccessibilityNodeInfo): Boolean {
            if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE || !node.isEnabled || !node.isVisibleToUser) return false
            if (TaxiTestIdentity.resourceId(node.viewIdResourceName) == ID_PETRA_REJECT_BUTTON) return true
            val text = node.text?.toString()?.trim(); val desc = node.contentDescription?.toString()?.trim()
            return isPetraRejectLabel(text) || isPetraRejectLabel(desc) || OfferSignalResolver.resolve(node.viewIdResourceName, text, desc) == OfferSignal.REJECT
        }

        internal fun isPetraRejectLabel(raw: String?): Boolean =
            raw?.trim()?.lowercase()?.let { it == "reject" || it == "رفض" } == true

        internal fun isPetraOrderContainerNode(node: AccessibilityNodeInfo): Boolean =
            TaxiTestIdentity.packageName(node.packageName?.toString()) == PETRA_PACKAGE &&
                (TaxiTestIdentity.resourceId(node.viewIdResourceName) == ID_PETRA_ACCEPT_REJECT_LAYOUT ||
                    OfferSignalResolver.resolve(node.viewIdResourceName, node.text?.toString(), node.contentDescription?.toString()) == OfferSignal.ORDER_CONTAINER)

        internal fun isPetraLocationScopeNode(
            node: AccessibilityNodeInfo,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): Boolean {
            if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE) return false
            val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
            if (id == ID_PETRA_ACCEPT_BUTTON || id == ID_PETRA_REJECT_BUTTON || id == ID_PETRA_ESTIMATED_TRIP_PRICE ||
                id == ID_PETRA_ESTIMATED_TIME_TO_PICK_UP || isPetraAcceptNode(node) || isPetraRejectNode(node)
            ) return false
            if (id in PETRA_LOCATION_IDS) return true
            var current = getParent(node); var depth = 0
            while (current != null && depth < 6) {
                if (TaxiTestIdentity.resourceId(current.viewIdResourceName) in PETRA_LOCATION_CONTAINER_IDS) return true
                current = getParent(current); depth++
            }
            return false
        }

        internal fun findPetraBlockedLocationMatch(
            nodes: List<AccessibilityNodeInfo>,
            blockedLocations: Set<String>,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): BlockedLocationMatch? = findBlockedMatchForPackage(nodes, blockedLocations, PETRA_PACKAGE) { isPetraLocationScopeNode(it, getParent) }

        internal fun findPetraOrderContainer(
            source: AccessibilityNodeInfo,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? {
            if (TaxiTestIdentity.packageName(source.packageName?.toString()) != PETRA_PACKAGE) return null
            if (isPetraOrderContainerNode(source)) return source
            var current = getParent(source); var depth = 0
            while (current != null && depth < MAX_PETRA_ORDER_ANCESTOR_DEPTH) {
                if (isPetraOrderContainerNode(current)) return current
                current = getParent(current); depth++
            }
            return null
        }

        internal fun findSharedPetraOrderContainer(
            acceptNode: AccessibilityNodeInfo,
            evidenceNode: AccessibilityNodeInfo,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? {
            if (TaxiTestIdentity.packageName(acceptNode.packageName?.toString()) != PETRA_PACKAGE ||
                TaxiTestIdentity.packageName(evidenceNode.packageName?.toString()) != PETRA_PACKAGE
            ) return null
            var current: AccessibilityNodeInfo? = acceptNode; var depth = 0
            while (current != null && depth <= MAX_PETRA_ORDER_ANCESTOR_DEPTH) {
                if (TaxiTestIdentity.packageName(current.packageName?.toString()) != PETRA_PACKAGE) return null
                if (isDescendantOf(evidenceNode, current, getParent)) return current
                current = getParent(current); depth++
            }
            return null
        }

        internal fun isPetraSourceResultSufficient(result: PetraScanResult, settings: SettingsSnapshot): Boolean {
            if (result.blocked) return true
            if (settings.blockedLocations.any { it.isNotBlank() } && !result.scanComplete) return false
            return OrderMatcher.matches(result.order, settings) || !settings.rejectNonMatching || result.rejectNode != null
        }

        internal fun buildPetraOrderFingerprint(order: OrderSnapshot): String =
            "PETRA|${order.priceMinorUnits?.toString() ?: "null"}|${order.etaMinutes?.toString() ?: "null"}|${order.pickupText?.let(::normalizeLocationText) ?: "null"}|${order.destinationText?.let(::normalizeLocationText) ?: "null"}"

        internal fun buildPetraActionKey(actionType: String, order: OrderSnapshot, targetNode: AccessibilityNodeInfo): String {
            val rect = Rect().also { targetNode.getBoundsInScreen(it) }
            return "$actionType|${buildPetraOrderFingerprint(order)}|${rect.left},${rect.top},${rect.right},${rect.bottom}"
        }

        internal fun isClearlyDifferentOrder(fingerprintA: String?, fingerprintB: String?): Boolean {
            if (fingerprintA == null || fingerprintB == null) return false
            val partsA = fingerprintA.split('|'); val partsB = fingerprintB.split('|')
            if (partsA.size < 3 || partsB.size < 3) return fingerprintA != fingerprintB
            if (partsA[0] != partsB[0]) return true
            val priceA = partsA[1].toIntOrNull(); val priceB = partsB[1].toIntOrNull()
            val etaA = partsA[2].toIntOrNull(); val etaB = partsB[2].toIntOrNull()
            return (priceA != null && priceB != null && priceA != priceB) || (etaA != null && etaB != null && etaA != etaB)
        }

        internal fun isSameOrAmbiguousOrder(fingerprintA: String?, fingerprintB: String?): Boolean =
            fingerprintA != null && fingerprintB != null && !isClearlyDifferentOrder(fingerprintA, fingerprintB)

        internal fun isDuplicateAction(
            currentKey: String,
            lastKey: String?,
            nowMs: Long,
            lastAtMs: Long,
            windowMs: Long = JEENY_DUPLICATE_ACTION_WINDOW_MS
        ): Boolean = lastKey != null && currentKey == lastKey && (nowMs - lastAtMs) < windowMs

        internal fun isJeenyDirectionsLabel(raw: String?): Boolean =
            raw?.trim()?.lowercase()?.let { it == "directions" || it == "عرض الاتجاهات" } == true

        internal fun scanPostAcceptConfirmation(
            root: AccessibilityNodeInfo,
            maxNodes: Int = MAX_POST_ACCEPT_CONFIRMATION_NODES,
            getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
        ): PostAcceptScanResult {
            if (TaxiTestIdentity.packageName(root.packageName?.toString()) != JEENY_PACKAGE) {
                return PostAcceptScanResult(offerPresent = false, directionsPresent = false, visitedCount = 0, scanComplete = true)
            }
            var offerPresent = false; var directionsPresent = false
            val (visited, complete) = visitBfs(root, maxNodes, getChildren) { node ->
                if (TaxiTestIdentity.packageName(node.packageName?.toString()) == JEENY_PACKAGE) {
                    val text = node.text?.toString(); val desc = node.contentDescription?.toString()
                    if (!offerPresent && ((text != null && (isJeenyAcceptLabel(text) || isJeenyRejectLabel(text))) ||
                            (desc != null && (isJeenyAcceptLabel(desc) || isJeenyRejectLabel(desc))))
                    ) offerPresent = true
                    if (!directionsPresent && node.isVisibleToUser && node.isEnabled && (isJeenyDirectionsLabel(text) || isJeenyDirectionsLabel(desc))) {
                        directionsPresent = true
                    }
                }
            }
            return PostAcceptScanResult(offerPresent, directionsPresent, visited, complete)
        }

        internal fun evaluateAcceptConfirmation(
            pending: PendingJeenyAction?,
            scanResult: PostAcceptScanResult,
            nowMs: Long,
            windowMs: Long = POST_ACCEPT_CONFIRMATION_WINDOW_MS
        ): AcceptConfirmationDecision {
            if (pending == null) return AcceptConfirmationDecision.NO_PENDING
            if (pending.actionType != JeenyActionType.ACCEPT) return AcceptConfirmationDecision.NOT_ACCEPT
            val elapsed = nowMs - pending.dispatchedAtMs
            if (elapsed > windowMs || elapsed < 0) return AcceptConfirmationDecision.EXPIRED
            if (scanResult.offerPresent) return AcceptConfirmationDecision.OFFER_STILL_PRESENT
            if (scanResult.directionsPresent && scanResult.scanComplete) return AcceptConfirmationDecision.CONFIRMED
            return AcceptConfirmationDecision.AWAITING_DIRECTIONS
        }

        const val ACTION_START_OVERLAY = "com.example.action.START_OVERLAY"
        const val ACTION_SHOW_RED_BOX = "com.example.action.SHOW_RED_BOX"
        const val ACTION_LOCK_AND_START_OVERLAY = "com.example.action.LOCK_AND_START_OVERLAY"
        const val ACTION_STOP_OVERLAY = "com.example.action.STOP_OVERLAY"
        const val ACTION_CLEAN_PIPELINE = "com.example.action.CLEAN_PIPELINE"

        var isServiceRunning: Boolean = false
            internal set
        val isRedBoxAdjustingFlow = MutableStateFlow(false)
        val isOverlayActiveFlow = MutableStateFlow(false)
        var isOverlayActive: Boolean
            get() = isOverlayActiveFlow.value
            private set(value) { isOverlayActiveFlow.value = value }
    }
}

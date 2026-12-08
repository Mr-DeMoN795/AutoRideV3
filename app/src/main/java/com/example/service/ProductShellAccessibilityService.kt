package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.OrderMatcher
import com.example.automation.OrderSnapshot
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.Provider
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import com.example.location.BlockedLocationPrefs
import com.example.overlay.OverlayController
import com.example.petra.PetraOrderParser
import com.example.settings.RejectSettings
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.ArrayDeque

/**
 * Accessibility service hosting the permissions screen, floating bubble, and minimal V3 Jeeny bounded semantic scan.
 */
class ProductShellAccessibilityService : AccessibilityService() {
    private lateinit var overlayController: OverlayController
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
        if (soundOnAccept) {
            SoundHelper.preload(context)
        }
    }

    internal fun handleSoundPreferenceChanged(
        context: Context,
        previousSound: Boolean,
        currentSound: Boolean
    ) {
        if (!previousSound && currentSound) {
            SoundHelper.preload(context)
        } else if (previousSound && !currentSound) {
            SoundHelper.stopAcceptSound()
        }
    }

    internal fun handleSoundOnServiceDestroyed() {
        SoundHelper.release()
    }

    internal fun clearAllTransientState() {
        pendingJeenyAction = null
        expiredJeenyAcceptFingerprint = null
        activeBlockedOrderFingerprint = null
        activeBlockedConfiguredText = null
        lastJeenyActionKey = null
        lastJeenyActionAtMs = 0L
        lastPetraActionKey = null
        lastPetraActionAtMs = 0L
        pendingPetraAccept = null
        cancelPostAcceptCallbacks()
    }

    override fun onCreate() {
        super.onCreate()
        overlayController = OverlayController(this, ::fullStopAutoRide) { attached ->
            isOverlayActive = attached
        }
        automationPrefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        currentSettings = buildSettingsSnapshot()
        automationPrefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
        handleSoundOnServiceCreated(applicationContext, currentSettings.soundOnAccept)
    }

    public override fun onServiceConnected() {
        super.onServiceConnected()
        clearAllTransientState()
        isServiceRunning = true
        try {
            ServiceHealth.recordServiceConnected(SystemClock.elapsedRealtime())
        } catch (_: Throwable) {
            // Fail-open
        }
        val waitingState = AllSupportedWaitingController.current
        if (waitingState.isWaiting && waitingState.acceptedProvider != null) {
            showAllSupportedWaitingPopup(waitingState.acceptedProvider)
            Log.d(ALL_SUPPORTED_WAIT_TAG, "WAIT_RESTORED_AFTER_SERVICE_CONNECT")
        }
        try {
            serviceInfo = serviceInfo?.apply {
                eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                        AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                notificationTimeout = 0L
            }
        } catch (_: Throwable) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_OVERLAY -> showOverlay()
            ACTION_STOP_OVERLAY -> fullStopAutoRide()
            ACTION_CLEAN_PIPELINE -> cleanPipelineAndReset()
        }
        return START_NOT_STICKY
    }

    internal fun inspectHuaweiAppLaunchEvent(event: AccessibilityEvent?) {
        try {
            val root = rootInActiveWindow ?: event?.source ?: return
            var autoChecked = false
            var autoFound = false
            var autoLaunchChecked = false
            var secondaryLaunchChecked = false
            var backgroundLaunchChecked = false

            fun visit(node: AccessibilityNodeInfo?) {
                if (node == null) return
                val text = node.text?.toString() ?: ""
                val desc = node.contentDescription?.toString() ?: ""
                val combined = "$text $desc".lowercase()

                if (combined.contains("إدارة تلقائية") || combined.contains("manage automatically")) {
                    autoFound = true
                    if (node.isCheckable && node.isChecked) autoChecked = true
                }
                if (combined.contains("التشغيل التلقائي") || combined.contains("auto-launch") || combined.contains("auto launch")) {
                    if (node.isCheckable && node.isChecked) autoLaunchChecked = true
                }
                if (combined.contains("التشغيل الثانوي") || combined.contains("secondary launch")) {
                    if (node.isCheckable && node.isChecked) secondaryLaunchChecked = true
                }
                if (combined.contains("التشغيل في الخلفية") || combined.contains("run in background")) {
                    if (node.isCheckable && node.isChecked) backgroundLaunchChecked = true
                }

                if (node.isCheckable) {
                    val p = node.parent
                    val parentText = "${p?.text} ${p?.contentDescription}".lowercase()
                    if (parentText.contains("إدارة تلقائية") || parentText.contains("manage automatically")) {
                        autoFound = true
                        if (node.isChecked) autoChecked = true
                    }
                    if (parentText.contains("التشغيل التلقائي") || parentText.contains("auto-launch")) {
                        if (node.isChecked) autoLaunchChecked = true
                    }
                    if (parentText.contains("التشغيل الثانوي") || parentText.contains("secondary launch")) {
                        if (node.isChecked) secondaryLaunchChecked = true
                    }
                    if (parentText.contains("التشغيل في الخلفية") || parentText.contains("run in background")) {
                        if (node.isChecked) backgroundLaunchChecked = true
                    }
                }

                for (i in 0 until node.childCount) {
                    visit(node.getChild(i))
                }
            }

            visit(root)

            // When auto is OFF and manual switches are ON (or at least background launch is verified)
            if (autoFound && !autoChecked && (backgroundLaunchChecked || autoLaunchChecked || secondaryLaunchChecked)) {
                DeviceProtectionHelper.setBrandProtectionConfigured(applicationContext, true)
                Log.d("ProductShellService", "Huawei/Honor manual launch verified via accessibility inspection")
            }
        } catch (_: Throwable) {
            // Fail-open
        }
    }

    internal fun handleSettingsBatteryEvent(event: AccessibilityEvent?) {
        try {
            if (!DeviceProtectionHelper.isBatteryAutoSelectArmed()) return

            val root = rootInActiveWindow ?: event?.source ?: return

            // 1. Check for system dialog asking "Let app always run in background?" and click Allow
            checkAndClickBatteryDialog(root)

            // 2. Check for "Unrestricted" / "غير مقيد" radio option on App Battery Usage screen
            checkAndSelectUnrestrictedOption(root)
        } catch (_: Throwable) {
            // Fail-open
        }
    }

    private fun checkAndClickBatteryDialog(root: AccessibilityNodeInfo): Boolean {
        var allowButton: AccessibilityNodeInfo? = null
        var isBatteryDialog = false

        fun search(node: AccessibilityNodeInfo?) {
            if (node == null || allowButton != null) return
            val text = (node.text?.toString() ?: "").trim()
            val desc = (node.contentDescription?.toString() ?: "").trim()
            val combined = "$text $desc".lowercase()

            if (combined.contains("always run in background") ||
                combined.contains("run in background") ||
                combined.contains("battery") ||
                combined.contains("الخلفية") ||
                combined.contains("بطارية") ||
                combined.contains("توفير الطاقة")
            ) {
                isBatteryDialog = true
            }

            val tLower = text.lowercase()
            if (tLower == "allow" || tLower == "سماح" || tLower == "السماح") {
                allowButton = node
            }

            for (i in 0 until node.childCount) {
                search(node.getChild(i))
            }
        }

        search(root)

        val target = allowButton
        if (target != null && isBatteryDialog) {
            val clicked = if (target.isClickable) {
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } else {
                target.parent?.takeIf { it.isClickable }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
            }
            if (clicked) {
                Log.d("ProductShellService", "Battery dialog 'Allow' clicked automatically")
                return true
            }
        }
        return false
    }

    private fun checkAndSelectUnrestrictedOption(root: AccessibilityNodeInfo): Boolean {
        var unrestrictedNode: AccessibilityNodeInfo? = null
        var isAlreadySelected = false

        fun search(node: AccessibilityNodeInfo?) {
            if (node == null || unrestrictedNode != null) return
            val text = (node.text?.toString() ?: "").trim()
            val desc = (node.contentDescription?.toString() ?: "").trim()
            val textLower = text.lowercase()
            val descLower = desc.lowercase()

            val isUnrestrictedText = (textLower.contains("unrestricted") ||
                    textLower.contains("غير مقيد") ||
                    textLower.contains("غير مقيّد") ||
                    textLower.contains("بدون قيود") ||
                    textLower.contains("بلا قيود") ||
                    descLower.contains("unrestricted") ||
                    descLower.contains("غير مقيد") ||
                    descLower.contains("غير مقيّد") ||
                    descLower.contains("بدون قيود") ||
                    descLower.contains("بلا قيود")) &&
                    !textLower.startsWith("restricted") &&
                    !descLower.startsWith("restricted")

            if (isUnrestrictedText) {
                unrestrictedNode = node
                if (node.isChecked) {
                    isAlreadySelected = true
                } else {
                    val p = node.parent
                    if (p != null) {
                        if (p.isChecked) {
                            isAlreadySelected = true
                        } else {
                            for (i in 0 until p.childCount) {
                                val sibling = p.getChild(i)
                                if (sibling != null && sibling.isChecked) {
                                    isAlreadySelected = true
                                    break
                                }
                            }
                        }
                    }
                }
                return
            }

            for (i in 0 until node.childCount) {
                search(node.getChild(i))
            }
        }

        search(root)

        val node = unrestrictedNode ?: return false

        if (isAlreadySelected) {
            DeviceProtectionHelper.disarmBatteryAutoSelect()
            return true
        }

        var clicked = false

        // 1. Sibling or child RadioButton
        val parent = node.parent
        if (parent != null) {
            for (i in 0 until parent.childCount) {
                val child = parent.getChild(i) ?: continue
                if (child.isCheckable || child.className == "android.widget.RadioButton") {
                    if (child.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        clicked = true
                        break
                    }
                }
            }
        }

        // 2. Directly on the node
        if (!clicked && node.isClickable) {
            clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        // 3. Clickable parent
        if (!clicked) {
            var curr: AccessibilityNodeInfo? = node.parent
            var depth = 0
            while (curr != null && depth < 3) {
                if (curr.isClickable) {
                    clicked = curr.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    break
                }
                curr = curr.parent
                depth++
            }
        }

        if (clicked) {
            DeviceProtectionHelper.disarmBatteryAutoSelect()
            Log.d("ProductShellService", "Unrestricted battery mode clicked successfully")

            val isArabic = try {
                val prefs = applicationContext.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
                val defaultLang = if ((applicationContext.resources.configuration.locales.get(0)?.language ?: java.util.Locale.getDefault().language).startsWith("ar")) "ar" else "en"
                (prefs.getString("app_lang", defaultLang) ?: defaultLang) == "ar"
            } catch (_: Throwable) { false }

            val msg = if (isArabic) {
                "✓ تم تفعيل وضع البطارية (غير مقيد) لـ Auto Ride بنجاح"
            } else {
                "✓ 'Unrestricted' battery mode enabled for Auto Ride"
            }

            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    android.widget.Toast.makeText(applicationContext, msg, android.widget.Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {}
            }

            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                try {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                } catch (_: Throwable) {}
            }, 800L)

            return true
        }

        return false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            val nowMs = SystemClock.elapsedRealtime()
            try {
                ServiceHealth.recordAccessibilityEvent(nowMs)
            } catch (_: Throwable) {
                // Fail-open
            }

            val rawPackage = event?.packageName?.toString()
            if (rawPackage == "com.huawei.systemmanager" || rawPackage == "com.hihonor.systemmanager") {
                inspectHuaweiAppLaunchEvent(event)
                return
            }
            if (rawPackage == "com.android.settings" || rawPackage == "com.google.android.settings" ||
                rawPackage == "com.samsung.android.lool" || rawPackage == "com.samsung.android.sm" ||
                rawPackage == "com.miui.securitycenter" || rawPackage == "com.coloros.safecenter") {
                handleSettingsBatteryEvent(event)
                return
            }
            val provider = TaxiTestIdentity.resolveProvider(rawPackage) ?: return

            try {
                ServiceHealth.recordRelevantTaxiEvent(nowMs)
            } catch (_: Throwable) {
                // Fail-open
            }
            if (AllSupportedWaitingController.current.isWaiting) return
            if (!isOverlayActive) return

            val settings = currentSettings

            when (provider) {
                TaxiProviderIdentity.JEENY -> {
                    if (settings.providerMode == ProviderMode.PETRA) return
                    val jeenySettings = resolveProviderSettings(settings, Provider.JEENY)
                    handleJeenyEventCycle(event, jeenySettings, nowMs)
                }

                TaxiProviderIdentity.PETRA -> {
                    if (settings.providerMode == ProviderMode.JEENY) return
                    val petraSettings = resolveProviderSettings(settings, Provider.PETRA)
                    handlePetraEventCycle(event, petraSettings, nowMs)
                }
            }
        } catch (t: Throwable) {
            Log.e("AutoRideService", "Unhandled exception in onAccessibilityEvent caught to prevent service unbind/crash", t)
        }
    }

    internal fun handleJeenyEventCycle(
        event: AccessibilityEvent?,
        settings: SettingsSnapshot,
        nowMs: Long = SystemClock.elapsedRealtime(),
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        getSource: () -> AccessibilityNodeInfo? = { event?.source }
    ): Boolean {
        if (AllSupportedWaitingController.current.isWaiting) return false
        if (pendingJeenyAction != null) {
            handleJeenyPendingAccept(event, settings, nowMs, getRoot, getWindows, getChildren, getParent)
            return false
        }

        checkAndClearSuppressionOnOfferAbsent(getRoot, getWindows, getChildren)

        val result = acquireAndScanJeeny(event, settings, getRoot, getWindows, getChildren, getParent, getSource)
        if (result == null) {
            return false
        }

        processJeenyScanResult(result, settings, nowMs)
        return true
    }

    internal fun handlePetraEventCycle(
        event: AccessibilityEvent?,
        settings: SettingsSnapshot,
        nowMs: Long = SystemClock.elapsedRealtime(),
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        getSource: () -> AccessibilityNodeInfo? = { event?.source },
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        dispatchGestureAction: (GestureDescription) -> Boolean = { gesture -> dispatchGesture(gesture, null, null) }
    ): PetraScanResult? {
        if (AllSupportedWaitingController.current.isWaiting) return null
        if (pendingPetraAccept != null) {
            handlePetraPendingAccept(
                event = event,
                settings = settings,
                nowMs = nowMs,
                getRoot = getRoot,
                getWindows = getWindows,
                getChildren = getChildren,
                getParent = getParent,
                performNodeClick = performNodeClick,
                dispatchGestureAction = dispatchGestureAction
            )
            return null
        }

        val result = acquireAndScanPetra(
            event = event,
            settings = settings,
            getRoot = getRoot,
            getWindows = getWindows,
            getChildren = getChildren,
            getParent = getParent,
            getSource = getSource
        ) ?: return null

        return processPetraScanResult(
            result = result,
            settings = settings,
            nowMs = nowMs,
            performNodeClick = performNodeClick,
            getParent = getParent,
            getRoot = getRoot,
            getWindows = getWindows,
            getChildren = getChildren,
            dispatchGestureAction = dispatchGestureAction
        )
    }

    internal fun processPetraScanResult(
        result: PetraScanResult,
        settings: SettingsSnapshot,
        nowMs: Long = SystemClock.elapsedRealtime(),
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        dispatchGestureAction: (GestureDescription) -> Boolean = { gesture -> dispatchGesture(gesture, null, null) }
    ): PetraScanResult {
        if (AllSupportedWaitingController.current.isWaiting) return result
        LastTaxiScanDiagnostics.record(
            TaxiScanDiagnosticFactory.fromOrder(
                provider = TaxiDiagnosticProvider.PETRA,
                packageName = result.packageName,
                order = result.order,
                settings = settings,
                acceptFound = result.acceptNode != null,
                rejectFound = result.rejectNode != null,
                containerFound = true,
                blocked = result.blocked,
                paymentMethod = result.paymentMethod
            )
        )
        if (result.blocked) {
            return result
        }

        if (!OrderMatcher.canEvaluate(result.order, settings)) {
            return result
        }

        if (OrderMatcher.matches(result.order, settings)) {
            attemptPetraAccept(
                result = result,
                performNodeClick = performNodeClick,
                getParent = getParent,
                nowMs = nowMs,
                settings = settings,
                getRoot = getRoot,
                getWindows = getWindows,
                getChildren = getChildren,
                dispatchGestureAction = dispatchGestureAction
            )
        } else if (settings.rejectNonMatching && result.rejectNode != null) {
            attemptPetraReject(
                result = result,
                performNodeClick = performNodeClick,
                getParent = getParent,
                nowMs = nowMs,
                settings = settings,
                getRoot = getRoot,
                getWindows = getWindows,
                getChildren = getChildren,
                dispatchGestureAction = dispatchGestureAction
            )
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
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        dispatchGestureAction: (GestureDescription) -> Boolean = { gesture -> dispatchGesture(gesture, null, null) }
    ): Boolean {
        if (AllSupportedWaitingController.current.isWaiting) return false
        val target = result.acceptNode ?: return false
        val initialBounds = Rect().also { target.getBoundsInScreen(it) }
        LastTaxiScanDiagnostics.update {
            it.copy(
                targetVisible = target.isVisibleToUser,
                targetEnabled = target.isEnabled,
                targetBoundsValid = initialBounds.width() > 0 && initialBounds.height() > 0,
                failureReason = when {
                    !target.isVisibleToUser -> TaxiScanFailureReason.ACCEPT_TARGET_NOT_VISIBLE
                    !target.isEnabled -> TaxiScanFailureReason.ACCEPT_TARGET_DISABLED
                    initialBounds.width() <= 0 || initialBounds.height() <= 0 -> TaxiScanFailureReason.ACCEPT_TARGET_INVALID_BOUNDS
                    else -> it.failureReason
                }
            )
        }
        if (result.order.provider != Provider.PETRA) return false
        if (TaxiTestIdentity.packageName(target.packageName?.toString()) != PETRA_PACKAGE) return false
        if (!target.isVisibleToUser) return false
        if (!target.isEnabled) return false
        if (!isPetraAcceptNode(target)) return false
        val container = result.orderContainer
        if (TaxiTestIdentity.packageName(container.packageName?.toString()) != PETRA_PACKAGE) return false
        if (!isPetraOrderContainerNode(container) && !result.semanticContainerEvidence) return false
        if (!isDescendantOf(target, container, getParent) && !result.semanticContainerEvidence) return false

        val actionKey = buildPetraActionKey(ACTION_TYPE_ACCEPT, result.order, target)
        if (actionKey == lastPetraActionKey && (nowMs - lastPetraActionAtMs) in 0 until PETRA_DUPLICATE_WINDOW_MS) {
            return false
        }

        if (performNodeClick(target)) {
            if (!target.isClickable) {
                findClickablePetraAncestor(target, container, getParent)?.let { clickableAncestor ->
                    performNodeClick(clickableAncestor)
                }
            }
            if (initialBounds.width() > 0 && initialBounds.height() > 0) {
                try {
                    val gesture = createTapGesture(
                        initialBounds.centerX().toFloat(),
                        initialBounds.centerY().toFloat(),
                        50L
                    )
                    dispatchGestureAction(gesture)
                } catch (_: Exception) {}
            }
            lastPetraActionKey = actionKey
            lastPetraActionAtMs = nowMs
            pendingPetraAccept = PendingPetraAccept(buildPetraOrderFingerprint(result.order), nowMs)
            LastTaxiScanDiagnostics.update {
                it.copy(
                    directClick = ClickDiagnosticResult.SUCCESS,
                    finalAction = FinalTaxiActionDiagnostic.ACCEPT,
                    failureReason = TaxiScanFailureReason.NONE
                )
            }
            return true
        }
        LastTaxiScanDiagnostics.update { it.copy(directClick = ClickDiagnosticResult.FAILED) }

        var current: AccessibilityNodeInfo? = target
        var depth = 0
        while (depth < MAX_PETRA_ANCESTOR_DEPTH) {
            val parent = current?.let { getParent(it) } ?: break
            depth++
            current = parent

            if (parent == container) {
                break
            }
            if (!isDescendantOf(parent, container, getParent)) {
                break
            }
            if (TaxiTestIdentity.packageName(parent.packageName?.toString()) != PETRA_PACKAGE) {
                break
            }
            if (!parent.isVisibleToUser || !parent.isEnabled || !parent.isClickable) {
                continue
            }

            if (performNodeClick(parent)) {
                val parentBounds = Rect().also { parent.getBoundsInScreen(it) }
                val tapBounds = if (parentBounds.width() > 0 && parentBounds.height() > 0) parentBounds else initialBounds
                if (tapBounds.width() > 0 && tapBounds.height() > 0) {
                    try {
                        val gesture = createTapGesture(
                            tapBounds.centerX().toFloat(),
                            tapBounds.centerY().toFloat(),
                            50L
                        )
                        dispatchGestureAction(gesture)
                    } catch (_: Exception) {}
                }
                lastPetraActionKey = actionKey
                lastPetraActionAtMs = nowMs
                pendingPetraAccept = PendingPetraAccept(buildPetraOrderFingerprint(result.order), nowMs)
                LastTaxiScanDiagnostics.update {
                    it.copy(
                        ancestorClick = ClickDiagnosticResult.SUCCESS,
                        finalAction = FinalTaxiActionDiagnostic.ACCEPT,
                        failureReason = TaxiScanFailureReason.NONE
                    )
                }
                return true
            }
        }
        LastTaxiScanDiagnostics.update { it.copy(ancestorClick = ClickDiagnosticResult.FAILED) }

        // --- FRESH RESCAN GESTURE FALLBACK ---
        fun failGestureDiagnostic(): Boolean {
            LastTaxiScanDiagnostics.update {
                it.copy(
                    gestureClick = ClickDiagnosticResult.FAILED,
                    finalAction = FinalTaxiActionDiagnostic.NONE,
                    failureReason = TaxiScanFailureReason.GESTURE_CLICK_FAILED
                )
            }
            return false
        }
        val resolvedSettings = settings ?: currentSettings
        val fresh = freshRescanPetraForGesture(
            settings = resolvedSettings,
            getRoot = getRoot,
            getWindows = getWindows,
            getChildren = getChildren,
            getParent = getParent
        ) ?: return failGestureDiagnostic()

        if (fresh.blocked) return failGestureDiagnostic()
        if (!OrderMatcher.canEvaluate(fresh.order, resolvedSettings)) return failGestureDiagnostic()
        if (!OrderMatcher.matches(fresh.order, resolvedSettings)) return failGestureDiagnostic()
        if (buildPetraOrderFingerprint(result.order) != buildPetraOrderFingerprint(fresh.order)) return failGestureDiagnostic()

        val freshAccept = fresh.acceptNode ?: return failGestureDiagnostic()
        if (TaxiTestIdentity.packageName(freshAccept.packageName?.toString()) != PETRA_PACKAGE) return failGestureDiagnostic()
        if (!freshAccept.isVisibleToUser || !freshAccept.isEnabled) return failGestureDiagnostic()
        if (!isPetraAcceptNode(freshAccept)) return failGestureDiagnostic()

        val freshContainer = fresh.orderContainer
        if (TaxiTestIdentity.packageName(freshContainer.packageName?.toString()) != PETRA_PACKAGE) return failGestureDiagnostic()
        if (!isPetraOrderContainerNode(freshContainer) && !fresh.semanticContainerEvidence) return failGestureDiagnostic()
        if (!isDescendantOf(freshAccept, freshContainer, getParent)) return failGestureDiagnostic()

        val freshBounds = Rect()
        freshAccept.getBoundsInScreen(freshBounds)
        if (freshBounds.width() <= 0 || freshBounds.height() <= 0) return failGestureDiagnostic()

        val freshGestureActionKey = buildPetraActionKey(
            ACTION_TYPE_ACCEPT,
            fresh.order,
            freshAccept
        )
        if (
            freshGestureActionKey == lastPetraActionKey &&
            (nowMs - lastPetraActionAtMs) in 0 until PETRA_DUPLICATE_WINDOW_MS
        ) {
            return failGestureDiagnostic()
        }

        val gesture = createTapGesture(
            freshBounds.centerX().toFloat(),
            freshBounds.centerY().toFloat(),
            50L
        )
        val dispatched = try {
            dispatchGestureAction(gesture)
        } catch (_: Exception) {
            false
        }
        if (dispatched) {
            lastPetraActionKey = freshGestureActionKey
            lastPetraActionAtMs = nowMs
            pendingPetraAccept = PendingPetraAccept(buildPetraOrderFingerprint(fresh.order), nowMs)
            LastTaxiScanDiagnostics.update {
                it.copy(
                    gestureClick = ClickDiagnosticResult.SUCCESS,
                    finalAction = FinalTaxiActionDiagnostic.ACCEPT,
                    failureReason = TaxiScanFailureReason.NONE
                )
            }
            return true
        }

        return failGestureDiagnostic()
    }

    internal fun attemptPetraReject(
        result: PetraScanResult,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        nowMs: Long = SystemClock.elapsedRealtime(),
        settings: SettingsSnapshot? = null,
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        dispatchGestureAction: (GestureDescription) -> Boolean = { gesture -> dispatchGesture(gesture, null, null) }
    ): Boolean {
        if (AllSupportedWaitingController.current.isWaiting) return false
        val target = result.rejectNode ?: return false
        val targetBounds = Rect().also { target.getBoundsInScreen(it) }
        LastTaxiScanDiagnostics.update {
            it.copy(
                targetVisible = target.isVisibleToUser,
                targetEnabled = target.isEnabled,
                targetBoundsValid = targetBounds.width() > 0 && targetBounds.height() > 0
            )
        }
        if (result.order.provider != Provider.PETRA) return false
        if (TaxiTestIdentity.packageName(target.packageName?.toString()) != PETRA_PACKAGE) return false
        if (!target.isVisibleToUser) return false
        if (!target.isEnabled) return false
        if (!isPetraRejectNode(target)) return false
        if (target != result.rejectNode) return false

        val actionKey = buildPetraActionKey(ACTION_TYPE_REJECT, result.order, target)
        if (actionKey == lastPetraActionKey && (nowMs - lastPetraActionAtMs) in 0 until PETRA_DUPLICATE_WINDOW_MS) {
            return false
        }

        if (performNodeClick(target)) {
            lastPetraActionKey = actionKey
            lastPetraActionAtMs = nowMs
            LastTaxiScanDiagnostics.update {
                it.copy(directClick = ClickDiagnosticResult.SUCCESS, finalAction = FinalTaxiActionDiagnostic.REJECT, failureReason = TaxiScanFailureReason.NONE)
            }
            return true
        }
        LastTaxiScanDiagnostics.update { it.copy(directClick = ClickDiagnosticResult.FAILED) }

        var current: AccessibilityNodeInfo? = target
        var depth = 0
        while (depth < MAX_PETRA_ANCESTOR_DEPTH) {
            val parent = current?.let { getParent(it) } ?: break
            depth++
            current = parent

            if (TaxiTestIdentity.packageName(parent.packageName?.toString()) != PETRA_PACKAGE) {
                break
            }
            if (!parent.isVisibleToUser || !parent.isEnabled || !parent.isClickable) {
                continue
            }

            if (performNodeClick(parent)) {
                lastPetraActionKey = actionKey
                lastPetraActionAtMs = nowMs
                LastTaxiScanDiagnostics.update {
                    it.copy(ancestorClick = ClickDiagnosticResult.SUCCESS, finalAction = FinalTaxiActionDiagnostic.REJECT, failureReason = TaxiScanFailureReason.NONE)
                }
                return true
            }
        }
        LastTaxiScanDiagnostics.update { it.copy(ancestorClick = ClickDiagnosticResult.FAILED) }

        // --- FRESH RESCAN GESTURE FALLBACK ---
        val resolvedSettings = settings ?: currentSettings
        val fresh = freshRescanPetraForGesture(
            settings = resolvedSettings,
            getRoot = getRoot,
            getWindows = getWindows,
            getChildren = getChildren,
            getParent = getParent
        ) ?: return false

        if (fresh.blocked) return false
        if (!OrderMatcher.canEvaluate(fresh.order, resolvedSettings)) return false
        if (OrderMatcher.matches(fresh.order, resolvedSettings)) return false
        if (!resolvedSettings.rejectNonMatching) return false
        if (buildPetraOrderFingerprint(result.order) != buildPetraOrderFingerprint(fresh.order)) return false

        val freshReject = fresh.rejectNode ?: return false
        if (TaxiTestIdentity.packageName(freshReject.packageName?.toString()) != PETRA_PACKAGE) return false
        if (!freshReject.isVisibleToUser || !freshReject.isEnabled) return false
        if (!isPetraRejectNode(freshReject)) return false

        val freshBounds = Rect()
        freshReject.getBoundsInScreen(freshBounds)
        if (freshBounds.width() <= 0 || freshBounds.height() <= 0) return false

        val freshGestureActionKey = buildPetraActionKey(
            ACTION_TYPE_REJECT,
            fresh.order,
            freshReject
        )
        if (
            freshGestureActionKey == lastPetraActionKey &&
            (nowMs - lastPetraActionAtMs) in 0 until PETRA_DUPLICATE_WINDOW_MS
        ) {
            return false
        }

        val gesture = createTapGesture(
            freshBounds.centerX().toFloat(),
            freshBounds.centerY().toFloat(),
            50L
        )
        val dispatched = try {
            dispatchGestureAction(gesture)
        } catch (_: Exception) {
            false
        }
        if (dispatched) {
            lastPetraActionKey = freshGestureActionKey
            lastPetraActionAtMs = nowMs
            LastTaxiScanDiagnostics.update {
                it.copy(gestureClick = ClickDiagnosticResult.SUCCESS, finalAction = FinalTaxiActionDiagnostic.REJECT, failureReason = TaxiScanFailureReason.NONE)
            }
            return true
        }

        LastTaxiScanDiagnostics.update {
            it.copy(gestureClick = ClickDiagnosticResult.FAILED, finalAction = FinalTaxiActionDiagnostic.NONE, failureReason = TaxiScanFailureReason.GESTURE_CLICK_FAILED)
        }
        return false
    }

    internal fun freshRescanPetraForGesture(
        settings: SettingsSnapshot,
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): PetraScanResult? {
        if (settings.providerMode == ProviderMode.JEENY) return null

        val hasBlockedLocations = settings.blockedLocations.any { it.isNotBlank() }

        // 1. rootInActiveWindow
        val activeRoot = getRoot()
        if (activeRoot != null && TaxiTestIdentity.packageName(activeRoot.packageName?.toString()) == PETRA_PACKAGE) {
            val rootResult = scanPetra(
                root = activeRoot,
                settings = settings,
                maxNodes = MAX_PETRA_VISITED_NODES,
                getChildren = getChildren,
                getParent = getParent,
                isSourceScan = false
            )
            if (rootResult != null) {
                if (!hasBlockedLocations || rootResult.blocked || rootResult.scanComplete) {
                    return rootResult
                }
            }
        }

        // 2. AccessibilityWindowInfo fallback
        val windowsList = getWindows()
        if (!windowsList.isNullOrEmpty()) {
            var fallbackWindowsInspected = 0
            for (window in windowsList) {
                if (!window.isActive && !window.isFocused) continue
                if (fallbackWindowsInspected >= MAX_PETRA_FALLBACK_WINDOWS) break
                fallbackWindowsInspected++

                val windowRoot = window.root ?: continue
                if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == PETRA_PACKAGE && windowRoot != activeRoot) {
                    val fallbackResult = scanPetra(
                        root = windowRoot,
                        settings = settings,
                        maxNodes = MAX_PETRA_VISITED_NODES,
                        getChildren = getChildren,
                        getParent = getParent,
                        isSourceScan = false
                    )
                    if (fallbackResult != null) {
                        if (!hasBlockedLocations || fallbackResult.blocked || fallbackResult.scanComplete) {
                            return fallbackResult
                        }
                    }
                    break
                }
            }
        }

        return null
    }

    internal fun acquireAuthoritativePetraRoots(
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        }
    ): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        val activeRoot = getRoot()
        if (activeRoot != null && TaxiTestIdentity.packageName(activeRoot.packageName?.toString()) == PETRA_PACKAGE) {
            roots.add(activeRoot)
        }

        val windowsList = getWindows()
        if (!windowsList.isNullOrEmpty()) {
            var inspected = 0
            for (window in windowsList) {
                if (!window.isActive && !window.isFocused) continue
                if (inspected >= MAX_PETRA_FALLBACK_WINDOWS) break
                inspected++

                val windowRoot = window.root ?: continue
                if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == PETRA_PACKAGE && windowRoot != activeRoot && !roots.contains(windowRoot)) {
                    roots.add(windowRoot)
                }
            }
            if (roots.isEmpty()) {
                for (window in windowsList) {
                    val windowRoot = window.root ?: continue
                    if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == PETRA_PACKAGE && !roots.contains(windowRoot)) {
                        roots.add(windowRoot)
                        break
                    }
                }
            }
        }
        return roots
    }

    internal fun isPetraActiveTripAnchor(node: AccessibilityNodeInfo): Boolean {
        if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE) return false
        if (!node.isVisibleToUser || !node.isEnabled) return false
        val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
        if (id == ID_PETRA_CANCEL_TRIP_CARD ||
            id == ID_PETRA_TRIP_HELP_LAYOUT ||
            id == ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON) {
            return true
        }
        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        if (isPetraNavigationLabel(text) || isPetraNavigationLabel(desc)) return true
        if (text?.contains("الوصول") == true || desc?.contains("الوصول") == true) return true
        if (text?.contains("طلب الموقع المباشر") == true || desc?.contains("طلب الموقع المباشر") == true) return true
        return false
    }

    internal fun isPetraIncomingOfferIndicator(node: AccessibilityNodeInfo): Boolean {
        if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE) return false
        if (!node.isVisibleToUser || !node.isEnabled) return false
        val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
        if (id == ID_PETRA_ACCEPT_REJECT_LAYOUT) return true
        if (isPetraAcceptNode(node)) return true
        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        if (text == "قبول" || desc == "قبول") return true
        return false
    }

    internal fun scanPetraPostAcceptConfirmation(
        root: AccessibilityNodeInfo,
        maxNodes: Int = MAX_PETRA_POST_ACCEPT_NODES,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): PetraPostAcceptScanResult {
        if (TaxiTestIdentity.packageName(root.packageName?.toString()) != PETRA_PACKAGE) {
            return PetraPostAcceptScanResult(
                offerPresent = false,
                anchorPresent = false,
                visitedCount = 0,
                scanComplete = true
            )
        }

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var offerPresent = false
        var anchorPresent = false

        while (queue.isNotEmpty() && visited < maxNodes) {
            val node = queue.removeFirst()
            visited++

            if (TaxiTestIdentity.packageName(node.packageName?.toString()) == PETRA_PACKAGE) {
                if (!offerPresent && isPetraIncomingOfferIndicator(node)) {
                    offerPresent = true
                }
                if (!anchorPresent && isPetraActiveTripAnchor(node)) {
                    anchorPresent = true
                }
            }

            val customChildren = getChildren?.invoke(node)
            if (customChildren != null) {
                queue.addAll(customChildren)
            } else {
                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = node.getChild(i)
                    if (child != null) {
                        queue.add(child)
                    }
                }
            }
        }

        val scanComplete = queue.isEmpty()

        return PetraPostAcceptScanResult(
            offerPresent = offerPresent,
            anchorPresent = anchorPresent,
            visitedCount = visited,
            scanComplete = scanComplete
        )
    }

    internal fun scanAuthoritativePetraConfirmation(
        roots: List<AccessibilityNodeInfo>,
        maxNodesPerRoot: Int = MAX_PETRA_POST_ACCEPT_NODES,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): PetraMultiRootConfirmationResult {
        if (roots.isEmpty()) {
            return PetraMultiRootConfirmationResult(
                offerPresent = false,
                anchorPresent = false,
                allScansComplete = false,
                rootsInspected = 0
            )
        }

        var anyOffer = false
        var anyAnchor = false
        var allComplete = true

        for (root in roots) {
            val scan = scanPetraPostAcceptConfirmation(root, maxNodesPerRoot, getChildren)
            if (scan.offerPresent) {
                anyOffer = true
            }
            if (scan.anchorPresent) {
                anyAnchor = true
            }
            if (!scan.scanComplete) {
                allComplete = false
            }
        }

        return PetraMultiRootConfirmationResult(
            offerPresent = anyOffer,
            anchorPresent = anyAnchor,
            allScansComplete = allComplete,
            rootsInspected = roots.size
        )
    }

    internal fun handlePetraPendingAccept(
        event: AccessibilityEvent? = null,
        settings: SettingsSnapshot,
        nowMs: Long = SystemClock.elapsedRealtime(),
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        dispatchGestureAction: (GestureDescription) -> Boolean = { gesture -> dispatchGesture(gesture, null, null) }
    ): PetraPendingAcceptOutcome? {
        val pending = pendingPetraAccept ?: return null
        val elapsed = nowMs - pending.dispatchedAtMs
        if (elapsed > PETRA_POST_ACCEPT_CONFIRMATION_WINDOW_MS || elapsed < 0L) {
            pendingPetraAccept = null
            return PetraPendingAcceptOutcome.EXPIRED_CLEARED
        }

        val roots = acquireAuthoritativePetraRoots(getRoot, getWindows)
        if (roots.isEmpty()) {
            return PetraPendingAcceptOutcome.NO_USABLE_ROOT_RETAINED
        }

        val confirmScan = scanAuthoritativePetraConfirmation(roots, MAX_PETRA_POST_ACCEPT_NODES, getChildren)
        if (confirmScan.offerPresent) {
            val orderScan = roots.firstNotNullOfOrNull { r ->
                scanPetra(
                    root = r,
                    settings = settings,
                    maxNodes = MAX_PETRA_VISITED_NODES,
                    getChildren = getChildren,
                    getParent = getParent,
                    isSourceScan = false
                )
            }
            if (orderScan != null) {
                val currentFingerprint = buildPetraOrderFingerprint(orderScan.order)
                if (currentFingerprint != pending.orderFingerprint) {
                    pendingPetraAccept = null
                    processPetraScanResult(
                        result = orderScan,
                        settings = settings,
                        nowMs = nowMs,
                        performNodeClick = performNodeClick,
                        getParent = getParent,
                        getRoot = getRoot,
                        getWindows = getWindows,
                        getChildren = getChildren,
                        dispatchGestureAction = dispatchGestureAction
                    )
                    return PetraPendingAcceptOutcome.NEW_OFFER_PROCESSED
                } else {
                    return PetraPendingAcceptOutcome.SAME_OFFER_RETAINED
                }
            } else {
                return PetraPendingAcceptOutcome.SAME_OFFER_RETAINED
            }
        } else {
            if (confirmScan.allScansComplete && confirmScan.anchorPresent) {
                confirmPetraAccept(pending, nowMs)
                return PetraPendingAcceptOutcome.CONFIRMED
            } else {
                return PetraPendingAcceptOutcome.AWAITING_CONFIRMATION
            }
        }
    }

    internal fun confirmPetraAccept(pending: PendingPetraAccept, confirmedAtMs: Long): Boolean {
        val orderKey = pending.orderFingerprint
        val dispatchedAtMs = pending.dispatchedAtMs
        pendingPetraAccept = null
        lastConfirmedPetraOrderKey = orderKey
        petraAcceptConfirmationCount++
        onPetraAcceptConfirmed(orderKey, confirmedAtMs, dispatchedAtMs)
        return true
    }

    internal fun onPetraAcceptConfirmed(
        orderFingerprint: String,
        confirmedAtMs: Long,
        dispatchedAtMs: Long
    ) {
        enterAllSupportedWaitingMode(AcceptedTaxiProvider.PETRA, orderFingerprint)
        currentPetraPostAcceptToken++
        val token = currentPetraPostAcceptToken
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

    internal fun schedulePetraPostAcceptSound(token: Long, delayMs: Long) {
        val action = Runnable {
            executePetraPostAcceptSound(token)
        }
        val scheduler = petraPostAcceptScheduler
        if (scheduler != null) {
            scheduler(delayMs, action)
        } else {
            ensurePetraPostAcceptHandler()?.postDelayed(action, delayMs)
        }
    }

    internal fun schedulePetraPostAcceptNavigation(token: Long, delayMs: Long) {
        val action = Runnable {
            executePetraPostAcceptNavigation(token)
        }
        val scheduler = petraPostAcceptScheduler
        if (scheduler != null) {
            scheduler(delayMs, action)
        } else {
            ensurePetraPostAcceptHandler()?.postDelayed(action, delayMs)
        }
    }

    private fun ensurePetraPostAcceptHandler(): Handler? {
        if (petraPostAcceptHandler == null) {
            try {
                val looper = Looper.getMainLooper()
                if (looper != null) {
                    petraPostAcceptHandler = Handler(looper)
                }
            } catch (_: Exception) {}
        }
        return petraPostAcceptHandler
    }

    internal fun executePetraPostAcceptSound(token: Long) {
        if (token != currentPetraPostAcceptToken) return
        if (isPetraPostAcceptSoundExecuted) return
        if (!currentSettings.soundOnAccept) return

        isPetraPostAcceptSoundExecuted = true
        petraSoundPlayCount++
        try {
            val ctx = runCatching { applicationContext }.getOrNull() ?: this
            SoundHelper.playAcceptSound(ctx)
        } catch (_: Exception) {}
    }

    internal fun executePetraPostAcceptNavigation(
        token: Long,
        getRoot: () -> AccessibilityNodeInfo? = { freshPetraNavigationRootProvider?.invoke() ?: rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { petraNavigationNodeClickPerformer?.invoke(it) ?: it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        dispatchGestureAction: (GestureDescription) -> Boolean = { gesture -> dispatchGesture(gesture, null, null) }
    ): PetraNavigationResult? {
        if (token != currentPetraPostAcceptToken) return null
        if (isPetraPostAcceptNavigationExecuted) return null
        if (!currentSettings.autoOpenMap) return null

        isPetraPostAcceptNavigationExecuted = true

        val node = findFreshPetraNavigationNode(getRoot, getWindows, getChildren) ?: run {
            lastPetraNavigationResult = PetraNavigationResult.FAILED
            return PetraNavigationResult.FAILED
        }

        return executePetraNavigationClick(
            target = node,
            performNodeClick = performNodeClick,
            getParent = getParent,
            dispatchGestureAction = dispatchGestureAction
        )
    }

    internal fun findFreshPetraNavigationNode(
        getRoot: () -> AccessibilityNodeInfo? = { freshPetraNavigationRootProvider?.invoke() ?: rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): AccessibilityNodeInfo? {
        val roots = acquireAuthoritativePetraRoots(getRoot, getWindows)
        if (roots.isEmpty()) return null

        for (root in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var visited = 0
            while (queue.isNotEmpty() && visited < MAX_PETRA_POST_ACCEPT_NAVIGATION_NODES) {
                val node = queue.removeFirst()
                visited++

                if (isPetraNavigationNode(node)) {
                    return node
                }

                val customChildren = getChildren?.invoke(node)
                if (customChildren != null) {
                    queue.addAll(customChildren)
                } else {
                    val childCount = node.childCount
                    for (i in 0 until childCount) {
                        val child = node.getChild(i)
                        if (child != null) {
                            queue.add(child)
                        }
                    }
                }
            }
        }
        return null
    }

    internal fun executePetraNavigationClick(
        target: AccessibilityNodeInfo,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        dispatchGestureAction: (GestureDescription) -> Boolean
    ): PetraNavigationResult {
        // 1. Direct ACTION_CLICK
        if (performNodeClick(target)) {
            petraNavigationClickCount++
            lastPetraNavigationResult = PetraNavigationResult.SUCCESS_DIRECT
            return PetraNavigationResult.SUCCESS_DIRECT
        }

        // 2. Clickable ancestor
        var current: AccessibilityNodeInfo? = target
        var depth = 0
        while (depth < MAX_PETRA_ANCESTOR_DEPTH) {
            val parent = current?.let { getParent(it) } ?: break
            depth++
            current = parent

            if (TaxiTestIdentity.packageName(parent.packageName?.toString()) != PETRA_PACKAGE) {
                break
            }
            if (!parent.isVisibleToUser || !parent.isEnabled || !parent.isClickable) {
                continue
            }

            if (performNodeClick(parent)) {
                petraNavigationClickCount++
                lastPetraNavigationResult = PetraNavigationResult.SUCCESS_ANCESTOR
                return PetraNavigationResult.SUCCESS_ANCESTOR
            }
        }

        // 3. Fresh gesture fallback
        val bounds = Rect()
        target.getBoundsInScreen(bounds)
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            lastPetraNavigationResult = PetraNavigationResult.FAILED
            return PetraNavigationResult.FAILED
        }

        val gesture = createTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat(), 50L)
        val dispatched = try {
            dispatchGestureAction(gesture)
        } catch (_: Exception) {
            false
        }

        if (dispatched) {
            petraNavigationClickCount++
            lastPetraNavigationResult = PetraNavigationResult.SUCCESS_GESTURE
            return PetraNavigationResult.SUCCESS_GESTURE
        }

        lastPetraNavigationResult = PetraNavigationResult.FAILED
        return PetraNavigationResult.FAILED
    }

    internal fun isPetraNavigationNode(node: AccessibilityNodeInfo): Boolean {
        if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE) return false
        if (!node.isVisibleToUser || !node.isEnabled) return false
        val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
        if (id == ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON) return true
        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        return isPetraNavigationLabel(text) || isPetraNavigationLabel(desc)
    }

    internal fun isPetraNavigationLabel(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val trimmed = raw.trim()
        if (trimmed.equals("Navigate With google", ignoreCase = true)) return true
        if (trimmed.contains("التنقل بإستخدام جوجل")) return true
        if (trimmed.contains("التنقل باستخدام جوجل")) return true
        return false
    }

    internal fun acquireAndScanPetra(
        event: AccessibilityEvent?,
        settings: SettingsSnapshot,
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        getSource: () -> AccessibilityNodeInfo? = { event?.source }
    ): PetraScanResult? {
        if (settings.providerMode == ProviderMode.JEENY) return null

        val hasBlockedLocations = settings.blockedLocations.any { it.isNotBlank() }

        // 1. event.source fast candidate
        val source = getSource()
        if (source != null && TaxiTestIdentity.packageName(source.packageName?.toString()) == PETRA_PACKAGE) {
            val container = findPetraOrderContainer(source, getParent)
            if (container != null) {
                val sourceResult = scanPetra(
                    root = container,
                    settings = settings,
                    maxNodes = MAX_PETRA_SOURCE_VISITED_NODES,
                    getChildren = getChildren,
                    getParent = getParent,
                    isSourceScan = true
                )
                if (sourceResult != null && isPetraSourceResultSufficient(sourceResult, settings)) {
                    return sourceResult
                }
            }
        }

        // 2. rootInActiveWindow
        val activeRoot = getRoot()
        if (activeRoot != null && TaxiTestIdentity.packageName(activeRoot.packageName?.toString()) == PETRA_PACKAGE) {
            val rootResult = scanPetra(
                root = activeRoot,
                settings = settings,
                maxNodes = MAX_PETRA_VISITED_NODES,
                getChildren = getChildren,
                getParent = getParent,
                isSourceScan = false
            )
            if (rootResult != null) {
                if (!hasBlockedLocations || rootResult.blocked || rootResult.scanComplete) {
                    return rootResult
                }
            }
        }

        // 3. AccessibilityWindowInfo fallback
        val windowsList = getWindows()
        if (!windowsList.isNullOrEmpty()) {
            var fallbackWindowsInspected = 0
            for (window in windowsList) {
                if (!window.isActive && !window.isFocused) continue
                if (fallbackWindowsInspected >= MAX_PETRA_FALLBACK_WINDOWS) break
                fallbackWindowsInspected++

                val windowRoot = window.root ?: continue
                if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == PETRA_PACKAGE && windowRoot != activeRoot) {
                    val fallbackResult = scanPetra(
                        root = windowRoot,
                        settings = settings,
                        maxNodes = MAX_PETRA_VISITED_NODES,
                        getChildren = getChildren,
                        getParent = getParent,
                        isSourceScan = false
                    )
                    if (fallbackResult != null) {
                        if (!hasBlockedLocations || fallbackResult.blocked || fallbackResult.scanComplete) {
                            return fallbackResult
                        }
                    }
                    break
                }
            }
        }

        return null
    }

    internal fun scanPetra(
        root: AccessibilityNodeInfo,
        settings: SettingsSnapshot,
        maxNodes: Int,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        isSourceScan: Boolean
    ): PetraScanResult? {
        if (TaxiTestIdentity.packageName(root.packageName?.toString()) != PETRA_PACKAGE) return null

        val fast = com.example.petra.PetraFastPath.probe(root)
        if (fast != null) {
            val fastPriceMinorUnits = (Math.round(fast.price * 100.0)).toInt()
            val fastEtaMinutes = Math.round(fast.etaMinutes).toInt()
            val order = OrderSnapshot(
                provider = Provider.PETRA,
                priceMinorUnits = fastPriceMinorUnits,
                etaMinutes = fastEtaMinutes,
                pickupText = null,
                destinationText = null,
                orderIdentity = null,
                acceptAvailable = true,
                rejectAvailable = fast.rejectNode != null
            )
            return PetraScanResult(
                order = order,
                blockedMatch = null,
                acceptNode = fast.acceptNode,
                rejectNode = fast.rejectNode,
                orderContainer = fast.acceptNode.parent ?: root,
                scanComplete = true,
                semanticContainerEvidence = true,
                packageName = root.packageName?.toString() ?: PETRA_PACKAGE,
                paymentMethod = PaymentMethodDiagnostic.NOT_FOUND
            )
        }

        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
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

        while (pending.isNotEmpty() && visited < maxNodes) {
            val node = pending.removeFirst()
            visited++

            if (TaxiTestIdentity.packageName(node.packageName?.toString()) == PETRA_PACKAGE) {
                approvedNodes.add(node)
                paymentMethod.observe(
                    PaymentMethodDiagnostics.detect(
                        node.viewIdResourceName,
                        node.text?.toString(),
                        node.contentDescription?.toString()
                    )
                )
                val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
                val signal = OfferSignalResolver.resolve(
                    node.viewIdResourceName,
                    node.text?.toString(),
                    node.contentDescription?.toString()
                )

                if (!isSourceScan && orderContainer == null &&
                    (id == ID_PETRA_ACCEPT_REJECT_LAYOUT || signal == OfferSignal.ORDER_CONTAINER)
                ) {
                    orderContainer = node
                }

                if (rejectCandidate == null && isPetraRejectNode(node)) {
                    rejectCandidate = node
                }

                val inContainer = orderContainer != null && (node == orderContainer || isDescendantOf(node, orderContainer!!, getParent))
                if (inContainer) {
                    if (acceptCandidate == null && isPetraAcceptNode(node)) {
                        acceptCandidate = node
                    }
                    if (priceMinorUnits == null &&
                        (id == ID_PETRA_ESTIMATED_TRIP_PRICE || signal == OfferSignal.PRICE)
                    ) {
                        val raw = node.text?.toString() ?: node.contentDescription?.toString()
                        priceMinorUnits = parsePriceMinorUnits(raw)
                    }
                    if (etaMinutes == null &&
                        (id == ID_PETRA_ESTIMATED_TIME_TO_PICK_UP || signal == OfferSignal.ETA)
                    ) {
                        val raw = node.text?.toString() ?: node.contentDescription?.toString()
                        etaMinutes = parseEtaMinutes(raw)
                    }
                    if (pickupText == null &&
                        (id == ID_PETRA_PICK_UP_LOCATION_TITLE_TEXT || signal == OfferSignal.PICKUP)
                    ) {
                        pickupText = node.text?.toString()?.trim() ?: node.contentDescription?.toString()?.trim()
                    }
                    if (destinationText == null) {
                        if (id == ID_PETRA_DROP_OFF_LOCATION_TITLE_LABEL) {
                            destinationText = node.text?.toString()?.trim() ?: node.contentDescription?.toString()?.trim()
                        } else if (id == ID_PETRA_DROP_OFF_LOCATION_DESCRIPTION_LABEL ||
                            id == ID_PETRA_DROP_OFF_CONTENT_LAYOUT || signal == OfferSignal.DESTINATION
                        ) {
                            destinationText = node.text?.toString()?.trim() ?: node.contentDescription?.toString()?.trim()
                        }
                    }
                    if (isPetraLocationScopeNode(node, getParent)) {
                        locationScopeNodes.add(node)
                        if (blockedMatch == null && settings.blockedLocations.any { it.isNotBlank() } &&
                            TaxiTestIdentity.packageName(node.packageName?.toString()) == PETRA_PACKAGE && node.isVisibleToUser && node.isEnabled
                        ) {
                            val texts = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                            for (rawText in texts) {
                                if (rawText.isBlank()) continue
                                val normText = normalizeLocationText(rawText)
                                if (normText.isNotEmpty()) {
                                    for (rawBlocked in settings.blockedLocations) {
                                        val normBlocked = normalizeLocationText(rawBlocked)
                                        if (normBlocked.isNotEmpty() && normText.contains(normBlocked)) {
                                            blockedMatch = BlockedLocationMatch(
                                                configuredBlockedText = rawBlocked,
                                                matchedOrderText = rawText
                                            )
                                            break
                                        }
                                    }
                                }
                                if (blockedMatch != null) break
                            }
                        }
                    }
                }
            }

            if (getChildren != null) {
                val children = getChildren(node)
                for (child in children) {
                    pending.add(child)
                }
            } else {
                val count = node.childCount
                for (i in 0 until count) {
                    val child = node.getChild(i)
                    if (child != null) {
                        pending.add(child)
                    }
                }
            }
        }

        val scanComplete = pending.isEmpty()

        if (orderContainer == null) {
            val semanticAccept = approvedNodes.firstOrNull { isPetraAcceptNode(it) }
                ?: approvedNodes.firstOrNull { it.text?.toString()?.trim() == "قبول" || it.contentDescription?.toString()?.trim() == "قبول" }
            val semanticEvidence = approvedNodes.firstOrNull {
                val signal = OfferSignalResolver.resolve(
                    it.viewIdResourceName,
                    it.text?.toString(),
                    it.contentDescription?.toString()
                )
                signal == OfferSignal.ETA || signal == OfferSignal.PRICE
            }
            if (semanticAccept != null && semanticEvidence != null) {
                orderContainer = findSharedPetraOrderContainer(semanticAccept, semanticEvidence, getParent)
                semanticContainerEvidence = orderContainer != null
            } else if (semanticAccept != null) {
                orderContainer = getParent(semanticAccept) ?: root
                semanticContainerEvidence = true
            }

            val inferredContainer = orderContainer
            if (inferredContainer != null) {
                for (node in approvedNodes) {
                    if (inferredContainer != root && !isDescendantOf(node, inferredContainer, getParent)) continue
                    val signal = OfferSignalResolver.resolve(
                        node.viewIdResourceName,
                        node.text?.toString(),
                        node.contentDescription?.toString()
                    )
                    if (acceptCandidate == null && (isPetraAcceptNode(node) || node.text?.toString()?.trim() == "قبول")) acceptCandidate = node
                    if (rejectCandidate == null && (isPetraRejectNode(node) || node.text?.toString()?.trim() == "رفض")) rejectCandidate = node
                    val raw = node.text?.toString() ?: node.contentDescription?.toString()
                    if (priceMinorUnits == null && signal == OfferSignal.PRICE) {
                        priceMinorUnits = parsePriceMinorUnits(raw)
                    }
                    if (etaMinutes == null && signal == OfferSignal.ETA) {
                        etaMinutes = parseEtaMinutes(raw)
                    }
                    if (pickupText == null && signal == OfferSignal.PICKUP) pickupText = raw?.trim()
                    if (destinationText == null && signal == OfferSignal.DESTINATION) destinationText = raw?.trim()
                }
            }
        }

        // Pure text parser fallback for real Petra builds (where view IDs may be absent)
        if (acceptCandidate == null) {
            acceptCandidate = approvedNodes.firstOrNull {
                it.text?.toString()?.trim() == "قبول" || it.contentDescription?.toString()?.trim() == "قبول" || isPetraAcceptNode(it)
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
                val parsed = PetraOrderParser.parsePrice(raw)
                if (parsed != null) {
                    priceMinorUnits = (Math.round(parsed * 100.0)).toInt()
                    break
                }
            }
        }
        if (etaMinutes == null) {
            for (node in approvedNodes) {
                val raw = node.text?.toString() ?: node.contentDescription?.toString() ?: continue
                val parsed = PetraOrderParser.parseTimeDistance(raw)
                if (parsed != null) {
                    etaMinutes = Math.round(parsed.time).toInt()
                    break
                }
            }
        }
        if (orderContainer == null && acceptCandidate != null) {
            orderContainer = getParent(acceptCandidate) ?: root
            semanticContainerEvidence = true
        }

        fun recordFailedScan(containerFound: Boolean) {
            LastTaxiScanDiagnostics.recordIfMeaningful(
                TaxiScanDiagnosticFactory.failedScan(
                    provider = TaxiDiagnosticProvider.PETRA,
                    packageName = root.packageName?.toString(),
                    settings = settings,
                    acceptFound = acceptCandidate != null,
                    rejectFound = rejectCandidate != null,
                    priceMinorUnits = priceMinorUnits,
                    etaMinutes = etaMinutes,
                    containerFound = containerFound,
                    paymentMethod = paymentMethod.value
                )
            )
        }

        val finalContainer = orderContainer ?: run {
            recordFailedScan(containerFound = false)
            return null
        }

        if (isSourceScan && !isPetraOrderContainerNode(finalContainer) &&
            acceptCandidate != null && etaMinutes != null
        ) {
            semanticContainerEvidence = true
        }

        if (priceMinorUnits == null) {
            val currencyBackedNode = approvedNodes.firstOrNull { node ->
                OfferSignalResolver.isCurrencyBackedPriceCandidate(
                    valueNode = node,
                    orderContainer = finalContainer,
                    expectedProvider = TaxiProviderIdentity.PETRA,
                    getParent = getParent,
                    getChildren = getChildren
                )
            }
            if (currencyBackedNode != null) {
                val raw = currencyBackedNode.text?.toString()
                    ?: currencyBackedNode.contentDescription?.toString()
                priceMinorUnits = parsePriceMinorUnits(raw)
            }
        }

        val validAccept = acceptCandidate ?: run {
            recordFailedScan(containerFound = true)
            return null
        }
        if (validAccept != finalContainer && !isDescendantOf(validAccept, finalContainer, getParent) && !isPetraAcceptNode(validAccept)) {
            recordFailedScan(containerFound = false)
            return null
        }

        val validEta = etaMinutes ?: (if (settings.timeCondition.thresholdMinutes == null) 0 else null) ?: run {
            recordFailedScan(containerFound = true)
            return null
        }

        val priceRequired = settings.priceCondition.isEnabled && settings.priceCondition.thresholdMinorUnits != null
        if (priceRequired && priceMinorUnits == null) {
            recordFailedScan(containerFound = true)
            return null
        }

        if (blockedMatch == null && settings.blockedLocations.any { it.isNotBlank() }) {
            blockedMatch = findPetraBlockedLocationMatch(locationScopeNodes, settings.blockedLocations, getParent)
        }

        val order = OrderSnapshot(
            provider = Provider.PETRA,
            priceMinorUnits = priceMinorUnits,
            etaMinutes = validEta,
            pickupText = pickupText,
            destinationText = destinationText,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = rejectCandidate != null
        )

        return PetraScanResult(
            order = order,
            blockedMatch = blockedMatch,
            acceptNode = validAccept,
            rejectNode = rejectCandidate,
            orderContainer = finalContainer,
            scanComplete = scanComplete,
            semanticContainerEvidence = semanticContainerEvidence,
            packageName = root.packageName?.toString(),
            paymentMethod = paymentMethod.value
        )
    }

    internal fun acquireAndScanJeeny(
        event: AccessibilityEvent?,
        settings: SettingsSnapshot,
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        getSource: () -> AccessibilityNodeInfo? = { event?.source }
    ): JeenyScanResult? {
        val hasBlockedLocations = settings.blockedLocations.any { it.isNotBlank() }

        var fallbackProbeResult: JeenyScanResult? = null

        // A. event.source fast candidate
        val source = getSource()
        if (source != null && TaxiTestIdentity.packageName(source.packageName?.toString()) == JEENY_PACKAGE) {
            val probeResult = scanJeeny(source, settings, MAX_JEENY_SOURCE_VISITED_NODES, getChildren, getParent)
            if (probeResult != null) {
                val needsRejectFallback = settings.rejectNonMatching &&
                    OrderMatcher.canEvaluate(probeResult.order, settings) &&
                    !OrderMatcher.matches(probeResult.order, settings) &&
                    probeResult.rejectNode == null
                if (needsRejectFallback) {
                    fallbackProbeResult = probeResult
                } else {
                    if (probeResult.blocked) {
                        return probeResult
                    }
                    if (!hasBlockedLocations || probeResult.hasCompleteLocationAnchors) {
                        return probeResult
                    }
                }
                // If blocked locations are configured without complete anchors or reject wasn't found inside event.source, inspect full root.
            }
        }

        // B. rootInActiveWindow
        val activeRoot = getRoot()
        if (activeRoot != null && TaxiTestIdentity.packageName(activeRoot.packageName?.toString()) == JEENY_PACKAGE) {
            val rootResult = scanJeeny(activeRoot, settings, MAX_JEENY_VISITED_NODES, getChildren, getParent)
            if (rootResult != null) {
                return rootResult
            }
        }

        // C. accessibility-window fallback
        val windowsList = getWindows()

        if (!windowsList.isNullOrEmpty()) {
            var fallbackWindowsInspected = 0
            for (window in windowsList) {
                if (!window.isActive && !window.isFocused) continue
                if (fallbackWindowsInspected >= MAX_JEENY_FALLBACK_WINDOWS) break
                fallbackWindowsInspected++

                val windowRoot = window.root ?: continue
                if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == JEENY_PACKAGE && windowRoot != activeRoot) {
                    val fallbackResult = scanJeeny(windowRoot, settings, MAX_JEENY_VISITED_NODES, getChildren, getParent)
                    if (fallbackResult != null) {
                        return fallbackResult
                    }
                    // Use at most ONE distinct Jeeny fallback root for a full scan
                    break
                }
            }
        }

        return fallbackProbeResult
    }

    internal fun scanJeeny(
        root: AccessibilityNodeInfo,
        settings: SettingsSnapshot,
        maxNodes: Int,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): JeenyScanResult? {
        if (TaxiTestIdentity.packageName(root.packageName?.toString()) != JEENY_PACKAGE) {
            return null
        }

        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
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
        val boundsRect = android.graphics.Rect()
        var coreConditionsMatch: Boolean? = null
        var provisionalOrderContainerFound = false

        while (pending.isNotEmpty() && visited < maxNodes) {
            val node = pending.removeFirst()
            visited++

            if (isUsableJeenyNode(node)) {
                approvedNodes.add(node)
                val text = node.text?.toString()?.trim()
                val desc = node.contentDescription?.toString()?.trim()
                paymentMethod.observe(
                    PaymentMethodDiagnostics.detect(node.viewIdResourceName, text, desc)
                )
                val signal = OfferSignalResolver.resolve(node.viewIdResourceName, text, desc)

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

                if (acceptCandidate == null && signal == OfferSignal.ACCEPT && verifyBounds()) {
                    acceptCandidate = node
                }
                if (rejectCandidate == null && signal == OfferSignal.REJECT && verifyBounds()) {
                    rejectCandidate = node
                }
                if (hasBlockedLocations && pickupAnchorCandidate == null &&
                    signal == OfferSignal.PICKUP && verifyBounds()
                ) {
                    pickupAnchorCandidate = node
                }
                if (hasBlockedLocations && destinationAnchorCandidate == null &&
                    signal == OfferSignal.DESTINATION && verifyBounds()
                ) {
                    destinationAnchorCandidate = node
                }

                if (!text.isNullOrEmpty()) {
                    if (acceptCandidate == null &&
                        (isJeenyAcceptLabel(text) || signal == OfferSignal.ACCEPT) && verifyBounds()
                    ) {
                        acceptCandidate = node
                    }
                    if (rejectCandidate == null &&
                        (isJeenyRejectLabel(text) || signal == OfferSignal.REJECT) && verifyBounds()
                    ) {
                        rejectCandidate = node
                    }
                    if (etaMinutes == null &&
                        (isJeenyEtaLabel(text) || signal == OfferSignal.ETA) && verifyBounds()
                    ) {
                        val parsed = parseEtaMinutes(text)
                        if (parsed != null) {
                            etaMinutes = parsed
                            etaCandidate = node
                        }
                    }
                    if (hasBlockedLocations) {
                        if (pickupAnchorCandidate == null &&
                            (isJeenyPickupAnchor(text) || signal == OfferSignal.PICKUP) && verifyBounds()
                        ) {
                            pickupAnchorCandidate = node
                        }
                        if (destinationAnchorCandidate == null &&
                            (isJeenyDestinationAnchor(text) || signal == OfferSignal.DESTINATION) && verifyBounds()
                        ) {
                            destinationAnchorCandidate = node
                        }
                        candidateTextNodes?.add(node)
                    }
                }

                if (!desc.isNullOrEmpty()) {
                    if (acceptCandidate == null &&
                        (isJeenyAcceptLabel(desc) || signal == OfferSignal.ACCEPT) && verifyBounds()
                    ) {
                        acceptCandidate = node
                    }
                    if (rejectCandidate == null &&
                        (isJeenyRejectLabel(desc) || signal == OfferSignal.REJECT) && verifyBounds()
                    ) {
                        rejectCandidate = node
                    }
                    if (etaMinutes == null &&
                        (isJeenyEtaLabel(desc) || signal == OfferSignal.ETA) && verifyBounds()
                    ) {
                        val parsed = parseEtaMinutes(desc)
                        if (parsed != null) {
                            etaMinutes = parsed
                            etaCandidate = node
                        }
                    }
                    if (hasBlockedLocations) {
                        if (pickupAnchorCandidate == null &&
                            (isJeenyPickupAnchor(desc) || signal == OfferSignal.PICKUP) && verifyBounds()
                        ) {
                            pickupAnchorCandidate = node
                        }
                        if (destinationAnchorCandidate == null &&
                            (isJeenyDestinationAnchor(desc) || signal == OfferSignal.DESTINATION) && verifyBounds()
                        ) {
                            destinationAnchorCandidate = node
                        }
                        if (text.isNullOrEmpty()) {
                            candidateTextNodes?.add(node)
                        }
                    }
                }

                if (directPriceCandidate == null) {
                    val rawForPrice = text ?: desc
                    if (!rawForPrice.isNullOrBlank()) {
                        val isCurrencyBacked = OfferSignalResolver.isCurrencyBackedAmount(rawForPrice)
                        val isPriceId = OfferSignalResolver.isPriceResourceId(node.viewIdResourceName)
                        val isPriceSignal = signal == OfferSignal.PRICE
                        if (isCurrencyBacked || ((isPriceId || isPriceSignal) && OfferSignalResolver.isStandaloneAmount(rawForPrice))) {
                            val parsed = parsePriceMinorUnits(rawForPrice)
                            if (parsed != null && verifyBounds() && !isInsideJeenyHeaderScope(node, getParent)) {
                                directPriceCandidate = node
                                directPriceMinorUnits = parsed
                                if (priceCandidate == null) {
                                    priceCandidate = node
                                    priceMinorUnits = parsed
                                }
                            }
                        }
                    }
                }
            }

            // Early exit if core evidence is found and no blocked locations need to be checked
            val coreReady = isCoreOrderReady(
                acceptFound = acceptCandidate != null,
                etaMinutes = etaMinutes,
                priceRequired = priceRequired,
                priceMinorUnits = priceMinorUnits
            )

            var rejectValid = false
            if (coreReady && rejectCandidate != null && acceptCandidate != null && etaCandidate != null) {
                val container = findOrderContainer(
                    acceptNode = acceptCandidate,
                    etaNode = etaCandidate,
                    priceNode = if (priceRequired) priceCandidate else null,
                    priceRequired = priceRequired,
                    pickupAnchor = pickupAnchorCandidate,
                    destinationAnchor = destinationAnchorCandidate,
                    getParent = getParent
                )
                val validated = validateRejectCandidate(rejectCandidate, container, getParent = getParent)
                if (validated != null) {
                    rejectValid = true
                } else {
                    rejectCandidate = null
                }
            }

            if (coreReady && !hasBlockedLocations) {
                if (coreConditionsMatch == null) {
                    val tempSnapshot = OrderSnapshot(
                        provider = Provider.JEENY,
                        priceMinorUnits = priceMinorUnits,
                        etaMinutes = etaMinutes,
                        pickupText = null,
                        destinationText = null,
                        orderIdentity = null,
                        acceptAvailable = true,
                        rejectAvailable = false
                    )
                    coreConditionsMatch = OrderMatcher.matches(tempSnapshot, settings)
                }

                if (shouldEarlyExit(
                        coreReady = true,
                        hasBlockedLocations = false,
                        coreConditionsMatch = coreConditionsMatch == true,
                        rejectNonMatching = settings.rejectNonMatching,
                        rejectFound = rejectValid
                    )
                ) {
                    if (rejectCandidate == null && acceptCandidate != null) {
                        val acceptParent = getParent(acceptCandidate)
                        if (acceptParent != null) {
                            var checkedSiblings = 0
                            for (queued in pending) {
                                if (checkedSiblings >= 8) break
                                if (getParent(queued) != acceptParent) continue
                                checkedSiblings++
                                if (!isUsableJeenyNode(queued)) continue
                                val qText = queued.text?.toString()?.trim()
                                val qDesc = queued.contentDescription?.toString()?.trim()
                                val qSignal = OfferSignalResolver.resolve(queued.viewIdResourceName, qText, qDesc)
                                if (qSignal == OfferSignal.REJECT ||
                                    (!qText.isNullOrEmpty() && isJeenyRejectLabel(qText)) ||
                                    (!qDesc.isNullOrEmpty() && isJeenyRejectLabel(qDesc))
                                ) {
                                    queued.getBoundsInScreen(boundsRect)
                                    if (!boundsRect.isEmpty) {
                                        approvedNodes.add(queued)
                                        rejectCandidate = queued
                                        break
                                    }
                                }
                            }
                        }
                    }
                    break
                }
            }

            if (getChildren != null) {
                val children = getChildren(node)
                for (child in children) {
                    pending.add(child)
                }
            } else {
                val count = node.childCount
                for (i in 0 until count) {
                    val child = node.getChild(i)
                    if (child != null) {
                        pending.add(child)
                    }
                }
            }
        }

        if (acceptCandidate != null) {
            val resolvedPrice = JeenyPriceCandidateResolver.resolveNearestToAccept(
                scanRoot = root,
                approvedNodes = approvedNodes,
                acceptNode = acceptCandidate,
                etaNode = etaCandidate,
                getParent = getParent,
            )
            if (resolvedPrice != null) {
                priceMinorUnits = resolvedPrice.minorUnits
                priceCandidate = resolvedPrice.node
                priceSource = resolvedPrice.source
            } else if (directPriceCandidate != null && directPriceMinorUnits != null) {
                priceMinorUnits = directPriceMinorUnits
                priceCandidate = directPriceCandidate
                priceSource = PriceSourceDiagnostic.EXACT_FARE_ID
            } else if (etaCandidate != null) {
                provisionalOrderContainerFound = findOrderContainer(
                    acceptNode = acceptCandidate,
                    etaNode = etaCandidate,
                    priceNode = null,
                    priceRequired = false,
                    pickupAnchor = pickupAnchorCandidate,
                    destinationAnchor = destinationAnchorCandidate,
                    getParent = getParent
                ) != null
            }
        }

        // Validate core requirements: Accept ALWAYS required, ETA ALWAYS required, Price required only when enabled
        if (!isCoreOrderReady(
                acceptFound = acceptCandidate != null,
                etaMinutes = etaMinutes,
                priceRequired = priceRequired,
                priceMinorUnits = priceMinorUnits
            )
        ) {
            val diagCandidates = if (acceptCandidate != null) {
                JeenyRejectCandidateResolver.collectTopCardDiagnosticCandidates(
                    approvedNodes = approvedNodes,
                    acceptNode = acceptCandidate,
                    etaNode = etaCandidate,
                    getParent = getParent
                )
            } else {
                emptyList()
            }
            LastTaxiScanDiagnostics.recordIfMeaningful(
                TaxiScanDiagnosticFactory.failedScan(
                    provider = TaxiDiagnosticProvider.JEENY,
                    packageName = root.packageName?.toString(),
                    settings = settings,
                    acceptFound = acceptCandidate != null,
                    rejectFound = rejectCandidate != null,
                    priceMinorUnits = priceMinorUnits,
                    etaMinutes = etaMinutes,
                    containerFound = provisionalOrderContainerFound,
                    paymentMethod = paymentMethod.value,
                    priceSource = priceSource,
                    topCardCandidates = diagCandidates
                )
            )
            return null
        }

        val acceptNode = acceptCandidate!!
        val etaNode = etaCandidate!!
        val priceNode = if (priceRequired) priceCandidate else null

        val orderContainer = findOrderContainer(
            acceptNode = acceptNode,
            etaNode = etaNode,
            priceNode = priceNode,
            priceRequired = priceRequired,
            pickupAnchor = pickupAnchorCandidate,
            destinationAnchor = destinationAnchorCandidate,
            getParent = getParent
        ) ?: run {
            val diagCandidates = JeenyRejectCandidateResolver.collectTopCardDiagnosticCandidates(
                approvedNodes = approvedNodes,
                acceptNode = acceptNode,
                etaNode = etaNode,
                getParent = getParent
            )
            LastTaxiScanDiagnostics.recordIfMeaningful(
                TaxiScanDiagnosticFactory.failedScan(
                    provider = TaxiDiagnosticProvider.JEENY,
                    packageName = root.packageName?.toString(),
                    settings = settings,
                    acceptFound = true,
                    rejectFound = rejectCandidate != null,
                    priceMinorUnits = priceMinorUnits,
                    etaMinutes = etaMinutes,
                    containerFound = false,
                    paymentMethod = paymentMethod.value,
                    priceSource = priceSource,
                    topCardCandidates = diagCandidates
                )
            )
            return null
        }

        var blockedMatch: BlockedLocationMatch? = null
        if (hasBlockedLocations && candidateTextNodes != null) {
            val relevantTextNodes = filterLocationCandidates(
                candidateTextNodes = candidateTextNodes,
                orderContainer = orderContainer,
                getParent = getParent
            )
            blockedMatch = findBlockedLocationMatch(relevantTextNodes, settings.blockedLocations)
        }

        var validatedRejectNode = validateRejectCandidate(rejectCandidate, orderContainer, getParent = getParent)
        var finalOrderContainer = orderContainer
        var allowStructuralCloseReject = false
        if (validatedRejectNode == null) {
            val resolvedReject = JeenyRejectCandidateResolver.resolveForOrderCard(
                scanRoot = root,
                approvedNodes = approvedNodes,
                orderContainer = orderContainer,
                acceptNode = acceptNode,
                etaNode = etaNode,
                priceNode = priceCandidate,
                pickupAnchor = pickupAnchorCandidate,
                destinationAnchor = destinationAnchorCandidate,
                getParent = getParent
            )
            if (resolvedReject != null) {
                validatedRejectNode = resolvedReject.node
                finalOrderContainer = resolvedReject.container
                allowStructuralCloseReject = resolvedReject.isStructuralClose
            }
        }
        val rejectAvailable = validatedRejectNode != null
        val topCardCandidates = if (!rejectAvailable || settings.rejectNonMatching) {
            JeenyRejectCandidateResolver.collectTopCardDiagnosticCandidates(
                approvedNodes = approvedNodes,
                acceptNode = acceptNode,
                etaNode = etaNode,
                getParent = getParent
            )
        } else {
            emptyList()
        }

        val orderSnapshot = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = priceMinorUnits,
            etaMinutes = etaMinutes,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = rejectAvailable
        )

        return JeenyScanResult(
            order = orderSnapshot,
            blockedMatch = blockedMatch,
            acceptNode = acceptNode,
            rejectNode = validatedRejectNode,
            orderContainer = finalOrderContainer,
            packageName = root.packageName?.toString(),
            paymentMethod = paymentMethod.value,
            priceSource = priceSource,
            allowStructuralCloseReject = allowStructuralCloseReject,
            hasCompleteLocationAnchors = pickupAnchorCandidate != null && destinationAnchorCandidate != null,
            topCardCandidates = topCardCandidates
        )
    }

    private fun isUsableJeenyNode(node: AccessibilityNodeInfo): Boolean {
        val pkg = node.packageName?.toString()
        if (pkg != null && TaxiTestIdentity.packageName(pkg) != JEENY_PACKAGE) {
            return false
        }
        return node.isVisibleToUser
    }

    private fun buildSettingsSnapshot(): SettingsSnapshot {
        val isPriceSet = automationPrefs.getBoolean("is_price_set", false)
        val isPriceEnabled = automationPrefs.getBoolean("is_price_enabled", true)
        val isPriceGreater = automationPrefs.getBoolean("is_price_greater", true)
        val priceConditionFloat = automationPrefs.getFloat("price_condition", 2.50f)

        val priceThreshold = if (isPriceSet) convertPriceToMinorUnits(priceConditionFloat) else null
        val comparison = if (isPriceGreater) {
            PriceComparison.GREATER_OR_EQUAL
        } else {
            PriceComparison.LESS_OR_EQUAL
        }
        val priceCondition = PriceCondition(
            isEnabled = isPriceEnabled,
            comparison = comparison,
            thresholdMinorUnits = priceThreshold
        )

        val isTimeSet = automationPrefs.getBoolean("is_time_set", false)
        val timeConditionMinutes = automationPrefs.getInt("time_condition", 0)
        val timeThreshold = if (isTimeSet && timeConditionMinutes > 0) timeConditionMinutes else null
        val timeCondition = TimeCondition(
            thresholdMinutes = timeThreshold
        )

        val rawTaxi = automationPrefs.getString(TaxiAppPrefs.KEY_SELECTED_TAXI_APP, null)
        val taxiApp = TaxiAppPolicy.resolve(rawTaxi)
        val providerMode = when (taxiApp) {
            TaxiApp.JEENY -> ProviderMode.JEENY
            TaxiApp.PETRA_RIDE -> ProviderMode.PETRA
            TaxiApp.ALL_SUPPORTED -> ProviderMode.ALL_SUPPORTED
        }

        val blockedLocations = automationPrefs.getStringSet(BlockedLocationPrefs.KEY_BLOCKED_LOCATIONS, emptySet())
            ?.toSet() ?: emptySet()

        val rejectNonMatching = automationPrefs.getBoolean(RejectSettings.KEY_REJECT_NON_MATCHING_ORDERS, false)
        val soundOnAccept = automationPrefs.getBoolean("sound_on_accept", true)
        val autoOpenMap = automationPrefs.getBoolean(
            PostAcceptNavigationPrefs.KEY_ENABLED,
            PostAcceptNavigationPrefs.DEFAULT_ENABLED
        )

        return SettingsSnapshot(
            providerMode = providerMode,
            priceCondition = priceCondition,
            timeCondition = timeCondition,
            blockedLocations = blockedLocations,
            rejectNonMatching = rejectNonMatching,
            soundOnAccept = soundOnAccept,
            autoOpenMap = autoOpenMap
        )
    }

    internal fun resolveProviderSettings(base: SettingsSnapshot, provider: Provider): SettingsSnapshot {
        if (!automationPrefs.getBoolean(com.example.settings.OrderConditionsPrefs.KEY_SEPARATE_CONDITIONS_ENABLED, false)) {
            return base
        }
        val prefix = when (provider) {
            Provider.JEENY -> com.example.settings.OrderConditionsPrefs.PREFIX_JEENY
            Provider.PETRA -> com.example.settings.OrderConditionsPrefs.PREFIX_PETRA
        }
        val draft = com.example.settings.OrderConditionsPrefs.readDraft(automationPrefs, prefix)
        val priceThreshold = if (draft.isPriceSet) convertPriceToMinorUnits(draft.priceFloat) else null
        val comparison = if (draft.isPriceGreater) PriceComparison.GREATER_OR_EQUAL else PriceComparison.LESS_OR_EQUAL
        val providerPriceCondition = PriceCondition(
            isEnabled = draft.isPriceEnabled,
            comparison = comparison,
            thresholdMinorUnits = priceThreshold
        )
        val timeThreshold = if (draft.isTimeSet && draft.timeMinutes > 0) draft.timeMinutes else null
        val providerTimeCondition = TimeCondition(thresholdMinutes = timeThreshold)

        return SettingsSnapshot(
            providerMode = base.providerMode,
            priceCondition = providerPriceCondition,
            timeCondition = providerTimeCondition,
            blockedLocations = base.blockedLocations,
            rejectNonMatching = base.rejectNonMatching,
            soundOnAccept = base.soundOnAccept,
            autoOpenMap = base.autoOpenMap
        )
    }

    override fun onInterrupt() {
        try {
            ServiceHealth.recordServiceInterrupted(SystemClock.elapsedRealtime())
        } catch (_: Throwable) {
            // Fail-open
        }
        clearAllTransientState()
    }

    override fun onDestroy() {
        try {
            ServiceHealth.recordServiceDestroyed(SystemClock.elapsedRealtime())
        } catch (_: Throwable) {
            // Fail-open
        }
        requestKeepAliveStop()
        clearAllTransientState()
        AllSupportedWaitingController.clear()
        handleSoundOnServiceDestroyed()
        if (::automationPrefs.isInitialized) {
            automationPrefs.unregisterOnSharedPreferenceChangeListener(prefChangeListener)
        }
        if (::overlayController.isInitialized) overlayController.removeWindows()
        stopProtectionWatchdog()
        isOverlayActive = false
        isServiceRunning = false
        super.onDestroy()
    }

    internal var keepAliveStarter: (Context) -> Unit = { ctx ->
        KeepAliveService.start(ctx)
    }

    internal var keepAliveStopper: (Context) -> Unit = { ctx ->
        KeepAliveService.stop(ctx)
    }

    internal fun requestKeepAliveStart() {
        try {
            keepAliveStarter(this)
        } catch (e: Throwable) {
            // Fail-open: Never disrupt accessibility service or automation
        }
    }

    internal fun requestKeepAliveStop() {
        try {
            keepAliveStopper(this)
        } catch (e: Throwable) {
            // Fail-open: Exception-safe teardown
        }
    }

    private fun showOverlay() {
        if (!isServiceRunning || !Settings.canDrawOverlays(this)) {
            isOverlayActive = false
            return
        }
        // The attachment callback is authoritative. Clear stale state before the attempt, then
        // only promote to true here when attachment is already observable; never overwrite a
        // synchronous/asynchronous true callback with a false post-addView snapshot.
        isOverlayActive = false
        requestKeepAliveStart()
        val bubbleOwned = overlayController.showBubble()
        if (overlayController.isBubbleAttached() || bubbleOwned) {
            isOverlayActive = true
            startProtectionWatchdog()
        }
        if (!bubbleOwned) {
            requestKeepAliveStop()
            isOverlayActive = false
            stopProtectionWatchdog()
        }
    }

    private fun fullStopAutoRide() {
        // Close the automation gate first so no event can enter scanner/action work during teardown.
        isOverlayActive = false
        stopProtectionWatchdog()
        cleanPipelineAndReset()
        if (AllSupportedWaitingController.current.isWaiting) {
            AllSupportedWaitingController.clear()
            Log.d(ALL_SUPPORTED_WAIT_TAG, "WAIT_CLEARED_BY_STOP")
        }
        if (::overlayController.isInitialized) overlayController.removeWindows()
        requestKeepAliveStop()
    }

    private val protectionWatchdogHandler = Handler(Looper.getMainLooper())
    private val protectionWatchdogRunnable = object : Runnable {
        override fun run() {
            if (isOverlayActive) {
                val issue = ProtectionHealthMonitor.evaluateCritical(applicationContext)
                if (issue != null) {
                    stopAutomationAndAlert(issue)
                    return
                }
                protectionWatchdogHandler.postDelayed(this, 3500L)
            }
        }
    }

    private fun startProtectionWatchdog() {
        protectionWatchdogHandler.removeCallbacks(protectionWatchdogRunnable)
        protectionWatchdogHandler.postDelayed(protectionWatchdogRunnable, 3500L)
    }

    private fun stopProtectionWatchdog() {
        protectionWatchdogHandler.removeCallbacks(protectionWatchdogRunnable)
    }

    internal fun stopAutomationAndAlert(issue: ProtectionIssue) {
        Log.w("AutoRideWatchdog", "Critical protection lost: ${issue.type}, stopping automation")
        fullStopAutoRide()
        SoundHelper.playWarningAlert()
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
        lastConfirmedAcceptOrderKey = null
        acceptConfirmationCount = 0
        lastConfirmedPetraOrderKey = null
        petraAcceptConfirmationCount = 0
        lastPetraNavigationResult = null
        lastDirectionsClickResult = null
        try {
            SoundHelper.stopAcceptSound()
        } catch (_: Throwable) {}
        try {
            AllSupportedWaitingController.clear()
        } catch (_: Throwable) {}
        System.gc()
    }

    internal var activeBlockedOrderFingerprint: String? = null
    internal var activeBlockedConfiguredText: String? = null
    internal var activeBlockedOrderKey: String?
        get() = activeBlockedOrderFingerprint
        set(value) { activeBlockedOrderFingerprint = value }

    internal var expiredJeenyAcceptFingerprint: String? = null

    internal var lastPetraActionKey: String? = null
    internal var lastPetraActionAtMs: Long = 0L

    internal var blockedNotificationListener: ((match: BlockedLocationMatch, orderKey: String) -> Unit)? = null

    internal fun showBlockedLocationNotification(match: BlockedLocationMatch, orderKey: String) {
        blockedNotificationListener?.invoke(match, orderKey)
        if (::overlayController.isInitialized) {
            overlayController.showBlockedLocationPopup(match.configuredBlockedText, match.matchedOrderText)
        }
    }

    internal fun buildBlockedOrderFingerprint(order: OrderSnapshot, configuredBlockedText: String): String {
        val orderFingerprint = buildJeenyOrderFingerprint(order)
        val normalizedBlocked = normalizeLocationText(configuredBlockedText)
        return "$orderFingerprint|$normalizedBlocked"
    }

    internal fun processJeenyScanResult(
        result: JeenyScanResult,
        settings: SettingsSnapshot,
        nowMs: Long
    ) {
        if (AllSupportedWaitingController.current.isWaiting) return
        LastTaxiScanDiagnostics.record(
            TaxiScanDiagnosticFactory.fromOrder(
                provider = TaxiDiagnosticProvider.JEENY,
                packageName = result.packageName,
                order = result.order,
                settings = settings,
                acceptFound = result.acceptNode != null,
                rejectFound = result.rejectNode != null,
                containerFound = true,
                blocked = result.blocked,
                paymentMethod = result.paymentMethod,
                priceSource = result.priceSource,
                topCardCandidates = result.topCardCandidates
            )
        )
        if (result.blockedMatch != null) {
            val currentOrderFingerprint = buildJeenyOrderFingerprint(result.order)
            if (activeBlockedOrderFingerprint != currentOrderFingerprint) {
                activeBlockedOrderFingerprint = currentOrderFingerprint
                activeBlockedConfiguredText =
                    normalizeLocationText(result.blockedMatch.configuredBlockedText)
                showBlockedLocationNotification(result.blockedMatch, currentOrderFingerprint)
            }
            return
        }

        if (activeBlockedOrderFingerprint != null) {
            val currentFingerprint = buildJeenyOrderFingerprint(result.order)
            if (isClearlyDifferentOrder(currentFingerprint, activeBlockedOrderFingerprint)) {
                activeBlockedOrderFingerprint = null
                activeBlockedConfiguredText = null
            }
        }

        if (expiredJeenyAcceptFingerprint != null) {
            val currentFingerprint = buildJeenyOrderFingerprint(result.order)
            if (isClearlyDifferentOrder(currentFingerprint, expiredJeenyAcceptFingerprint)) {
                expiredJeenyAcceptFingerprint = null
            } else {
                return
            }
        }

        if (!OrderMatcher.canEvaluate(result.order, settings)) {
            return
        }

        if (OrderMatcher.matches(result.order, settings)) {
            executeJeenyAction(
                target = result.acceptNode,
                actionType = JeenyActionType.ACCEPT,
                order = result.order,
                orderContainer = result.orderContainer,
                nowMs = nowMs
            )
            return
        }

        if (!settings.rejectNonMatching) {
            return
        }

        if (!result.order.rejectAvailable || result.rejectNode == null) {
            LastTaxiScanDiagnostics.update { current ->
                if (current.failureReason == TaxiScanFailureReason.CONDITIONS_NOT_MATCHED) {
                    current.copy(failureReason = TaxiScanFailureReason.REJECT_NOT_FOUND)
                } else {
                    current
                }
            }
            return
        }

        val rejectNode = result.rejectNode

        executeJeenyAction(
            target = rejectNode,
            actionType = JeenyActionType.REJECT,
            order = result.order,
            orderContainer = result.orderContainer,
            nowMs = nowMs,
            allowStructuralCloseTarget = result.allowStructuralCloseReject
        )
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
        val orderKey = pending.orderFingerprint
        val dispatchedAtMs = pending.dispatchedAtMs
        pendingJeenyAction = null
        expiredJeenyAcceptFingerprint = null
        lastConfirmedAcceptOrderKey = orderKey
        acceptConfirmationCount++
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
        isPostAcceptSoundExecuted = false
        isPostAcceptDirectionsExecuted = false
        lastScheduledSoundDelayMs = null
        lastScheduledDirectionsDelayMs = null
        postAcceptHandler?.removeCallbacksAndMessages(null)

        cancelPetraPostAcceptCallbacks()
    }

    internal fun cancelPetraPostAcceptCallbacks() {
        currentPetraPostAcceptToken++
        isPetraPostAcceptSoundExecuted = false
        isPetraPostAcceptNavigationExecuted = false
        lastScheduledPetraSoundDelayMs = null
        lastScheduledPetraNavigationDelayMs = null
        petraPostAcceptHandler?.removeCallbacksAndMessages(null)
    }

    internal fun onJeenyAcceptConfirmed(
        orderKey: String,
        confirmedAtMs: Long,
        dispatchedAtMs: Long = confirmedAtMs
    ) {
        enterAllSupportedWaitingMode(AcceptedTaxiProvider.JEENY, orderKey)
        currentPostAcceptToken++
        val token = currentPostAcceptToken
        isPostAcceptSoundExecuted = false
        isPostAcceptDirectionsExecuted = false

        val elapsed = maxOf(0L, confirmedAtMs - dispatchedAtMs)
        val soundRemainingMs = maxOf(0L, POST_ACCEPT_SOUND_DELAY_MS - elapsed)
        val directionsRemainingMs = maxOf(0L, POST_ACCEPT_DIRECTIONS_DELAY_MS - elapsed)

        lastScheduledSoundDelayMs = soundRemainingMs
        lastScheduledDirectionsDelayMs = directionsRemainingMs

        schedulePostAcceptSound(token, soundRemainingMs)
        schedulePostAcceptDirections(token, directionsRemainingMs)
    }

    internal fun schedulePostAcceptSound(token: Long, delayMs: Long) {
        val action = Runnable {
            executePostAcceptSound(token)
        }
        val scheduler = postAcceptScheduler
        if (scheduler != null) {
            scheduler(delayMs, action)
        } else {
            ensurePostAcceptHandler()?.postDelayed(action, delayMs)
        }
    }

    internal fun schedulePostAcceptDirections(token: Long, delayMs: Long) {
        val action = Runnable {
            executePostAcceptDirections(token)
        }
        val scheduler = postAcceptScheduler
        if (scheduler != null) {
            scheduler(delayMs, action)
        } else {
            ensurePostAcceptHandler()?.postDelayed(action, delayMs)
        }
    }

    private fun ensurePostAcceptHandler(): Handler? {
        if (postAcceptHandler == null) {
            try {
                val looper = Looper.getMainLooper()
                if (looper != null) {
                    postAcceptHandler = Handler(looper)
                }
            } catch (_: Exception) {}
        }
        return postAcceptHandler
    }

    internal fun executePostAcceptSound(token: Long) {
        if (token != currentPostAcceptToken) return
        if (isPostAcceptSoundExecuted) return
        if (!currentSettings.soundOnAccept) return

        isPostAcceptSoundExecuted = true
        soundPlayCount++
        try {
            val ctx = runCatching { applicationContext }.getOrNull() ?: this
            SoundHelper.playAcceptSound(ctx)
        } catch (_: Exception) {}
    }

    internal fun executePostAcceptDirections(
        token: Long,
        getRoot: () -> AccessibilityNodeInfo? = { freshDirectionsRootProvider?.invoke() ?: rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { directionsNodeClickPerformer?.invoke(it) ?: it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        dispatchGestureAction: (AccessibilityNodeInfo) -> Boolean = { node ->
            val bounds = Rect()
            if (isDirectionsTargetValidForGesture(node, bounds)) {
                val gesture = createTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat(), 5L)
                try {
                    dispatchGesture(gesture, null, null)
                } catch (_: Exception) {
                    false
                }
            } else {
                false
            }
        }
    ): DirectionsClickResult? {
        if (token != currentPostAcceptToken) return null
        if (isPostAcceptDirectionsExecuted) return null
        if (!currentSettings.autoOpenMap) return null

        isPostAcceptDirectionsExecuted = true

        val node = findFreshDirectionsNode(getRoot, getWindows, getChildren) ?: run {
            lastDirectionsClickResult = DirectionsClickResult.FAILED
            return DirectionsClickResult.FAILED
        }
        val result = executeDirectionsClick(
            target = node,
            performNodeClick = performNodeClick,
            getParent = getParent,
            dispatchGestureAction = dispatchGestureAction
        )
        lastDirectionsClickResult = result
        if (result != DirectionsClickResult.FAILED) {
            directionsClickCount++
        }
        return result
    }

    internal fun findFreshDirectionsNode(
        getRoot: () -> AccessibilityNodeInfo? = { freshDirectionsRootProvider?.invoke() ?: rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): AccessibilityNodeInfo? {
        val roots = acquireAuthoritativeJeenyRoots(getRoot, getWindows)
        if (roots.isEmpty()) return null

        for (root in roots) {
            val node = searchDirectionsInTree(root, MAX_POST_ACCEPT_CONFIRMATION_NODES, getChildren)
            if (node != null) return node
        }
        return null
    }

    internal fun searchDirectionsInTree(
        root: AccessibilityNodeInfo,
        maxNodes: Int = MAX_POST_ACCEPT_CONFIRMATION_NODES,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): AccessibilityNodeInfo? {
        if (TaxiTestIdentity.packageName(root.packageName?.toString()) != JEENY_PACKAGE) return null

        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var visited = 0

        while (pending.isNotEmpty() && visited < maxNodes) {
            val node = pending.removeFirst()
            visited++

            if (TaxiTestIdentity.packageName(node.packageName?.toString()) == JEENY_PACKAGE &&
                node.isEnabled &&
                node.isVisibleToUser
            ) {
                val text = node.text?.toString()
                val desc = node.contentDescription?.toString()
                if (isJeenyDirectionsLabel(text) || isJeenyDirectionsLabel(desc)) {
                    return node
                }
            }

            val customChildren = getChildren?.invoke(node)
            if (customChildren != null) {
                pending.addAll(customChildren)
            } else {
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i)
                    if (child != null) pending.add(child)
                }
            }
        }
        return null
    }

    internal fun findClickableDirectionsAncestor(
        target: AccessibilityNodeInfo,
        maxDepth: Int = 4,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = getParent(target)
        var depth = 0
        val bounds = Rect()

        while (current != null && depth < maxDepth) {
            if (TaxiTestIdentity.packageName(current.packageName?.toString()) == JEENY_PACKAGE &&
                current.isEnabled &&
                current.isVisibleToUser &&
                current.isClickable
            ) {
                current.getBoundsInScreen(bounds)
                if (!bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0) {
                    return current
                }
            }
            current = getParent(current)
            depth++
        }
        return null
    }

    internal fun isDirectionsTargetValidForGesture(
        target: AccessibilityNodeInfo?,
        boundsOut: Rect? = null
    ): Boolean {
        if (target == null) return false
        if (TaxiTestIdentity.packageName(target.packageName?.toString()) != JEENY_PACKAGE) return false
        if (!target.isEnabled || !target.isVisibleToUser) return false

        val bounds = boundsOut ?: Rect()
        target.getBoundsInScreen(bounds)
        if (bounds.isEmpty || bounds.width() <= 0 || bounds.height() <= 0) return false

        val text = target.text?.toString()?.trim()
        val desc = target.contentDescription?.toString()?.trim()
        val isDirections = (!text.isNullOrEmpty() && isJeenyDirectionsLabel(text)) ||
            (!desc.isNullOrEmpty() && isJeenyDirectionsLabel(desc))
        if (!isDirections) return false

        val centerX = bounds.centerX().toFloat()
        val centerY = bounds.centerY().toFloat()
        try {
            val displayMetrics = resources?.displayMetrics
            if (displayMetrics != null) {
                val screenWidth = displayMetrics.widthPixels
                val screenHeight = displayMetrics.heightPixels
                if (screenWidth > 0 && screenHeight > 0) {
                    if (!isCoordinateInsideScreen(centerX, centerY, screenWidth, screenHeight)) {
                        return false
                    }
                }
            }
        } catch (_: Exception) {}

        return true
    }

    internal fun executeDirectionsClick(
        target: AccessibilityNodeInfo,
        performNodeClick: (AccessibilityNodeInfo) -> Boolean = { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) },
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        dispatchGestureAction: (AccessibilityNodeInfo) -> Boolean = { node ->
            val bounds = Rect()
            if (isDirectionsTargetValidForGesture(node, bounds)) {
                val gesture = createTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat(), 5L)
                try {
                    dispatchGesture(gesture, null, null)
                } catch (_: Exception) {
                    false
                }
            } else {
                false
            }
        }
    ): DirectionsClickResult {
        // 1. Direct ACTION_CLICK
        if (performNodeClick(target)) {
            return DirectionsClickResult.DIRECT_CLICK
        }

        // 2. Clickable ancestor fallback (max depth = 4)
        val ancestor = findClickableDirectionsAncestor(target, maxDepth = 4, getParent = getParent)
        if (ancestor != null && performNodeClick(ancestor)) {
            return DirectionsClickResult.CLICKABLE_ANCESTOR
        }

        // 3. Validated gesture
        if (dispatchGestureAction(target)) {
            return DirectionsClickResult.GESTURE_DISPATCHED
        }

        return DirectionsClickResult.FAILED
    }

    internal enum class DirectionsClickResult {
        DIRECT_CLICK,
        CLICKABLE_ANCESTOR,
        GESTURE_DISPATCHED,
        FAILED
    }

    internal enum class PendingAcceptOutcome {
        SAME_OFFER_RETAINED,
        NEW_OFFER_PROCESSED,
        CONFIRMED,
        AWAITING_CONFIRMATION,
        NO_USABLE_ROOT_RETAINED,
        EXPIRED_CLEARED
    }

    internal fun acquireAuthoritativeJeenyRoots(
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        }
    ): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        val activeRoot = getRoot()
        if (activeRoot != null && TaxiTestIdentity.packageName(activeRoot.packageName?.toString()) == JEENY_PACKAGE) {
            roots.add(activeRoot)
        }

        val windowsList = getWindows()
        if (!windowsList.isNullOrEmpty()) {
            var inspected = 0
            for (window in windowsList) {
                if (!window.isActive && !window.isFocused) continue
                if (inspected >= MAX_JEENY_FALLBACK_WINDOWS) break
                inspected++

                val windowRoot = window.root ?: continue
                if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == JEENY_PACKAGE && !roots.contains(windowRoot)) {
                    roots.add(windowRoot)
                }
            }
            if (roots.isEmpty()) {
                for (window in windowsList) {
                    val windowRoot = window.root ?: continue
                    if (TaxiTestIdentity.packageName(windowRoot.packageName?.toString()) == JEENY_PACKAGE && !roots.contains(windowRoot)) {
                        roots.add(windowRoot)
                        break
                    }
                }
            }
        }
        return roots
    }

    internal fun acquireFullJeenyRoot(
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        }
    ): AccessibilityNodeInfo? {
        return acquireAuthoritativeJeenyRoots(getRoot, getWindows).firstOrNull()
    }

    internal fun scanAuthoritativeConfirmation(
        roots: List<AccessibilityNodeInfo>,
        maxNodesPerRoot: Int = MAX_POST_ACCEPT_CONFIRMATION_NODES,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): MultiRootConfirmationResult {
        if (roots.isEmpty()) {
            return MultiRootConfirmationResult(
                offerPresent = false,
                directionsPresent = false,
                allScansComplete = false,
                rootsInspected = 0
            )
        }

        var anyDirections = false
        var allComplete = true

        for (root in roots) {
            val scan = scanPostAcceptConfirmation(root, maxNodesPerRoot, getChildren)
            if (scan.offerPresent) {
                return MultiRootConfirmationResult(
                    offerPresent = true,
                    directionsPresent = scan.directionsPresent,
                    allScansComplete = false,
                    rootsInspected = roots.size
                )
            }
            if (scan.directionsPresent) {
                anyDirections = true
            }
            if (!scan.scanComplete) {
                allComplete = false
            }
        }

        return MultiRootConfirmationResult(
            offerPresent = false,
            directionsPresent = anyDirections,
            allScansComplete = allComplete,
            rootsInspected = roots.size
        )
    }

    internal fun checkAndClearSuppressionOnOfferAbsent(
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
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
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        dispatchGestureRetry: (AccessibilityNodeInfo) -> Boolean = { node ->
            performGestureClick(node, JeenyActionType.ACCEPT)
        }
    ): PendingAcceptOutcome? {
        val pending = pendingJeenyAction ?: return null
        if (pending.actionType != JeenyActionType.ACCEPT) {
            pendingJeenyAction = null
            return PendingAcceptOutcome.EXPIRED_CLEARED
        }
        val elapsed = nowMs - pending.dispatchedAtMs
        if (elapsed > POST_ACCEPT_CONFIRMATION_WINDOW_MS || elapsed < 0) {
            handleAcceptTimeout(pending, nowMs)
            return PendingAcceptOutcome.EXPIRED_CLEARED
        }

        val roots = acquireAuthoritativeJeenyRoots(getRoot, getWindows)
        if (roots.isEmpty()) {
            return PendingAcceptOutcome.NO_USABLE_ROOT_RETAINED
        }

        val confirmScan = scanAuthoritativeConfirmation(roots, MAX_POST_ACCEPT_CONFIRMATION_NODES, getChildren)
        if (confirmScan.offerPresent) {
            val orderScan = roots.firstNotNullOfOrNull { r ->
                scanJeeny(r, settings, MAX_JEENY_VISITED_NODES, getChildren, getParent)
            }
            if (orderScan != null && orderScan.acceptNode != null) {
                val currentFingerprint = buildJeenyOrderFingerprint(orderScan.order)
                if (isClearlyDifferentOrder(currentFingerprint, pending.orderFingerprint)) {
                    pendingJeenyAction = null
                    processJeenyScanResult(orderScan, settings, nowMs)
                    return PendingAcceptOutcome.NEW_OFFER_PROCESSED
                } else {
                    if (pending.dispatchedViaNodeClick &&
                        !pending.gestureRetryDispatched &&
                        elapsed >= JEENY_ACCEPT_GESTURE_RETRY_DELAY_MS
                    ) {
                        if (dispatchGestureRetry(orderScan.acceptNode)) {
                            pendingJeenyAction = pending.copy(gestureRetryDispatched = true)
                            LastTaxiScanDiagnostics.update {
                                it.copy(gestureClick = ClickDiagnosticResult.SUCCESS)
                            }
                        }
                    }
                    return PendingAcceptOutcome.SAME_OFFER_RETAINED
                }
            } else {
                return PendingAcceptOutcome.SAME_OFFER_RETAINED
            }
        } else {
            if (confirmScan.directionsPresent && confirmScan.allScansComplete) {
                confirmAccept(pending, nowMs)
                return PendingAcceptOutcome.CONFIRMED
            } else {
                return PendingAcceptOutcome.AWAITING_CONFIRMATION
            }
        }
    }

    internal fun processJeenyConfirmation(
        scanResult: PostAcceptScanResult,
        nowMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        val pending = pendingJeenyAction ?: return false
        val decision = evaluateAcceptConfirmation(pending, scanResult, nowMs)
        return when (decision) {
            AcceptConfirmationDecision.CONFIRMED -> {
                confirmAccept(pending, nowMs)
                true
            }
            AcceptConfirmationDecision.EXPIRED -> {
                handleAcceptTimeout(pending, nowMs)
                false
            }
            AcceptConfirmationDecision.OFFER_STILL_PRESENT -> {
                false
            }
            AcceptConfirmationDecision.NO_PENDING,
            AcceptConfirmationDecision.NOT_ACCEPT,
            AcceptConfirmationDecision.AWAITING_DIRECTIONS -> {
                false
            }
        }
    }

    internal fun acquireAndCheckConfirmation(
        event: AccessibilityEvent?,
        nowMs: Long = SystemClock.elapsedRealtime(),
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): Boolean {
        val pending = pendingJeenyAction ?: return false
        if (pending.actionType != JeenyActionType.ACCEPT) {
            pendingJeenyAction = null
            return false
        }
        val elapsed = nowMs - pending.dispatchedAtMs
        if (elapsed > POST_ACCEPT_CONFIRMATION_WINDOW_MS || elapsed < 0) {
            handleAcceptTimeout(pending, nowMs)
            return false
        }

        val roots = acquireAuthoritativeJeenyRoots(getRoot, getWindows)
        if (roots.isEmpty()) return false

        val multiScan = scanAuthoritativeConfirmation(roots, MAX_POST_ACCEPT_CONFIRMATION_NODES, getChildren)
        if (multiScan.offerPresent) {
            return false
        }
        if (multiScan.directionsPresent && multiScan.allScansComplete) {
            return confirmAccept(pending, nowMs)
        }
        return false
    }

    internal fun onActionDispatched(
        actionType: JeenyActionType,
        order: OrderSnapshot,
        nowMs: Long,
        dispatchedViaNodeClick: Boolean = false
    ) {
        if (actionType == JeenyActionType.ACCEPT) {
            cancelPostAcceptCallbacks()
            val orderFingerprint = buildJeenyOrderFingerprint(order)
            pendingJeenyAction = PendingJeenyAction(
                actionType = actionType,
                orderFingerprint = orderFingerprint,
                dispatchedAtMs = nowMs,
                dispatchedViaNodeClick = dispatchedViaNodeClick
            )
        }
    }

    internal fun performGestureClick(
        target: AccessibilityNodeInfo,
        actionType: JeenyActionType,
        allowStructuralCloseTarget: Boolean = false,
        dispatch: (GestureDescription) -> Boolean = { gesture -> dispatchGesture(gesture, null, null) }
    ): Boolean {
        val bounds = Rect()
        if (!isTargetValidForAction(target, actionType, bounds, allowStructuralCloseTarget)) {
            return false
        }

        val centerX = bounds.centerX().toFloat()
        val centerY = bounds.centerY().toFloat()

        try {
            val displayMetrics = resources?.displayMetrics
            if (displayMetrics != null) {
                val screenWidth = displayMetrics.widthPixels
                val screenHeight = displayMetrics.heightPixels
                if (screenWidth > 0 && screenHeight > 0) {
                    if (!isCoordinateInsideScreen(centerX, centerY, screenWidth, screenHeight)) {
                        return false
                    }
                }
            }
        } catch (_: Exception) {
            // In unattached service context (such as unit tests), skip display boundary check
        }

        val gesture = createTapGesture(centerX, centerY)
        return dispatch(gesture)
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
        if (target == null || !isDescendantOf(target, orderContainer, getParent)) {
            LastTaxiScanDiagnostics.update { it.copy(failureReason = TaxiScanFailureReason.UNKNOWN) }
            return ActionDispatchResult.FAILED
        }

        val bounds = Rect()
        val targetValidForAction = isTargetValidForAction(target, actionType, bounds, allowStructuralCloseTarget)
        LastTaxiScanDiagnostics.update {
            it.copy(
                targetVisible = target.isVisibleToUser,
                targetEnabled = target.isEnabled,
                targetBoundsValid = bounds.width() > 0 && bounds.height() > 0
            )
        }
        if (!targetValidForAction) {
            LastTaxiScanDiagnostics.update {
                it.copy(
                    failureReason = when {
                        !target.isVisibleToUser -> TaxiScanFailureReason.ACCEPT_TARGET_NOT_VISIBLE
                        !target.isEnabled -> TaxiScanFailureReason.ACCEPT_TARGET_DISABLED
                        bounds.width() <= 0 || bounds.height() <= 0 -> TaxiScanFailureReason.ACCEPT_TARGET_INVALID_BOUNDS
                        else -> TaxiScanFailureReason.UNKNOWN
                    }
                )
            }
            return ActionDispatchResult.FAILED
        }
        val validTarget = target

        val actionKey = buildJeenyActionKey(actionType, order, bounds)
        if (isDuplicateAction(actionKey, lastJeenyActionKey, nowMs, lastJeenyActionAtMs)) {
            return ActionDispatchResult.FAILED
        }

        // 1. Direct target ACTION_CLICK
        if (performNodeClick(validTarget)) {
            lastJeenyActionKey = actionKey
            lastJeenyActionAtMs = nowMs
            onActionDispatched(actionType, order, nowMs, dispatchedViaNodeClick = true)
            LastTaxiScanDiagnostics.record(
                LastTaxiScanDiagnostic(
                    provider = TaxiDiagnosticProvider.JEENY,
                    packageName = validTarget.packageName?.toString() ?: JEENY_PACKAGE,
                    scanStatus = DiagnosticStatus.COMPLETE,
                    acceptStatus = if (actionType == JeenyActionType.ACCEPT) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
                    rejectStatus = if (actionType == JeenyActionType.REJECT) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
                    priceFound = order.priceMinorUnits != null,
                    priceMinorUnits = order.priceMinorUnits,
                    etaFound = order.etaMinutes != null,
                    etaMinutes = order.etaMinutes,
                    paymentMethod = PaymentMethodDiagnostic.NOT_FOUND,
                    orderContainerStatus = EvidenceStatus.FOUND,
                    packageGate = RuleDiagnosticResult.PASS,
                    priceCondition = RuleDiagnosticResult.PASS,
                    etaCondition = RuleDiagnosticResult.PASS,
                    blockedLocationCheck = RuleDiagnosticResult.PASS,
                    matcherResult = RuleDiagnosticResult.PASS,
                    targetVisible = validTarget.isVisibleToUser,
                    targetEnabled = validTarget.isEnabled,
                    targetBoundsValid = bounds.width() > 0 && bounds.height() > 0,
                    directClick = ClickDiagnosticResult.SUCCESS,
                    finalAction = if (actionType == JeenyActionType.ACCEPT) FinalTaxiActionDiagnostic.ACCEPT else FinalTaxiActionDiagnostic.REJECT,
                    failureReason = TaxiScanFailureReason.NONE
                )
            )
            return ActionDispatchResult.DIRECT_NODE
        }
        LastTaxiScanDiagnostics.update { it.copy(directClick = ClickDiagnosticResult.FAILED) }

        // 2. Clickable ancestor fallback
        val ancestor = findClickableAncestor(validTarget, orderContainer, getParent)
        if (ancestor != null && performNodeClick(ancestor)) {
            lastJeenyActionKey = actionKey
            lastJeenyActionAtMs = nowMs
            onActionDispatched(actionType, order, nowMs, dispatchedViaNodeClick = true)
            LastTaxiScanDiagnostics.record(
                LastTaxiScanDiagnostic(
                    provider = TaxiDiagnosticProvider.JEENY,
                    packageName = validTarget.packageName?.toString() ?: JEENY_PACKAGE,
                    scanStatus = DiagnosticStatus.COMPLETE,
                    acceptStatus = if (actionType == JeenyActionType.ACCEPT) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
                    rejectStatus = if (actionType == JeenyActionType.REJECT) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
                    priceFound = order.priceMinorUnits != null,
                    priceMinorUnits = order.priceMinorUnits,
                    etaFound = order.etaMinutes != null,
                    etaMinutes = order.etaMinutes,
                    paymentMethod = PaymentMethodDiagnostic.NOT_FOUND,
                    orderContainerStatus = EvidenceStatus.FOUND,
                    packageGate = RuleDiagnosticResult.PASS,
                    priceCondition = RuleDiagnosticResult.PASS,
                    etaCondition = RuleDiagnosticResult.PASS,
                    blockedLocationCheck = RuleDiagnosticResult.PASS,
                    matcherResult = RuleDiagnosticResult.PASS,
                    targetVisible = validTarget.isVisibleToUser,
                    targetEnabled = validTarget.isEnabled,
                    targetBoundsValid = bounds.width() > 0 && bounds.height() > 0,
                    ancestorClick = ClickDiagnosticResult.SUCCESS,
                    finalAction = if (actionType == JeenyActionType.ACCEPT) FinalTaxiActionDiagnostic.ACCEPT else FinalTaxiActionDiagnostic.REJECT,
                    failureReason = TaxiScanFailureReason.NONE
                )
            )
            return ActionDispatchResult.CLICKABLE_ANCESTOR
        }
        LastTaxiScanDiagnostics.update { it.copy(ancestorClick = ClickDiagnosticResult.FAILED) }

        // 3. Gesture fallback
        val gestureSucceeded = if (dispatchGestureAction != null) {
            dispatchGestureAction(validTarget, actionType)
        } else {
            performGestureClick(validTarget, actionType, allowStructuralCloseTarget = allowStructuralCloseTarget)
        }
        if (gestureSucceeded) {
            lastJeenyActionKey = actionKey
            lastJeenyActionAtMs = nowMs
            onActionDispatched(actionType, order, nowMs)
            LastTaxiScanDiagnostics.record(
                LastTaxiScanDiagnostic(
                    provider = TaxiDiagnosticProvider.JEENY,
                    packageName = validTarget.packageName?.toString() ?: JEENY_PACKAGE,
                    scanStatus = DiagnosticStatus.COMPLETE,
                    acceptStatus = if (actionType == JeenyActionType.ACCEPT) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
                    rejectStatus = if (actionType == JeenyActionType.REJECT) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
                    priceFound = order.priceMinorUnits != null,
                    priceMinorUnits = order.priceMinorUnits,
                    etaFound = order.etaMinutes != null,
                    etaMinutes = order.etaMinutes,
                    paymentMethod = PaymentMethodDiagnostic.NOT_FOUND,
                    orderContainerStatus = EvidenceStatus.FOUND,
                    packageGate = RuleDiagnosticResult.PASS,
                    priceCondition = RuleDiagnosticResult.PASS,
                    etaCondition = RuleDiagnosticResult.PASS,
                    blockedLocationCheck = RuleDiagnosticResult.PASS,
                    matcherResult = RuleDiagnosticResult.PASS,
                    targetVisible = validTarget.isVisibleToUser,
                    targetEnabled = validTarget.isEnabled,
                    targetBoundsValid = bounds.width() > 0 && bounds.height() > 0,
                    gestureClick = ClickDiagnosticResult.SUCCESS,
                    finalAction = if (actionType == JeenyActionType.ACCEPT) FinalTaxiActionDiagnostic.ACCEPT else FinalTaxiActionDiagnostic.REJECT,
                    failureReason = TaxiScanFailureReason.NONE
                )
            )
            return ActionDispatchResult.GESTURE_DISPATCHED
        }

        LastTaxiScanDiagnostics.update {
            it.copy(
                gestureClick = ClickDiagnosticResult.FAILED,
                finalAction = FinalTaxiActionDiagnostic.NONE,
                failureReason = TaxiScanFailureReason.GESTURE_CLICK_FAILED
            )
        }
        return ActionDispatchResult.FAILED
    }

    private fun enterAllSupportedWaitingMode(
        provider: AcceptedTaxiProvider,
        orderFingerprint: String
    ) {
        val selectedTaxi = try {
            TaxiAppPrefs.read(applicationContext)
        } catch (_: Throwable) {
            return
        }
        if (selectedTaxi != TaxiApp.ALL_SUPPORTED) return
        if (AllSupportedWaitingController.enter(provider, orderFingerprint)) {
            pendingJeenyAction = null
            pendingPetraAccept = null
            Log.d(
                ALL_SUPPORTED_WAIT_TAG,
                if (provider == AcceptedTaxiProvider.JEENY) "WAIT_ENTER_JEENY" else "WAIT_ENTER_PETRA"
            )
            showAllSupportedWaitingPopup(provider)
        }
    }

    private fun showAllSupportedWaitingPopup(provider: AcceptedTaxiProvider) {
        if (!::overlayController.isInitialized) return
        val isArabic = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("app_lang", "ar") == "ar"
        overlayController.showAllSupportedWaitingPopup(provider, isArabic) {
            Log.d(ALL_SUPPORTED_WAIT_TAG, "WAIT_CONTINUE")
            AllSupportedWaitingController.clear()
        }
    }

    internal fun isWaitingPopupShowingOrActive(): Boolean {
        if (AllSupportedWaitingController.current.isWaiting) return true
        if (::overlayController.isInitialized && overlayController.isWaitingPopupOwned()) return true
        return false
    }

    internal data class PendingJeenyAction(
        val actionType: JeenyActionType,
        val orderFingerprint: String,
        val dispatchedAtMs: Long,
        val dispatchedViaNodeClick: Boolean = false,
        val gestureRetryDispatched: Boolean = false
    ) {
        val orderKey: String get() = orderFingerprint
    }

    internal data class PostAcceptScanResult(
        val offerPresent: Boolean,
        val directionsPresent: Boolean,
        val visitedCount: Int = 0,
        val scanComplete: Boolean = true
    )

    internal data class MultiRootConfirmationResult(
        val offerPresent: Boolean,
        val directionsPresent: Boolean,
        val allScansComplete: Boolean,
        val rootsInspected: Int
    )

    internal enum class AcceptConfirmationDecision {
        NO_PENDING,
        NOT_ACCEPT,
        EXPIRED,
        OFFER_STILL_PRESENT,
        CONFIRMED,
        AWAITING_DIRECTIONS
    }

    internal enum class JeenyActionType {
        ACCEPT,
        REJECT
    }

    internal enum class ActionDispatchResult {
        DIRECT_NODE,
        CLICKABLE_ANCESTOR,
        GESTURE_DISPATCHED,
        FAILED
    }

    data class BlockedLocationMatch(
        val configuredBlockedText: String,
        val matchedOrderText: String
    )

    internal data class JeenyScanResult(
        val order: OrderSnapshot,
        val blockedMatch: BlockedLocationMatch?,
        val acceptNode: AccessibilityNodeInfo?,
        val rejectNode: AccessibilityNodeInfo?,
        val orderContainer: AccessibilityNodeInfo,
        val packageName: String? = null,
        val paymentMethod: PaymentMethodDiagnostic = PaymentMethodDiagnostic.NOT_FOUND,
        val priceSource: PriceSourceDiagnostic = PriceSourceDiagnostic.NOT_FOUND,
        val allowStructuralCloseReject: Boolean = false,
        val hasCompleteLocationAnchors: Boolean = false,
        val topCardCandidates: List<String> = emptyList()
    ) {
        val blocked: Boolean get() = blockedMatch != null
    }

    data class PetraScanResult(
        val order: OrderSnapshot,
        val blockedMatch: BlockedLocationMatch?,
        val acceptNode: AccessibilityNodeInfo?,
        val rejectNode: AccessibilityNodeInfo?,
        val orderContainer: AccessibilityNodeInfo,
        val scanComplete: Boolean = true,
        val semanticContainerEvidence: Boolean = false,
        val packageName: String? = null,
        val paymentMethod: PaymentMethodDiagnostic = PaymentMethodDiagnostic.NOT_FOUND
    ) {
        val blocked: Boolean get() = blockedMatch != null
    }

    internal data class PendingPetraAccept(
        val orderFingerprint: String,
        val dispatchedAtMs: Long
    )

    internal enum class PetraPendingAcceptOutcome {
        CONFIRMED,
        EXPIRED_CLEARED,
        SAME_OFFER_RETAINED,
        NEW_OFFER_PROCESSED,
        NO_USABLE_ROOT_RETAINED,
        AWAITING_CONFIRMATION
    }

    internal data class PetraPostAcceptScanResult(
        val offerPresent: Boolean,
        val anchorPresent: Boolean,
        val visitedCount: Int,
        val scanComplete: Boolean
    )

    internal data class PetraMultiRootConfirmationResult(
        val offerPresent: Boolean,
        val anchorPresent: Boolean,
        val allScansComplete: Boolean,
        val rootsInspected: Int
    )

    internal enum class PetraNavigationResult {
        SUCCESS_DIRECT,
        SUCCESS_ANCESTOR,
        SUCCESS_GESTURE,
        FAILED
    }

    companion object {
        const val ACTION_SHOW_PROTECTION_ALERT = "com.example.ACTION_SHOW_PROTECTION_ALERT"
        const val EXTRA_PROTECTION_ISSUE_TYPE = "extra_protection_issue_type"

        private const val ALL_SUPPORTED_WAIT_TAG = "ALL_SUPPORTED_WAIT"
        private const val PREFS_NAME = "taxi_clicker_prefs"

        const val JEENY_PACKAGE = "me.com.easytaxista"
        const val JEENY_BACKGROUND_ACTIVITY = "me.com.easytaxista.ui.ride.backgroundRideOffer.RideBackgroundActivity"
        const val PETRA_PACKAGE = "com.PetraRide_Captain"

        internal fun isRideBackgroundActivityNode(node: AccessibilityNodeInfo): Boolean {
            val className = node.className?.toString() ?: ""
            return className.contains("RideBackgroundActivity", ignoreCase = true)
        }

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
            "price_condition",
            "is_price_enabled",
            "is_price_greater",
            "is_price_set",
            "time_condition",
            "is_time_set",
            com.example.settings.OrderConditionsPrefs.KEY_SEPARATE_CONDITIONS_ENABLED,
            "jeeny_price_condition",
            "jeeny_is_price_enabled",
            "jeeny_is_price_greater",
            "jeeny_is_price_set",
            "jeeny_time_condition",
            "jeeny_is_time_set",
            "petra_price_condition",
            "petra_is_price_enabled",
            "petra_is_price_greater",
            "petra_is_price_set",
            "petra_time_condition",
            "petra_is_time_set",
            "sound_on_accept",
            RejectSettings.KEY_REJECT_NON_MATCHING_ORDERS,
            TaxiAppPrefs.KEY_SELECTED_TAXI_APP,
            BlockedLocationPrefs.KEY_BLOCKED_LOCATIONS,
            PostAcceptNavigationPrefs.KEY_ENABLED
        )

        private val MIN_WORD_REGEX = Regex("""\bmin\b""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private val ARABIC_DIACRITICS_REGEX = Regex("""[\u064B-\u065F\u0670\u0640]""")

        internal fun isJeenyAcceptLabel(raw: String): Boolean {
            val normalized = raw.trim().lowercase()
            return normalized == "accept offer" || normalized == "accept" || normalized == "قبول" || normalized == "قبول العرض"
        }

        internal fun isJeenyRejectLabel(raw: String): Boolean {
            val normalized = raw.trim().lowercase()
            return normalized == "reject button" || normalized == "reject" || normalized == "رفض"
        }

        internal fun isJeenyPriceLabel(raw: String): Boolean {
            val lower = raw.trim().lowercase()
            return lower.contains("estimated fare")
        }

        internal fun isJeenyEtaLabel(raw: String): Boolean {
            val lower = raw.trim().lowercase()
            if (lower.contains("estimated fare") || lower.contains("km")) return false
            val hasMinuteUnit = lower.contains("mins") ||
                lower.contains("minutes") ||
                lower.contains("minute") ||
                MIN_WORD_REGEX.containsMatchIn(lower) ||
                lower.contains("دقيقة") ||
                lower.contains("دقائق")
            return hasMinuteUnit && parseEtaMinutes(raw) != null
        }

        internal fun normalizeLocationText(text: String?): String {
            if (text == null) return ""
            var s = text.trim().lowercase()
            if (s.isEmpty()) return ""
            s = ARABIC_DIACRITICS_REGEX.replace(s, "")
            s = s.replace('أ', 'ا')
                .replace('إ', 'ا')
                .replace('آ', 'ا')
                .replace('ٱ', 'ا')
            s = WHITESPACE_REGEX.replace(s, " ")
            return s.trim()
        }

        internal fun isJeenyPickupAnchor(raw: String): Boolean {
            return raw.trim().equals("pick up icon", ignoreCase = true)
        }

        internal fun isJeenyDestinationAnchor(raw: String): Boolean {
            val trimmed = raw.trim()
            return trimmed.equals("destination  icon", ignoreCase = true) ||
                trimmed.equals("destination icon", ignoreCase = true)
        }

        internal fun isDescendantOf(
            node: AccessibilityNodeInfo?,
            ancestor: AccessibilityNodeInfo?,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): Boolean {
            if (node == null || ancestor == null) return false
            if (node == ancestor) return true
            var current: AccessibilityNodeInfo? = getParent(node)
            var depth = 0
            while (current != null && depth < MAX_ORDER_ANCESTOR_DEPTH) {
                if (current == ancestor) {
                    return true
                }
                current = getParent(current)
                depth++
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
            var current: AccessibilityNodeInfo? = getParent(acceptNode)
            var depth = 0
            val bounds = android.graphics.Rect()

            while (current != null && depth < MAX_ORDER_ANCESTOR_DEPTH) {
                if (TaxiTestIdentity.packageName(current.packageName?.toString()) == JEENY_PACKAGE) {
                    current.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty) {
                        val containsEta = etaNode == null || isDescendantOf(etaNode, current, getParent)
                        val containsPrice = !priceRequired || (priceNode != null && isDescendantOf(priceNode, current, getParent))
                        val containsPickup = pickupAnchor == null || isDescendantOf(pickupAnchor, current, getParent)
                        val containsDestination = destinationAnchor == null || isDescendantOf(destinationAnchor, current, getParent)
                        val clsName = current.className?.toString() ?: ""
                        val isActivityOrSheet = isRideBackgroundActivityNode(current) ||
                                                clsName.contains("BottomSheet", ignoreCase = true) ||
                                                clsName.contains("ConstraintLayout", ignoreCase = true) ||
                                                clsName.contains("LinearLayout", ignoreCase = true) ||
                                                clsName.contains("FrameLayout", ignoreCase = true) ||
                                                clsName.contains("RelativeLayout", ignoreCase = true) ||
                                                clsName.contains("ViewGroup", ignoreCase = true) ||
                                                clsName.contains("View", ignoreCase = true) ||
                                                clsName.isEmpty()
                        if (containsEta && containsPrice && containsPickup && containsDestination && (isActivityOrSheet || depth >= 3)) {
                            return current
                        }
                    }
                }
                current = getParent(current)
                depth++
            }
            return null
        }

        internal fun isCoreOrderReady(
            acceptFound: Boolean,
            etaMinutes: Int?,
            priceRequired: Boolean,
            priceMinorUnits: Int?
        ): Boolean {
            return acceptFound && etaMinutes != null && (!priceRequired || priceMinorUnits != null)
        }

        internal fun validateRejectCandidate(
            rejectCandidate: AccessibilityNodeInfo?,
            orderContainer: AccessibilityNodeInfo?,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? {
            if (rejectCandidate == null || orderContainer == null) return null
            return if (isDescendantOf(rejectCandidate, orderContainer, getParent)) {
                rejectCandidate
            } else {
                null
            }
        }

        internal fun shouldEarlyExit(
            coreReady: Boolean,
            hasBlockedLocations: Boolean,
            coreConditionsMatch: Boolean,
            rejectNonMatching: Boolean,
            rejectFound: Boolean
        ): Boolean {
            if (!coreReady || hasBlockedLocations) return false
            if (coreConditionsMatch) return true
            if (!rejectNonMatching) return true
            return rejectFound
        }

        internal fun findLocationScope(
            anchor: AccessibilityNodeInfo?,
            orderContainer: AccessibilityNodeInfo,
            candidateTextNodes: List<AccessibilityNodeInfo>,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? {
            if (anchor == null) return null
            var current: AccessibilityNodeInfo? = getParent(anchor)
            var depth = 0
            val bounds = android.graphics.Rect()

            while (current != null && depth < MAX_LOCATION_SCOPE_ANCESTOR_DEPTH) {
                if (TaxiTestIdentity.packageName(current.packageName?.toString()) == JEENY_PACKAGE) {
                    current.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty) {
                        if (isDescendantOf(current, orderContainer, getParent)) {
                            val hasOtherCandidate = candidateTextNodes.any { candidate ->
                                candidate != anchor && isDescendantOf(candidate, current, getParent)
                            }
                            if (hasOtherCandidate) {
                                return current
                            }
                        }
                    }
                }
                if (current == orderContainer) {
                    break
                }
                current = getParent(current)
                depth++
            }
            return null
        }

        internal fun isNonLocationControlNode(node: AccessibilityNodeInfo): Boolean {
            val text = node.text?.toString()
            val desc = node.contentDescription?.toString()
            val candidates = listOfNotNull(text, desc)
            for (raw in candidates) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) continue
                if (isJeenyAcceptLabel(trimmed) ||
                    isJeenyRejectLabel(trimmed) ||
                    isJeenyDirectionsLabel(trimmed) ||
                    isJeenyPriceLabel(trimmed) ||
                    isJeenyEtaLabel(trimmed) ||
                    isJeenyPickupAnchor(trimmed) ||
                    isJeenyDestinationAnchor(trimmed)
                ) {
                    return true
                }
            }
            return false
        }

        internal fun filterLocationCandidates(
            candidateTextNodes: List<AccessibilityNodeInfo>,
            orderContainer: AccessibilityNodeInfo,
            pickupScope: AccessibilityNodeInfo? = null,
            destinationScope: AccessibilityNodeInfo? = null,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): List<AccessibilityNodeInfo> {
            val nonControlCandidates = candidateTextNodes.filter { !isNonLocationControlNode(it) }
            val hasLocalScope = pickupScope != null || destinationScope != null
            return if (hasLocalScope) {
                nonControlCandidates.filter { node ->
                    (pickupScope != null && isDescendantOf(node, pickupScope, getParent)) ||
                    (destinationScope != null && isDescendantOf(node, destinationScope, getParent))
                }
            } else {
                nonControlCandidates.filter { node ->
                    node == orderContainer || isDescendantOf(node, orderContainer, getParent)
                }
            }
        }

        internal fun findBlockedLocationMatch(
            nodes: List<AccessibilityNodeInfo>,
            blockedLocations: Set<String>
        ): BlockedLocationMatch? {
            val validBlocked = blockedLocations.mapNotNull { raw ->
                val norm = normalizeLocationText(raw)
                if (norm.isNotEmpty()) raw to norm else null
            }
            if (validBlocked.isEmpty()) return null

            for (node in nodes) {
                if (TaxiTestIdentity.packageName(node.packageName?.toString()) != JEENY_PACKAGE || !node.isVisibleToUser || !node.isEnabled) {
                    continue
                }
                if (isNonLocationControlNode(node)) {
                    continue
                }
                val texts = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                for (rawText in texts) {
                    if (rawText.isBlank()) continue
                    val normText = normalizeLocationText(rawText)
                    if (normText.isNotEmpty()) {
                        for ((rawBlocked, normBlocked) in validBlocked) {
                            if (normText.contains(normBlocked)) {
                                return BlockedLocationMatch(
                                    configuredBlockedText = rawBlocked,
                                    matchedOrderText = rawText
                                )
                            }
                        }
                    }
                }
            }
            return null
        }

        internal fun isLocationBlocked(
            containerTextList: List<String>,
            blockedLocations: Set<String>
        ): Boolean {
            val normalizedBlockedList = blockedLocations
                .map { normalizeLocationText(it) }
                .filter { it.isNotEmpty() }
            if (normalizedBlockedList.isEmpty()) return false

            for (text in containerTextList) {
                val norm = normalizeLocationText(text)
                if (norm.isNotEmpty()) {
                    for (blocked in normalizedBlockedList) {
                        if (norm.contains(blocked)) {
                            return true
                        }
                    }
                }
            }
            return false
        }

        internal fun convertPriceToMinorUnits(priceFloat: Float): Int? {
            if (priceFloat.isNaN() || priceFloat.isInfinite() || priceFloat < 0f) {
                return null
            }
            val minor = Math.round(priceFloat.toDouble() * 100.0)
            if (minor < 0 || minor > Int.MAX_VALUE) {
                return null
            }
            return minor.toInt()
        }

        internal fun parsePriceMinorUnits(raw: String?): Int? {
            if (raw == null || raw.isEmpty()) return null
            val len = raw.length
            var i = 0

            // Skip non-digit characters until we find the start of a number
            while (i < len) {
                val c = raw[i]
                val digit = when {
                    c in '0'..'9' -> c - '0'
                    c in '\u0660'..'\u0669' -> c - '\u0660'
                    c in '\u06F0'..'\u06F9' -> c - '\u06F0'
                    else -> -1
                }
                if (digit >= 0) break
                i++
            }
            if (i >= len) return null

            var wholePart = 0L
            while (i < len) {
                val c = raw[i]
                val digit = when {
                    c in '0'..'9' -> c - '0'
                    c in '\u0660'..'\u0669' -> c - '\u0660'
                    c in '\u06F0'..'\u06F9' -> c - '\u06F0'
                    else -> -1
                }
                if (digit < 0) break
                wholePart = wholePart * 10 + digit
                if (wholePart > 100_000) return null
                i++
            }

            var minorPart = 0
            if (i < len) {
                val sep = raw[i]
                if (sep == '.' || sep == ',' || sep == '٫') {
                    i++
                    var fractionDigits = 0
                    while (i < len) {
                        val c = raw[i]
                        val digit = when {
                            c in '0'..'9' -> c - '0'
                            c in '\u0660'..'\u0669' -> c - '\u0660'
                            c in '\u06F0'..'\u06F9' -> c - '\u06F0'
                            else -> -1
                        }
                        if (digit < 0) break
                        fractionDigits++
                        if (fractionDigits == 1) {
                            minorPart += digit * 10
                        } else if (fractionDigits == 2) {
                            minorPart += digit
                        }
                        i++
                    }
                }
            }

            return (wholePart * 100 + minorPart).toInt()
        }

        internal fun parseEtaMinutes(raw: String?): Int? {
            if (raw == null || raw.isEmpty()) return null
            val len = raw.length
            var i = 0
            while (i < len) {
                val c = raw[i]
                val digit = when {
                    c in '0'..'9' -> c - '0'
                    c in '\u0660'..'\u0669' -> c - '\u0660'
                    c in '\u06F0'..'\u06F9' -> c - '\u06F0'
                    else -> -1
                }
                if (digit >= 0) break
                i++
            }
            if (i >= len) return null
            var minutes = 0
            while (i < len) {
                val c = raw[i]
                val digit = when {
                    c in '0'..'9' -> c - '0'
                    c in '\u0660'..'\u0669' -> c - '\u0660'
                    c in '\u06F0'..'\u06F9' -> c - '\u06F0'
                    else -> -1
                }
                if (digit < 0) break
                minutes = minutes * 10 + digit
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
            if (target == null) return false
            if (TaxiTestIdentity.packageName(target.packageName?.toString()) != JEENY_PACKAGE) return false
            if (!target.isEnabled) return false
            if (!target.isVisibleToUser) return false

            val bounds = boundsOut ?: Rect()
            target.getBoundsInScreen(bounds)
            if (bounds.isEmpty || bounds.width() <= 0 || bounds.height() <= 0) return false

            val text = target.text?.toString()?.trim()
            val desc = target.contentDescription?.toString()?.trim()

            return when (actionType) {
                JeenyActionType.ACCEPT -> {
                    (!text.isNullOrEmpty() && isJeenyAcceptLabel(text)) ||
                        (!desc.isNullOrEmpty() && isJeenyAcceptLabel(desc)) ||
                        OfferSignalResolver.resolve(target.viewIdResourceName, text, desc) == OfferSignal.ACCEPT
                }
                JeenyActionType.REJECT -> {
                    val isExplicit = (!text.isNullOrEmpty() && isJeenyRejectLabel(text)) ||
                        (!desc.isNullOrEmpty() && isJeenyRejectLabel(desc)) ||
                        OfferSignalResolver.resolve(target.viewIdResourceName, text, desc) == OfferSignal.REJECT ||
                        JeenyRejectCandidateResolver.hasExplicitCloseSignal(target)
                    if (isExplicit) {
                        true
                    } else if (allowStructuralCloseTarget) {
                        val isAccept = (!text.isNullOrEmpty() && isJeenyAcceptLabel(text)) ||
                            (!desc.isNullOrEmpty() && isJeenyAcceptLabel(desc)) ||
                            OfferSignalResolver.resolve(target.viewIdResourceName, text, desc) == OfferSignal.ACCEPT
                        !isAccept &&
                            !isInsideJeenyHeaderScope(target) &&
                            JeenyRejectCandidateResolver.isCompactUnlabeledCloseNode(target, bounds)
                    } else {
                        false
                    }
                }
            }
        }

        private val WALLET_TERMS_REGEX = Regex(
            "\\b(?:wallet|balance|credit)\\b|الرصيد|المحفظة|رصيد(?:ك)?|حساب(?:ك)?",
            RegexOption.IGNORE_CASE
        )

        internal fun isJeenyWalletOrBalanceText(raw: String?): Boolean {
            if (raw.isNullOrBlank()) return false
            return WALLET_TERMS_REGEX.containsMatchIn(raw)
        }

        internal fun isInsideJeenyHeaderScope(
            node: AccessibilityNodeInfo,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): Boolean {
            val text = node.text?.toString()
            val desc = node.contentDescription?.toString()
            if (isJeenyWalletOrBalanceText(text) || isJeenyWalletOrBalanceText(desc)) {
                return true
            }

            var current: AccessibilityNodeInfo? = node
            var depth = 0
            while (current != null && depth <= MAX_ORDER_ANCESTOR_DEPTH) {
                val suffix = OfferSignalResolver.resourceSuffix(current.viewIdResourceName)
                if (suffix == "cl_header_bar_view_compose" || suffix == "header_bar" || suffix == "wallet_container") {
                    return true
                }
                current = getParent(current)
                depth++
            }
            return false
        }

        internal fun findClickableAncestor(
            target: AccessibilityNodeInfo,
            orderContainer: AccessibilityNodeInfo,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? {
            var current: AccessibilityNodeInfo? = getParent(target)
            var depth = 0
            val bounds = Rect()

            while (current != null && depth < MAX_CLICKABLE_ANCESTOR_DEPTH) {
                if (current == orderContainer) {
                    break
                }

                if (TaxiTestIdentity.packageName(current.packageName?.toString()) == JEENY_PACKAGE &&
                    current.isEnabled &&
                    current.isVisibleToUser &&
                    current.isClickable
                ) {
                    current.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0 &&
                        isDescendantOf(current, orderContainer, getParent)
                    ) {
                        return current
                    }
                }
                current = getParent(current)
                depth++
            }
            return null
        }

        internal fun findClickablePetraAncestor(
            target: AccessibilityNodeInfo,
            orderContainer: AccessibilityNodeInfo?,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? {
            var current: AccessibilityNodeInfo? = getParent(target)
            var depth = 0
            val bounds = Rect()

            while (current != null && depth < MAX_PETRA_ANCESTOR_DEPTH) {
                if (orderContainer != null && current == orderContainer) {
                    break
                }
                if (orderContainer != null && !isDescendantOf(current, orderContainer, getParent)) {
                    break
                }
                if (TaxiTestIdentity.packageName(current.packageName?.toString()) != PETRA_PACKAGE) {
                    break
                }
                if (current.isEnabled && current.isVisibleToUser && current.isClickable) {
                    current.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0) {
                        return current
                    }
                }
                current = getParent(current)
                depth++
            }
            return null
        }

        internal fun createTapGesture(
            centerX: Float,
            centerY: Float,
            durationMs: Long = 20L
        ): GestureDescription {
            val path = Path().apply {
                moveTo(centerX, centerY)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            return GestureDescription.Builder()
                .addStroke(stroke)
                .build()
        }

        internal fun isCoordinateInsideScreen(
            x: Float,
            y: Float,
            screenWidth: Int,
            screenHeight: Int
        ): Boolean {
            return x >= 0 && x <= screenWidth && y >= 0 && y <= screenHeight
        }

        internal fun buildJeenyActionKey(
            actionType: JeenyActionType,
            order: OrderSnapshot,
            bounds: Rect
        ): String {
            return "$actionType|${order.provider}|${order.priceMinorUnits}|${order.etaMinutes}|${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}"
        }

        internal fun buildJeenyOrderFingerprint(order: OrderSnapshot): String {
            return "${order.provider}|${order.priceMinorUnits}|${order.etaMinutes}"
        }

        val PETRA_LOCATION_IDS = setOf(
            ID_PETRA_PICK_UP_LOCATION_TITLE_TEXT,
            ID_PETRA_STOP_POINTS_RECYCLER,
            ID_PETRA_DROP_OFF_CONTENT_LAYOUT,
            ID_PETRA_DROP_OFF_LOCATION_TITLE_LABEL,
            ID_PETRA_DROP_OFF_LOCATION_DESCRIPTION_LABEL
        )

        val PETRA_LOCATION_CONTAINER_IDS = setOf(
            ID_PETRA_LOCATION_DETAILS_CARD_VIEW,
            ID_PETRA_STOP_POINTS_RECYCLER,
            ID_PETRA_DROP_OFF_CONTENT_LAYOUT
        )

        internal fun isPetraAcceptNode(node: AccessibilityNodeInfo): Boolean {
            if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE) return false
            if (!node.isEnabled || !node.isVisibleToUser) return false
            val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
            if (id == ID_PETRA_ACCEPT_BUTTON) return true
            val text = node.text?.toString()?.trim()
            val desc = node.contentDescription?.toString()?.trim()
            if (isPetraAcceptLabel(text) || isPetraAcceptLabel(desc)) return true
            return OfferSignalResolver.resolve(node.viewIdResourceName, text, desc) == OfferSignal.ACCEPT
        }

        internal fun isPetraAcceptLabel(raw: String?): Boolean {
            if (raw == null) return false
            val lower = raw.trim().lowercase()
            return lower == "accept" || lower == "قبول"
        }

        internal fun isPetraRejectNode(node: AccessibilityNodeInfo): Boolean {
            if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE) return false
            if (!node.isEnabled || !node.isVisibleToUser) return false
            val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
            if (id == ID_PETRA_REJECT_BUTTON) return true
            val text = node.text?.toString()?.trim()
            val desc = node.contentDescription?.toString()?.trim()
            if (isPetraRejectLabel(text) || isPetraRejectLabel(desc)) return true
            return OfferSignalResolver.resolve(node.viewIdResourceName, text, desc) == OfferSignal.REJECT
        }

        internal fun isPetraRejectLabel(raw: String?): Boolean {
            if (raw == null) return false
            val lower = raw.trim().lowercase()
            return lower == "reject" || lower == "رفض"
        }

        internal fun isPetraOrderContainerNode(node: AccessibilityNodeInfo): Boolean {
            if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE) return false
            if (TaxiTestIdentity.resourceId(node.viewIdResourceName) == ID_PETRA_ACCEPT_REJECT_LAYOUT) return true
            return OfferSignalResolver.resolve(
                node.viewIdResourceName,
                node.text?.toString(),
                node.contentDescription?.toString()
            ) == OfferSignal.ORDER_CONTAINER
        }

        internal fun isPetraLocationScopeNode(
            node: AccessibilityNodeInfo,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): Boolean {
            if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE) {
                return false
            }
            val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
            if (id == ID_PETRA_ACCEPT_BUTTON || id == ID_PETRA_REJECT_BUTTON ||
                id == ID_PETRA_ESTIMATED_TRIP_PRICE || id == ID_PETRA_ESTIMATED_TIME_TO_PICK_UP ||
                isPetraAcceptNode(node) || isPetraRejectNode(node)
            ) {
                return false
            }

            if (id in PETRA_LOCATION_IDS) return true

            var current = getParent(node)
            var depth = 0
            while (current != null && depth < 6) {
                val parentId = TaxiTestIdentity.resourceId(current.viewIdResourceName)
                if (parentId in PETRA_LOCATION_CONTAINER_IDS) {
                    return true
                }
                current = getParent(current)
                depth++
            }
            return false
        }

        internal fun findPetraBlockedLocationMatch(
            nodes: List<AccessibilityNodeInfo>,
            blockedLocations: Set<String>,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): BlockedLocationMatch? {
            val validBlocked = blockedLocations.mapNotNull { raw ->
                val norm = normalizeLocationText(raw)
                if (norm.isNotEmpty()) raw to norm else null
            }
            if (validBlocked.isEmpty()) return null

            for (node in nodes) {
                if (TaxiTestIdentity.packageName(node.packageName?.toString()) != PETRA_PACKAGE || !node.isVisibleToUser || !node.isEnabled) {
                    continue
                }
                if (!isPetraLocationScopeNode(node, getParent)) {
                    continue
                }
                val texts = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                for (rawText in texts) {
                    if (rawText.isBlank()) continue
                    val normText = normalizeLocationText(rawText)
                    if (normText.isNotEmpty()) {
                        for ((rawBlocked, normBlocked) in validBlocked) {
                            if (normText.contains(normBlocked)) {
                                return BlockedLocationMatch(
                                    configuredBlockedText = rawBlocked,
                                    matchedOrderText = rawText
                                )
                            }
                        }
                    }
                }
            }
            return null
        }

        internal fun findPetraOrderContainer(
            source: AccessibilityNodeInfo,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): AccessibilityNodeInfo? {
            if (TaxiTestIdentity.packageName(source.packageName?.toString()) != PETRA_PACKAGE) return null
            if (TaxiTestIdentity.resourceId(source.viewIdResourceName) == ID_PETRA_ACCEPT_REJECT_LAYOUT ||
                OfferSignalResolver.resolve(
                    source.viewIdResourceName,
                    source.text?.toString(),
                    source.contentDescription?.toString()
                ) == OfferSignal.ORDER_CONTAINER
            ) return source

            var current = getParent(source)
            var depth = 0
            while (current != null && depth < MAX_PETRA_ORDER_ANCESTOR_DEPTH) {
                if (TaxiTestIdentity.packageName(current.packageName?.toString()) == PETRA_PACKAGE &&
                    (TaxiTestIdentity.resourceId(current.viewIdResourceName) == ID_PETRA_ACCEPT_REJECT_LAYOUT ||
                        OfferSignalResolver.resolve(
                            current.viewIdResourceName,
                            current.text?.toString(),
                            current.contentDescription?.toString()
                        ) == OfferSignal.ORDER_CONTAINER)
                ) {
                    return current
                }
                current = getParent(current)
                depth++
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

            var current: AccessibilityNodeInfo? = acceptNode
            var depth = 0
            while (current != null && depth <= MAX_PETRA_ORDER_ANCESTOR_DEPTH) {
                if (TaxiTestIdentity.packageName(current.packageName?.toString()) != PETRA_PACKAGE) return null
                if (isDescendantOf(evidenceNode, current, getParent)) return current
                current = getParent(current)
                depth++
            }
            return null
        }

        internal fun isPetraSourceResultSufficient(
            result: PetraScanResult,
            settings: SettingsSnapshot
        ): Boolean {
            val hasBlockedLocations = settings.blockedLocations.any { it.isNotBlank() }
            if (hasBlockedLocations) {
                if (result.blocked) {
                    return true
                }
                if (!result.scanComplete) {
                    return false
                }
            } else if (result.blocked) {
                return true
            }

            if (OrderMatcher.matches(result.order, settings)) {
                return true
            }
            if (!settings.rejectNonMatching) {
                return true
            }
            return result.rejectNode != null
        }

        internal fun buildPetraOrderFingerprint(order: OrderSnapshot): String {
            val priceStr = order.priceMinorUnits?.toString() ?: "null"
            val etaStr = order.etaMinutes?.toString() ?: "null"
            val pickupNorm = order.pickupText?.let { normalizeLocationText(it) } ?: "null"
            val destNorm = order.destinationText?.let { normalizeLocationText(it) } ?: "null"
            return "PETRA|$priceStr|$etaStr|$pickupNorm|$destNorm"
        }

        internal fun buildPetraActionKey(
            actionType: String,
            order: OrderSnapshot,
            targetNode: AccessibilityNodeInfo
        ): String {
            val rect = Rect()
            targetNode.getBoundsInScreen(rect)
            val fingerprint = buildPetraOrderFingerprint(order)
            return "$actionType|$fingerprint|${rect.left},${rect.top},${rect.right},${rect.bottom}"
        }

        internal fun isClearlyDifferentOrder(fingerprintA: String?, fingerprintB: String?): Boolean {
            if (fingerprintA == null || fingerprintB == null) return false
            val partsA = fingerprintA.split('|')
            val partsB = fingerprintB.split('|')
            if (partsA.size < 3 || partsB.size < 3) {
                return fingerprintA != fingerprintB
            }
            val providerA = partsA[0]
            val providerB = partsB[0]
            if (providerA != providerB) return true

            val priceA = partsA[1].toIntOrNull()
            val priceB = partsB[1].toIntOrNull()
            val etaA = partsA[2].toIntOrNull()
            val etaB = partsB[2].toIntOrNull()

            if (priceA != null && priceB != null && priceA != priceB) return true
            if (etaA != null && etaB != null && etaA != etaB) return true

            return false
        }

        internal fun isSameOrAmbiguousOrder(fingerprintA: String?, fingerprintB: String?): Boolean {
            if (fingerprintA == null || fingerprintB == null) return false
            return !isClearlyDifferentOrder(fingerprintA, fingerprintB)
        }

        internal fun isDuplicateAction(
            currentKey: String,
            lastKey: String?,
            nowMs: Long,
            lastAtMs: Long,
            windowMs: Long = JEENY_DUPLICATE_ACTION_WINDOW_MS
        ): Boolean {
            if (lastKey == null) return false
            return currentKey == lastKey && (nowMs - lastAtMs) < windowMs
        }

        internal fun isJeenyDirectionsLabel(raw: String?): Boolean {
            if (raw == null) return false
            val normalized = raw.trim().lowercase()
            return normalized == "directions" || normalized == "عرض الاتجاهات"
        }

        internal fun scanPostAcceptConfirmation(
            root: AccessibilityNodeInfo,
            maxNodes: Int = MAX_POST_ACCEPT_CONFIRMATION_NODES,
            getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
        ): PostAcceptScanResult {
            if (TaxiTestIdentity.packageName(root.packageName?.toString()) != JEENY_PACKAGE) {
                return PostAcceptScanResult(
                    offerPresent = false,
                    directionsPresent = false,
                    visitedCount = 0,
                    scanComplete = true
                )
            }

            val pending = ArrayDeque<AccessibilityNodeInfo>()
            pending.add(root)
            var visited = 0
            var offerPresent = false
            var directionsPresent = false

            while (pending.isNotEmpty() && visited < maxNodes) {
                val node = pending.removeFirst()
                visited++

                if (TaxiTestIdentity.packageName(node.packageName?.toString()) == JEENY_PACKAGE) {
                    val text = node.text?.toString()
                    val desc = node.contentDescription?.toString()

                    if (!offerPresent) {
                        if ((text != null && (isJeenyAcceptLabel(text) || isJeenyRejectLabel(text))) ||
                            (desc != null && (isJeenyAcceptLabel(desc) || isJeenyRejectLabel(desc)))
                        ) {
                            offerPresent = true
                        }
                    }

                    if (!directionsPresent) {
                        if (node.isVisibleToUser && node.isEnabled &&
                            (isJeenyDirectionsLabel(text) || isJeenyDirectionsLabel(desc))
                        ) {
                            directionsPresent = true
                        }
                    }
                }

                val customChildren = getChildren?.invoke(node)
                if (customChildren != null) {
                    pending.addAll(customChildren)
                } else {
                    val childCount = node.childCount
                    for (i in 0 until childCount) {
                        val child = node.getChild(i)
                        if (child != null) {
                            pending.add(child)
                        }
                    }
                }
            }

            val scanComplete = pending.isEmpty()

            return PostAcceptScanResult(
                offerPresent = offerPresent,
                directionsPresent = directionsPresent,
                visitedCount = visited,
                scanComplete = scanComplete
            )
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
        const val ACTION_STOP_OVERLAY = "com.example.action.STOP_OVERLAY"
        const val ACTION_CLEAN_PIPELINE = "com.example.action.CLEAN_PIPELINE"

        var isServiceRunning: Boolean = false
            internal set

        val isOverlayActiveFlow = MutableStateFlow(false)

        var isOverlayActive: Boolean
            get() = isOverlayActiveFlow.value
            private set(value) {
                isOverlayActiveFlow.value = value
            }
    }
}

package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Path
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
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
import com.example.settings.RejectSettings
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.ArrayDeque

/**
 * Accessibility service hosting the permissions screen, floating bubble, and minimal V3 Jeeny bounded semantic scan.
 */
class ProductShellAccessibilityService : AccessibilityService() {
    private lateinit var overlayController: OverlayController
    private lateinit var automationPrefs: SharedPreferences
    private lateinit var currentSettings: SettingsSnapshot

    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in RELEVANT_PREF_KEYS) {
            val previousSound = currentSettings.soundOnAccept
            currentSettings = buildSettingsSnapshot()
            if (key == "sound_on_accept") {
                if (!previousSound && currentSettings.soundOnAccept) {
                    SoundHelper.preload(applicationContext)
                } else if (previousSound && !currentSettings.soundOnAccept) {
                    SoundHelper.stopAcceptSound()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        overlayController = OverlayController(this, ::stopOverlay)
        automationPrefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        currentSettings = buildSettingsSnapshot()
        automationPrefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
        if (currentSettings.soundOnAccept) {
            SoundHelper.preload(applicationContext)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        pendingJeenyAction = null
        activeBlockedOrderKey = null
        isServiceRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_OVERLAY -> showOverlay()
            ACTION_STOP_OVERLAY -> stopOverlay()
        }
        return START_NOT_STICKY
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val packageName = event?.packageName?.toString() ?: return
        val settings = currentSettings

        when (packageName) {
            JEENY_PACKAGE -> {
                if (settings.providerMode == ProviderMode.PETRA) return

                val nowMs = SystemClock.elapsedRealtime()

                if (pendingJeenyAction != null) {
                    val outcome = handleJeenyPendingAccept(event, settings, nowMs)
                    if (outcome != null && outcome != PendingAcceptOutcome.EXPIRED_CLEARED) {
                        return
                    }
                }

                val result = acquireAndScanJeeny(event, settings)
                if (result == null) {
                    activeBlockedOrderKey = null
                    return
                }

                processJeenyScanResult(result, settings, nowMs)
            }

            PETRA_PACKAGE -> {
                if (settings.providerMode == ProviderMode.JEENY) return

                // Future Petra scan.
            }

            else -> return
        }
    }

    private fun acquireAndScanJeeny(
        event: AccessibilityEvent?,
        settings: SettingsSnapshot
    ): JeenyScanResult? {
        val hasBlockedLocations = settings.blockedLocations.any { it.isNotBlank() }

        // A. event.source fast candidate
        val source = event?.source
        if (source != null && source.packageName?.toString() == JEENY_PACKAGE) {
            val probeResult = scanJeeny(source, settings, MAX_JEENY_SOURCE_VISITED_NODES)
            if (probeResult != null) {
                if (probeResult.blocked) {
                    return probeResult
                }
                if (!hasBlockedLocations) {
                    return probeResult
                }
                // If blocked locations are configured, do not treat blocked=false from an incomplete source probe as final.
            }
        }

        // B. rootInActiveWindow
        val activeRoot = rootInActiveWindow
        if (activeRoot != null && activeRoot.packageName?.toString() == JEENY_PACKAGE) {
            val rootResult = scanJeeny(activeRoot, settings, MAX_JEENY_VISITED_NODES)
            if (rootResult != null) {
                return rootResult
            }
        }

        // C. accessibility-window fallback
        val windowsList = try {
            windows
        } catch (_: Exception) {
            null
        }

        if (!windowsList.isNullOrEmpty()) {
            var fallbackWindowsInspected = 0
            for (window in windowsList) {
                if (!window.isActive && !window.isFocused) continue
                if (fallbackWindowsInspected >= MAX_JEENY_FALLBACK_WINDOWS) break
                fallbackWindowsInspected++

                val windowRoot = window.root ?: continue
                if (windowRoot.packageName?.toString() == JEENY_PACKAGE && windowRoot != activeRoot) {
                    val fallbackResult = scanJeeny(windowRoot, settings, MAX_JEENY_VISITED_NODES)
                    if (fallbackResult != null) {
                        return fallbackResult
                    }
                    // Use at most ONE distinct Jeeny fallback root for a full scan
                    break
                }
            }
        }

        return null
    }

    internal fun scanJeeny(
        root: AccessibilityNodeInfo,
        settings: SettingsSnapshot,
        maxNodes: Int,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): JeenyScanResult? {
        if (root.packageName?.toString() != JEENY_PACKAGE) {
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

        val hasBlockedLocations = settings.blockedLocations.any { it.isNotBlank() }
        val candidateTextNodes = if (hasBlockedLocations) mutableListOf<AccessibilityNodeInfo>() else null

        val priceRequired = settings.priceCondition.isEnabled && settings.priceCondition.thresholdMinorUnits != null
        val boundsRect = android.graphics.Rect()
        var coreConditionsMatch: Boolean? = null

        while (pending.isNotEmpty() && visited < maxNodes) {
            val node = pending.removeFirst()
            visited++

            if (isUsableJeenyNode(node)) {
                val text = node.text?.toString()?.trim()
                val desc = node.contentDescription?.toString()?.trim()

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

                if (!text.isNullOrEmpty()) {
                    if (acceptCandidate == null && isJeenyAcceptLabel(text) && verifyBounds()) {
                        acceptCandidate = node
                    }
                    if (rejectCandidate == null && isJeenyRejectLabel(text) && verifyBounds()) {
                        rejectCandidate = node
                    }
                    if (priceMinorUnits == null && isJeenyPriceLabel(text) && verifyBounds()) {
                        val parsed = parsePriceMinorUnits(text)
                        if (parsed != null) {
                            priceMinorUnits = parsed
                            priceCandidate = node
                        }
                    }
                    if (etaMinutes == null && isJeenyEtaLabel(text) && verifyBounds()) {
                        val parsed = parseEtaMinutes(text)
                        if (parsed != null) {
                            etaMinutes = parsed
                            etaCandidate = node
                        }
                    }
                    if (hasBlockedLocations) {
                        if (pickupAnchorCandidate == null && isJeenyPickupAnchor(text) && verifyBounds()) {
                            pickupAnchorCandidate = node
                        }
                        if (destinationAnchorCandidate == null && isJeenyDestinationAnchor(text) && verifyBounds()) {
                            destinationAnchorCandidate = node
                        }
                        candidateTextNodes?.add(node)
                    }
                }

                if (!desc.isNullOrEmpty()) {
                    if (acceptCandidate == null && isJeenyAcceptLabel(desc) && verifyBounds()) {
                        acceptCandidate = node
                    }
                    if (rejectCandidate == null && isJeenyRejectLabel(desc) && verifyBounds()) {
                        rejectCandidate = node
                    }
                    if (priceMinorUnits == null && isJeenyPriceLabel(desc) && verifyBounds()) {
                        val parsed = parsePriceMinorUnits(desc)
                        if (parsed != null) {
                            priceMinorUnits = parsed
                            priceCandidate = node
                        }
                    }
                    if (etaMinutes == null && isJeenyEtaLabel(desc) && verifyBounds()) {
                        val parsed = parseEtaMinutes(desc)
                        if (parsed != null) {
                            etaMinutes = parsed
                            etaCandidate = node
                        }
                    }
                    if (hasBlockedLocations) {
                        if (pickupAnchorCandidate == null && isJeenyPickupAnchor(desc) && verifyBounds()) {
                            pickupAnchorCandidate = node
                        }
                        if (destinationAnchorCandidate == null && isJeenyDestinationAnchor(desc) && verifyBounds()) {
                            destinationAnchorCandidate = node
                        }
                        if (text.isNullOrEmpty()) {
                            candidateTextNodes?.add(node)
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
            if (coreReady && rejectCandidate != null) {
                val container = findOrderContainer(
                    acceptNode = acceptCandidate!!,
                    etaNode = etaCandidate!!,
                    priceNode = if (priceRequired) priceCandidate else null,
                    priceRequired = priceRequired,
                    pickupAnchor = pickupAnchorCandidate,
                    destinationAnchor = destinationAnchorCandidate
                )
                val validated = validateRejectCandidate(rejectCandidate, container)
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
                    break
                }
            }

            val children = if (getChildren != null) {
                getChildren(node)
            } else {
                (0 until node.childCount).mapNotNull { node.getChild(it) }
            }
            for (child in children) {
                pending.add(child)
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
        ) ?: return null

        val validatedRejectNode = validateRejectCandidate(rejectCandidate, orderContainer, getParent = getParent)
        val rejectAvailable = validatedRejectNode != null

        var blockedMatch: BlockedLocationMatch? = null
        if (hasBlockedLocations && candidateTextNodes != null) {
            val relevantTextNodes = filterLocationCandidates(
                candidateTextNodes = candidateTextNodes,
                orderContainer = orderContainer,
                getParent = getParent
            )
            blockedMatch = findBlockedLocationMatch(relevantTextNodes, settings.blockedLocations)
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
            orderContainer = orderContainer
        )
    }

    private fun isUsableJeenyNode(node: AccessibilityNodeInfo): Boolean {
        return node.packageName?.toString() == JEENY_PACKAGE && node.isEnabled && node.isVisibleToUser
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
        val timeThreshold = if (isTimeSet && timeConditionMinutes >= 0) timeConditionMinutes else null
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

    override fun onInterrupt() {
        pendingJeenyAction = null
        activeBlockedOrderKey = null
    }

    override fun onDestroy() {
        pendingJeenyAction = null
        activeBlockedOrderKey = null
        SoundHelper.release()
        if (::automationPrefs.isInitialized) {
            automationPrefs.unregisterOnSharedPreferenceChangeListener(prefChangeListener)
        }
        if (::overlayController.isInitialized) overlayController.removeWindows()
        isOverlayActive = false
        isServiceRunning = false
        super.onDestroy()
    }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            isOverlayActive = false
            return
        }
        overlayController.showBubble()
        isOverlayActive = overlayController.isBubbleAttached()
    }

    private fun stopOverlay() {
        if (::overlayController.isInitialized) overlayController.removeWindows()
        isOverlayActive = false
    }

    internal var activeBlockedOrderKey: String? = null
    internal var blockedNotificationListener: ((match: BlockedLocationMatch, orderKey: String) -> Unit)? = null

    internal fun showBlockedLocationNotification(match: BlockedLocationMatch, orderKey: String) {
        blockedNotificationListener?.invoke(match, orderKey)
        if (::overlayController.isInitialized) {
            overlayController.showBlockedLocationPopup(match.configuredBlockedText, match.matchedOrderText)
        }
    }

    internal fun processJeenyScanResult(
        result: JeenyScanResult,
        settings: SettingsSnapshot,
        nowMs: Long
    ) {
        if (result.blockedMatch != null) {
            val bounds = Rect()
            result.acceptNode?.getBoundsInScreen(bounds)
            val orderKey = buildJeenyActionKey(JeenyActionType.ACCEPT, result.order, bounds)
            val blockedKey = "$orderKey|${result.blockedMatch.configuredBlockedText}"
            if (activeBlockedOrderKey != blockedKey) {
                activeBlockedOrderKey = blockedKey
                showBlockedLocationNotification(result.blockedMatch, blockedKey)
            }
            return
        }

        activeBlockedOrderKey = null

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

        if (!result.order.rejectAvailable) {
            return
        }

        val rejectNode = result.rejectNode ?: return

        executeJeenyAction(
            target = rejectNode,
            actionType = JeenyActionType.REJECT,
            order = result.order,
            orderContainer = result.orderContainer,
            nowMs = nowMs
        )
    }

    internal var pendingJeenyAction: PendingJeenyAction? = null
    internal var lastConfirmedAcceptOrderKey: String? = null
    internal var acceptConfirmationCount: Int = 0

    private var lastJeenyActionKey: String? = null
    private var lastJeenyActionAtMs: Long = 0L

    internal fun confirmAccept(pending: PendingJeenyAction, confirmedAtMs: Long): Boolean {
        val orderKey = pending.orderKey
        pendingJeenyAction = null
        lastConfirmedAcceptOrderKey = orderKey
        acceptConfirmationCount++
        onJeenyAcceptConfirmed(orderKey, confirmedAtMs)
        return true
    }

    internal fun onJeenyAcceptConfirmed(orderKey: String, confirmedAtMs: Long) {
        // Step 12B hook: no sound, no map, no DB.
    }

    internal enum class PendingAcceptOutcome {
        SAME_OFFER_RETAINED,
        NEW_OFFER_PROCESSED,
        CONFIRMED,
        AWAITING_CONFIRMATION,
        NO_USABLE_ROOT_RETAINED,
        EXPIRED_CLEARED
    }

    internal fun acquireFullJeenyRoot(
        getRoot: () -> AccessibilityNodeInfo? = { rootInActiveWindow },
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = {
            try { windows } catch (_: Exception) { null }
        }
    ): AccessibilityNodeInfo? {
        val activeRoot = getRoot()
        if (activeRoot != null && activeRoot.packageName?.toString() == JEENY_PACKAGE) {
            return activeRoot
        }

        val windowsList = getWindows()
        if (!windowsList.isNullOrEmpty()) {
            var inspected = 0
            for (window in windowsList) {
                if (!window.isActive && !window.isFocused) continue
                if (inspected >= MAX_JEENY_FALLBACK_WINDOWS) break
                inspected++

                val windowRoot = window.root ?: continue
                if (windowRoot.packageName?.toString() == JEENY_PACKAGE && windowRoot != activeRoot) {
                    return windowRoot
                }
            }
        }
        return null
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
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): PendingAcceptOutcome? {
        val pending = pendingJeenyAction ?: return null
        if (pending.actionType != JeenyActionType.ACCEPT) {
            pendingJeenyAction = null
            return PendingAcceptOutcome.EXPIRED_CLEARED
        }
        val elapsed = nowMs - pending.dispatchedAtMs
        if (elapsed > POST_ACCEPT_CONFIRMATION_WINDOW_MS || elapsed < 0) {
            pendingJeenyAction = null
            return PendingAcceptOutcome.EXPIRED_CLEARED
        }

        val fullRoot = acquireFullJeenyRoot(getRoot, getWindows)
        if (fullRoot == null) {
            return PendingAcceptOutcome.NO_USABLE_ROOT_RETAINED
        }

        val confirmScan = scanPostAcceptConfirmation(fullRoot, MAX_POST_ACCEPT_CONFIRMATION_NODES, getChildren = getChildren)
        if (confirmScan.offerPresent) {
            val orderScan = scanJeeny(fullRoot, settings, MAX_JEENY_VISITED_NODES, getChildren = getChildren, getParent = getParent)
            if (orderScan != null && orderScan.acceptNode != null) {
                val bounds = Rect()
                orderScan.acceptNode.getBoundsInScreen(bounds)
                val currentOrderKey = buildJeenyActionKey(JeenyActionType.ACCEPT, orderScan.order, bounds)
                if (currentOrderKey == pending.orderKey) {
                    return PendingAcceptOutcome.SAME_OFFER_RETAINED
                } else {
                    pendingJeenyAction = null
                    processJeenyScanResult(orderScan, settings, nowMs)
                    return PendingAcceptOutcome.NEW_OFFER_PROCESSED
                }
            } else {
                return PendingAcceptOutcome.SAME_OFFER_RETAINED
            }
        } else {
            if (confirmScan.directionsPresent) {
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
                pendingJeenyAction = null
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
        getWindows: () -> List<android.view.accessibility.AccessibilityWindowInfo>? = { try { windows } catch (_: Exception) { null } }
    ): Boolean {
        val pending = pendingJeenyAction ?: return false
        if (pending.actionType != JeenyActionType.ACCEPT) {
            pendingJeenyAction = null
            return false
        }
        val elapsed = nowMs - pending.dispatchedAtMs
        if (elapsed > POST_ACCEPT_CONFIRMATION_WINDOW_MS || elapsed < 0) {
            pendingJeenyAction = null
            return false
        }

        val fullRoot = acquireFullJeenyRoot(getRoot, getWindows) ?: return false
        val scan = scanPostAcceptConfirmation(fullRoot, MAX_POST_ACCEPT_CONFIRMATION_NODES)
        if (scan.offerPresent) {
            return false
        }
        if (scan.directionsPresent) {
            return confirmAccept(pending, nowMs)
        }
        return false
    }

    private fun onActionDispatched(actionType: JeenyActionType, actionKey: String, nowMs: Long) {
        if (actionType == JeenyActionType.ACCEPT) {
            pendingJeenyAction = PendingJeenyAction(
                actionType = actionType,
                orderKey = actionKey,
                dispatchedAtMs = nowMs
            )
        } else if (actionType == JeenyActionType.REJECT) {
            pendingJeenyAction = PendingJeenyAction(
                actionType = actionType,
                orderKey = actionKey,
                dispatchedAtMs = nowMs
            )
        }
    }

    internal fun performGestureClick(
        target: AccessibilityNodeInfo,
        actionType: JeenyActionType,
        dispatch: (GestureDescription) -> Boolean = { gesture -> dispatchGesture(gesture, null, null) }
    ): Boolean {
        val bounds = Rect()
        if (!isTargetValidForAction(target, actionType, bounds)) {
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
        dispatchGestureAction: (AccessibilityNodeInfo, JeenyActionType) -> Boolean = { node, type -> performGestureClick(node, type) }
    ): ActionDispatchResult {
        if (target == null || !isDescendantOf(target, orderContainer, getParent)) {
            return ActionDispatchResult.FAILED
        }

        val bounds = Rect()
        if (!isTargetValidForAction(target, actionType, bounds)) {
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
            onActionDispatched(actionType, actionKey, nowMs)
            return ActionDispatchResult.DIRECT_NODE
        }

        // 2. Clickable ancestor fallback
        val ancestor = findClickableAncestor(validTarget, orderContainer, getParent)
        if (ancestor != null && performNodeClick(ancestor)) {
            lastJeenyActionKey = actionKey
            lastJeenyActionAtMs = nowMs
            onActionDispatched(actionType, actionKey, nowMs)
            return ActionDispatchResult.CLICKABLE_ANCESTOR
        }

        // 3. Gesture fallback
        if (dispatchGestureAction(validTarget, actionType)) {
            lastJeenyActionKey = actionKey
            lastJeenyActionAtMs = nowMs
            onActionDispatched(actionType, actionKey, nowMs)
            return ActionDispatchResult.GESTURE_DISPATCHED
        }

        return ActionDispatchResult.FAILED
    }

    internal data class PendingJeenyAction(
        val actionType: JeenyActionType,
        val orderKey: String,
        val dispatchedAtMs: Long
    )

    internal data class PostAcceptScanResult(
        val offerPresent: Boolean,
        val directionsPresent: Boolean,
        val visitedCount: Int = 0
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
        val orderContainer: AccessibilityNodeInfo
    ) {
        val blocked: Boolean get() = blockedMatch != null
    }

    companion object {
        private const val PREFS_NAME = "taxi_clicker_prefs"

        const val JEENY_PACKAGE = "me.com.easytaxista"
        const val PETRA_PACKAGE = "com.PetraRide_Captain"

        const val MAX_JEENY_SOURCE_VISITED_NODES = 64
        const val MAX_JEENY_VISITED_NODES = 256
        const val MAX_JEENY_FALLBACK_WINDOWS = 8
        const val MAX_ORDER_ANCESTOR_DEPTH = 12
        const val MAX_LOCATION_SCOPE_ANCESTOR_DEPTH = 4
        const val MAX_CLICKABLE_ANCESTOR_DEPTH = 6
        const val JEENY_DUPLICATE_ACTION_WINDOW_MS = 750L
        const val POST_ACCEPT_CONFIRMATION_WINDOW_MS = 3000L
        const val MAX_POST_ACCEPT_CONFIRMATION_NODES = 128

        private val RELEVANT_PREF_KEYS = setOf(
            "price_condition",
            "is_price_enabled",
            "is_price_greater",
            "is_price_set",
            "time_condition",
            "is_time_set",
            "sound_on_accept",
            RejectSettings.KEY_REJECT_NON_MATCHING_ORDERS,
            TaxiAppPrefs.KEY_SELECTED_TAXI_APP,
            BlockedLocationPrefs.KEY_BLOCKED_LOCATIONS,
            PostAcceptNavigationPrefs.KEY_ENABLED
        )

        private val PRICE_REGEX = Regex("""(\d+)(?:\.(\d+))?""")
        private val ETA_REGEX = Regex("""\d+""")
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
            return hasMinuteUnit && ETA_REGEX.containsMatchIn(CurrencyHelper.toEnglishDigits(raw))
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
            node: AccessibilityNodeInfo,
            ancestor: AccessibilityNodeInfo,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): Boolean {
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
            etaNode: AccessibilityNodeInfo,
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
                if (current.packageName?.toString() == JEENY_PACKAGE) {
                    current.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty) {
                        val containsEta = isDescendantOf(etaNode, current, getParent)
                        val containsPrice = !priceRequired || (priceNode != null && isDescendantOf(priceNode, current, getParent))
                        val containsPickup = pickupAnchor == null || isDescendantOf(pickupAnchor, current, getParent)
                        val containsDestination = destinationAnchor == null || isDescendantOf(destinationAnchor, current, getParent)
                        if (containsEta && containsPrice && containsPickup && containsDestination) {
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
                if (current.packageName?.toString() == JEENY_PACKAGE) {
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

        internal fun filterLocationCandidates(
            candidateTextNodes: List<AccessibilityNodeInfo>,
            orderContainer: AccessibilityNodeInfo,
            pickupScope: AccessibilityNodeInfo? = null,
            destinationScope: AccessibilityNodeInfo? = null,
            getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
        ): List<AccessibilityNodeInfo> {
            val hasLocalScope = pickupScope != null || destinationScope != null
            return if (hasLocalScope) {
                candidateTextNodes.filter { node ->
                    (pickupScope != null && isDescendantOf(node, pickupScope, getParent)) ||
                    (destinationScope != null && isDescendantOf(node, destinationScope, getParent))
                }
            } else {
                candidateTextNodes.filter { node ->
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
                if (node.packageName?.toString() != JEENY_PACKAGE || !node.isVisibleToUser || !node.isEnabled) {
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
            if (raw == null) return null
            val normalized = CurrencyHelper.toEnglishDigits(raw)
                .replace('٫', '.')
                .replace(',', '.')

            val match = PRICE_REGEX.find(normalized) ?: return null
            val wholePart = match.groupValues[1].toIntOrNull() ?: return null
            val fractionalPart = match.groupValues[2]

            val minorPart = when (fractionalPart.length) {
                0 -> 0
                1 -> fractionalPart[0].digitToInt() * 10
                else -> fractionalPart.substring(0, 2).toIntOrNull() ?: 0
            }

            if (wholePart < 0 || wholePart > 100_000) return null
            return wholePart * 100 + minorPart
        }

        internal fun parseEtaMinutes(raw: String?): Int? {
            if (raw == null) return null
            val normalized = CurrencyHelper.toEnglishDigits(raw)
            val match = ETA_REGEX.find(normalized) ?: return null
            val minutes = match.value.toIntOrNull() ?: return null
            if (minutes < 0 || minutes > 1_000) return null
            return minutes
        }

        internal fun isTargetValidForAction(
            target: AccessibilityNodeInfo?,
            actionType: JeenyActionType,
            boundsOut: Rect? = null
        ): Boolean {
            if (target == null) return false
            if (target.packageName?.toString() != JEENY_PACKAGE) return false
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
                        (!desc.isNullOrEmpty() && isJeenyAcceptLabel(desc))
                }
                JeenyActionType.REJECT -> {
                    (!text.isNullOrEmpty() && isJeenyRejectLabel(text)) ||
                        (!desc.isNullOrEmpty() && isJeenyRejectLabel(desc))
                }
            }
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

                if (current.packageName?.toString() == JEENY_PACKAGE &&
                    current.isEnabled &&
                    current.isVisibleToUser &&
                    current.isClickable
                ) {
                    current.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0) {
                        if (isDescendantOf(current, orderContainer, getParent) &&
                            isDescendantOf(target, current, getParent)
                        ) {
                            return current
                        }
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
            durationMs: Long = 50L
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
            if (root.packageName?.toString() != JEENY_PACKAGE) {
                return PostAcceptScanResult(offerPresent = false, directionsPresent = false, visitedCount = 0)
            }

            val pending = ArrayDeque<AccessibilityNodeInfo>()
            pending.add(root)
            var visited = 0
            var offerPresent = false
            var directionsPresent = false

            while (pending.isNotEmpty() && visited < maxNodes) {
                val node = pending.removeFirst()
                visited++

                if (node.packageName?.toString() == JEENY_PACKAGE) {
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

            return PostAcceptScanResult(
                offerPresent = offerPresent,
                directionsPresent = directionsPresent,
                visitedCount = visited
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
            if (scanResult.directionsPresent) return AcceptConfirmationDecision.CONFIRMED
            return AcceptConfirmationDecision.AWAITING_DIRECTIONS
        }

        const val ACTION_START_OVERLAY = "com.example.action.START_OVERLAY"
        const val ACTION_STOP_OVERLAY = "com.example.action.STOP_OVERLAY"

        var isServiceRunning: Boolean = false
            private set

        val isOverlayActiveFlow = MutableStateFlow(false)

        var isOverlayActive: Boolean
            get() = isOverlayActiveFlow.value
            private set(value) {
                isOverlayActiveFlow.value = value
            }
    }
}

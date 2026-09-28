package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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

/**
 * Accessibility service hosting the permissions screen, floating bubble, and minimal V3 Jeeny exact-ID scan.
 */
class ProductShellAccessibilityService : AccessibilityService() {
    private lateinit var overlayController: OverlayController
    private lateinit var automationPrefs: SharedPreferences
    private lateinit var currentSettings: SettingsSnapshot

    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in RELEVANT_PREF_KEYS) {
            currentSettings = buildSettingsSnapshot()
        }
    }

    override fun onCreate() {
        super.onCreate()
        overlayController = OverlayController(this, ::stopOverlay)
        automationPrefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        currentSettings = buildSettingsSnapshot()
        automationPrefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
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

                val root = rootInActiveWindow ?: return
                val order = scanJeeny(root) ?: return

                // Future OrderMatcher and action logic.
            }

            PETRA_PACKAGE -> {
                if (settings.providerMode == ProviderMode.JEENY) return

                // Future Petra scan.
            }

            else -> return
        }
    }

    private fun scanJeeny(root: AccessibilityNodeInfo): OrderSnapshot? {
        if (root.packageName?.toString() != JEENY_PACKAGE) {
            return null
        }

        val acceptNodes = root.findAccessibilityNodeInfosByViewId(JEENY_VIEW_ID_ACCEPT) ?: return null
        var hasAccept = false
        for (node in acceptNodes) {
            if (isUsableJeenyNode(node)) {
                if (node.isClickable) {
                    hasAccept = true
                    break
                }
                hasAccept = true
            }
        }
        if (!hasAccept) return null

        val priceNodes = root.findAccessibilityNodeInfosByViewId(JEENY_VIEW_ID_PRICE) ?: return null
        var priceText: String? = null
        for (node in priceNodes) {
            if (isUsableJeenyNode(node)) {
                priceText = readNodeText(node)
                if (priceText != null) break
            }
        }
        if (priceText == null) return null

        val etaNodes = root.findAccessibilityNodeInfosByViewId(JEENY_VIEW_ID_ETA) ?: return null
        var etaText: String? = null
        for (node in etaNodes) {
            if (isUsableJeenyNode(node)) {
                etaText = readNodeText(node)
                if (etaText != null) break
            }
        }
        if (etaText == null) return null

        val parsedPrice = parsePriceMinorUnits(priceText) ?: return null
        val parsedEta = parseEtaMinutes(etaText) ?: return null

        return OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = parsedPrice,
            etaMinutes = parsedEta,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = false
        )
    }

    private fun isUsableJeenyNode(node: AccessibilityNodeInfo): Boolean {
        return node.packageName?.toString() == JEENY_PACKAGE && node.isEnabled && node.isVisibleToUser
    }

    private fun readNodeText(node: AccessibilityNodeInfo): String? {
        val text = node.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            return text
        }
        val desc = node.contentDescription?.toString()?.trim()
        if (!desc.isNullOrEmpty()) {
            return desc
        }
        return null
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

    override fun onInterrupt() = Unit

    override fun onDestroy() {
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

    companion object {
        private const val PREFS_NAME = "taxi_clicker_prefs"

        const val JEENY_PACKAGE = "me.com.easytaxista"
        const val PETRA_PACKAGE = "com.PetraRide_Captain"

        const val JEENY_VIEW_ID_ACCEPT = "$JEENY_PACKAGE:id/ride_offer_accept"
        const val JEENY_VIEW_ID_PRICE = "$JEENY_PACKAGE:id/estimated_fare"
        const val JEENY_VIEW_ID_ETA = "$JEENY_PACKAGE:id/ride_offer_eta"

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

package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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

                if (!OrderMatcher.canEvaluate(order, settings)) {
                    return
                }

                if (OrderMatcher.isBlocked(order, settings)) {
                    return
                }

                if (OrderMatcher.matches(order, settings)) {
                    // Future Accept action.
                    return
                }

                if (!settings.rejectNonMatching) {
                    return
                }

                // Future Reject action.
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

        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var visited = 0
        var acceptFound = false
        var priceMinorUnits: Int? = null
        var etaMinutes: Int? = null

        while (pending.isNotEmpty() && visited < MAX_JEENY_VISITED_NODES) {
            val node = pending.removeFirst()
            visited++

            if (isUsableJeenyNode(node)) {
                val text = node.text?.toString()?.trim()
                if (!text.isNullOrEmpty()) {
                    if (!acceptFound && isJeenyAcceptLabel(text)) {
                        acceptFound = true
                    }
                    if (priceMinorUnits == null && isJeenyPriceLabel(text)) {
                        priceMinorUnits = parsePriceMinorUnits(text)
                    }
                    if (etaMinutes == null && isJeenyEtaLabel(text)) {
                        etaMinutes = parseEtaMinutes(text)
                    }
                }

                val desc = node.contentDescription?.toString()?.trim()
                if (!desc.isNullOrEmpty()) {
                    if (!acceptFound && isJeenyAcceptLabel(desc)) {
                        acceptFound = true
                    }
                    if (priceMinorUnits == null && isJeenyPriceLabel(desc)) {
                        priceMinorUnits = parsePriceMinorUnits(desc)
                    }
                    if (etaMinutes == null && isJeenyEtaLabel(desc)) {
                        etaMinutes = parseEtaMinutes(desc)
                    }
                }
            }

            if (acceptFound && priceMinorUnits != null && etaMinutes != null) {
                break
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = node.getChild(i)
                if (child != null) {
                    pending.add(child)
                }
            }
        }

        if (!acceptFound || priceMinorUnits == null || etaMinutes == null) {
            return null
        }

        return OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = priceMinorUnits,
            etaMinutes = etaMinutes,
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

        const val MAX_JEENY_VISITED_NODES = 256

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

        internal fun isJeenyAcceptLabel(raw: String): Boolean {
            val normalized = raw.trim().lowercase()
            return normalized == "accept offer" || normalized == "accept" || normalized == "قبول"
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

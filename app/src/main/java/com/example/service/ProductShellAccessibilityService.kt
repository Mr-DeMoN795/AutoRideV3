package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.OrderSnapshot
import com.example.automation.Provider
import com.example.overlay.OverlayController
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Accessibility service hosting the permissions screen, floating bubble, and minimal V3 Jeeny exact-ID scan.
 */
class ProductShellAccessibilityService : AccessibilityService() {
    private lateinit var overlayController: OverlayController

    override fun onCreate() {
        super.onCreate()
        overlayController = OverlayController(this, ::stopOverlay)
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

        when (packageName) {
            JEENY_PACKAGE -> {
                val root = rootInActiveWindow ?: return
                val order = scanJeeny(root) ?: return

                // Future OrderMatcher and action logic.
            }

            PETRA_PACKAGE -> {
                // Future Petra scan will run here.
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

    override fun onInterrupt() = Unit

    override fun onDestroy() {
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
        const val JEENY_PACKAGE = "me.com.easytaxista"
        const val PETRA_PACKAGE = "com.PetraRide_Captain"

        const val JEENY_VIEW_ID_ACCEPT = "$JEENY_PACKAGE:id/ride_offer_accept"
        const val JEENY_VIEW_ID_PRICE = "$JEENY_PACKAGE:id/estimated_fare"
        const val JEENY_VIEW_ID_ETA = "$JEENY_PACKAGE:id/ride_offer_eta"

        private val PRICE_REGEX = Regex("""(\d+)(?:\.(\d+))?""")
        private val ETA_REGEX = Regex("""\d+""")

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

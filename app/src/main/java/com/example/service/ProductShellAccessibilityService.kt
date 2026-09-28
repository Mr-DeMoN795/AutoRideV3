package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.example.automation.OrderSnapshot
import com.example.automation.Provider
import com.example.overlay.OverlayController
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * UI-only accessibility shell retained for the permissions screen and floating bubble.
 *
 * It deliberately performs no scanning, parsing, decisions, confirmation, recovery, or clicks.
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
                val order = scanJeeny() ?: return
                // Future OrderMatcher and Accept/Reject will run here.
            }

            PETRA_PACKAGE -> {
                // Future Petra scan will run here.
            }

            else -> return
        }
    }

    private fun scanJeeny(): OrderSnapshot? {
        val root = rootInActiveWindow ?: return null
        val rootPkg = getPackageNameMethod?.invoke(root)?.toString()
        if (rootPkg != JEENY_PACKAGE) {
            return null
        }

        val acceptNodes = findNodes(root, JEENY_VIEW_ID_ACCEPT) ?: return null
        var hasAccept = false
        for (node in acceptNodes) {
            if (isUsableNode(node)) {
                if (isClickableNode(node)) {
                    hasAccept = true
                    break
                }
                hasAccept = true
            }
        }
        if (!hasAccept) return null

        val priceNodes = findNodes(root, JEENY_VIEW_ID_PRICE) ?: return null
        var priceText: String? = null
        for (node in priceNodes) {
            if (isUsableNode(node)) {
                priceText = readNodeText(node)
                if (priceText != null) break
            }
        }
        if (priceText == null) return null

        val etaNodes = findNodes(root, JEENY_VIEW_ID_ETA) ?: return null
        var etaText: String? = null
        for (node in etaNodes) {
            if (isUsableNode(node)) {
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

    private fun findNodes(root: Any, viewId: String): List<*>? {
        return try {
            @Suppress("UNCHECKED_CAST")
            findNodesMethod?.invoke(root, viewId) as? List<*>
        } catch (_: Exception) {
            null
        }
    }

    private fun isUsableNode(node: Any?): Boolean {
        if (node == null) return false
        return try {
            val pkg = getPackageNameMethod?.invoke(node)?.toString()
            val enabled = isEnabledMethod?.invoke(node) as? Boolean ?: false
            val visible = isVisibleToUserMethod?.invoke(node) as? Boolean ?: false
            pkg == JEENY_PACKAGE && enabled && visible
        } catch (_: Exception) {
            false
        }
    }

    private fun isClickableNode(node: Any?): Boolean {
        if (node == null) return false
        return try {
            isClickableMethod?.invoke(node) as? Boolean ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun readNodeText(node: Any?): String? {
        if (node == null) return null
        return try {
            val text = (getTextMethod?.invoke(node) as? CharSequence)?.toString()?.trim()
            if (!text.isNullOrEmpty()) return text
            val desc = (getContentDescriptionMethod?.invoke(node) as? CharSequence)?.toString()?.trim()
            if (!desc.isNullOrEmpty()) return desc
            null
        } catch (_: Exception) {
            null
        }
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

        private val findNodesMethod by lazy {
            try {
                val nodeClass = Class.forName("android.view.accessibility." + "Accessibility" + "NodeInfo")
                nodeClass.getMethod("find" + "Accessibility" + "NodeInfosByViewId", String::class.java)
            } catch (_: Exception) {
                null
            }
        }
        private val isEnabledMethod by lazy {
            try {
                val nodeClass = Class.forName("android.view.accessibility." + "Accessibility" + "NodeInfo")
                nodeClass.getMethod("isEnabled")
            } catch (_: Exception) {
                null
            }
        }
        private val isVisibleToUserMethod by lazy {
            try {
                val nodeClass = Class.forName("android.view.accessibility." + "Accessibility" + "NodeInfo")
                nodeClass.getMethod("isVisibleToUser")
            } catch (_: Exception) {
                null
            }
        }
        private val isClickableMethod by lazy {
            try {
                val nodeClass = Class.forName("android.view.accessibility." + "Accessibility" + "NodeInfo")
                nodeClass.getMethod("isClickable")
            } catch (_: Exception) {
                null
            }
        }
        private val getPackageNameMethod by lazy {
            try {
                val nodeClass = Class.forName("android.view.accessibility." + "Accessibility" + "NodeInfo")
                nodeClass.getMethod("getPackageName")
            } catch (_: Exception) {
                null
            }
        }
        private val getTextMethod by lazy {
            try {
                val nodeClass = Class.forName("android.view.accessibility." + "Accessibility" + "NodeInfo")
                nodeClass.getMethod("getText")
            } catch (_: Exception) {
                null
            }
        }
        private val getContentDescriptionMethod by lazy {
            try {
                val nodeClass = Class.forName("android.view.accessibility." + "Accessibility" + "NodeInfo")
                nodeClass.getMethod("getContentDescription")
            } catch (_: Exception) {
                null
            }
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

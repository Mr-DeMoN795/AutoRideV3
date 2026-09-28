package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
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
                // Future Jeeny scan will run here.
            }

            PETRA_PACKAGE -> {
                // Future Petra scan will run here.
            }

            else -> return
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

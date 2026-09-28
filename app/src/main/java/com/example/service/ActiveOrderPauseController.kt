package com.example.service

import android.content.Context
import com.example.R
import com.example.bubble.BubbleStateMonitor
import com.example.overlay.OverlayController

/**
 * Owns ALL_SUPPORTED post-accept pause presentation. The scanner only sees the pause predicate;
 * this controller owns bubble/popup presentation and the explicit user resume action.
 */
class ActiveOrderPauseController(
    private val context: Context,
    private val pause: AllSupportedActiveOrderPause,
    private val overlay: OverlayController,
    private val bubbleMonitor: BubbleStateMonitor,
    private val selectedMode: () -> TaxiApp,
    private val automationActive: () -> Boolean,
    private val requestImmediateScan: () -> Unit
) {
    fun enter(source: TaxiApp) {
        if (source == TaxiApp.ALL_SUPPORTED) return
        pause.enter(source)
        reconcile()
    }

    fun clearForStop() {
        pause.clear()
        if (automationActive()) reconcile()
    }

    fun reconcile() {
        if (!automationActive()) return
        val selected = selectedMode()
        if (pause.isPaused(selected)) {
            bubbleMonitor.suppressFor(BubbleStateMonitor.HideReason.PAUSED)
            overlay.hideBubbleForPause()
            if (!overlay.isActiveOrderPauseVisible()) {
                overlay.showActiveOrderPause(providerName(pause.sourceTaxi)) {
                    resume()
                }
            }
        } else {
            overlay.dismissActiveOrderPause()
            if (!overlay.isBubbleAttached()) {
                bubbleMonitor.expectBubble()
                overlay.showBubble()
            }
        }
    }

    private fun resume() {
        pause.clear()
        reconcile()
        requestImmediateScan()
    }

    private fun providerName(source: TaxiApp?): String = when (source) {
        TaxiApp.JEENY -> context.getString(R.string.active_order_pause_provider_jeeny)
        TaxiApp.PETRA_RIDE -> context.getString(R.string.active_order_pause_provider_petra)
        TaxiApp.ALL_SUPPORTED, null -> ""
    }
}

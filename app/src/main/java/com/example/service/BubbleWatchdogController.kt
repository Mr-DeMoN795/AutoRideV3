package com.example.service

import android.content.Context
import android.provider.Settings
import com.example.bubble.BubbleStateMonitor
import com.example.overlay.OverlayController
import com.example.util.Diagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Owns the low-frequency floating-bubble liveness loop so AutoClickerService only coordinates
 * automation lifecycle. This is not part of the order-scanning hot path.
 */
class BubbleWatchdogController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val monitor: BubbleStateMonitor,
    private val overlay: OverlayController,
    private val automationActive: () -> Boolean,
    private val actionBusy: () -> Boolean,
    private val intervalMs: Long
) {
    private var job: Job? = null

    fun start() {
        stop()
        job = scope.launch(Dispatchers.Main) {
            while (isActive && automationActive()) {
                delay(intervalMs)
                val decision = when (monitor.expectedOverlay) {
                    BubbleStateMonitor.ExpectedOverlay.NORMAL ->
                        monitor.reportBubbleObserved(overlay.isBubbleHealthy())
                    BubbleStateMonitor.ExpectedOverlay.NONE ->
                        BubbleStateMonitor.WatchdogDecision.NO_ACTION
                }
                if (decision != BubbleStateMonitor.WatchdogDecision.RECREATE) continue
                if (!monitor.isExpected || !automationActive() || actionBusy()) continue

                if (!Settings.canDrawOverlays(context)) {
                    Diagnostics.logBubbleDiag(
                        "recreate-failed",
                        "BUBBLE_RECREATE_FAILED reason=no_overlay_permission"
                    )
                    continue
                }

                try {
                    overlay.showBubble()
                    if (overlay.isBubbleAttached()) {
                        Diagnostics.logBubbleDiag("recreate", "BUBBLE_RECREATE success")
                    } else {
                        Diagnostics.logBubbleDiag(
                            "recreate-failed",
                            "BUBBLE_RECREATE_FAILED reason=add_failed"
                        )
                    }
                } catch (e: Exception) {
                    Diagnostics.logBubbleDiag(
                        "recreate-failed",
                        "BUBBLE_RECREATE_FAILED type=${e.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}

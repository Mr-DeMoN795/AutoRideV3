package com.example.rebuild.automation.click

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.service.AccessibilityRootResolver
import com.example.rebuild.automation.RebuildLatency
import com.example.service.TaxiClickTargetSafety

/**
 * Android click adapter for the rebuilt engine.
 *
 * Native ACTION_CLICK is always attempted first. A coordinate gesture is permitted only after a
 * fresh safety resolution and active-package revalidation; no old coordinates are cached.
 */
class RebuildClickExecutor(
    private val service: AccessibilityService,
    private val rootResolver: AccessibilityRootResolver,
    private val mayAct: (String) -> Boolean,
    private val latency: RebuildLatency
) {
    fun click(
        node: AccessibilityNodeInfo,
        expectedPackage: String,
        accepting: Boolean,
        acceptedEventId: String = "",
        allowGestureFallback: Boolean = false
    ): Boolean {
        val trackAccept = accepting && acceptedEventId.isNotBlank()
        if (trackAccept) {
            latency.markClickRequested(expectedPackage, acceptedEventId)
        }

        val clicked = TaxiClickTargetSafety.clickNative(
            node,
            expectedPackage,
            accepting,
            mayAct = { mayAct(expectedPackage) }
        )

        if (trackAccept) {
            latency.markClickReturned(expectedPackage, acceptedEventId, clicked)
        }
        if (clicked || !allowGestureFallback) return clicked

        val target = TaxiClickTargetSafety.resolve(node, expectedPackage, accepting) ?: return false
        if (!target.refresh() ||
            target.packageName?.toString() != expectedPackage ||
            !target.isEnabled ||
            !target.isVisibleToUser ||
            !mayAct(expectedPackage) ||
            !rootResolver.isPackageActive(expectedPackage)
        ) {
            return false
        }

        val rect = Rect()
        target.getBoundsInScreen(rect)
        if (rect.isEmpty || rect.centerX() <= 0 || rect.centerY() <= 0) return false
        return performGesture(rect.centerX(), rect.centerY(), GESTURE_DURATION_MS) { }
    }

    fun performGesture(
        x: Int,
        y: Int,
        duration: Long,
        onResult: (Boolean) -> Unit
    ): Boolean {
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
            .build()

        return service.dispatchGesture(
            gesture,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    onResult(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onResult(false)
                }
            },
            null
        )
    }

    companion object {
        const val GESTURE_DURATION_MS = 5L
    }
}

package com.example.rebuild.automation.jeeny

import android.view.accessibility.AccessibilityNodeInfo
import com.example.rebuild.automation.model.RebuildOrderSnapshot
import com.example.cancel.CancelDetector

/** Jeeny-specific reject target acquisition, confined to the already-correlated order scope. */
object JeenyCancel {
    fun resolve(snapshot: RebuildOrderSnapshot): AccessibilityNodeInfo? =
        snapshot.scope?.let { scope ->
            runCatching {
                CancelDetector.detectCancelButton(scope, snapshot.packageName)?.clickNode
            }.getOrNull()
        }
}

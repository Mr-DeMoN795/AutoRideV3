package com.example.rebuild.automation

import android.view.accessibility.AccessibilityNodeInfo

/**
 * Performance-measurement seam for the rebuilt automation core.
 *
 * The engine reports only timing milestones through this interface. The Android/service adapter
 * owns the concrete tracker and clock, so the scanner stays independent of service diagnostics,
 * cloud SDKs, and persistence.
 */
interface RebuildLatency {
    fun markOrderDetectable(
        packageName: String,
        acceptNode: AccessibilityNodeInfo
    ): String?

    fun markFieldsReady(candidateKey: String)
    fun bindAction(candidateKey: String, actionId: String)
    fun markDecisionAccept(actionId: String)
    fun markLiveTarget(actionId: String)

    fun markClickRequested(packageName: String, actionId: String)
    fun markClickReturned(packageName: String, actionId: String, clicked: Boolean)

    fun clear()

    object None : RebuildLatency {
        override fun markOrderDetectable(
            packageName: String,
            acceptNode: AccessibilityNodeInfo
        ): String? = null

        override fun markFieldsReady(candidateKey: String) = Unit
        override fun bindAction(candidateKey: String, actionId: String) = Unit
        override fun markDecisionAccept(actionId: String) = Unit
        override fun markLiveTarget(actionId: String) = Unit
        override fun markClickRequested(packageName: String, actionId: String) = Unit
        override fun markClickReturned(packageName: String, actionId: String, clicked: Boolean) = Unit
        override fun clear() = Unit
    }
}

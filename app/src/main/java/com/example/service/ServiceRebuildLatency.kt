package com.example.service

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.example.rebuild.automation.RebuildLatency

/**
 * Service-side adapter for Jeeny accept latency measurement.
 *
 * No I/O is performed here. Every call only updates the existing in-memory AcceptLatencyTracker.
 * Petra is intentionally ignored because the current aggregate metric is Jeeny-only.
 */
class ServiceRebuildLatency(
    private val tracker: AcceptLatencyTracker
) : RebuildLatency {

    override fun markOrderDetectable(
        packageName: String,
        acceptNode: AccessibilityNodeInfo
    ): String? {
        if (TaxiAppPolicy.sourceTaxiForPackage(packageName) != TaxiApp.JEENY) return null
        val key = OrderIdentity.acceptLatencyCandidateKey(packageName, acceptNode)
        tracker.markOrderDetectable(key, SystemClock.elapsedRealtimeNanos())
        return key
    }

    override fun markFieldsReady(candidateKey: String) {
        tracker.markFieldsReady(candidateKey, SystemClock.elapsedRealtimeNanos())
    }

    override fun bindAction(candidateKey: String, actionId: String) {
        tracker.bindAction(candidateKey, actionId)
    }

    override fun markDecisionAccept(actionId: String) {
        tracker.markDecisionAccept(actionId, SystemClock.elapsedRealtimeNanos())
    }

    override fun markLiveTarget(actionId: String) {
        tracker.markLiveTarget(actionId, SystemClock.elapsedRealtimeNanos())
    }

    override fun markClickRequested(packageName: String, actionId: String) {
        if (TaxiAppPolicy.sourceTaxiForPackage(packageName) != TaxiApp.JEENY) return
        tracker.markClickRequested(actionId, SystemClock.elapsedRealtimeNanos())
    }

    override fun markClickReturned(packageName: String, actionId: String, clicked: Boolean) {
        if (TaxiAppPolicy.sourceTaxiForPackage(packageName) != TaxiApp.JEENY) return
        tracker.markClickReturned(actionId, SystemClock.elapsedRealtimeNanos())
        if (!clicked) tracker.clear()
    }

    override fun clear() {
        tracker.clear()
    }
}

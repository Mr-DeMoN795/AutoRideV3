package com.example.util

// Rate-limiter for CANCEL_DIAG diagnostics so the 2ms polling loop never floods Logcat.
// Keyed by a short message key; a repeated identical message is suppressed within the window.
object Diagnostics {

    const val CANCEL_DIAG_TAG = "CANCEL_DIAG"
    const val ORDER_DECISION_TAG = "ORDER_DECISION"
    const val LOCATION_DIAG_TAG = "LOCATION_DIAG"
    const val LOCATION_DECISION_TAG = "LOCATION_DECISION"
    const val BLOCKED_AREA_DIAG_TAG = "BLOCKED_AREA_DIAG"
    const val ORDER_LAYOUT_TAG = "ORDER_LAYOUT"
    const val PETRA_DIAG_TAG = "PETRA_DIAG"
    const val BUBBLE_DIAG_TAG = "BUBBLE_DIAG"
    const val HEARTBEAT_DIAG_TAG = "HEARTBEAT_DIAG"
    const val SCAN_DIAG_TAG = "SCAN_DIAG"
    const val RUN_STATE_DIAG_TAG = "RUN_STATE_DIAG"
    const val POST_ACCEPT_NAV_TAG = "POST_ACCEPT_NAV"
    const val ACCEPT_LATENCY_TAG = "ACCEPT_LATENCY"
    const val NAVIGATION_LATENCY_TAG = "NAVIGATION_LATENCY"

    private val lastDiagAt = HashMap<String, Long>()
    private val lastOrderDiagAt = HashMap<String, Long>()
    private val lastLocationDiagAt = HashMap<String, Long>()
    private val lastLocationDecisionDiagAt = HashMap<String, Long>()
    private val lastBlockedAreaDiagAt = HashMap<String, Long>()
    private val lastOrderLayoutDiagAt = HashMap<String, Long>()
    private val lastPetraDiagAt = HashMap<String, Long>()
    private val lastBubbleDiagAt = HashMap<String, Long>()
    private val lastHeartbeatDiagAt = HashMap<String, Long>()
    private val lastScanDiagAt = HashMap<String, Long>()

    // Emits a rate-limited diagnostic under the CANCEL_DIAG tag. Identical messages are at most
    // once per period; different messages keep their own timers. Never called on the hot path
    // except from the reject branch, and always throttled.
    fun logCancelDiag(key: String, message: String) {
        val now = System.currentTimeMillis()
        val last = lastDiagAt[key]
        if (last != null && now - last < 3000L) return
        lastDiagAt[key] = now
        android.util.Log.i(CANCEL_DIAG_TAG, message)
    }

    // Rate-limited diagnostic for the per-order acceptance/reject decision. Keyed so that
    // repeating the same decision for the same on-screen order does not flood Logcat, while an
    // actual decision change (new key) logs promptly.
    fun logOrderDecision(key: String, message: String) {
        val now = System.currentTimeMillis()
        val last = lastOrderDiagAt[key]
        if (last != null && now - last < 2000L) return
        lastOrderDiagAt[key] = now
        android.util.Log.i(ORDER_DECISION_TAG, message)
    }

    // Rate-limited diagnostic for the Blocked Locations decision. Logs only whether the location
    // matched and the resulting action (plus, when matched, the user-configured blocked entry that
    // fired). It never logs passenger names, phone numbers, full addresses, or trip IDs.
    fun logLocationDiag(key: String, message: String) {
        val now = System.currentTimeMillis()
        val last = lastLocationDiagAt[key]
        if (last != null && now - last < 2000L) return
        lastLocationDiagAt[key] = now
        android.util.Log.i(LOCATION_DIAG_TAG, message)
    }

    // Rate-limited diagnostic for the location-guarded per-order decision (the race fix). Reports
    // the resolved location state, order age, whether the grace window expired, and the final action
    // — used to reproduce/verify the destination-appears-later-than-accept race on a real phone.
    // Never logs addresses, names, phone numbers, or trip identifiers.
    fun logLocationDecision(key: String, message: String) {
        val now = System.currentTimeMillis()
        val last = lastLocationDecisionDiagAt[key]
        if (last != null && now - last < 2000L) return
        lastLocationDecisionDiagAt[key] = now
        android.util.Log.i(LOCATION_DECISION_TAG, message)
    }

    // Rate-limited diagnostic for the Blocked Area warning overlay. Reports whether the warning
    // was shown, dismissed, already shown for the same order, or could not be displayed due to
    // missing overlay permission. Never logs passenger names, phone numbers, or complete addresses.
    fun logBlockedAreaDiag(key: String, message: String) {
        val now = System.currentTimeMillis()
        val last = lastBlockedAreaDiagAt[key]
        if (last != null && now - last < 2000L) return
        lastBlockedAreaDiagAt[key] = now
        android.util.Log.i(BLOCKED_AREA_DIAG_TAG, message)
    }

    // Rate-limited diagnostic for order layout classification (normal vs surge).
    // Logs only when layout type changes for a given order fingerprint, not every scan.
    // Never logs passenger names, phone numbers, full addresses, or trip IDs.
    fun logOrderLayoutDiag(key: String, message: String) {
        val now = System.currentTimeMillis()
        val last = lastOrderLayoutDiagAt[key]
        if (last != null && now - last < 5000L) return
        lastOrderLayoutDiagAt[key] = now
        android.util.Log.i(ORDER_LAYOUT_TAG, message)
    }

    // Rate-limited diagnostic for the Petra Ride pipeline. Logs only the scan/evaluation/click
    // stages and never passenger names, phone numbers, full addresses, or trip IDs.
    fun logPetraDiag(key: String, message: String) {
        val now = System.currentTimeMillis()
        val last = lastPetraDiagAt[key]
        if (last != null && now - last < 2000L) return
        lastPetraDiagAt[key] = now
        android.util.Log.i(PETRA_DIAG_TAG, message)
    }

    // Rate-limited diagnostic for the floating-bubble watchdog. Stages (BUBBLE_EXPECTED /
    // BUBBLE_ATTACHED / BUBBLE_MISSING / BUBBLE_RECREATE / BUBBLE_RECREATE_FAILED / BUBBLE_REMOVE)
    // carry no private or order data.
    fun logBubbleDiag(key: String, message: String) {
        val now = System.currentTimeMillis()
        val last = lastBubbleDiagAt[key]
        if (last != null && now - last < 2000L) return
        lastBubbleDiagAt[key] = now
        android.util.Log.i(BUBBLE_DIAG_TAG, message)
    }

    // Low-frequency heartbeat for freeze investigation. Emitted ~every 5s by a dedicated coroutine;
    // a GAP in heartbeat lines marks a main-thread stall window. Reports process RSS, scanner click
    // state, and how long since the scan loop last ran. No order data.
    fun logHeartbeatDiag(key: String, message: String) {
        val now = System.currentTimeMillis()
        val last = lastHeartbeatDiagAt[key]
        if (last != null && now - last < 2000L) return
        lastHeartbeatDiagAt[key] = now
        android.util.Log.i(HEARTBEAT_DIAG_TAG, message)
    }

    // Rate-limited slow-scan telemetry for freeze investigation. Emitted only when a single scan
    // (full tree walk) exceeds the SLOW_SCAN threshold, keyed by the measured duration bucket so a
    // persistently-slow scan logs periodically without flooding. No order data.
    fun logScanDiag(key: String, message: String) {
        val now = System.currentTimeMillis()
        val last = lastScanDiagAt[key]
        if (last != null && now - last < 5000L) return
        lastScanDiagAt[key] = now
        android.util.Log.i(SCAN_DIAG_TAG, message)
    }

    // Lifecycle diagnostics for Stage 3D desired-running persistence and restoration. Emitted on
    // user RUN/STOP and on service-recreation restore attempts/decisions. Low frequency (lifecycle
    // events only) so no rate limiter is needed. Never logs personal/subscription/device data.
    fun logRunStateDiag(message: String) {
        android.util.Log.i(RUN_STATE_DIAG_TAG, message)
    }

    // One record per post-accept lifecycle stage. Contains only provider/package and result state.
    fun logPostAcceptNav(message: String) {
        android.util.Log.i(POST_ACCEPT_NAV_TAG, message)
    }

    /** One privacy-safe aggregate line per completed real Jeeny Accept measurement. */
    fun logAcceptLatency(message: String) {
        android.util.Log.i(ACCEPT_LATENCY_TAG, message)
    }

    /** One privacy-safe aggregate line per completed Jeeny provider-navigation measurement. */
    fun logNavigationLatency(message: String) {
        android.util.Log.i(NAVIGATION_LATENCY_TAG, message)
    }

    fun formatFieldsReady(
        provider: String,
        price: Number?,
        eta: Number?,
        priceRequired: Boolean,
        etaEnabled: Boolean,
        fieldsReady: Boolean,
        stage: String
    ): String = "FIELDS_READY provider=$provider price=$price eta=$eta " +
        "priceRequired=$priceRequired etaEnabled=$etaEnabled fieldsReady=$fieldsReady stage=$stage"

    /** Privacy-safe, rate-limited evidence readiness trace; never includes raw screen text. */
    fun logFieldsReady(
        provider: String,
        price: Number?,
        eta: Number?,
        priceRequired: Boolean,
        etaEnabled: Boolean,
        fieldsReady: Boolean,
        stage: String
    ) {
        logScanDiag(
            key = "fields-$provider-$stage-$price-$eta-$fieldsReady",
            message = formatFieldsReady(
                provider, price, eta, priceRequired, etaEnabled, fieldsReady, stage
            )
        )
    }
}

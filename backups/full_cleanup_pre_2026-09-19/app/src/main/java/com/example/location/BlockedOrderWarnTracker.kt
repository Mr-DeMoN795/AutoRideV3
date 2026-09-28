package com.example.location

// Pure, unit-testable state machine for the "Blocked Area" warning deduplication.
//
// WARNING-UI/DECISION INVARIANT: this tracker ONLY decides whether an informational warning popup
// is shown again for the same blocked order. It NEVER influences the MANUAL/ACCEPT/REJECT/NONE
// decision (that stays in AcceptanceConditions), the order click, matching, or cancellation.
//
// The rule is intentionally conservative so a temporary, incomplete Accessibility scan — one where
// destination/location text or bounds are briefly missing — does NOT immediately make the service
// forget the currently-warned blocked order (which would re-popup a duplicate warning for the same
// still-present order).
//
// Identity is a STABLE fingerprint produced by the caller (package + normalized blocked entry +
// normalized price/ETA + quantized bounds), so the same order, even if it shifts a few pixels or
// briefly loses one piece of evidence, keeps the same identity, while a genuinely different order
// gets a different identity and may warn right away.
class BlockedOrderWarnTracker(
    private val graceMs: Long = 5_000L,
    private val absentScanLimit: Int = 4
) {
    // Outcome of feeding a scan to the tracker. Only used to drive rate-limited diagnostics; the
    // decision logic itself never reads it.
    enum class Outcome {
        SHOWN,            // first warning for a new blocked order
        ALREADY_SHOWN,    // same blocked order that was already warned -> stay silent
        NEW_BLOCKED_ORDER,// a different (clearly new) blocked order -> warn immediately
        ORDER_TEMPORARILY_NOT_VISIBLE, // warned order not currently matched (one/few scans)
        ORDER_ENDED       // warned order clearly gone -> identity forgotten
    }

    // Fingerprint of the currently-warned (blocked) order, or null when none is pending.
    var fingerprint: String? = null
        private set

    private var lastSeenAtMs: Long = 0L
    private var absentScanCount: Int = 0

    // Called at the top of every scan (including early returns / idle screens). If the warned
    // blocked order has not been seen for the whole grace period, forget it so a later (even
    // same-location) order can warn again. No-op when there is nothing pending.
    fun expireIfAbsent(nowMs: Long): Outcome {
        if (fingerprint == null) return Outcome.ORDER_ENDED
        if (nowMs - lastSeenAtMs >= graceMs) {
            clear()
            return Outcome.ORDER_ENDED
        }
        return Outcome.ALREADY_SHOWN
    }

    // Called when a MANUAL (blocked-order) scan is found. Refreshes "order is present" and decides
    // whether to (re)show the warning. A fingerprinted-but-divergent blocked order always warrants
    // an immediate new warning (no extra delay for a genuinely new order).
    fun onBlockedOrderSeen(nowMs: Long, fp: String): Outcome {
        lastSeenAtMs = nowMs
        absentScanCount = 0
        if (fp == fingerprint) return Outcome.ALREADY_SHOWN
        val isFirst = fingerprint == null
        fingerprint = fp
        return if (isFirst) Outcome.SHOWN else Outcome.NEW_BLOCKED_ORDER
    }

    // Called when the current scan is NOT a blocked/MANUAL order (real non-blocked order). This
    // MUST NOT clear the warned identity after a single scan, because the same blocked order could
    // simply have its destination text temporarily unexposed. Only several consecutive misses (or,
    // separately, the time-based grace expiry) treat it as ended.
    fun onNonBlockedScan(): Outcome {
        if (fingerprint == null) return Outcome.ORDER_ENDED
        absentScanCount++
        if (absentScanCount >= absentScanLimit) {
            clear()
            return Outcome.ORDER_ENDED
        }
        return Outcome.ORDER_TEMPORARILY_NOT_VISIBLE
    }

    // Full reset when the service stops/overlay is removed; a later run starts with no pending order.
    fun reset() {
        fingerprint = null
        lastSeenAtMs = 0L
        absentScanCount = 0
    }

    private fun clear() {
        fingerprint = null
        absentScanCount = 0
    }
}

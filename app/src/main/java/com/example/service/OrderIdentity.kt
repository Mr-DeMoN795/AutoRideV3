package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.accept.AcceptanceConditions
import com.example.cancel.CancelDetector
import com.example.location.BlockedLocationMatcher

/**
 * Pure, stateless identity/diagnostics helpers extracted verbatim from
 * [AutoClickerService]. Each function is a pure function of its arguments only —
 * there is no service state, no SharedPreferences, and no Accessibility service
 * dependency. Behavior is byte-for-byte identical to the previous private
 * members (the refactor is STRUCTURE ONLY).
 */
object OrderIdentity {

    /** Coarse grid bucket used to quantize accept-button bounds into order fingerprints. */
    const val BLOCKED_WARN_BOUNDS_BUCKET = 40

    // Privacy helper: truncates a user-configured blocked-location entry used in LOCATION_DIAG so
    // diagnostics stay short and don't echo a long full string. The diagnostics never include rider
    // names, phone numbers, full addresses, or trip IDs.
    fun maskForDiag(entry: String?): String {
        if (entry == null) return "?"
        return if (entry.length > 18) entry.take(15) + "…" else entry
    }

    // Short-lived, non-private identity for a blocked order, derived from stable, non-private
    // evidence: the package, the normalized matched blocked entry, the normalized price/ETA (when
    // present), and the order's screen-region bounds QUANTIZED to a coarse grid. Same order ->
    // same fingerprint even if it shifts a few pixels (buckets absorb tiny movement) or briefly
    // loses one piece of evidence; a genuinely different order -> different fingerprint. Never uses
    // rider data (no passenger name/phone/address). Delegates the pure string building to
    // AcceptanceConditions.blockedOrderFingerprint so the dedup identity logic is unit-testable.
    fun blockedOrderFingerprint(
        currentPackage: String?,
        scope: CancelDetector.OrderScope?,
        matchedEntry: String?,
        detectedPrice: Float?,
        detectedTime: Int?
    ): String {
        val r = scope?.scopeRect
        return AcceptanceConditions.blockedOrderFingerprint(
            pkg = currentPackage,
            matched = BlockedLocationMatcher.normalize(matchedEntry),
            price = detectedPrice?.toString(),
            time = detectedTime?.toString(),
            boundsLeft = r?.let { it.left / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsTop = r?.let { it.top / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsWidth = r?.let { it.width() / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsHeight = r?.let { it.height() / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1
        )
    }

    // Stable, non-private identity of the CURRENT order being scanned, used to drive the per-order
    // location-resolution timer. Deliberately EXCLUDES the location text / matched blocked entry (the
    // destination may still be loading while we WAIT) and any rider data. Reuses the same quantized
    // bounds + price/ETA evidence as the blocked-order fingerprint so a few pixels of movement or a
    // temporary missing destination node do not create a spurious "new order". Delegates the pure
    // string building to AcceptanceConditions.orderIdentityFingerprint for unit-testability.
    fun currentOrderFingerprint(
        currentPackage: String?,
        scope: CancelDetector.OrderScope?,
        price: String?,
        time: String?
    ): String {
        val r = scope?.scopeRect
        return AcceptanceConditions.orderIdentityFingerprint(
            pkg = currentPackage,
            price = price,
            time = time,
            boundsLeft = r?.let { it.left / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsTop = r?.let { it.top / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsWidth = r?.let { it.width() / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1,
            boundsHeight = r?.let { it.height() / BLOCKED_WARN_BOUNDS_BUCKET } ?: -1
        )
    }

    // Stable, non-private key identifying the accept-button screen region for accept-latency
    // measurement, derived from the quantized bounds of the accept node plus the target package.
    fun acceptLatencyCandidateKey(
        expectedPackage: String,
        acceptNode: AccessibilityNodeInfo
    ): String {
        val bounds = Rect().also(acceptNode::getBoundsInScreen)
        return "$expectedPackage|" +
            "${bounds.left / BLOCKED_WARN_BOUNDS_BUCKET}," +
            "${bounds.top / BLOCKED_WARN_BOUNDS_BUCKET}," +
            "${bounds.width() / BLOCKED_WARN_BOUNDS_BUCKET}," +
            "${bounds.height() / BLOCKED_WARN_BOUNDS_BUCKET}"
    }
}
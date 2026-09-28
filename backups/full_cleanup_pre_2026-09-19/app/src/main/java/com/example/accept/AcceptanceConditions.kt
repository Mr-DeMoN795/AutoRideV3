package com.example.accept

import android.content.SharedPreferences
import com.example.service.ScanConfigSnapshot

// Evaluates the user-configured acceptance conditions against a detected order.
//
// This component owns the PURE, side-effect-free decision model so it can be unit-tested without
// any Android/AccessibilityService. It layers an explicit, separate "manual decision" gate for the
// Blocked Locations feature.
//
// Price/ETA simplification: price is ALWAYS evaluated, and the ETA comparison is permanently
// "ETA <= configured minutes". The legacy is_price_enabled / is_time_greater keys are never
// consulted (see matches()).
//
// The decision keeps the acceptance/reject flow intentionally separate from the blocked-location
// gate:
//   A. Does the order hit a blocked location?  -> MANUAL (never accept, never reject).
//   B. Otherwise, does it match price/ETA?     -> ACCEPT.
//   C. If it does not match -> optionally REJECT (only if the user opted in AND the app supports
//      cancellation), else NONE.
//
// Reject Non-Matching Orders is consulted ONLY inside the non-matching branch — it must never be
// part of the expression that determines whether a matching order gets accepted. A blocked-location
// match is likewise NEVER treated as a "non-matching order"; it returns the distinct MANUAL state so
// Reject can never automatically cancel it.
object AcceptanceConditions {

// Returns true when the detected order satisfies the configured price AND ETA conditions.
    // Blocked locations are NOT part of this predicate — they are a separate manual-decision gate
    // (see decideOrder).
    //
    // Acceptance Conditions simplification:
    //   - Price Condition is ALWAYS evaluated. The legacy is_price_enabled key is NEVER consulted
    //     (an old stored false can no longer disable price filtering); both editors always write it
    //     back as true.
    //   - ETA comparison is permanently "ETA <= configured minutes" when enabled. The legacy
    //     is_time_greater key is NEVER consulted (an old stored true can no longer restore Greater
    //     or Equal); both editors always write it back as false.
    fun matches(
        prefs: SharedPreferences,
        detectedPrice: Float?,
        detectedTime: Int?
    ): Boolean {
        val isPriceGreater = prefs.getBoolean("is_price_greater", true)
        val priceCondition = prefs.getFloat("price_condition", 2.50f)

        // Price match — always evaluated.
        val priceMatches = if (detectedPrice != null) {
            if (isPriceGreater) {
                detectedPrice >= priceCondition
            } else {
                detectedPrice <= priceCondition
            }
        } else {
            false // price required but not found yet
        }

        // Conditions are ANDed. Once price is definitively false, avoid loading/calculating time.
        if (!priceMatches) return false

        val isTimeEnabled = prefs.getBoolean("is_time_enabled", true)
        val timeCondition = prefs.getInt("time_condition", 0)

        // Time match — always Less or Equal when enabled.
        val timeMatches = if (isTimeEnabled) {
            if (detectedTime != null) {
                detectedTime <= timeCondition
            } else {
                false // time required but not found yet
            }
        } else {
            true
        }

        return timeMatches
    }

    // Snapshot-based overload used by the hot funnel (Stage 3). Reads from an immutable,
    // listener-refreshed ScanConfigSnapshot instead of SharedPreferences so every scan avoids
    // ~4 prefs reads. Decision logic is identical to matches(prefs, ...) — proven by
    // ScanConfigSnapshotTest.
    fun matches(
        snapshot: ScanConfigSnapshot,
        detectedPrice: Float?,
        detectedTime: Int?
    ): Boolean {
        val isPriceGreater = snapshot.isPriceGreater
        val priceCondition = snapshot.priceCondition

        // Price match — always evaluated (isPriceEnabled is never consulted).
        val priceMatches = if (detectedPrice != null) {
            if (isPriceGreater) {
                detectedPrice >= priceCondition
            } else {
                detectedPrice <= priceCondition
            }
        } else {
            false
        }

        if (!priceMatches) return false

        val isTimeEnabled = snapshot.isTimeEnabled
        val timeCondition = snapshot.timeCondition

        // Time match — always Less or Equal when enabled (isTimeGreater is never consulted).
        val timeMatches = if (isTimeEnabled) {
            if (detectedTime != null) {
                detectedTime <= timeCondition
            } else {
                false
            }
        } else {
            true
        }

        return timeMatches
    }

    enum class OrderAction { ACCEPT, REJECT, NONE, MANUAL, WAIT }

    // Reliability-resolved status of a blocked-location check for the current order.
    //
    // The critical distinction (which a simple blocked=true/false cannot capture) is UNKNOWN: the
    // destination/location text has not been reliably read YET. UNKNOWN must NOT be treated as
    // "not blocked" — otherwise a first scan whose price/time render before the destination text
    // would auto-accept/reject before the blocked location is ever seen (the race this guards
    // against).
    enum class LocationCheckResult {
        BLOCKED, // reliable location text present AND matches a saved blocked location
        CLEAR,   // reliable location text present AND does not match any blocked location
        UNKNOWN  // no reliable location text read yet
    }

    // Full, self-contained result of the acceptance decision. Fields are named for the
    // ORDER_DECISION diagnostic and for straightforward unit verification.
    data class OrderDecision(
        val existingMatch: Boolean,
        val blockedMatch: Boolean,
        val rejectEnabled: Boolean,
        val cancellationSupported: Boolean,
        val action: OrderAction,
        // Diagnostics/location-resolution context (null for the legacy decideOrder path).
        val locationCheck: LocationCheckResult? = null,
        val orderAgeMs: Long? = null,
        val graceExpired: Boolean? = null
    )

    // Pure decision function. Separated from any Android node detection so the boolean logic can be
    // unit-tested independently (see test files).
    //
    // `blockedMatch` is the manual-decision gate and takes absolute priority:
    //   - when TRUE the action is ALWAYS MANUAL — the order is left untouched even if every other
    //     condition passes (overrides ACCEPT) or Reject is ON (overrides REJECT).
    // `cancellationSupported` gates ONLY the REJECT action and never acceptance. `rejectEnabled` is
    // consulted only after `existingMatch == false`. A matching order is always ACCEPT, regardless
    // of the Reject Non-Matching Orders setting.
    fun decideOrder(
        existingMatch: Boolean,
        blockedMatch: Boolean,
        rejectEnabled: Boolean,
        cancellationSupported: Boolean
    ): OrderDecision {
        val action = when {
            blockedMatch -> OrderAction.MANUAL
            existingMatch -> OrderAction.ACCEPT
            rejectEnabled && cancellationSupported -> OrderAction.REJECT
            else -> OrderAction.NONE
        }

        return OrderDecision(
            existingMatch = existingMatch,
            blockedMatch = blockedMatch,
            rejectEnabled = rejectEnabled,
            cancellationSupported = cancellationSupported,
            action = action
        )
    }

    // Human-readable, PRIVACY-SAFE diagnostic line for a decision. Contains only boolean flags and
    // the action name — never rider names, phone numbers, addresses, or trip identifiers.
    fun formatOrderDecision(d: OrderDecision): String {
        return buildString {
            append("ORDER_DECISION:")
            append(" existingMatch=").append(d.existingMatch)
            append(" blockedMatch=").append(d.blockedMatch)
            append(" rejectEnabled=").append(d.rejectEnabled)
            append(" cancellationSupported=").append(d.cancellationSupported)
            append(" action=").append(d.action.name)
        }
    }

    // Pure decision that gates automatic ACCEPT/REJECT on a reliably-resolved location check.
    // This is the exact model used by the scanner:
    //
    //   BLOCKED                             -> MANUAL (always; overrides ACCEPT and REJECT)
    //   UNKNOWN and age < resolution grace  -> WAIT   (never accept/reject/click while unresolved)
    //   CLEAR, or UNKNOWN past the grace    -> existing price/time logic (ACCEPT / REJECT / NONE)
    //
    // The grace period exists so a taxi app that genuinely never exposes a destination does not get
    // permanently blocked: after the window, an unresolved UNKNOWN falls back to normal behavior.
    fun decideOrderWithLocation(
        existingMatch: Boolean,
        locationCheck: LocationCheckResult,
        orderAgeMs: Long,
        locationResolutionGraceMs: Long,
        rejectEnabled: Boolean,
        cancellationSupported: Boolean
    ): OrderDecision {
        val graceExpired = locationCheck == LocationCheckResult.UNKNOWN && orderAgeMs >= locationResolutionGraceMs
        val action: OrderAction = when {
            locationCheck == LocationCheckResult.BLOCKED -> OrderAction.MANUAL
            locationCheck == LocationCheckResult.UNKNOWN && !graceExpired -> OrderAction.WAIT
            existingMatch -> OrderAction.ACCEPT
            rejectEnabled && cancellationSupported -> OrderAction.REJECT
            else -> OrderAction.NONE
        }

        return OrderDecision(
            existingMatch = existingMatch,
            blockedMatch = locationCheck == LocationCheckResult.BLOCKED,
            rejectEnabled = rejectEnabled,
            cancellationSupported = cancellationSupported,
            action = action,
            locationCheck = locationCheck,
            orderAgeMs = orderAgeMs,
            graceExpired = graceExpired
        )
    }

    // Human-readable, PRIVACY-SAFE diagnostic for the location-guarded decision. Includes the
    // location state, order age, grace status, and the final action — but never addresses, names,
    // phone numbers, or trip identifiers.
    fun formatLocationDecision(d: OrderDecision): String {
        return buildString {
            append("LOCATION_DECISION:")
            append(" locationState=").append(d.locationCheck?.name ?: "?")
            append(" orderAgeMs=").append(d.orderAgeMs ?: -1L)
            append(" graceExpired=").append(d.graceExpired)
            append(" existingConditionsMatch=").append(d.existingMatch)
            append(" rejectEnabled=").append(d.rejectEnabled)
            append(" finalAction=").append(d.action.name)
        }
    }

    // Stable, non-private identity of the CURRENT order being scanned, used to track the per-order
    // location-resolution timer. Deliberately excludes the location text / matched blocked entry
    // (those may be missing while the destination is still loading) and any rider data. Bounds are
    // quantized to a coarse grid so a few pixels of movement do not create a new identity; price and
    // ETA help tell apart consecutive orders that occupy the same screen region.
    fun orderIdentityFingerprint(
        pkg: String?,
        price: String?,
        time: String?,
        boundsLeft: Int,
        boundsTop: Int,
        boundsWidth: Int,
        boundsHeight: Int
    ): String =
        "$pkg|${price ?: "-"}|${time ?: "-"}|$boundsLeft,$boundsTop,$boundsWidth,$boundsHeight"

    // Short-lived, non-private identity for a blocked order, used to show the "Blocked Area"
    // warning only once per order. The same order yields the same fingerprint; a different/replaced
    // order yields a different one. Never uses rider data.
    //
    // Evidence (prefers stable, non-private, order-identifying data over exact pixels):
    //   - package name
    //   - matched entry (assumed already normalized; stable per blocked location)
    //   - normalized price, when present
    //   - normalized ETA/time, when present
    //   - screen-region bounds, QUANTIZED/coarsened to a grid (caller buckets left/top/width/height)
    //     so a few pixels of layout movement do not create a new identity.
    //
    // Deliberately excludes passenger name, phone, full address, and any personal identifiers.
    fun blockedOrderFingerprint(
        pkg: String?,
        matched: String?,
        price: String?,
        time: String?,
        boundsLeft: Int,
        boundsTop: Int,
        boundsWidth: Int,
        boundsHeight: Int
    ): String =
        "$pkg|$matched|${price ?: "-"}|${time ?: "-"}|$boundsLeft,$boundsTop,$boundsWidth,$boundsHeight"
}

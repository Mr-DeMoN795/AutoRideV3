package com.example.petra

import android.content.SharedPreferences
import com.example.service.ScanConfigSnapshot

// Evaluates the user-configured acceptance conditions against a PETRA order.
//
// Uses the SAME preference keys as the Jeeny AcceptanceConditions (is_price_enabled /
// is_price_greater / price_condition / is_time_enabled / is_time_greater / time_condition), but
// compares Petra order values as Double so decimal minutes (2.65 / 3.47) are evaluated exactly —
// never rounded to an integer before comparison.
//
// Both evaluators share the same simplified rules: price is always evaluated (is_price_enabled is
// ignored) and the ETA comparison is permanently "ETA <= configured minutes" when enabled
// (is_time_greater is ignored).
object PetraOrderEvaluator {

    fun matches(
        prefs: SharedPreferences,
        price: Double?,
        timeMinutes: Double?
    ): Boolean {
        val isPriceGreater = prefs.getBoolean("is_price_greater", true)
        val priceCondition = prefs.getFloat("price_condition", 2.50f).toDouble()

        // Price match — always evaluated (is_price_enabled is never consulted).
        val priceMatches = price != null && if (isPriceGreater) {
            price >= priceCondition
        } else {
            price <= priceCondition
        }

        if (!priceMatches) return false

        val isTimeEnabled = prefs.getBoolean("is_time_enabled", true)
        val timeCondition = prefs.getInt("time_condition", 0).toDouble()

        // Time match — always Less or Equal when enabled (is_time_greater is never consulted).
        val timeMatches = if (isTimeEnabled) {
            timeMinutes != null && timeMinutes <= timeCondition
        } else {
            true
        }

        return timeMatches
    }

    // Snapshot-based overload used by the hot Petra funnel (Stage 3), mirroring the Jeeny snapshot
    // overload: identical decision logic, zero SharedPreferences reads per scan. Proven equivalent
    // to matches(prefs, ...) by ScanConfigSnapshotTest.
    fun matches(
        snapshot: ScanConfigSnapshot,
        price: Double?,
        timeMinutes: Double?
    ): Boolean {
        val isPriceGreater = snapshot.isPriceGreater
        val priceCondition = snapshot.priceCondition.toDouble()

        // Price match — always evaluated (isPriceEnabled is never consulted).
        val priceMatches = price != null && if (isPriceGreater) {
            price >= priceCondition
        } else {
            price <= priceCondition
        }

        if (!priceMatches) return false

        val isTimeEnabled = snapshot.isTimeEnabled
        val timeCondition = snapshot.timeCondition.toDouble()

        // Time match — always Less or Equal when enabled (isTimeGreater is never consulted).
        val timeMatches = if (isTimeEnabled) {
            timeMinutes != null && timeMinutes <= timeCondition
        } else {
            true
        }

        return timeMatches
    }
}

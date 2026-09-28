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
// Both evaluators share the same rules: price and ETA are independently optional and each enabled
// condition uses its persisted Less-or-Equal or Greater-or-Equal direction.
object PetraOrderEvaluator {

    fun matches(
        prefs: SharedPreferences,
        price: Double?,
        timeMinutes: Double?
    ): Boolean {
        val isPriceEnabled = prefs.getBoolean("is_price_enabled", true)
        val isPriceGreater = prefs.getBoolean("is_price_greater", true)
        val priceCondition = prefs.getFloat("price_condition", 2.50f).toDouble()

        val priceMatches = !isPriceEnabled || (price != null && if (isPriceGreater) {
            price >= priceCondition
        } else {
            price <= priceCondition
        })

        if (!priceMatches) return false

        if (!prefs.getBoolean("is_time_enabled", true)) return true
        val timeGreater = prefs.getBoolean("is_time_greater", false)
        val timeCondition = prefs.getInt("time_condition", 0).toDouble()
        return timeMinutes != null && if (timeGreater) {
            timeMinutes >= timeCondition
        } else {
            timeMinutes <= timeCondition
        }
    }

    // Snapshot-based overload used by the hot Petra funnel (Stage 3), mirroring the Jeeny snapshot
    // overload: identical decision logic, zero SharedPreferences reads per scan. Proven equivalent
    // to matches(prefs, ...) by ScanConfigSnapshotTest.
    fun matches(
        snapshot: ScanConfigSnapshot,
        price: Double?,
        timeMinutes: Double?
    ): Boolean {
        val isPriceEnabled = snapshot.isPriceEnabled
        val isPriceGreater = snapshot.isPriceGreater
        val priceCondition = snapshot.priceCondition.toDouble()

        val priceMatches = !isPriceEnabled || (price != null && if (isPriceGreater) {
            price >= priceCondition
        } else {
            price <= priceCondition
        })

        if (!priceMatches) return false

        if (!snapshot.isTimeEnabled) return true
        val timeCondition = snapshot.timeCondition.toDouble()
        return timeMinutes != null && if (snapshot.isTimeGreater) {
            timeMinutes >= timeCondition
        } else {
            timeMinutes <= timeCondition
        }
    }
}

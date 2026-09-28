package com.example.service

import android.content.Context
import android.content.SharedPreferences
import com.example.location.BlockedLocationPrefs
import com.example.settings.RejectSettings

// Stage 3 — Observed, immutable snapshot of every scanner hot-path setting.
//
// The acceptance funnels previously read these settings from SharedPreferences on every scan:
// selected app, Reject opt-in, blocked locations, and the six price/time condition keys (roughly
// 20 prefs reads per scan). All of them live in the same taxi_clicker_prefs file, are written by
// the settings UI / overlay, and are picked up by the service's existing OnSharedPreference-
// ChangeListener. This snapshot is loaded at service startup and refreshed when any relevant key
// changes (see dashboardPreferenceListener), turning per-scan prefs reads into one field read.
//
// Every snapshot value is defended by ScanConfigSnapshotTest to be IDENTICAL to the prefs-backed
// readers, and every snapshot overload (AcceptanceConditions / PetraOrderEvaluator /
// OrderActionChecks) is proven to return identical decisions — the swap is semantics-preserving.
class ScanConfigSnapshot(
    val selectedMode: TaxiApp,
    val rejectEnabled: Boolean,
    val blockedLocations: Set<String>,
    // Reserved: retained only to keep the snapshot a 1:1 mirror of the prefs keys (see
    // ScanConfigSnapshotTest). NOT consulted by any evaluator/check — price is always evaluated and
    // ETA is always Less or Equal, so these two legacy flags are never wired back into a decision.
    val isPriceEnabled: Boolean,
    val isPriceGreater: Boolean,
    val priceCondition: Float,
    val isTimeEnabled: Boolean,
    val isTimeGreater: Boolean,
    val timeCondition: Int
) {
    companion object {
        const val PREFS_NAME = "taxi_clicker_prefs"

        // Defaults identical to the prefs-backed readers. Used only until the real settings are
        // loaded (the service loads the snapshot during onCreate).
        val DEFAULTS = ScanConfigSnapshot(
            selectedMode = TaxiApp.JEENY,
            rejectEnabled = false,
            blockedLocations = emptySet(),
            isPriceEnabled = true,
            isPriceGreater = true,
            priceCondition = 2.50f,
            isTimeEnabled = true,
            isTimeGreater = false,
            timeCondition = 0
        )

        fun load(context: Context): ScanConfigSnapshot =
            load(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

        // Mirrors every prefs-backed reader exactly: TaxiAppPrefs.read, RejectSettings.isEnabled,
        // BlockedLocationPrefs.load, and AcceptanceConditions/PetraOrderEvaluator defaults.
        fun load(prefs: SharedPreferences): ScanConfigSnapshot = ScanConfigSnapshot(
            selectedMode = TaxiAppPolicy.resolve(prefs.getString(TaxiAppPrefs.KEY_SELECTED_TAXI_APP, null)),
            rejectEnabled = prefs.getBoolean(RejectSettings.KEY_REJECT_NON_MATCHING_ORDERS, false),
            blockedLocations = prefs.getStringSet(BlockedLocationPrefs.KEY_BLOCKED_LOCATIONS, null)?.toSet()
                ?: emptySet(),
            isPriceEnabled = prefs.getBoolean("is_price_enabled", true),
            isPriceGreater = prefs.getBoolean("is_price_greater", true),
            priceCondition = prefs.getFloat("price_condition", 2.50f),
            isTimeEnabled = prefs.getBoolean("is_time_enabled", true),
            isTimeGreater = prefs.getBoolean("is_time_greater", false),
            timeCondition = prefs.getInt("time_condition", 0)
        )
    }
}
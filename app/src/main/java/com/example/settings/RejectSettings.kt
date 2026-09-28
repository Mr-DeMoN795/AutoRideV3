package com.example.settings

import android.content.Context

// Opt-in setting for the automatic "Reject Non-Matching Orders" feature.
//
// This setting is OFF by default for every user, including users upgrading from older versions
// where the setting may have defaulted to ON or not existed at all. It is a strict opt-in: the
// user must explicitly enable it. When OFF, non-matching orders are left completely untouched
// (normal acceptance is unaffected).
//
// Storage reuses the app's existing SharedPreferences file (taxi_clicker_prefs) with the same
// key that the UI switch and the scanning service already read — there is no second, unrelated
// preferences implementation.
object RejectSettings {

    private const val PREFS_NAME = "taxi_clicker_prefs"

    // Preference controlling the feature. Default is false (opt-in). Public so the observed
    // ScanConfigSnapshot (Stage 3) can read the same key and the service listener can refresh.
    const val KEY_REJECT_NON_MATCHING_ORDERS = "reject_order_with_x"

    // One-time migration marker. Older versions of this app may have stored the setting as
    // `true` (or it simply did not exist). This marker, once set, guarantees the feature is
    // forced OFF exactly one time after installing this version, and never again afterward.
    private const val KEY_REJECT_RESET_VERSION = "reject_setting_reset_version"
    private const val REJECT_SETTING_RESET_VERSION = 1

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // True only when the user has explicitly opted in. Default is always false.
    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_REJECT_NON_MATCHING_ORDERS, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_REJECT_NON_MATCHING_ORDERS, enabled).apply()
    }

    // Runs the one-time update migration. MUST be called once at app startup (before the UI or
    // the scanning service reads the setting). If the migration has not yet run for this version,
    // it forces the feature OFF and records the marker. After that it never resets the value, so
    // the user's subsequent choice persists across launches and future updates.
    fun migrateOnce(context: Context) {
        val prefs = prefs(context)
        val appliedVersion = prefs.getInt(KEY_REJECT_RESET_VERSION, 0)
        if (appliedVersion < REJECT_SETTING_RESET_VERSION) {
            prefs.edit()
                .putBoolean(KEY_REJECT_NON_MATCHING_ORDERS, false)
                .putInt(KEY_REJECT_RESET_VERSION, REJECT_SETTING_RESET_VERSION)
                .apply()
        }
    }
}

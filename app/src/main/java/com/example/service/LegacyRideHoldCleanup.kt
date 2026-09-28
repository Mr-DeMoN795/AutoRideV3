package com.example.service

import android.content.Context

/**
 * Idempotently removes obsolete RideHold keys that old APKs or Android Auto Backup may restore.
 * No live RideHold runtime exists in Auto Ride 2.0.
 */
object LegacyRideHoldCleanup {
    private const val PREFS_NAME = "taxi_clicker_prefs"
    internal const val KEY_ACTIVE = "ride_hold_active"
    internal const val KEY_SOURCE = "ride_hold_source"
    internal const val KEY_SOURCE_PACKAGE = "ride_hold_source_package"
    internal const val KEY_STARTED_AT = "ride_hold_started_at"

    fun run(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ACTIVE)
            .remove(KEY_SOURCE)
            .remove(KEY_SOURCE_PACKAGE)
            .remove(KEY_STARTED_AT)
            .apply()
    }
}

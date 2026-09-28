package com.example.service

import android.content.Context

/**
 * One-time legacy cleanup: removes persisted RideHold state from taxi_clicker_prefs.
 *
 * Stage 3F permanently disconnects RideHold. Because Android Auto Backup can restore
 * taxi_clicker_prefs.xml after reinstall, any leftover ride_hold_* keys would make
 * actionsHeld true and block the scanner. This helper scrubs them idempotently.
 *
 * Safe to run on every startup — the operation is harmless when the keys are absent.
 */
object LegacyRideHoldCleanup {
    fun run(context: Context) {
        val prefs = context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .remove(SharedPreferencesRideHoldStore.KEY_ACTIVE)
            .remove(SharedPreferencesRideHoldStore.KEY_SOURCE)
            .remove(SharedPreferencesRideHoldStore.KEY_SOURCE_PACKAGE)
            .remove(SharedPreferencesRideHoldStore.KEY_STARTED_AT)
            .apply()
    }
}

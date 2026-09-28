package com.example.service

import android.content.Context
import android.content.SharedPreferences
import com.example.location.BlockedLocationPrefs
import com.example.settings.RejectSettings

/**
 * Owns SharedPreferences observation for the automation runtime.
 *
 * The AccessibilityService receives immutable ScanConfigSnapshot updates through callbacks instead
 * of embedding preference-key routing in the service itself. This stays outside the scanner engine:
 * no preference read is performed per order or per Accessibility event.
 */
class AutomationSettingsObserver(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val onSnapshotChanged: (ScanConfigSnapshot) -> Unit,
    private val onTaxiSelectionChanged: () -> Unit,
    private val onNavigationDisabled: () -> Unit
) {
    private var registered = false

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null) {
            if (key in SNAPSHOT_KEYS) {
                onSnapshotChanged(ScanConfigSnapshot.load(context))
                if (key == TaxiAppPrefs.KEY_SELECTED_TAXI_APP) {
                    onTaxiSelectionChanged()
                }
            }

            if (key == PostAcceptNavigationPrefs.KEY_ENABLED &&
                !PostAcceptNavigationPrefs.isEnabled(context)
            ) {
                onNavigationDisabled()
            }
        }
    }

    fun start() {
        if (registered) return
        registered = true
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun stop() {
        if (!registered) return
        registered = false
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        private val SNAPSHOT_KEYS = setOf(
            "app_lang",
            TaxiAppPrefs.KEY_SELECTED_TAXI_APP,
            RejectSettings.KEY_REJECT_NON_MATCHING_ORDERS,
            BlockedLocationPrefs.KEY_BLOCKED_LOCATIONS,
            "is_price_enabled",
            "is_price_greater",
            "price_condition",
            "is_time_enabled",
            "is_time_greater",
            "time_condition"
        )
    }
}

package com.example.service

import android.content.Context

// Persists the selected taxi-app mode in the app's existing
// SharedPreferences file (taxi_clicker_prefs), reusing the same storage as RejectSettings and
// BlockedLocationPrefs. Read per order scan and per accessibility event, so changing the selection
// takes effect immediately — no app restart required.
object TaxiAppPrefs {

    private const val PREFS_NAME = "taxi_clicker_prefs"

    // Preference key storing the selected taxi app's enum name.
    const val KEY_SELECTED_TAXI_APP = "selected_taxi_app"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // Current selection. No saved preference (or a corrupted one) resolves to JEENY, preserving
    // existing users' current behavior after an update.
    fun read(context: Context): TaxiApp =
        TaxiAppPolicy.resolve(prefs(context).getString(KEY_SELECTED_TAXI_APP, null))

    // Persists a new selection. Writes the canonical enum name.
    fun write(context: Context, selected: TaxiApp) {
        prefs(context).edit().putString(KEY_SELECTED_TAXI_APP, selected.name).apply()
    }
}

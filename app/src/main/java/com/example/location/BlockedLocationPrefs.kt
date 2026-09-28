package com.example.location

import android.content.Context

// Storage helpers for the "Blocked Locations" feature. Reuses the app's single existing
// SharedPreferences database (taxi_clicker_prefs) — there is deliberately no second preferences
// store. Blocked locations persist across app, service, and phone restarts (SharedPreferences are
// durable and written synchronously on change).
//
// Stored as a Set<String> of the user-entered names. The UI and the scanning service both read
// through this helper so a change made anywhere is picked up on the next order scan.
object BlockedLocationPrefs {

    private const val PREFS_NAME = "taxi_clicker_prefs"

    // Exact preference key used to persist the blocked-location set.
    const val KEY_BLOCKED_LOCATIONS = "blocked_locations"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // Returns an immutable snapshot of the saved blocked locations. Never returns the live
    // internal Set that SharedPreferences hands out, so callers cannot accidentally mutate storage.
    fun load(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_BLOCKED_LOCATIONS, emptySet())?.toSet() ?: emptySet()

    // Stores a new immutable set. Always writes a fresh copy so the caller's set can even be
    // reused/mutated afterward without corrupting storage.
    fun save(context: Context, locations: Set<String>) {
        prefs(context).edit().putStringSet(KEY_BLOCKED_LOCATIONS, locations.toSet()).apply()
    }
}

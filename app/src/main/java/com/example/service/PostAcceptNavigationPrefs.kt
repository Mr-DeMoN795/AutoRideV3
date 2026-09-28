package com.example.service

import android.content.Context

/** User preference for automatic provider navigation after a confirmed Accept. */
object PostAcceptNavigationPrefs {
    private const val PREFS_NAME = "taxi_clicker_prefs"

    const val KEY_ENABLED = "post_accept_navigation_enabled"
    const val DEFAULT_ENABLED = true

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Defaults ON to preserve the behavior users had before this setting existed. */
    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, DEFAULT_ENABLED)

    fun write(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }
}

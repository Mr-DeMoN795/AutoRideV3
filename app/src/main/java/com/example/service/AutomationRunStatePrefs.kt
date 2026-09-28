package com.example.service

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists the user's RUN INTENT for automation, independent of the runtime `isClicking` flag.
 *
 * `desiredRunning` is the USER'S DESIRE that automation keeps running. It is written ONLY by
 * explicit user actions (Run App / Stop App / bubble close) and survives process/service
 * recreation, so a recreated AccessibilityService can restore scanning automatically.
 *
 * It is deliberately NOT the same as the runtime `isClicking` flag, which reflects CURRENT runtime
 * state and is cleared by any lifecycle cleanup (stopClicker, onDestroy, process death).
 *
 * Key: `desired_running`  (default: false)
 *
 * Write policy:
 *  - true  : explicit user RUN when all start gates pass
 *  - false : explicit user STOP only (ACTION_STOP_OVERLAY or bubble close control)
 *
 * NEVER cleared by onDestroy, stopClicker, ACTION_RELOAD_CONFIG, removeOverlay,
 * serviceScope cancellation, or any process-death cleanup.
 */
object AutomationRunStatePrefs {
    const val KEY_DESIRED_RUNNING = "desired_running"
    const val PREFS_NAME = "taxi_clicker_prefs"

    fun get(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isDesiredRunning(context: Context): Boolean =
        get(context).getBoolean(KEY_DESIRED_RUNNING, false)

    fun setDesiredRunning(context: Context, desired: Boolean) {
        // commit() instead of apply(): when desired=false this is an explicit user STOP whose
        // entire point is that the process may die right after (bubble close, kill-switch lockout,
        // lock screen). A synchronous write closes the window where an async apply() could be lost
        // before the flush, which would resurrect automation on the next cold start. This is off
        // the hot path (lifecycle events only), so the blocking write is acceptable.
        get(context).edit().putBoolean(KEY_DESIRED_RUNNING, desired).commit()
    }
}
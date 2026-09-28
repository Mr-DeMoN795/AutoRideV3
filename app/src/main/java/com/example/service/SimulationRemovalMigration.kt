package com.example.service

import android.content.Context
import android.util.Log

/**
 * Idempotent, strictly local runtime cleanup that scrubs all old
 * simulated/fake-account state from local storage after an APK update.
 *
 * Old versions could persist:
 *  - is_logged_in_simulated = true   (simulated login marker)
 *  - simulated_user_uid = "sim_..." (fabricated UID)
 *  - user_phone = "simulated_user" / other placeholder strings
 *  - user_email / linked_account_email / connected_account_email = markers
 *
 * This scrub is deliberately narrow: it removes ONLY the simulation-produced
 * keys and invalid/placeholder phone/account values. Language, country, scanner
 * conditions, price/time/location settings, real identity, device ownership
 * and subscription state are never touched.
 */
object SimulationRemovalMigration {
    private const val TAG = "SimulationMigration"
    private const val VERSION_KEY = "simulation_cleanup_v1_done"

    private val IDENTITY_MARKERS = listOf(
        "simulated_user",
        "simulated",
        "simulate",
        "simulation",
        "test_user",
        "dummy_account",
        "mock_account"
    )

    fun cleanup(context: Context) {
        val files = listOf("taxi_clicker_prefs", "device_session_prefs")
        for (file in files) {
            val prefs = context.getSharedPreferences(file, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            var anyChange = false

            // Always remove the core simulated-account state.
            if (prefs.contains("is_logged_in_simulated")) { editor.remove("is_logged_in_simulated"); anyChange = true }
            if (prefs.contains("simulated_user_uid")) { editor.remove("simulated_user_uid"); anyChange = true }

            // Scrub invalid/placeholder phones. Only remove; never create or rewrite.
            val phone = prefs.getString("user_phone", null)
            if (phone != null && PhoneHelper.normalizeSupportedPhone(phone) == null) {
                Log.d(TAG, "cleanup: removing placeholder phone from $file")
                editor.remove("user_phone")
                anyChange = true
            }

            // Scrub marker-valued identity keys.
            anyChange = scrubIdentity(editor, "user_email", prefs.getString("user_email", null)) || anyChange
            anyChange = scrubIdentity(editor, "linked_account_email", prefs.getString("linked_account_email", null)) || anyChange
            anyChange = scrubIdentity(editor, "connected_account_email", prefs.getString("connected_account_email", null)) || anyChange

            if (anyChange) editor.apply()
        }

        // Record completion. This flag is purely informational — the operation
        // is idempotent by construction so a serialized rerun is always safe.
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean(VERSION_KEY, true).apply()
    }

    fun hasCleanupCompleted(context: Context): Boolean =
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .getBoolean(VERSION_KEY, false)

    private fun scrubIdentity(editor: android.content.SharedPreferences.Editor, key: String, value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val lower = value.trim().lowercase()
        if (IDENTITY_MARKERS.any { lower.contains(it) }) {
            Log.d(TAG, "cleanup: scrubbing marker identity key=$key")
            editor.remove(key)
            return true
        }
        return false
    }
}
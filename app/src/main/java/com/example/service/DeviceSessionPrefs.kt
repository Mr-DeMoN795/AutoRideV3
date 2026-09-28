package com.example.service

import android.content.Context
import android.content.SharedPreferences

/** Routes identity state to non-backed-up storage; legacy identity is never imported. */
object DeviceSessionPrefs {
    // "is_logged_in_simulated" / "simulated_user_uid" are DEFUNCT simulated-login
    // keys. They are intentionally kept in securityKeys so routed reads stay
    // isolated to secure storage and reconcile() keeps scrubbing them from the
    // legacy backup file. Nothing reads or writes them in app logic; the runtime
    // scrub in SimulationRemovalMigration removes them from both files.
    val securityKeys = setOf("device_has_account_created", "is_logged_in", "is_logged_in_simulated",
        "linked_account_email", "connected_account_email", "user_phone", "user_email", "simulated_user_uid",
        "subscription_verification_status", "subscription_verified_uid", "subscription_expiry_field",
        "is_subscribed", "is_account_active", "subscription_expires_at_ms", "trial_remaining_days",
        "max_known_time")

    fun get(context: Context): SharedPreferences = Routed(
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE),
        context.getSharedPreferences("device_session_prefs", Context.MODE_PRIVATE))

    fun reconcile(context: Context, result: DeviceEligibility) {
        if (result == DeviceEligibility.UNKNOWN) return
        get(context).edit()
            .putBoolean("device_has_account_created", result == DeviceEligibility.CONFIRMED_USED).apply()
        // Retire old backup identity only after successful verification; never copy it.
        val legacy = context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE).edit()
        securityKeys.forEach { legacy.remove(it) }
        legacy.apply()
    }

    private class Routed(val ordinary: SharedPreferences, val secure: SharedPreferences) : SharedPreferences {
        private fun source(key: String?) = if (key in securityKeys) secure else ordinary
        override fun contains(key: String?) = source(key).contains(key)
        override fun getAll(): MutableMap<String, *> = (ordinary.all.filterKeys { it !in securityKeys } + secure.all).toMutableMap()
        override fun getString(key: String?, defValue: String?) = source(key).getString(key, defValue)
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = source(key).getStringSet(key, defValues)
        override fun getInt(key: String?, defValue: Int) = source(key).getInt(key, defValue)
        override fun getLong(key: String?, defValue: Long) = source(key).getLong(key, defValue)
        override fun getFloat(key: String?, defValue: Float) = source(key).getFloat(key, defValue)
        override fun getBoolean(key: String?, defValue: Boolean) = source(key).getBoolean(key, defValue)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            ordinary.registerOnSharedPreferenceChangeListener(listener)
            secure.registerOnSharedPreferenceChangeListener(listener)
        }
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
            ordinary.unregisterOnSharedPreferenceChangeListener(listener)
            secure.unregisterOnSharedPreferenceChangeListener(listener)
        }
        // Both delegates are completed together by this editor's apply()/commit().
        @android.annotation.SuppressLint("CommitPrefEdits")
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            val normal = ordinary.edit()
            val identity = secure.edit()
            fun target(key: String?): SharedPreferences.Editor {
                if (key in securityKeys) { normal.remove(key); return identity }
                return normal
            }
            override fun putString(key: String?, value: String?) = apply { target(key).putString(key, value) }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { target(key).putStringSet(key, values) }
            override fun putInt(key: String?, value: Int) = apply { target(key).putInt(key, value) }
            override fun putLong(key: String?, value: Long) = apply { target(key).putLong(key, value) }
            override fun putFloat(key: String?, value: Float) = apply { target(key).putFloat(key, value) }
            override fun putBoolean(key: String?, value: Boolean) = apply { target(key).putBoolean(key, value) }
            override fun remove(key: String?) = apply { target(key).remove(key) }
            override fun clear() = apply { normal.clear(); identity.clear() }
            override fun commit(): Boolean { val first = identity.commit(); return normal.commit() && first }
            override fun apply() { identity.apply(); normal.apply() }
        }
    }
}

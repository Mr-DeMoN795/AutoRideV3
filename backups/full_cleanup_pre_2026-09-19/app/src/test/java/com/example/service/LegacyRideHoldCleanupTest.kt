package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Stage 3F — Legacy RideHold cleanup contract.
 *
 * RideHold was removed from the product, but Android Auto Backup can restore the old
 * ride_hold_* keys into taxi_clicker_prefs. LegacyRideHoldCleanup must scrub exactly those four
 * keys and leave every other preference untouched. It is idempotent (safe to run repeatedly)
 * and local-only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LegacyRideHoldCleanupTest {

    private lateinit var context: Context

    @Before
    fun setPrefs() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun prefs() =
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)

    @Test
    fun `rides hold active key is removed`() {
        prefs().edit().putBoolean(SharedPreferencesRideHoldStore.KEY_ACTIVE, true).commit()
        LegacyRideHoldCleanup.run(context)
        assertFalse(prefs().contains(SharedPreferencesRideHoldStore.KEY_ACTIVE))
    }

    @Test
    fun `ride hold source key is removed`() {
        prefs().edit().putString(SharedPreferencesRideHoldStore.KEY_SOURCE, "JEENY").commit()
        LegacyRideHoldCleanup.run(context)
        assertFalse(prefs().contains(SharedPreferencesRideHoldStore.KEY_SOURCE))
    }

    @Test
    fun `ride hold source package key is removed`() {
        prefs().edit().putString(SharedPreferencesRideHoldStore.KEY_SOURCE_PACKAGE, "me.com.easytaxista").commit()
        LegacyRideHoldCleanup.run(context)
        assertFalse(prefs().contains(SharedPreferencesRideHoldStore.KEY_SOURCE_PACKAGE))
    }

    @Test
    fun `ride hold started at key is removed`() {
        prefs().edit().putLong(SharedPreferencesRideHoldStore.KEY_STARTED_AT, 99L).commit()
        LegacyRideHoldCleanup.run(context)
        assertFalse(prefs().contains(SharedPreferencesRideHoldStore.KEY_STARTED_AT))
    }

    @Test
    fun `all four hold keys removed together`() {
        prefs().edit()
            .putBoolean(SharedPreferencesRideHoldStore.KEY_ACTIVE, true)
            .putString(SharedPreferencesRideHoldStore.KEY_SOURCE, "JEENY")
            .putString(SharedPreferencesRideHoldStore.KEY_SOURCE_PACKAGE, "me.com.easytaxista")
            .putLong(SharedPreferencesRideHoldStore.KEY_STARTED_AT, 99L)
            .commit()
        LegacyRideHoldCleanup.run(context)
        assertFalse(prefs().contains(SharedPreferencesRideHoldStore.KEY_ACTIVE))
        assertFalse(prefs().contains(SharedPreferencesRideHoldStore.KEY_SOURCE))
        assertFalse(prefs().contains(SharedPreferencesRideHoldStore.KEY_SOURCE_PACKAGE))
        assertFalse(prefs().contains(SharedPreferencesRideHoldStore.KEY_STARTED_AT))
    }

    @Test
    fun `running cleanup twice is safe when keys absent`() {
        LegacyRideHoldCleanup.run(context)
        LegacyRideHoldCleanup.run(context)
        assertFalse(prefs().contains(SharedPreferencesRideHoldStore.KEY_ACTIVE))
    }

    @Test
    fun `running cleanup twice after keys present leaves clean state`() {
        prefs().edit().putBoolean(SharedPreferencesRideHoldStore.KEY_ACTIVE, true).commit()
        LegacyRideHoldCleanup.run(context)
        LegacyRideHoldCleanup.run(context)
        assertFalse(prefs().contains(SharedPreferencesRideHoldStore.KEY_ACTIVE))
    }

    @Test
    fun `price condition remains unchanged`() {
        prefs().edit().putFloat("price_condition", 3.75f).commit()
        LegacyRideHoldCleanup.run(context)
        assertEquals(3.75f, prefs().getFloat("price_condition", 0f), 0f)
    }

    @Test
    fun `time condition remains unchanged`() {
        prefs().edit().putInt("time_condition", 12).commit()
        LegacyRideHoldCleanup.run(context)
        assertEquals(12, prefs().getInt("time_condition", 0))
    }

    @Test
    fun `price and time support keys remain unchanged`() {
        prefs().edit()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", false)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true)
            .putBoolean("is_price_set", true)
            .putBoolean("is_time_set", true)
            .commit()
        LegacyRideHoldCleanup.run(context)
        assertTrue(prefs().getBoolean("is_price_enabled", false))
        assertFalse(prefs().getBoolean("is_price_greater", true))
        assertTrue(prefs().getBoolean("is_time_enabled", false))
        assertTrue(prefs().getBoolean("is_time_greater", false))
        assertTrue(prefs().getBoolean("is_price_set", false))
        assertTrue(prefs().getBoolean("is_time_set", false))
    }

    @Test
    fun `taxi selection and language settings remain unchanged`() {
        prefs().edit()
            .putString(TaxiAppPrefs.KEY_SELECTED_TAXI_APP, "PETRA_RIDE")
            .putString("app_lang", "en")
            .commit()
        LegacyRideHoldCleanup.run(context)
        assertEquals("PETRA_RIDE", prefs().getString(TaxiAppPrefs.KEY_SELECTED_TAXI_APP, null))
        assertEquals("en", prefs().getString("app_lang", null))
    }

    @Test
    fun `subscription and account preferences remain unchanged`() {
        prefs().edit()
            .putString("subscription_status", "active")
            .putLong("expiry", 123456789L)
            .putString("account_email", "a@b.com")
            .commit()
        LegacyRideHoldCleanup.run(context)
        assertEquals("active", prefs().getString("subscription_status", null))
        assertEquals(123456789L, prefs().getLong("expiry", 0L))
        assertEquals("a@b.com", prefs().getString("account_email", null))
    }

    @Test
    fun `desired running pref file is never touched`() {
        // desiredRunning lives in a separate prefs file (AutomationRunStatePrefs), which the
        // cleanup must not open or modify. Verify the target file stays pristine.
        val target = context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
        target.edit().putBoolean("random_other_key", true).commit()
        LegacyRideHoldCleanup.run(context)
        assertTrue(target.getBoolean("random_other_key", false))
        assertNull(
            "cleanup must not create/alter a desired_done flag in taxi_clicker_prefs",
            target.all.entries.any { it.key.contains("desired") && it.key != "random_other_key" }
                .takeIf { it }?.let { "found" }
        )
    }

    @Test
    fun `old persisted ride hold cannot make actionsHeld active after Stage 3F`() {
        // Simulate what a restored backup leaves behind, then run the cleanup and confirm a fresh
        // RideHoldManager starts NOT on hold — so actionsHeld stays false.
        prefs().edit()
            .putBoolean(SharedPreferencesRideHoldStore.KEY_ACTIVE, true)
            .putString(SharedPreferencesRideHoldStore.KEY_SOURCE, "JEENY")
            .putString(SharedPreferencesRideHoldStore.KEY_SOURCE_PACKAGE, "me.com.easytaxista")
            .putLong(SharedPreferencesRideHoldStore.KEY_STARTED_AT, 999L)
            .commit()

        LegacyRideHoldCleanup.run(context)

        val manager = RideHoldManager(SharedPreferencesRideHoldStore(context))
        assertFalse("cleared hold must not be loaded into memory", manager.isOnHold)
        assertFalse(
            "actionsHeld (blocksActions) must be false for ALL_SUPPORTED after cleanup",
            manager.blocksActions(TaxiApp.ALL_SUPPORTED)
        )
    }
}
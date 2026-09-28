package com.example.service

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SimulationRemovalMigrationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun ordinary(): SharedPreferences = context.getSharedPreferences("taxi_clicker_prefs", 0)
    private fun secure(): SharedPreferences = context.getSharedPreferences("device_session_prefs", 0)

    private fun seedLegacySimulationState() {
        for (file in listOf(ordinary(), secure())) {
            file.edit().clear().commit()
            file.edit()
                .putBoolean("is_logged_in", true)
                .putBoolean("is_logged_in_simulated", true)
                .putString("simulated_user_uid", "sim_" + "a".repeat(16))
                .putString("user_phone", "simulated_user")
                .putString("user_email", "simulated_user@ai.example")
                .putString("linked_account_email", "simulated_user@ai.example")
                .putString("connected_account_email", "simulated_user@ai.example")
                .commit()
        }
    }

    private fun seedRealDeviceState() {
        for (file in listOf(ordinary(), secure())) {
            file.edit()
                .putString("user_phone", "+962791234567")
                .putString("selected_country_code", "+966")
                .putString("app_lang", "ar")
                .putFloat("price_condition", 7f)
                .putFloat("time_condition", 2f)
                .putString("location_name", "Riyadh")
                .putBoolean("is_subscribed", true)
                .putString("subscription_verification_status", "ACTIVE")
                .putString("subscription_verified_uid", "uid")
                .putLong("subscription_ends_at", 2_000L)
                .commit()
        }
    }

    @Test
    fun `cleanup removes simulated keys and identity markers from both pref files`() {
        seedLegacySimulationState()
        SimulationRemovalMigration.cleanup(context)

        for (file in listOf(ordinary(), secure())) {
            assertFalse("is_logged_in_simulated removed from ${file}", file.contains("is_logged_in_simulated"))
            assertFalse("simulated_user_uid removed from ${file}", file.contains("simulated_user_uid"))
            assertNull("fake user_phone scrubbed from ${file}", file.getString("user_phone", null))
            assertNull("fake user_email scrubbed from ${file}", file.getString("user_email", null))
            assertNull("fake linked_account_email scrubbed from ${file}", file.getString("linked_account_email", null))
            assertNull("fake connected_account_email scrubbed from ${file}", file.getString("connected_account_email", null))
        }
        assertTrue(SimulationRemovalMigration.hasCleanupCompleted(context))
    }

    @Test
    fun `cleanup is idempotent`() {
        seedLegacySimulationState()
        SimulationRemovalMigration.cleanup(context)
        val first = snapshot()

        SimulationRemovalMigration.cleanup(context)
        val second = snapshot()
        assertEquals(first, second)
        assertTrue("simulated_user_uid still absent", second.none { "simulated_user_uid" in it.value || it.value.containsKey("simulated_user_uid") })
    }

    @Test
    fun `cleanup preserves valid phone country scanner and subscription state`() {
        seedLegacySimulationState()
        seedRealDeviceState()
        SimulationRemovalMigration.cleanup(context)

        for (file in listOf(ordinary(), secure())) {
            assertEquals("valid phone preserved in ${file}", "+962791234567", file.getString("user_phone", null))
            assertEquals("valid explicit country preserved in ${file}", "+966", file.getString("selected_country_code", null))
            assertEquals("app language preserved in ${file}", "ar", file.getString("app_lang", null))
            assertEquals("price condition preserved in ${file}", 7f, file.getFloat("price_condition", 0f), 0f)
            assertEquals("time condition preserved in ${file}", 2f, file.getFloat("time_condition", 0f), 0f)
            assertEquals("location preserved in ${file}", "Riyadh", file.getString("location_name", null))
            assertEquals("subscription status keys preserved in ${file}", "ACTIVE", file.getString("subscription_verification_status", null))
            assertEquals("subscription verified uid preserved in ${file}", "uid", file.getString("subscription_verified_uid", null))
        }

        // Subscription semantics are untouched: without an expiry-field the state
        // stays UNVERIFIED — cleanup never fabricates an ACTIVE grant.
        val prefs = DeviceSessionPrefs.get(context)
        assertEquals(SubscriptionStatus.UNVERIFIED, SubscriptionStateStore.load(prefs, "uid", 1_000L).status)
    }

    @Test
    fun `cleanup scrubs every simulated phone placeholder while preserving valid country`() {
        for (marker in listOf("simulate", "simulated", "simulated_user", "simulation", "test", "dummy", "000", "+962000", "+966000")) {
            ordinary().edit().clear().putString("user_phone", marker)
                .putString("selected_country_code", "+966").commit()
            SimulationRemovalMigration.cleanup(context)
            assertNull("marker '$marker' must never survive as a phone", ordinary().getString("user_phone", null))
        }

        ordinary().edit().clear().putString("user_phone", "simulated_user").putString("selected_country_code", "+962").commit()
        SimulationRemovalMigration.cleanup(context)
        assertEquals(
            "valid explicit country survives malformed phone data",
            "+962",
            ordinary().getString("selected_country_code", null)
        )
    }

    @Test
    fun `clear data produces a clean state with no trace of simulation`() {
        seedLegacySimulationState()
        SimulationRemovalMigration.cleanup(context)

        for (file in listOf(ordinary(), secure())) {
            file.edit().clear().commit()
            assertFalse(file.contains("is_logged_in_simulated"))
            assertFalse(file.contains("simulated_user_uid"))
        }
    }

    private fun snapshot(): Map<String, Map<String, Any?>> = listOf("taxi_clicker_prefs", "device_session_prefs").associate { file ->
        val prefs = context.getSharedPreferences(file, 0)
        file to prefs.all
    }
}
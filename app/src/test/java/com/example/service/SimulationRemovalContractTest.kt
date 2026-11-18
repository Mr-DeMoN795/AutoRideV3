package com.example.service

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.service.DeviceCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Post-removal contract: the simulated/fake real-user system is gone and can
 * NEVER establish a real login, UID, phone, country, subscription, or device
 * ownership. This test locks the three independent layers:
 *  - runtime behavior (non-authenticated attempts fail closed),
 *  - disk state (old simulated prefs are cleaned, never honored),
 *  - source-of-truth (the simulation wiring no longer exists in production).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SimulationRemovalContractTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun prefs(): SharedPreferences = DeviceSessionPrefs.get(context)
    private fun ordinary(): SharedPreferences = context.getSharedPreferences("taxi_clicker_prefs", 0)

    @Test
    fun `simulating a login cannot establish a real login`() {
        prefs().edit().clear().putBoolean("is_logged_in", true).commit()
        FirebaseManager.setLoggedIn(context, "simulated_user")
        assertFalse(FirebaseManager.isLoggedIn(context))
    }

    @Test
    fun `simulated uid can never become a real uid`() {
        prefs().edit().clear().commit()
        FirebaseManager.setLoggedIn(context, "simulated_user")
        assertFalse(prefs().contains("simulated_user_uid"))
        assertNull(FirebaseManager.currentFirestoreUid())
        assertFalse(DeviceCheck.getPersistentDeviceId(context).startsWith("sim_"))
    }

    @Test
    fun `simulated phone can never become a real phone`() {
        prefs().edit().clear().putString("user_phone", "simulated_user").commit()
        FirebaseManager.setLoggedIn(context, "simulated_user")
        assertFalse(prefs().contains("user_phone"))
    }

    @Test
    fun `simulated state can never determine country`() {
        ordinary().edit().clear().putString("selected_country_code", "+966").commit()
        FirebaseManager.setLoggedIn(context, "simulated_user")
        assertEquals(
            "valid explicit country is not overwritten by simulated login",
            "+966",
            prefs().getString("selected_country_code", null)
        )
    }

    @Test
    fun `simulated state can never grant subscription`() {
        prefs().edit().clear().putBoolean("is_logged_in", true).commit()
        FirebaseManager.setLoggedIn(context, "simulated_user")
        assertFalse(prefs().getBoolean("is_subscribed", false))
        assertEquals(
            SubscriptionStatus.UNVERIFIED,
            SubscriptionStateStore.load(prefs(), "sim_x", 1_000L).status
        )
        assertNull(prefs().getString("subscription_verification_status", null))
    }

    @Test
    fun `simulated state can never grant device ownership`() {
        prefs().edit().clear().putBoolean("device_has_account_created", true).commit()
        FirebaseManager.setLoggedIn(context, "simulated_user")
        assertFalse(FirebaseManager.isLoggedIn(context))
    }

    @Test
    fun `old simulated prefs on disk are ignored and then cleaned`() {
        ordinary().edit().clear()
            .putBoolean("is_logged_in", true)
            .putBoolean("is_logged_in_simulated", true)
            .putString("simulated_user_uid", "sim_" + "b".repeat(16))
            .commit()
        assertFalse("is_logged_in_simulated is not routed/trusted", prefs().contains("is_logged_in_simulated"))
        assertFalse(FirebaseManager.isLoggedIn(context))

        SimulationRemovalMigration.cleanup(context)
        assertFalse(ordinary().contains("is_logged_in_simulated"))
        assertFalse(ordinary().contains("simulated_user_uid"))
    }

    @Test
    fun `app-update migration can never resurrect simulation`() {
        SimulationRemovalMigration.cleanup(context)
        ordinary().edit()
            .putBoolean("is_logged_in_simulated", true)
            .putString("simulated_user_uid", "sim_" + "c".repeat(16))
            .putString("user_phone", "dummy")
            .commit()
        SimulationRemovalMigration.cleanup(context)
        assertFalse(ordinary().contains("is_logged_in_simulated"))
        assertFalse(ordinary().contains("simulated_user_uid"))
        assertNull(ordinary().getString("user_phone", null))
        assertFalse("newly-written simulated marker is never honored", prefs().contains("is_logged_in_simulated"))
        assertFalse(FirebaseManager.isLoggedIn(context))
    }

    @Test
    fun `real account login flow remains functional`() {
        FirebaseManager.setLoggedIn(context, "0791234567")
        assertEquals("+962791234567", prefs().getString("user_phone", null))
        assertEquals("+962", prefs().getString("selected_country_code", null))
        assertTrue(prefs().getBoolean("is_logged_in", true))

        val firebaseManager = readModuleFile("src/main/java/com/example/service/FirebaseManager.kt")
        assertTrue(firebaseManager.contains("signInWithEmailAndPassword"))
        assertTrue(firebaseManager.contains("createUserWithEmailAndPassword"))
    }

    @Test
    fun `no simulated login wiring remains in production source`() {
        val firebaseManager = readModuleFile("src/main/java/com/example/service/FirebaseManager.kt")
        val errorMapper = readModuleFile("src/main/java/com/example/service/LoginErrorMapper.kt")
        val deviceManager = readModuleFile("src/main/java/com/example/service/DeviceManager.kt")
        val deviceSecurity = readModuleFile("src/main/java/com/example/service/DeviceSecurity.kt")

        for (token in listOf("is_logged_in_simulated", "SimulateConfigFallback", "\"simulated_user\"")) {
            assertFalse("FirebaseManager still contains $token", firebaseManager.contains(token))
        }
        for (token in listOf("shouldUseSimulatedConfigFallback", "isConfigurationError")) {
            assertFalse("LoginErrorMapper still contains $token", errorMapper.contains(token))
        }
        assertFalse("DeviceManager still contains getOrCreateSimulatedUid", deviceManager.contains("getOrCreateSimulatedUid"))
        assertFalse("DeviceSecurity still contains mayPersistOwnership", deviceSecurity.contains("mayPersistOwnership"))
    }

    private fun readModuleFile(relativePath: String): String {
        for (candidate in listOf(relativePath, "app/$relativePath", "../app/$relativePath")) {
            val file = File(System.getProperty("user.dir"), candidate)
            if (file.exists()) return file.readText()
        }
        error("Could not locate $relativePath")
    }
}
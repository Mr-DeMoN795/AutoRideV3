package com.example.service

import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Guarantees the persistent device-ID algorithm keeps resolving to the SAME id
 * after the user clears the app's local storage ("Clear Storage").
 *
 * Cleared storage must NOT give the device a fresh identity: the one-account-
 * per-device binding is keyed on this id, so it must be independent of any
 * app-local (SharedPreferences) state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceCheckDeviceIdStabilityTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `persistent device id is deterministic across calls`() {
        val ctx = context()
        val id1 = DeviceCheck.getPersistentDeviceId(ctx)
        val id2 = DeviceCheck.getPersistentDeviceId(ctx)
        assertEquals("Device ID must be stable across calls", id1, id2)
        assertTrue("Device ID must not be blank", id1.isNotBlank())
    }

    @Test
    fun `clear-storage wipe does not change the persistent device id`() {
        val ctx = context()
        val before = DeviceCheck.getPersistentDeviceId(ctx)

        // Simulate "Clear Storage": wipe every prefs file the app uses.
        ctx.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("device_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        // Even if a stale/poisoned cached device id were stored locally, the
        // persistent id must ignore app-local storage entirely.
        ctx.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("unique_device_id", "stale-simulated-cached-id") // DeviceManager legacy key
            .putString("persistent_device_id", "stale-simulated-cached-id") // hypothetical cached key
            .commit()

        val after = DeviceCheck.getPersistentDeviceId(ctx)

        assertEquals("Clearing storage must NOT change the persistent device ID", before, after)
        assertNotEquals("Device ID must not be sourced from stale local storage", "stale-simulated-cached-id", after)
    }

    @Test
    fun `persistent device id derives from the hardware android id`() {
        val ctx = context()
        val baseline = DeviceCheck.getPersistentDeviceId(ctx)

        val original = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID)
        try {
            Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ANDROID_ID, "different-hardware-id-123456")
            val changed = DeviceCheck.getPersistentDeviceId(ctx)
            assertNotEquals("A different hardware identity must yield a different device ID", baseline, changed)
        } finally {
            // Restore the shadow value so other tests are not affected.
            Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ANDROID_ID, original ?: "9774d56d682e549c")
        }
    }
}
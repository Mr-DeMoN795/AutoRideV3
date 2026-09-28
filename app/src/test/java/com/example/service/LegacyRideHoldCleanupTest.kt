package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LegacyRideHoldCleanupTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun prefs() =
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)

    @Test
    fun `all obsolete RideHold keys are removed`() {
        prefs().edit()
            .putBoolean(LegacyRideHoldCleanup.KEY_ACTIVE, true)
            .putString(LegacyRideHoldCleanup.KEY_SOURCE, "JEENY")
            .putString(LegacyRideHoldCleanup.KEY_SOURCE_PACKAGE, TaxiApp.JEENY.canonicalPackage)
            .putLong(LegacyRideHoldCleanup.KEY_STARTED_AT, 99L)
            .commit()

        LegacyRideHoldCleanup.run(context)

        assertFalse(prefs().contains(LegacyRideHoldCleanup.KEY_ACTIVE))
        assertFalse(prefs().contains(LegacyRideHoldCleanup.KEY_SOURCE))
        assertFalse(prefs().contains(LegacyRideHoldCleanup.KEY_SOURCE_PACKAGE))
        assertFalse(prefs().contains(LegacyRideHoldCleanup.KEY_STARTED_AT))
    }

    @Test
    fun `cleanup is idempotent`() {
        LegacyRideHoldCleanup.run(context)
        LegacyRideHoldCleanup.run(context)
        assertFalse(prefs().contains(LegacyRideHoldCleanup.KEY_ACTIVE))
    }

    @Test
    fun `active order settings survive cleanup`() {
        prefs().edit()
            .putFloat("price_condition", 3.75f)
            .putInt("time_condition", 12)
            .putBoolean("is_price_enabled", true)
            .putString(TaxiAppPrefs.KEY_SELECTED_TAXI_APP, TaxiApp.PETRA_RIDE.name)
            .putString("app_lang", "en")
            .commit()

        LegacyRideHoldCleanup.run(context)

        assertEquals(3.75f, prefs().getFloat("price_condition", 0f), 0f)
        assertEquals(12, prefs().getInt("time_condition", 0))
        assertTrue(prefs().getBoolean("is_price_enabled", false))
        assertEquals(TaxiApp.PETRA_RIDE.name, prefs().getString(TaxiAppPrefs.KEY_SELECTED_TAXI_APP, null))
        assertEquals("en", prefs().getString("app_lang", null))
    }
}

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

// Persistence tests for the ALL_SUPPORTED active-order pause SharedPreferences store. Confirms the
// pause survives a fresh store instance (process/service restart), the fail-closed load for
// corrupted data, and that it exclusively owns its own all_supported_pause_* keys (it must never
// write or read the legacy ride_hold_* state).
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AllSupportedPauseStoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(AutomationRunStatePrefs.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `empty prefs load as inactive`() {
        val state = SharedPreferencesAllSupportedPauseStore(context).load()
        assertFalse(state.isActive)
        assertNull(state.sourceTaxi)
    }

    @Test
    fun `save then fresh store instance restores the pause after restarts`() {
        SharedPreferencesAllSupportedPauseStore(context)
            .save(AllSupportedPauseState(isActive = true, sourceTaxi = TaxiApp.JEENY))
        val restored = SharedPreferencesAllSupportedPauseStore(context).load()
        assertTrue("pause must survive a store re-creation (process/service restart)", restored.isActive)
        assertEquals(TaxiApp.JEENY, restored.sourceTaxi)
    }

    @Test
    fun `persisted providers for both taxi apps restore correctly`() {
        for (source in listOf(TaxiApp.JEENY, TaxiApp.PETRA_RIDE)) {
            SharedPreferencesAllSupportedPauseStore(context)
                .save(AllSupportedPauseState(isActive = true, sourceTaxi = source))
            assertEquals(source, SharedPreferencesAllSupportedPauseStore(context).load().sourceTaxi)
        }
    }

    @Test
    fun `corrupt or unknown persisted provider loads fail-closed inactive`() {
        val prefs = context.getSharedPreferences(AutomationRunStatePrefs.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(SharedPreferencesAllSupportedPauseStore.KEY_ACTIVE, true)
            .putString(SharedPreferencesAllSupportedPauseStore.KEY_SOURCE, "NOT_A_TAXI")
            .commit()
        val loaded = SharedPreferencesAllSupportedPauseStore(context).load()
        assertFalse("unknown provider must not revive a pause", loaded.isActive)
        assertNull(loaded.sourceTaxi)
    }

    @Test
    fun `persisted ALL_SUPPORTED provider loads fail-closed inactive`() {
        val prefs = context.getSharedPreferences(AutomationRunStatePrefs.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(SharedPreferencesAllSupportedPauseStore.KEY_ACTIVE, true)
            .putString(SharedPreferencesAllSupportedPauseStore.KEY_SOURCE, TaxiApp.ALL_SUPPORTED.name)
            .commit()
        val loaded = SharedPreferencesAllSupportedPauseStore(context).load()
        assertFalse("ALL_SUPPORTED is a selection mode, never a pause provider", loaded.isActive)
    }

    @Test
    fun `clear removes both pause keys entirely`() {
        val store = SharedPreferencesAllSupportedPauseStore(context)
        store.save(AllSupportedPauseState(isActive = true, sourceTaxi = TaxiApp.PETRA_RIDE))
        store.clear()
        assertFalse("keys must be removed after clear", store.hasStoredState())
        assertFalse(SharedPreferencesAllSupportedPauseStore(context).load().isActive)
    }

    @Test
    fun `store owns only its own keys and never the legacy ride_hold keys`() {
        SharedPreferencesAllSupportedPauseStore(context)
            .save(AllSupportedPauseState(isActive = true, sourceTaxi = TaxiApp.JEENY))
        val prefs = context.getSharedPreferences(AutomationRunStatePrefs.PREFS_NAME, Context.MODE_PRIVATE)
        assertTrue(prefs.contains(SharedPreferencesAllSupportedPauseStore.KEY_ACTIVE))
        assertTrue(prefs.contains(SharedPreferencesAllSupportedPauseStore.KEY_SOURCE))
        assertFalse("the pause must not reuse LegacyRideHold keys", prefs.contains("ride_hold_active"))
        assertFalse("the pause must not reuse LegacyRideHold keys", prefs.contains("ride_hold_source"))
    }
}
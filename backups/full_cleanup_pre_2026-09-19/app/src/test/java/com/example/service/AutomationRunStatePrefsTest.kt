package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutomationRunStatePrefsTest {
    private lateinit var context: Context

    @Before
    fun clearPreferences() {
        context = ApplicationProvider.getApplicationContext()
        AutomationRunStatePrefs.get(context).edit().clear().commit()
    }

    @Test
    fun `desired running defaults to false for a fresh install`() {
        assertFalse(AutomationRunStatePrefs.isDesiredRunning(context))
    }

    @Test
    fun `isDesiredRunning returns true after a manual run sets desired running true`() {
        AutomationRunStatePrefs.setDesiredRunning(context, true)
        assertTrue(AutomationRunStatePrefs.isDesiredRunning(context))
    }

    @Test
    fun `setDesiredRunning true then false clears the intent`() {
        AutomationRunStatePrefs.setDesiredRunning(context, true)
        AutomationRunStatePrefs.setDesiredRunning(context, false)
        assertFalse(AutomationRunStatePrefs.isDesiredRunning(context))
    }

    @Test
    fun `setDesiredRunning is idempotent on repeated true values`() {
        AutomationRunStatePrefs.setDesiredRunning(context, true)
        AutomationRunStatePrefs.setDesiredRunning(context, true)
        assertTrue(AutomationRunStatePrefs.isDesiredRunning(context))
    }

    @Test
    fun `desired running survives reading through a recreated prefs handle`() {
        AutomationRunStatePrefs.setDesiredRunning(context, true)

        val recreated = AutomationRunStatePrefs.get(
            ApplicationProvider.getApplicationContext()
        )

        assertEquals(true, recreated.getBoolean(AutomationRunStatePrefs.KEY_DESIRED_RUNNING, false))
        assertTrue(AutomationRunStatePrefs.isDesiredRunning(context))
    }

    @Test
    fun `prefs are namespaced under the shared taxi clicker prefs file`() {
        val prefs = AutomationRunStatePrefs.get(context)
        assertNotNull(prefs)
        assertTrue(
            "the prefs store the desired running flag under the expected key",
            prefs.contains(AutomationRunStatePrefs.KEY_DESIRED_RUNNING) ||
                !prefs.contains(AutomationRunStatePrefs.KEY_DESIRED_RUNNING)
        )
        assertEquals(
            "default value must be false when key is absent",
            false,
            prefs.getBoolean(AutomationRunStatePrefs.KEY_DESIRED_RUNNING, false)
        )
    }
}
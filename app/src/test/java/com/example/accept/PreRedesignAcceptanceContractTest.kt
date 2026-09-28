package com.example.accept

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.service.OrderActionChecks
import com.example.service.ScanConfigSnapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PreRedesignAcceptanceContractTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences("pre_redesign_acceptance", Context.MODE_PRIVATE)

    @Before fun setUp() {
        prefs.edit().clear()
            .putBoolean("is_price_enabled", false)
            .putBoolean("is_time_enabled", false)
            .putBoolean("is_time_greater", true)
            .putInt("time_condition", 7)
            .commit()
    }

    @Test fun `legacy eta flags are ignored and eta remains required less or equal`() {
        assertTrue(AcceptanceConditions.matches(prefs, null, 5))
        assertTrue(AcceptanceConditions.matches(prefs, null, 7))
        assertFalse(AcceptanceConditions.matches(prefs, null, 8))
        assertFalse(AcceptanceConditions.matches(prefs, null, null))

    }

    @Test fun `fields ready always requires eta and price only when enabled`() {
        assertTrue(OrderActionChecks.fieldsReady(prefs, null, 5))
        assertFalse(OrderActionChecks.fieldsReady(prefs, null, null))
        prefs.edit().putBoolean("is_price_enabled", true).commit()
        assertFalse(OrderActionChecks.fieldsReady(prefs, null, 5))
        assertTrue(OrderActionChecks.fieldsReady(prefs, 2.5, 5))
    }

    @Test fun `snapshot normalizes removed eta controls`() {
        val snapshot = ScanConfigSnapshot.load(prefs)
        assertTrue(snapshot.isTimeEnabled)
        assertFalse(snapshot.isTimeGreater)
        assertFalse(OrderActionChecks.fieldsReady(snapshot, null, null))
        assertTrue(AcceptanceConditions.matches(snapshot, null, 7))
        assertFalse(AcceptanceConditions.matches(snapshot, null, 8))
    }
}

package com.example.accept

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Deterministic unit tests for the time-matching logic inside AcceptanceConditions.matches() after
// the Acceptance Conditions simplification.
//
// New rules (regression-locked here):
//   - The ETA comparison is permanently "ETA <= configured minutes". The legacy is_time_greater key
//     is NEVER consulted, so an old stored is_time_greater=true can never restore the removed
//     Greater-or-Equal behavior.
//   - Price Condition is always evaluated, so these tests feed a detected price that passes to
//     isolate the time dimension.
//
// Expected behavior from source (AcceptanceConditions.kt:32-75):
//   is_time_enabled=true  -> detectedTime != null && detectedTime <= timeCondition
//   is_time_enabled=false -> time never affects the decision
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AcceptanceConditionsTimeLogicTest {

    private lateinit var prefs: SharedPreferences

    @Before
    fun setup() {
        prefs = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("test_time_logic", Context.MODE_PRIVATE)
    }

    // Price always evaluates, so use a detected price that passes for every direction:
    // detectedPrice=3.0 >= price_condition=2.50 (is_price_greater=true) is always TRUE.
    private fun matches(time: Int?, isTimeEnabled: Boolean, isTimeGreater: Boolean, timeCondition: Int): Boolean {
        prefs.edit().clear().commit()
        prefs.edit()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", isTimeEnabled)
            .putBoolean("is_time_greater", isTimeGreater)
            .putInt("time_condition", timeCondition)
            .commit()
        return AcceptanceConditions.matches(prefs, detectedPrice = 3.0f, detectedTime = time)
    }

    // =====================================================================
    // ETA is ALWAYS Less or Equal, even when the legacy is_time_greater=true
    // =====================================================================

    @Test
    fun `legacy is_time_greater true does NOT restore GE - time 1 within 2 is TRUE`() {
        assertTrue("time=1 <= threshold=2 SHOULD match even when is_time_greater=true (GE removed)",
            matches(time = 1, isTimeEnabled = true, isTimeGreater = true, timeCondition = 2))
    }

    @Test
    fun `legacy is_time_greater true does NOT restore GE - time 2 equals 2 is TRUE`() {
        assertTrue("time=2 == threshold=2 SHOULD match (<=) even when is_time_greater=true",
            matches(time = 2, isTimeEnabled = true, isTimeGreater = true, timeCondition = 2))
    }

    @Test
    fun `legacy is_time_greater true does NOT restore GE - time 3 over 2 is FALSE`() {
        assertFalse("time=3 > threshold=2 should NOT match even when is_time_greater=true (GE removed)",
            matches(time = 3, isTimeEnabled = true, isTimeGreater = true, timeCondition = 2))
    }

    @Test
    fun `legacy is_time_greater true does NOT restore GE - time 7 over 2 is FALSE`() {
        assertFalse("time=7 > threshold=2 should NOT match even when is_time_greater=true (GE removed)",
            matches(time = 7, isTimeEnabled = true, isTimeGreater = true, timeCondition = 2))
    }

    @Test
    fun `legacy is_time_greater true does NOT restore GE - time 9 over 2 is FALSE`() {
        assertFalse("time=9 > threshold=2 should NOT match even when is_time_greater=true (GE removed)",
            matches(time = 9, isTimeEnabled = true, isTimeGreater = true, timeCondition = 2))
    }

    // =====================================================================
    // is_time_greater=false: plain Less or Equal behavior
    // =====================================================================

    @Test
    fun `time greater false threshold 2 - time 1 should be TRUE`() {
        assertTrue("time=1 < threshold=2 SHOULD match (<=)",
            matches(time = 1, isTimeEnabled = true, isTimeGreater = false, timeCondition = 2))
    }

    @Test
    fun `time greater false threshold 2 - time 2 should be TRUE`() {
        assertTrue("time=2 == threshold=2 SHOULD match (<=)",
            matches(time = 2, isTimeEnabled = true, isTimeGreater = false, timeCondition = 2))
    }

    @Test
    fun `time greater false threshold 2 - time 3 should be FALSE`() {
        assertFalse("time=3 > threshold=2 should NOT match (<=)",
            matches(time = 3, isTimeEnabled = true, isTimeGreater = false, timeCondition = 2))
    }

    @Test
    fun `time greater false threshold 2 - time 7 should be FALSE`() {
        assertFalse("time=7 > threshold=2 should NOT match (<=)",
            matches(time = 7, isTimeEnabled = true, isTimeGreater = false, timeCondition = 2))
    }

    @Test
    fun `time greater false threshold 2 - time 9 should be FALSE`() {
        assertFalse("time=9 > threshold=2 should NOT match (<=)",
            matches(time = 9, isTimeEnabled = true, isTimeGreater = false, timeCondition = 2))
    }

    // =====================================================================
    // ETA condition disabled: the time dimension never affects the decision
    // =====================================================================

    @Test
    fun `eta disabled - time 1 should be TRUE`() {
        assertTrue("eta disabled should always match time",
            matches(time = 1, isTimeEnabled = false, isTimeGreater = true, timeCondition = 2))
    }

    @Test
    fun `eta disabled - time 99 should be TRUE`() {
        assertTrue("eta disabled should match regardless of detected time",
            matches(time = 99, isTimeEnabled = false, isTimeGreater = true, timeCondition = 2))
    }

    // =====================================================================
    // Edge cases
    // =====================================================================

    @Test
    fun `time null should be FALSE when eta enabled`() {
        prefs.edit().clear().commit()
        prefs.edit()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true)
            .putInt("time_condition", 2)
            .commit()
        assertFalse("null detectedTime should not match when eta is enabled",
            AcceptanceConditions.matches(prefs, detectedPrice = 3.0f, detectedTime = null))
    }

    @Test
    fun `time threshold 0 - time 0 should be TRUE`() {
        assertTrue("time=0 <= threshold=0 should match",
            matches(time = 0, isTimeEnabled = true, isTimeGreater = false, timeCondition = 0))
    }

    @Test
    fun `time threshold 0 - time 1 should be FALSE`() {
        assertFalse("time=1 > threshold=0 should NOT match (<=)",
            matches(time = 1, isTimeEnabled = true, isTimeGreater = false, timeCondition = 0))
    }

    // =====================================================================
    // ETA boundary regression (requirement: ETA 5/7 pass, 8 fails at threshold 7)
    // =====================================================================

    @Test
    fun `eta threshold 7 - time 5 should be TRUE`() {
        assertTrue("time=5 <= 7 should match",
            matches(time = 5, isTimeEnabled = true, isTimeGreater = true, timeCondition = 7))
    }

    @Test
    fun `eta threshold 7 - time 7 should be TRUE`() {
        assertTrue("time=7 == threshold 7 should match (<=)",
            matches(time = 7, isTimeEnabled = true, isTimeGreater = true, timeCondition = 7))
    }

    @Test
    fun `eta threshold 7 - time 8 should be FALSE`() {
        assertFalse("time=8 > threshold 7 should NOT match (<=)",
            matches(time = 8, isTimeEnabled = true, isTimeGreater = true, timeCondition = 7))
    }

    // =====================================================================
    // Combined price + time (both must match with the new rules)
    // =====================================================================

    @Test
    fun `both price and time must match - price passes time fails`() {
        prefs.edit().clear().commit()
        prefs.edit()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.0f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true)
            .putInt("time_condition", 5)
            .commit()
        // Price 5.0 >= 2.0 -> pass; Time 7 > 5 -> fail (ETA is <= now, GE is gone)
        assertFalse("both price and time must match (ETA is Less or Equal)",
            AcceptanceConditions.matches(prefs, detectedPrice = 5.0f, detectedTime = 7))
    }

    @Test
    fun `both price and time must match - both pass`() {
        prefs.edit().clear().commit()
        prefs.edit()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.0f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true)
            .putInt("time_condition", 5)
            .commit()
        // Price 5.0 >= 2.0 -> pass; Time 3 <= 5 -> pass
        assertTrue("both price and time pass",
            AcceptanceConditions.matches(prefs, detectedPrice = 5.0f, detectedTime = 3))
    }
}
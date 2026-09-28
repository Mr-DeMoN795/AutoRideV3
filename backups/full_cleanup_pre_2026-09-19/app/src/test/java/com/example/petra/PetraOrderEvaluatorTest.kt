package com.example.petra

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

// Robolectric unit tests for the Petra condition evaluator.
//
// Petra order values are parsed as Double (decimal minutes like 2.65 / 3.47 must survive intact).
// This evaluator compares them against the SAME user condition keys Jeeny uses, but never rounds
// the detected time to an integer before comparison.
//
// After the Acceptance Conditions simplification:
//   - Price Condition is ALWAYS evaluated; the legacy is_price_enabled key is not consulted.
//   - ETA comparison is permanently ETA <= threshold; the legacy is_time_greater key is ignored.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PetraOrderEvaluatorTest {

    private lateinit var prefs: SharedPreferences

    @Before
    fun setup() {
        prefs = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("test_petra_eval", Context.MODE_PRIVATE)
    }

    private fun base(): SharedPreferences.Editor {
        prefs.edit().clear().commit()
        return prefs.edit()
    }

    private fun matches(price: Double?, time: Double?): Boolean =
        PetraOrderEvaluator.matches(prefs, price, time)

    // --- Price conditions (reuse Jeeny price keys, Double comparison) ----------

    @Test
    fun `price greater then threshold - 2 11 below 2 50 FALSE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", false)
            .commit()
        assertFalse(matches(2.11, null))
    }

    @Test
    fun `price greater then threshold - 2 50 equals threshold TRUE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", false)
            .commit()
        assertTrue(matches(2.50, null))
    }

    @Test
    fun `price greater then threshold - 14 50 above threshold TRUE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", false)
            .commit()
        assertTrue(matches(14.50, null))
    }

    @Test
    fun `price lower then threshold - below limit TRUE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", false)
            .putFloat("price_condition", 6.00f)
            .putBoolean("is_time_enabled", false)
            .commit()
        assertTrue(matches(4.72, null))
    }

    @Test
    fun `price lower then threshold - above limit FALSE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", false)
            .putFloat("price_condition", 6.00f)
            .putBoolean("is_time_enabled", false)
            .commit()
        assertFalse(matches(99.99, null))
    }

    // --- Price always evaluated (is_price_enabled is no longer consulted) -----

    @Test
    fun `price is evaluated even when is_price_enabled is false`() {
        base()
            .putBoolean("is_price_enabled", false)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", false)
            .commit()
        assertFalse("missing detected price must FAIL (price is always enforced)",
            matches(null, null))
        assertFalse("below-threshold price must FAIL even though is_price_enabled=false",
            matches(1.0, null))
        assertTrue("above-threshold price must PASS even though is_price_enabled=false",
            matches(3.0, null))
    }

    // --- Time conditions: decimal minutes are NEVER rounded, ETA is always <= --

    @Test
    fun `eta less or equal - 2 65 within 3 is TRUE even when is_time_greater true`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true) // legacy key, must be ignored
            .putInt("time_condition", 3)
            .commit()
        assertTrue("2.65 <= 3 should match (Less or Equal)",
            matches(5.0, 2.65))
    }

    @Test
    fun `eta less or equal - 3 00 equals 3 is TRUE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true) // legacy key, must be ignored
            .putInt("time_condition", 3)
            .commit()
        assertTrue("3.00 <= 3 should match (<=)",
            matches(5.0, 3.00))
    }

    @Test
    fun `eta less or equal - 3 47 above 3 is FALSE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true) // legacy key, must be ignored
            .putInt("time_condition", 3)
            .commit()
        assertFalse("3.47 > 3 should NOT match even when is_time_greater=true (GE removed)",
            matches(5.0, 3.47))
    }

    @Test
    fun `eta less or equal - 3 47 within 5 is TRUE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", false)
            .putInt("time_condition", 5)
            .commit()
        assertTrue("3.47 <= 5 should match",
            matches(5.0, 3.47))
    }

    @Test
    fun `eta less or equal - 6 5 over 5 is FALSE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", false)
            .putInt("time_condition", 5)
            .commit()
        assertFalse("6.5 > 5 should NOT match (<=)",
            matches(5.0, 6.5))
    }

    // ETA boundary regression (decimal minutes): threshold 7 -> 6.5/7.0 pass, 7.5 fails
    @Test
    fun `eta threshold 7 - 6 5 within 7 is TRUE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true)
            .putInt("time_condition", 7)
            .commit()
        assertTrue("6.5 <= 7 should match",
            matches(5.0, 6.5))
    }

    @Test
    fun `eta threshold 7 - 7 0 equals 7 is TRUE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true)
            .putInt("time_condition", 7)
            .commit()
        assertTrue("7.0 <= 7 should match",
            matches(5.0, 7.0))
    }

    @Test
    fun `eta threshold 7 - 7 5 over 7 is FALSE`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true)
            .putInt("time_condition", 7)
            .commit()
        assertFalse("7.5 > 7 should NOT match",
            matches(5.0, 7.5))
    }

    @Test
    fun `eta disabled leaves the decision to price only`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", false)
            .commit()
        assertTrue(matches(5.0, 99.99))
        assertFalse(matches(1.99, 0.0))
    }

    // --- Combined feature toggles ---------------------------------------------

    @Test
    fun `price and time both pass - time within the limit`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true) // legacy key, must be ignored
            .putInt("time_condition", 5)
            .commit()
        assertTrue(matches(4.72, 3.47))
    }

    @Test
    fun `price pass but time over the limit fails`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true)
            .putInt("time_condition", 3)
            .commit()
        assertFalse(matches(14.50, 3.47))
    }

    @Test
    fun `missing detected price with price enforced FAILS`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", false)
            .commit()
        assertFalse(matches(null, 3.47))
    }

    @Test
    fun `eta null FAILS when eta enabled but price passes`() {
        base()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true)
            .putInt("time_condition", 5)
            .commit()
        assertFalse(matches(5.0, null))
    }
}
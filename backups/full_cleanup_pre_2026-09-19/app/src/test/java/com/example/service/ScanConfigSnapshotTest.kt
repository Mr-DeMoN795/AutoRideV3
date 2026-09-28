package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.accept.AcceptanceConditions
import com.example.petra.PetraOrderEvaluator
import com.example.settings.RejectSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Stage 3 — ScanConfigSnapshot observed-settings cache.
 *
 * Every decision the hot funnel makes (selection, reject opt-in, blocked locations, and the six
 * price/time condition keys) is loaded from one immutable snapshot instead of ~20 individual
 * SharedPreferences reads per scan. This test pins the exact defaults, proves the snapshot mirrors
 * the prefs-backed readers byte-for-byte, and proves the snapshot overloads return identical
 * decisions so the swap is semantics-preserving.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ScanConfigSnapshotTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs
        get() = context.getSharedPreferences(ScanConfigSnapshot.PREFS_NAME, Context.MODE_PRIVATE)

    private fun write(
        selected: String? = null,
        reject: Boolean? = null,
        blocked: Set<String>? = null,
        priceEnabled: Boolean? = null,
        priceGreater: Boolean? = null,
        priceCondition: Float? = null,
        timeEnabled: Boolean? = null,
        timeGreater: Boolean? = null,
        timeCondition: Int? = null
    ) {
        prefs.edit().clear().commit()
        prefs.edit()
            .apply {
                if (selected != null) putString("selected_taxi_app", selected)
                if (reject != null) putBoolean("reject_order_with_x", reject)
                if (blocked != null) putStringSet("blocked_locations", blocked)
                if (priceEnabled != null) putBoolean("is_price_enabled", priceEnabled)
                if (priceGreater != null) putBoolean("is_price_greater", priceGreater)
                if (priceCondition != null) putFloat("price_condition", priceCondition)
                if (timeEnabled != null) putBoolean("is_time_enabled", timeEnabled)
                if (timeGreater != null) putBoolean("is_time_greater", timeGreater)
                if (timeCondition != null) putInt("time_condition", timeCondition)
            }
            .commit()
    }

    @Test
    fun `load reflects every production default`() {
        write()
        val s = ScanConfigSnapshot.load(context)
        assertEquals(TaxiApp.JEENY, s.selectedMode)
        assertFalse(s.rejectEnabled)
        assertTrue(s.blockedLocations.isEmpty())
        assertTrue(s.isPriceEnabled)
        assertTrue(s.isPriceGreater)
        assertEquals(2.50f, s.priceCondition, 0.0001f)
        assertTrue(s.isTimeEnabled)
        assertFalse(s.isTimeGreater)
        assertEquals(0, s.timeCondition)
        // ScanConfigSnapshot is not a data class, so whole-object equality is reference-based.
        // Verify field-by-field that loading empty prefs produces every production default.
        assertEquals(ScanConfigSnapshot.DEFAULTS.selectedMode, s.selectedMode)
        assertEquals(ScanConfigSnapshot.DEFAULTS.rejectEnabled, s.rejectEnabled)
        assertEquals(ScanConfigSnapshot.DEFAULTS.blockedLocations, s.blockedLocations)
        assertEquals(ScanConfigSnapshot.DEFAULTS.isPriceEnabled, s.isPriceEnabled)
        assertEquals(ScanConfigSnapshot.DEFAULTS.isPriceGreater, s.isPriceGreater)
        assertEquals(ScanConfigSnapshot.DEFAULTS.priceCondition, s.priceCondition, 0.0001f)
        assertEquals(ScanConfigSnapshot.DEFAULTS.isTimeEnabled, s.isTimeEnabled)
        assertEquals(ScanConfigSnapshot.DEFAULTS.isTimeGreater, s.isTimeGreater)
        assertEquals(ScanConfigSnapshot.DEFAULTS.timeCondition, s.timeCondition)
    }

    @Test
    fun `load reflects written price settings`() {
        write(priceEnabled = false, priceGreater = false, priceCondition = 4.75f)
        val s = ScanConfigSnapshot.load(context)
        assertFalse(s.isPriceEnabled)
        assertFalse(s.isPriceGreater)
        assertEquals(4.75f, s.priceCondition, 0.0001f)
    }

    @Test
    fun `load reflects written time settings`() {
        write(timeEnabled = false, timeGreater = true, timeCondition = 12)
        val s = ScanConfigSnapshot.load(context)
        assertFalse(s.isTimeEnabled)
        assertTrue(s.isTimeGreater)
        assertEquals(12, s.timeCondition)
    }

    @Test
    fun `load reflects selection reject and blocked locations`() {
        write(selected = TaxiApp.PETRA_RIDE.name, reject = true, blocked = setOf("A", "B"))
        val s = ScanConfigSnapshot.load(context)
        assertEquals(TaxiApp.PETRA_RIDE, s.selectedMode)
        assertTrue(s.rejectEnabled)
        assertEquals(setOf("A", "B"), s.blockedLocations)
    }

    @Test
    fun `null selection resolves to Jeeny`() {
        write(selected = null)
        assertEquals(TaxiApp.JEENY, ScanConfigSnapshot.load(context).selectedMode)
    }

    @Test
    fun `unknown selection resolves exactly like the production reader`() {
        write(selected = "totally-unknown-app")
        assertEquals(TaxiAppPrefs.read(context), ScanConfigSnapshot.load(context).selectedMode)
    }

    @Test
    fun `blockedLocations is a defensive copy`() {
        write(blocked = setOf("A"))
        val first = ScanConfigSnapshot.load(context)
        first.blockedLocations.toMutableSet().add("B")
        val second = ScanConfigSnapshot.load(context)
        assertEquals(setOf("A"), second.blockedLocations)
        assertEquals(setOf("A"), first.blockedLocations)
    }

    @Test
    fun `acceptance matches overload equals the prefs overload`() {
        write(priceEnabled = true, priceGreater = true, priceCondition = 3.00f, timeEnabled = false)
        val s = ScanConfigSnapshot.load(context)
        assertEquals(AcceptanceConditions.matches(prefs, 4.5f, 10), AcceptanceConditions.matches(s, 4.5f, 10))
        assertEquals(AcceptanceConditions.matches(prefs, 2.0f, 10), AcceptanceConditions.matches(s, 2.0f, 10))
        assertEquals(AcceptanceConditions.matches(prefs, null, 10), AcceptanceConditions.matches(s, null, 10))
        assertEquals(AcceptanceConditions.matches(prefs, null, null), AcceptanceConditions.matches(s, null, null))
    }

    @Test
    fun `petra matches overload equals the prefs overload`() {
        write(priceEnabled = true, priceGreater = true, priceCondition = 3.00f, timeEnabled = false)
        val s = ScanConfigSnapshot.load(context)
        assertEquals(PetraOrderEvaluator.matches(prefs, 3.47, 2.65), PetraOrderEvaluator.matches(s, 3.47, 2.65))
        assertEquals(PetraOrderEvaluator.matches(prefs, 1.0, 2.65), PetraOrderEvaluator.matches(s, 1.0, 2.65))
        assertEquals(PetraOrderEvaluator.matches(prefs, null, null), PetraOrderEvaluator.matches(s, null, null))
    }

    @Test
    fun `fieldsReady overload equals the prefs overload`() {
        write(priceEnabled = true, timeEnabled = false)
        val s = ScanConfigSnapshot.load(context)
        assertEquals(OrderActionChecks.fieldsReady(prefs, 5, null), OrderActionChecks.fieldsReady(s, 5, null))
        assertEquals(OrderActionChecks.fieldsReady(prefs, null, null), OrderActionChecks.fieldsReady(s, null, null))
    }

    @Test
    fun `legacy is_price_enabled false no longer disables price evaluation`() {
        write(priceEnabled = false, timeEnabled = false)
        val s = ScanConfigSnapshot.load(context)
        // Price is ALWAYS evaluated now: a missing price must fail (was default-true before).
        assertFalse(AcceptanceConditions.matches(s, null, null))
        assertFalse(PetraOrderEvaluator.matches(s, null, null))
        // A present sub-threshold price still fails even though the legacy flag says disabled.
        assertFalse(AcceptanceConditions.matches(s, 1.0f, null))
        assertFalse(PetraOrderEvaluator.matches(s, 1.0, null))
        // A present at/above-threshold price passes.
        assertTrue(AcceptanceConditions.matches(s, 3.0f, null))
        assertTrue(PetraOrderEvaluator.matches(s, 3.0, null))
    }

    @Test
    fun `is_price_enabled is ignored identically by the prefs and snapshot overloads`() {
        write(priceEnabled = false, priceGreater = true, priceCondition = 3.00f, timeEnabled = false)
        val s = ScanConfigSnapshot.load(context)
        assertEquals(AcceptanceConditions.matches(prefs, 4.5f, 10), AcceptanceConditions.matches(s, 4.5f, 10))
        assertEquals(AcceptanceConditions.matches(prefs, 2.0f, 10), AcceptanceConditions.matches(s, 2.0f, 10))
        assertEquals(AcceptanceConditions.matches(prefs, null, 10), AcceptanceConditions.matches(s, null, 10))
        assertEquals(AcceptanceConditions.matches(prefs, null, null), AcceptanceConditions.matches(s, null, null))
    }

    @Test
    fun `is_time_greater is ignored identically by the prefs and snapshot overloads`() {
        write(priceEnabled = true, priceGreater = true, priceCondition = 1.00f, timeEnabled = true, timeGreater = true, timeCondition = 7)
        val s = ScanConfigSnapshot.load(context)
        assertEquals(AcceptanceConditions.matches(prefs, 5f, 7), AcceptanceConditions.matches(s, 5f, 7))
        assertEquals(AcceptanceConditions.matches(prefs, 5f, 8), AcceptanceConditions.matches(s, 5f, 8))
        // Even with is_time_greater=true stored, ETA stays Less or Equal: 8 > 7 must fail.
        assertTrue(AcceptanceConditions.matches(s, 5f, 7))
        assertFalse(AcceptanceConditions.matches(s, 5f, 8))
        assertEquals(PetraOrderEvaluator.matches(prefs, 5.0, 7.0), PetraOrderEvaluator.matches(s, 5.0, 7.0))
        assertEquals(PetraOrderEvaluator.matches(prefs, 5.0, 8.0), PetraOrderEvaluator.matches(s, 5.0, 8.0))
        assertFalse(PetraOrderEvaluator.matches(s, 5.0, 8.0))
    }

    @Test
    fun `fieldsReady always requires price even when is_price_enabled false`() {
        write(priceEnabled = false, timeEnabled = false)
        val s = ScanConfigSnapshot.load(context)
        assertFalse(OrderActionChecks.fieldsReady(prefs, null, null))
        assertFalse(OrderActionChecks.fieldsReady(s, null, null))
        assertTrue(OrderActionChecks.fieldsReady(prefs, 5, null))
        assertTrue(OrderActionChecks.fieldsReady(s, 5, null))
    }

    @Test
    fun `snapshot does not change the blocked-location WAIT decision`() {
        write(priceEnabled = true, priceGreater = true, priceCondition = 2.50f, timeEnabled = true)
        val s = ScanConfigSnapshot.load(context)
        val blocked = AcceptanceConditions.LocationCheckResult.UNKNOWN
        val withSnapshot = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = AcceptanceConditions.matches(s, 5f, 3),
            locationCheck = blocked,
            orderAgeMs = 0L,
            locationResolutionGraceMs = 1500L,
            rejectEnabled = s.rejectEnabled,
            cancellationSupported = true
        )
        val withPrefs = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = AcceptanceConditions.matches(prefs, 5f, 3),
            locationCheck = blocked,
            orderAgeMs = 0L,
            locationResolutionGraceMs = 1500L,
            rejectEnabled = RejectSettings.isEnabled(context),
            cancellationSupported = true
        )
        assertEquals(withPrefs.action, withSnapshot.action)
        assertEquals(AcceptanceConditions.OrderAction.WAIT, withSnapshot.action)
    }
}
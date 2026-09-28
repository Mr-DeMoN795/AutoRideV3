package com.example.accept

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.service.OrderActionChecks
import com.example.service.ScanConfigSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class OrderAcceptanceConditionsCorrectionTest {
    private lateinit var prefs: SharedPreferences

    @Before
    fun setup() {
        prefs = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("acceptance_correction", Context.MODE_PRIVATE)
        prefs.edit().clear()
            .putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 1.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", false)
            .putInt("time_condition", 7)
            .commit()
    }

    private fun decision(matches: Boolean, reject: Boolean) = AcceptanceConditions.decideOrder(
        existingMatch = matches,
        blockedMatch = false,
        rejectEnabled = reject,
        cancellationSupported = true
    ).action

    private fun decideFrom(price: Float?, time: Int?, reject: Boolean): AcceptanceConditions.OrderAction =
        decision(AcceptanceConditions.matches(prefs, price, time), reject)

    @Test
    fun `complete pass accepts while enabled required fields fail closed to REJECT when missing`() {
        assertEquals(AcceptanceConditions.OrderAction.ACCEPT, decideFrom(2.0f, 4, reject = true))
        // Price is enabled and required: a missing required price must never accept -> REJECT.
        assertFalse(OrderActionChecks.fieldsReady(prefs, null, 4))
        assertEquals(AcceptanceConditions.OrderAction.REJECT, decideFrom(null, 4, reject = true))
        prefs.edit().putBoolean("is_time_enabled", false).commit()
        // ETA is always required (legacy toggle ignored): missing ETA must never accept -> REJECT.
        assertFalse(OrderActionChecks.fieldsReady(prefs, 2f, null))
        assertEquals(AcceptanceConditions.OrderAction.REJECT, decideFrom(2.0f, null, reject = true))
    }

    @Test
    fun `price off with missing price and eta four is fields ready and accepts`() {
        prefs.edit().putBoolean("is_price_enabled", false).commit()
        assertTrue(OrderActionChecks.fieldsReady(prefs, null, 4))
        assertTrue(AcceptanceConditions.matches(prefs, null, 4))
        assertEquals(AcceptanceConditions.OrderAction.ACCEPT, decision(true, reject = true))

        val snapshot = ScanConfigSnapshot.load(prefs)
        assertTrue(OrderActionChecks.fieldsReady(snapshot, null, 4))
        assertTrue(AcceptanceConditions.matches(snapshot, null, 4))
    }

    @Test
    fun `price on with missing price fails closed to REJECT`() {
        assertFalse(OrderActionChecks.fieldsReady(prefs, null, 4))
        assertFalse(AcceptanceConditions.matches(prefs, null, 4))
        assertEquals(AcceptanceConditions.OrderAction.REJECT, decision(false, reject = false))
    }

    @Test
    fun `price disabled ignores a failing price but eta still decides`() {
        prefs.edit().putBoolean("is_price_enabled", false).commit()
        assertTrue(AcceptanceConditions.matches(prefs, 1.28f, 4))
        assertFalse(AcceptanceConditions.matches(prefs, 99f, 9))
        assertEquals(AcceptanceConditions.OrderAction.REJECT, decision(false, reject = true))
        assertEquals(AcceptanceConditions.OrderAction.REJECT, decision(false, reject = false))
    }

    @Test
    fun `price enabled failing price retains reject semantics`() {
        val match = AcceptanceConditions.matches(prefs, 1.28f, 4)
        assertFalse(match)
        assertEquals(AcceptanceConditions.OrderAction.REJECT, decision(match, reject = true))
        assertEquals(AcceptanceConditions.OrderAction.REJECT, decision(match, reject = false))
    }

    @Test
    fun `legacy eta disabled key does not remove required eta`() {
        prefs.edit().putBoolean("is_time_enabled", false).commit()
        assertFalse(OrderActionChecks.fieldsReady(prefs, 2f, null))
        assertFalse(AcceptanceConditions.matches(prefs, 2f, null))
        prefs.edit().putBoolean("is_price_enabled", false).commit()
        assertFalse(OrderActionChecks.fieldsReady(prefs, null, null))
        assertFalse(AcceptanceConditions.matches(prefs, null, null))

        val snapshot = ScanConfigSnapshot.load(prefs)
        assertTrue(snapshot.isTimeEnabled)
        assertFalse(snapshot.isTimeGreater)
        assertFalse(OrderActionChecks.fieldsReady(snapshot, null, null))
    }

    @Test
    fun `legacy eta direction key is ignored in favor of less or equal`() {
        prefs.edit()
            .putBoolean("is_price_enabled", false)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true)
            .commit()
        assertTrue(AcceptanceConditions.matches(prefs, null, 7))
        assertFalse(AcceptanceConditions.matches(prefs, null, 8))
        assertTrue(AcceptanceConditions.matches(prefs, null, 6))
    }

    @Test
    fun `main and bubble editors expose price controls but not removed eta controls`() {
        val main = File("src/main/java/com/example/MainActivity.kt").readText()
        val bubble = File("src/main/java/com/example/overlay/OverlayController.kt").readText()

        assertTrue(main.contains("tempPriceEnabled"))
        assertFalse(main.contains("tempTimeEnabled"))
        assertFalse(main.contains("tempTimeGreater"))
        assertTrue(main.contains(".putBoolean(\"is_price_enabled\", tempPriceEnabled)"))
        assertFalse(main.contains(".putBoolean(\"is_time_enabled\""))
        assertFalse(main.contains(".putBoolean(\"is_time_greater\""))

        assertTrue(bubble.contains("priceCheckbox"))
        assertFalse(bubble.contains("timeCheckbox"))
        assertFalse(bubble.contains("currentTimeGreater"))
        assertTrue(bubble.contains(".putBoolean(\"is_price_enabled\", priceCheckbox.isChecked)"))
        assertFalse(bubble.contains(".putBoolean(\"is_time_enabled\""))
        assertFalse(bubble.contains(".putBoolean(\"is_time_greater\""))
    }
}

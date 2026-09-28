package com.example.accept

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

// Regression suite for the Order Acceptance Conditions simplification.
//
// Two layers:
//   A. Source-wiring contract tests prove BOTH editors (MainActivity dialog and the bubble
//      showSettingsEditor) expose the simplified UI and normalize the legacy keys on save:
//        - NO "Enable Price Condition" checkbox (price is always enabled);
//        - NO ETA "Greater or Equal" choice (ETA is permanently Less or Equal);
//        - save always writes is_price_enabled=true and is_time_greater=false.
//   B. Behavioral tests prove the scanner honors the simplification for OLD users whose prefs still
//      carry the legacy values (is_price_enabled=false / is_time_greater=true) and that
//      Reject Non-Matching Orders still consumes the resulting verdict.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class OrderAcceptanceConditionsSimplificationTest {

    private lateinit var prefs: SharedPreferences

    @Before
    fun setup() {
        prefs = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("test_accept_simplification", Context.MODE_PRIVATE)
    }

    private fun src(relative: String): String =
        File("src/main/java/$relative").readText().replace("\r\n", "\n")

    // =====================================================================
    // A. Source-wiring UI contract — MainActivity dialog
    // =====================================================================

    @Test
    fun `main activity dialog removes the price enable checkbox`() {
        val src = src("com/example/MainActivity.kt")
        assertFalse(
            "the price 'Enable' checkbox must be gone (price is always enabled)",
            src.contains("tempPriceEnabled")
        )
        assertTrue(
            "the price Less/Greater direction toggle must remain",
            src.contains("tempPriceGreater")
        )
    }

    @Test
    fun `main activity dialog keeps the eta enable toggle and minutes input`() {
        val src = src("com/example/MainActivity.kt")
        assertTrue(
            "ETA must stay individually switchable",
            src.contains("tempTimeEnabled")
        )
    }

    @Test
    fun `main activity dialog removes the eta greater or equal choice`() {
        val src = src("com/example/MainActivity.kt")
        assertFalse(
            "the ETA Greater-or-Equal choice must be gone (ETA is always Less or Equal)",
            src.contains("tempTimeGreater")
        )
    }

    @Test
    fun `main activity summary never shows a disabled price`() {
        val src = src("com/example/MainActivity.kt")
        assertFalse("'Price: Disabled' must never render", src.contains("Price: Disabled"))
        assertFalse("the Arabic disabled-price label must never render", src.contains("السعر: غير مفعل"))
    }

    @Test
    fun `main activity normalizes the legacy keys on save`() {
        val src = src("com/example/MainActivity.kt")
        assertTrue("save must force is_price_enabled=true", src.contains(".putBoolean(\"is_price_enabled\", true)"))
        assertTrue("save must force is_time_greater=false", src.contains(".putBoolean(\"is_time_greater\", false)"))
        assertFalse(
            "no is_price_enabled / is_time_greater state may survive in MainActivity",
            src.contains("isPriceEnabled") || src.contains("isTimeGreater")
        )
    }

    // =====================================================================
    // A. Source-wiring UI contract — bubble editor (OverlayController)
    // =====================================================================

    @Test
    fun `bubble editor removes the price enable checkbox but keeps the direction toggle`() {
        val src = src("com/example/overlay/OverlayController.kt")
        assertFalse(
            "the price 'Enable' checkbox must be gone (price is always enabled)",
            src.contains("priceCheckbox")
        )
        assertTrue(
            "the price Less/Greater direction toggle must remain",
            src.contains("currentPriceGreater")
        )
    }

    @Test
    fun `bubble editor keeps the eta enable toggle but removes the greater or equal button`() {
        val src = src("com/example/overlay/OverlayController.kt")
        assertTrue(
            "ETA must stay individually switchable",
            src.contains("timeCheckbox")
        )
        assertFalse(
            "the ETA Greater-or-Equal button must be gone (ETA is always Less or Equal)",
            src.contains("timeGreaterBtn")
        )
        assertFalse(
            "no ETA Greater-or-Equal state may survive in the bubble editor",
            src.contains("currentTimeGreater")
        )
    }

    @Test
    fun `bubble editor normalizes the legacy keys on save`() {
        val src = src("com/example/overlay/OverlayController.kt")
        assertTrue("save must force is_price_enabled=true", src.contains(".putBoolean(\"is_price_enabled\", true)"))
        assertTrue("save must force is_time_greater=false", src.contains(".putBoolean(\"is_time_greater\", false)"))
        assertFalse(
            "no is_price_enabled / is_time_greater state may survive in the bubble editor",
            src.contains("isPriceEnabled") || src.contains("isTimeGreater")
        )
    }

    @Test
    fun `both editors write the same six price-time keys with normalized values`() {
        val keys = listOf(
            "price_condition", "time_condition", "is_price_enabled", "is_price_greater",
            "is_time_enabled", "is_time_greater"
        )
        val main = src("com/example/MainActivity.kt")
        val bubble = src("com/example/overlay/OverlayController.kt")
        for (key in keys) {
            assertTrue("MainActivity must write key $key", main.contains("\"$key\""))
            assertTrue("bubble editor must write key $key", bubble.contains("\"$key\""))
        }
    }

    // =====================================================================
    // B. Behavioral — old users with legacy pref values still get new rules
    // =====================================================================

    @Test
    fun `old user with is_price_enabled false still has the price enforced`() {
        prefs.edit().clear().commit()
        prefs.edit()
            .putBoolean("is_price_enabled", false)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", false)
            .commit()
        assertFalse("below-threshold order must fail even though the legacy flag says disabled",
            AcceptanceConditions.matches(prefs, 1.0f, null))
        assertTrue("above-threshold order must pass even though the legacy flag says disabled",
            AcceptanceConditions.matches(prefs, 3.0f, null))
    }

    @Test
    fun `old price disabled flag is ignored identically through the snapshot path`() {
        prefs.edit().clear().commit()
        prefs.edit()
            .putBoolean("is_price_enabled", false)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", false)
            .commit()
        val snapshot = com.example.service.ScanConfigSnapshot.load(prefs)
        assertFalse(AcceptanceConditions.matches(snapshot, 1.0f, null))
        assertTrue(AcceptanceConditions.matches(snapshot, 3.0f, null))
        assertFalse(com.example.petra.PetraOrderEvaluator.matches(snapshot, 1.0, null))
        assertTrue(com.example.petra.PetraOrderEvaluator.matches(snapshot, 3.0, null))
    }

    @Test
    fun `old user with is_time_greater true remains ETA Less or Equal`() {
        prefs.edit().clear().commit()
        prefs.edit()
            .putBoolean("is_price_enabled", false)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", true)
            .putBoolean("is_time_greater", true) // must NOT restore Greater-or-Equal
            .putInt("time_condition", 7)
            .commit()
        assertTrue("ETA 5 <= 7 must pass", AcceptanceConditions.matches(prefs, 3.0f, 5))
        assertTrue("ETA 7 <= 7 must pass", AcceptanceConditions.matches(prefs, 3.0f, 7))
        assertFalse("ETA 8 > 7 must FAIL even with the legacy is_time_greater=true",
            AcceptanceConditions.matches(prefs, 3.0f, 8))
        val snapshot = com.example.service.ScanConfigSnapshot.load(prefs)
        assertTrue(AcceptanceConditions.matches(snapshot, 3.0f, 5))
        assertTrue(AcceptanceConditions.matches(snapshot, 3.0f, 7))
        assertFalse(AcceptanceConditions.matches(snapshot, 3.0f, 8))
        assertTrue(com.example.petra.PetraOrderEvaluator.matches(prefs, 3.0, 5.0))
        assertTrue(com.example.petra.PetraOrderEvaluator.matches(prefs, 3.0, 7.0))
        assertFalse(com.example.petra.PetraOrderEvaluator.matches(prefs, 3.0, 8.0))
        assertTrue(com.example.petra.PetraOrderEvaluator.matches(snapshot, 3.0, 5.0))
        assertTrue(com.example.petra.PetraOrderEvaluator.matches(snapshot, 3.0, 7.0))
        assertFalse(com.example.petra.PetraOrderEvaluator.matches(snapshot, 3.0, 8.0))
    }

    @Test
    fun `is_price_greater false is retained and honored as price LESS-OR-Equal`() {
        prefs.edit().clear().commit()
        prefs.edit()
            .putBoolean("is_price_enabled", false) // legacy flag, ignored
            .putBoolean("is_price_greater", false) // Less-or-Equal price comparison
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", false)
            .commit()
        assertTrue("Jeeny: 2.00 <= 2.50 must pass", AcceptanceConditions.matches(prefs, 2.00f, null))
        assertFalse("Jeeny: 3.00 > 2.50 must fail", AcceptanceConditions.matches(prefs, 3.00f, null))
        assertTrue(com.example.petra.PetraOrderEvaluator.matches(prefs, 2.00, null))
        assertFalse(com.example.petra.PetraOrderEvaluator.matches(prefs, 3.00, null))
        val snapshot = com.example.service.ScanConfigSnapshot.load(prefs)
        assertTrue(AcceptanceConditions.matches(snapshot, 2.00f, null))
        assertFalse(AcceptanceConditions.matches(snapshot, 3.00f, null))
        assertTrue(com.example.petra.PetraOrderEvaluator.matches(snapshot, 2.00, null))
        assertFalse(com.example.petra.PetraOrderEvaluator.matches(snapshot, 3.00, null))
    }

    @Test
    fun `reject non matching still consumes the resulting verdict under legacy price flag`() {
        prefs.edit().clear().commit()
        prefs.edit()
            .putBoolean("is_price_enabled", false)
            .putBoolean("is_price_greater", true)
            .putFloat("price_condition", 2.50f)
            .putBoolean("is_time_enabled", false)
            .commit()
        // Below-threshold order -> non-matching (price is enforced despite the legacy flag).
        val nonMatching = AcceptanceConditions.matches(prefs, 1.0f, null)
        assertFalse(nonMatching)
        val decision = AcceptanceConditions.decideOrder(
            existingMatch = nonMatching,
            blockedMatch = false,
            rejectEnabled = true,
            cancellationSupported = true
        )
        assertEquals("non-matching order must still be rejected (Reject unchanged)",
            AcceptanceConditions.OrderAction.REJECT, decision.action)
        // And a matching order is still ACCEPT regardless of the Reject setting.
        val matching = AcceptanceConditions.matches(prefs, 3.0f, null)
        assertTrue(matching)
        assertEquals(AcceptanceConditions.OrderAction.ACCEPT,
            AcceptanceConditions.decideOrder(matching, false, true, true).action)
    }
}
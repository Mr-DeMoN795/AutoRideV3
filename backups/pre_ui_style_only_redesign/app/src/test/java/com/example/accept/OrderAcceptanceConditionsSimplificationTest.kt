package com.example.accept

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.petra.PetraOrderEvaluator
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

/** Regression contract: price and ETA are independently optional with selectable comparisons. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class OrderAcceptanceConditionsSimplificationTest {
    private lateinit var prefs: SharedPreferences

    @Before fun setup() {
        prefs = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("test_accept_simplification", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    private fun src(relative: String): String =
        File("src/main/java/$relative").readText().replace("\r\n", "\n")

    @Test fun `main editor exposes independent price and eta controls`() {
        val source = src("com/example/MainActivity.kt")
        assertTrue(source.contains("tempPriceEnabled"))
        assertTrue(source.contains("tempTimeEnabled"))
        assertTrue(source.contains("tempTimeGreater"))
        assertTrue(source.contains("Price: Disabled"))
    }

    @Test fun `main editor saves price and eta choices`() {
        val source = src("com/example/MainActivity.kt")
        assertTrue(source.contains(".putBoolean(\"is_price_enabled\", tempPriceEnabled)"))
        assertTrue(source.contains(".putBoolean(\"is_time_enabled\", tempTimeEnabled)"))
        assertTrue(source.contains(".putBoolean(\"is_time_greater\", tempTimeGreater)"))
    }

    @Test fun `bubble editor exposes independent price and eta controls`() {
        val source = src("com/example/overlay/OverlayController.kt")
        assertTrue(source.contains("priceCheckbox"))
        assertTrue(source.contains("timeCheckbox"))
        assertTrue(source.contains("currentPriceGreater"))
        assertTrue(source.contains("timeGreaterBtn"))
    }

    @Test fun `bubble editor saves price and eta choices`() {
        val source = src("com/example/overlay/OverlayController.kt")
        assertTrue(source.contains(".putBoolean(\"is_price_enabled\", priceCheckbox.isChecked)"))
        assertTrue(source.contains(".putBoolean(\"is_time_enabled\", timeCheckbox.isChecked)"))
        assertTrue(source.contains(".putBoolean(\"is_time_greater\", currentTimeGreater)"))
    }

    @Test fun `both editors retain all six persisted condition keys`() {
        val keys = listOf("price_condition", "time_condition", "is_price_enabled",
            "is_price_greater", "is_time_enabled", "is_time_greater")
        val main = src("com/example/MainActivity.kt")
        val bubble = src("com/example/overlay/OverlayController.kt")
        keys.forEach { key ->
            assertTrue("MainActivity must write $key", main.contains("\"$key\""))
            assertTrue("OverlayController must write $key", bubble.contains("\"$key\""))
        }
    }

    @Test fun `disabled price permits missing or failing price when eta passes`() {
        prefs.edit().putBoolean("is_price_enabled", false)
            .putBoolean("is_price_greater", true).putFloat("price_condition", 10f)
            .putInt("time_condition", 5).commit()
        assertTrue(AcceptanceConditions.matches(prefs, null, 4))
        assertTrue(AcceptanceConditions.matches(prefs, 1f, 4))
        assertTrue(PetraOrderEvaluator.matches(prefs, null, 4.0))
    }

    @Test fun `enabled price retains both comparison directions`() {
        prefs.edit().putBoolean("is_price_enabled", true)
            .putBoolean("is_price_greater", false).putFloat("price_condition", 2.5f)
            .putInt("time_condition", 5).commit()
        assertTrue(AcceptanceConditions.matches(prefs, 2f, 4))
        assertFalse(AcceptanceConditions.matches(prefs, 3f, 4))
    }

    @Test fun `eta can be disabled or compared greater-or-equal`() {
        prefs.edit().putBoolean("is_price_enabled", false)
            .putBoolean("is_time_enabled", false).putBoolean("is_time_greater", true)
            .putInt("time_condition", 7).commit()
        assertTrue(AcceptanceConditions.matches(prefs, null, 7))
        assertTrue(AcceptanceConditions.matches(prefs, null, 8))
        assertTrue(AcceptanceConditions.matches(prefs, null, null))
    }

    @Test fun `snapshot preserves optional eta and comparison direction`() {
        prefs.edit().putBoolean("is_price_enabled", false)
            .putBoolean("is_time_enabled", false).putBoolean("is_time_greater", true)
            .putInt("time_condition", 7).commit()
        val snapshot = ScanConfigSnapshot.load(prefs)
        assertFalse(snapshot.isPriceEnabled)
        assertFalse(snapshot.isTimeEnabled)
        assertTrue(snapshot.isTimeGreater)
        assertTrue(AcceptanceConditions.matches(snapshot, null, 7))
    }

    @Test fun `reject still consumes a complete non matching verdict`() {
        prefs.edit().putBoolean("is_price_enabled", false).putInt("time_condition", 5).commit()
        val nonMatching = AcceptanceConditions.matches(prefs, null, 8)
        assertFalse(nonMatching)
        assertEquals(AcceptanceConditions.OrderAction.REJECT,
            AcceptanceConditions.decideOrder(nonMatching, false, true, true).action)
        val matching = AcceptanceConditions.matches(prefs, null, 4)
        assertEquals(AcceptanceConditions.OrderAction.ACCEPT,
            AcceptanceConditions.decideOrder(matching, false, true, true).action)
    }
}

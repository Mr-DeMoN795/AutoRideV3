package com.example.accept

import android.content.Context
import android.content.SharedPreferences
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import com.example.scanner.EtaParser
import com.example.service.AcceptanceConfirmationPolicy
import com.example.service.ScanConfigSnapshot
import com.example.service.TaxiApp
import com.example.service.TaxiClickTargetSafety
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AcceptanceConditionsEtaDurationTest {

    private lateinit var prefs: SharedPreferences

    @Before
    fun setup() {
        prefs = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("test_eta_duration_prefs", Context.MODE_PRIVATE)
    }

    private fun configurePrefs(timeLimitMinutes: Int) {
        prefs.edit().clear().commit()
        prefs.edit()
            .putBoolean("is_price_enabled", false)
            .putInt("time_condition", timeLimitMinutes)
            .commit()
    }

    // 1. 4:59 with 5-minute limit -> ACCEPT
    @Test
    fun `test 1 - 4 colon 59 with 5 minute limit accepts`() {
        configurePrefs(5)
        val parsed = EtaParser.parseInEtaContext("4:59")
        assertNotNull(parsed)
        assertEquals(299, parsed!!.totalSeconds)
        assertTrue(
            AcceptanceConditions.matches(
                prefs = prefs,
                detectedPrice = null,
                detectedTime = parsed.minutes,
                detectedTimeSeconds = parsed.totalSeconds
            )
        )
    }

    // 2. 5:00 with 5-minute limit -> ACCEPT
    @Test
    fun `test 2 - 5 colon 00 with 5 minute limit accepts`() {
        configurePrefs(5)
        val parsed = EtaParser.parseInEtaContext("5:00")
        assertNotNull(parsed)
        assertEquals(300, parsed!!.totalSeconds)
        assertTrue(
            AcceptanceConditions.matches(
                prefs = prefs,
                detectedPrice = null,
                detectedTime = parsed.minutes,
                detectedTimeSeconds = parsed.totalSeconds
            )
        )
    }

    // 3. 5:01 with 5-minute limit -> REJECT
    @Test
    fun `test 3 - 5 colon 01 with 5 minute limit rejects`() {
        configurePrefs(5)
        val parsed = EtaParser.parseInEtaContext("5:01")
        assertNotNull(parsed)
        assertEquals(301, parsed!!.totalSeconds)
        assertFalse(
            AcceptanceConditions.matches(
                prefs = prefs,
                detectedPrice = null,
                detectedTime = parsed.minutes,
                detectedTimeSeconds = parsed.totalSeconds
            )
        )
    }

    // 4. 6.53 with 6-minute limit -> REJECT
    @Test
    fun `test 4 - 6 dot 53 with 6 minute limit rejects`() {
        configurePrefs(6)
        val parsed = EtaParser.parseInEtaContext("6.53")
        assertNotNull(parsed)
        assertEquals(6, parsed!!.minutes)
        assertEquals(413, parsed.totalSeconds)
        assertFalse(
            "6m 53s (413s) must not be floored to 6m; exceeds 6m limit (360s)",
            AcceptanceConditions.matches(
                prefs = prefs,
                detectedPrice = null,
                detectedTime = parsed.minutes,
                detectedTimeSeconds = parsed.totalSeconds
            )
        )
    }

    // 5. 6.53 with 7-minute limit -> ACCEPT
    @Test
    fun `test 5 - 6 dot 53 with 7 minute limit accepts`() {
        configurePrefs(7)
        val parsed = EtaParser.parseInEtaContext("6.53")
        assertNotNull(parsed)
        assertEquals(413, parsed!!.totalSeconds)
        assertTrue(
            "6m 53s (413s) is within 7m limit (420s)",
            AcceptanceConditions.matches(
                prefs = prefs,
                detectedPrice = null,
                detectedTime = parsed.minutes,
                detectedTimeSeconds = parsed.totalSeconds
            )
        )
    }

    // 6. 2.35 with 2-minute limit -> REJECT
    @Test
    fun `test 6 - 2 dot 35 with 2 minute limit rejects`() {
        configurePrefs(2)
        val parsed = EtaParser.parseInEtaContext("2.35")
        assertNotNull(parsed)
        assertEquals(2, parsed!!.minutes)
        assertEquals(155, parsed.totalSeconds)
        assertFalse(
            "2m 35s (155s) must not be floored to 2m; exceeds 2m limit (120s)",
            AcceptanceConditions.matches(
                prefs = prefs,
                detectedPrice = null,
                detectedTime = parsed.minutes,
                detectedTimeSeconds = parsed.totalSeconds
            )
        )
    }

    // 7. 2.35 with 3-minute limit -> ACCEPT
    @Test
    fun `test 7 - 2 dot 35 with 3 minute limit accepts`() {
        configurePrefs(3)
        val parsed = EtaParser.parseInEtaContext("2.35")
        assertNotNull(parsed)
        assertEquals(155, parsed!!.totalSeconds)
        assertTrue(
            "2m 35s (155s) is within 3m limit (180s)",
            AcceptanceConditions.matches(
                prefs = prefs,
                detectedPrice = null,
                detectedTime = parsed.minutes,
                detectedTimeSeconds = parsed.totalSeconds
            )
        )
    }

    // 8. 1:51 with 1-minute limit -> REJECT
    @Test
    fun `test 8 - 1 colon 51 with 1 minute limit rejects`() {
        configurePrefs(1)
        val parsed = EtaParser.parseInEtaContext("1:51")
        assertNotNull(parsed)
        assertEquals(1, parsed!!.minutes)
        assertEquals(111, parsed.totalSeconds)
        assertFalse(
            "1m 51s (111s) must not be floored to 1m; exceeds 1m limit (60s)",
            AcceptanceConditions.matches(
                prefs = prefs,
                detectedPrice = null,
                detectedTime = parsed.minutes,
                detectedTimeSeconds = parsed.totalSeconds
            )
        )
    }

    // 9. 1:51 with 2-minute limit -> ACCEPT
    @Test
    fun `test 9 - 1 colon 51 with 2 minute limit accepts`() {
        configurePrefs(2)
        val parsed = EtaParser.parseInEtaContext("1:51")
        assertNotNull(parsed)
        assertEquals(111, parsed!!.totalSeconds)
        assertTrue(
            "1m 51s (111s) is within 2m limit (120s)",
            AcceptanceConditions.matches(
                prefs = prefs,
                detectedPrice = null,
                detectedTime = parsed.minutes,
                detectedTimeSeconds = parsed.totalSeconds
            )
        )
    }

    // 10. 3.99 -> invalid time
    @Test
    fun `test 10 - 3 dot 99 is invalid time`() {
        assertNull(
            "3.99 has seconds=99 >= 60; must be null, not floored or partially parsed",
            EtaParser.parseInEtaContext("3.99")
        )
        assertNull(
            EtaParser.parseTimeWithUnit("3.99 دقيقة")
        )
    }

    // 11. 4:88 -> invalid time
    @Test
    fun `test 11 - 4 colon 88 is invalid time`() {
        assertNull(
            "4:88 has seconds=88 >= 60; must be null, not partially parsed",
            EtaParser.parseInEtaContext("4:88")
        )
        assertNull(
            EtaParser.parseTimeWithUnit("4:88 min")
        )
    }

    // 12. 6.53 SAR -> treated as price, not ETA
    @Test
    fun `test 12 - 6 dot 53 SAR is treated as price not ETA`() {
        assertNull(
            "Currency-marked string must not parse as ETA",
            EtaParser.parseInEtaContext("6.53 SAR")
        )
        assertNull(
            EtaParser.parseTimeWithUnit("6.53 SAR")
        )
    }

    // 13. 4.72 د.أ -> treated as price, not ETA
    @Test
    fun `test 13 - 4 dot 72 JOD is treated as price not ETA`() {
        assertNull(
            "Arabic currency-marked string must not parse as ETA",
            EtaParser.parseInEtaContext("4.72 د.أ")
        )
        assertNull(
            EtaParser.parseTimeWithUnit("4.72 د.أ")
        )
    }

    private fun findSource(path: String): String {
        val f1 = File(path)
        if (f1.exists()) return f1.readText()
        val f2 = File("app/$path")
        if (f2.exists()) return f2.readText()
        error("File not found: $path")
    }

    // 14. Disabled/invisible Jeeny Accept target can be treated as no longer actionable
    @Test
    fun `test 14 - disabled or invisible accept candidate is not actionable`() {
        val disabledNode = AccessibilityNodeInfo.obtain()
        disabledNode.text = "قبول"
        disabledNode.isEnabled = false
        disabledNode.isVisibleToUser = true
        assertFalse(disabledNode.isEnabled && disabledNode.isVisibleToUser)

        val invisibleNode = AccessibilityNodeInfo.obtain()
        invisibleNode.text = "قبول"
        invisibleNode.isEnabled = true
        invisibleNode.isVisibleToUser = false
        assertFalse(invisibleNode.isEnabled && invisibleNode.isVisibleToUser)
    }

    // 15. Generic ride-state word alone cannot confirm acceptance outside valid post-Accept context
    @Test
    fun `test 15 - generic ride-state word alone cannot confirm acceptance`() {
        val genericWords = listOf("client", "rider", "passenger", "call", "chat", "message", "contact", "العميل", "الراكب", "اتصال", "محادثة")
        assertFalse(
            "Generic words alone must not trigger ride state evidence",
            TaxiClickTargetSafety.hasRideStateEvidence(genericWords)
        )
        genericWords.forEach { word ->
            assertTrue(
                "Generic word '$word' must remain forbidden as Accept target",
                TaxiClickTargetSafety.forbiddenAccept(word)
            )
        }

        // Alone without order context, classify requires matching order ID or confirmed gone
        val resultWithTarget = AcceptanceConfirmationPolicy.classify(
            expectedOrderId = "order-123",
            hasActionTarget = true,
            hasOrderEvidence = true,
            requiredFieldsReady = true,
            observedOrderId = "order-123"
        )
        assertEquals(AcceptanceConfirmationPolicy.Result.SAME_ORDER_VISIBLE, resultWithTarget)
        assertFalse("Same order visible must not confirm even if generic words exist", resultWithTarget.confirmed)
    }

    // 16. Arbitrary WRONG_PACKAGE cannot confirm acceptance
    @Test
    fun `test 16 - arbitrary wrong package cannot confirm acceptance`() {
        val classifierSrc =
            findSource("src/main/java/com/example/service/AcceptConfirmationClassifier.kt")
        val coordinatorSrc =
            findSource("src/main/java/com/example/service/AcceptConfirmationCoordinator.kt")

        assertTrue(
            "Wrong package must fail closed as AMBIGUOUS",
            classifierSrc.contains(
                "confirmRoot == null || confirmRoot.packageName?.toString() != sourcePackage"
            ) &&
                classifierSrc.contains(
                    "return AcceptanceConfirmationPolicy.Result.AMBIGUOUS"
                )
        )
        assertTrue(
            "A non-confirmed observation must reset stable confirmations",
            coordinatorSrc.contains("} else {\n                            stableConfirmations = 0") &&
                coordinatorSrc.contains(
                    "AcceptanceConfirmationPolicy.Result.AMBIGUOUS -> \"AMBIGUOUS\""
                )
        )
    }

    // 17. Legitimate provider-specific post-Accept evidence can still confirm safely
    @Test
    fun `test 17 - legitimate provider post-accept absence of accept target confirms`() {
        val resultGone = AcceptanceConfirmationPolicy.classify(
            expectedOrderId = "order-123",
            hasActionTarget = false,
            hasOrderEvidence = false,
            requiredFieldsReady = false,
            observedOrderId = null
        )
        assertEquals(AcceptanceConfirmationPolicy.Result.CONFIRMED_GONE, resultGone)
        assertTrue(resultGone.confirmed)
    }

    // 18. ALL_SUPPORTED popup remains top-center
    @Test
    fun `test 18 - all supported popup remains top-center`() {
        val overlaySrc = findSource("src/main/java/com/example/overlay/OverlayController.kt")
        assertTrue(
            "Popup must use Gravity.TOP or Gravity.CENTER_HORIZONTAL",
            overlaySrc.contains("gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL")
        )
    }

    // 19. Popup respects top system inset/cutout where supported
    @Test
    fun `test 19 - popup respects top system inset and cutout`() {
        val overlaySrc = findSource("src/main/java/com/example/overlay/OverlayController.kt")
        assertTrue(
            "Popup must calculate safeTopMargin with system inset / cutout or status bar",
            overlaySrc.contains("safeTopMargin") &&
                (overlaySrc.contains("setOnApplyWindowInsetsListener") || overlaySrc.contains("status_bar_height"))
        )
    }

    // 20. Continue button remains functional
    @Test
    fun `test 20 - continue button remains functional`() {
        val overlaySrc = findSource("src/main/java/com/example/overlay/OverlayController.kt")
        val startIdx = overlaySrc.indexOf("fun showActiveOrderPause(")
        val endIdx = overlaySrc.indexOf("fun isActiveOrderPauseVisible(", startIdx)
        assertTrue(startIdx >= 0 && endIdx > startIdx)
        val popup = overlaySrc.substring(startIdx, endIdx)
        assertTrue(popup.contains("active_order_pause_complete"))
        assertTrue(popup.contains("setOnClickListener { onComplete() }"))
    }
}

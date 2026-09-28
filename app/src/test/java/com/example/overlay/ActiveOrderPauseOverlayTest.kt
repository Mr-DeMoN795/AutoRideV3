package com.example.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Overlay + localization verification for the ALL_SUPPORTED active-order pause popup. Pins the
// presentation contract: the popup methods exist, the إكمال button routes to the service's resume
// callback, removeWindows() tears the popup down with the other windows, and the Arabic/English
// strings carry the exact approved copy. Also guards against the old RideHold UI being resurrected.
class ActiveOrderPauseOverlayTest {

    private fun overlaySrc(): String =
        File("src/main/java/com/example/overlay/OverlayController.kt").readText()

    private fun resFile(locale: String): String =
        File("src/main/res/$locale/strings.xml").readText()

    @Test
    fun `popup methods exist on the overlay controller`() {
        val o = overlaySrc()
        assertTrue(o.contains("fun showActiveOrderPause("))
        assertTrue(o.contains("fun dismissActiveOrderPause("))
        assertTrue(o.contains("fun isActiveOrderPauseVisible("))
        assertTrue(o.contains("fun hideBubbleForPause("))
    }

    @Test
    fun `the complete button resumes via the service callback`() {
        val o = overlaySrc()
        val startIdx = o.indexOf("fun showActiveOrderPause(")
        val endIdx = o.indexOf("fun isActiveOrderPauseVisible(", startIdx)
        assertTrue("showActiveOrderPause must exist", startIdx >= 0)
        assertTrue("isActiveOrderPauseVisible must follow it", endIdx > startIdx)
        val popup = o.substring(startIdx, endIdx)
        assertTrue("popup must render the إكمال label", popup.contains("active_order_pause_complete"))
        assertTrue("the إكمال button must be the resume trigger", popup.contains("setOnClickListener { onComplete() }"))
        assertFalse(
            "popup is presentational only - it must never stop or re-persist the runtime",
            popup.contains("stopClicker") || popup.contains("setDesiredRunning") || popup.contains("RideHoldManager")
        )
    }

    @Test
    fun `removeWindows tears down the popup with the other overlay windows`() {
        val o = overlaySrc()
        val removeIdx = o.indexOf("fun removeWindows()")
        assertTrue("removeWindows must exist", removeIdx >= 0)
        val remove = o.substring(removeIdx)
        assertTrue(remove.contains("dismissActiveOrderPause()"))
        assertTrue(remove.contains("dismissBlockedAreaWarning()"))
    }

    @Test
    fun `bubble hide is separate from full teardown`() {
        val o = overlaySrc()
        val hideIdx = o.indexOf("fun hideBubbleForPause()")
        val attachedIdx = o.indexOf("fun isBubbleAttached()", hideIdx)
        assertTrue("hideBubbleForPause must exist", hideIdx >= 0)
        assertTrue("isBubbleAttached must follow it", attachedIdx > hideIdx)
        val hideForPauseBody = o.substring(hideIdx, attachedIdx)
        // hideBubbleForPause only removes the bubble view; it must never dismiss the popup.
        assertTrue("hideForPause must remove the bubble", hideForPauseBody.contains("removeBubble()"))
        assertFalse(
            "temporary bubble hide must not dismiss the popup",
            hideForPauseBody.contains("dismissActiveOrderPause")
        )
    }

    @Test
    fun `the popup is a new UI and not the old RideHold overlay`() {
        val o = overlaySrc()
        assertFalse(o.contains("showRideHold"))
        assertFalse(o.contains("isRideHoldAttached"))
        assertFalse(o.contains("dismissRideHold"))
        assertFalse(o.contains("rideHoldView"))
    }

    @Test
    fun `Arabic strings carry the exact approved copy`() {
        val ar = resFile("values-ar")
        assertTrue(ar.contains(">أوتو رايد في وضع الانتظار<"))
        assertTrue(ar.contains(">تم قبول طلب من:<"))
        assertTrue(ar.contains(">لن يتم قبول أي طلب آخر حتى تنتهي الرحلة الحالية.<"))
        assertTrue(ar.contains(">إكمال<"))
    }

    @Test
    fun `provider labels exist for both taxi apps`() {
        val ar = resFile("values-ar")
        val en = resFile("values")
        assertTrue(ar.contains(">جيني<"))
        assertTrue(ar.contains(">بترا<"))
        assertTrue(en.contains("name=\"active_order_pause_provider_jeeny\""))
        assertTrue(en.contains("name=\"active_order_pause_provider_petra\""))
    }

    @Test
    fun `english strings use the new dedicated keys`() {
        val en = resFile("values")
        assertTrue(en.contains("name=\"active_order_pause_title\""))
        assertTrue(en.contains("name=\"active_order_pause_accepted_from\""))
        assertTrue(en.contains("name=\"active_order_pause_message\""))
        assertTrue(en.contains("name=\"active_order_pause_complete\""))
    }

    @Test
    fun `active order pause popup is positioned at top center with safe top insets`() {
        val o = overlaySrc()
        assertTrue(o.contains("gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL"))
        assertTrue(o.contains("safeTopMargin"))
        assertTrue(o.contains("setOnApplyWindowInsetsListener"))
    }
}
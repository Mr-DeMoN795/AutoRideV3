package com.example.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Stage 3F — Bubble is UI ONLY (post device-validation). Source-wiring verification.
 *
 * The floating bubble owns no lifecycle or RideHold responsibility: the restored close X routes
 * only through onCloseRequested -> the service's explicit-user-stop path, showBubble has no
 * ClickConfig parameter, no RideHold UI exists, and tapping the bubble opens the price/time
 * settings editor (showSettingsEditor).
 */
class Stage3FBubbleResponsibilityTest {

    private fun src(relative: String): String =
        File("src/main/java/$relative").readText().replace("\r\n", "\n")

    @Test
    fun `OverlayController close button routes through onCloseRequested callback`() {
        val src = src("com/example/overlay/OverlayController.kt")
        assertTrue(
            "constructor must receive an onCloseRequested callback",
            src.contains("private val onCloseRequested: () -> Unit")
        )
        assertTrue(
            "tapping the close X must invoke the callback",
            src.contains("closeButton.setOnClickListener {\n            onCloseRequested()\n        }")
        )
    }

    @Test
    fun `OverlayController restores the original red close X`() {
        val src = src("com/example/overlay/OverlayController.kt")
        assertTrue(
            "the red close X icon must be present",
            src.contains("ic_close")
        )
        assertTrue(
            "the X must be 26dp with the original red/white oval styling",
            src.contains("val closeSize = dp(26f)")
        )
        assertTrue(src.contains("Color.parseColor(\"#E53935\")"))
        assertTrue(
            "the X must attach to the bubble's TOP|END edge (upper-left in RTL)",
            src.contains("gravity = Gravity.TOP or Gravity.END")
        )
    }

    @Test
    fun `showBubble takes no ClickConfig parameter`() {
        val src = src("com/example/overlay/OverlayController.kt")
        assertTrue("showBubble must exist", src.contains("fun showBubble()"))
        assertFalse(
            "showBubble must no longer depend on ClickConfig",
            src.contains("fun showBubble(config: ClickConfig)")
        )
        assertFalse(
            "ClickConfig import must be removed",
            src.contains("import com.example.data.ClickConfig")
        )
    }

    @Test
    fun `bubble tap opens the settings editor`() {
        val src = src("com/example/overlay/OverlayController.kt")
        assertTrue(
            "ACTION_UP tap on the bubble must open showSettingsEditor",
            src.contains("showSettingsEditor()")
        )
        assertFalse(
            "the old dialog name must not survive",
            src.contains("showFloatingConditionsDialog")
        )
    }

    @Test
    fun `RideHold overlay UI is fully removed from OverlayController`() {
        val src = src("com/example/overlay/OverlayController.kt")
        assertFalse(src.contains("showRideHold"))
        assertFalse(src.contains("dismissRideHold"))
        assertFalse(src.contains("isRideHoldAttached"))
        assertFalse(src.contains("rideHoldView"))
        assertFalse(src.contains("RideHoldPresentation"))
    }

    @Test
    fun `save still writes the six price-time keys`() {
        val src = src("com/example/overlay/OverlayController.kt")
        for (key in listOf(
            "price_condition", "time_condition", "is_price_enabled", "is_price_greater",
            "is_time_enabled", "is_time_greater"
        )) {
            assertTrue("editor must save key $key", src.contains("\"$key\""))
        }
    }

    @Test
    fun `bubble continues to expose health reporting for the watchdog`() {
        val src = src("com/example/overlay/OverlayController.kt")
        assertTrue(src.contains("isBubbleAttached()"))
        assertTrue(src.contains("isBubbleHealthy()"))
        assertTrue(src.contains("updateBubbleUI()"))
    }

    @Test
    fun `blocked area warning remains intact`() {
        val src = src("com/example/overlay/OverlayController.kt")
        assertTrue(src.contains("showBlockedAreaWarning"))
        assertTrue(src.contains("dismissBlockedAreaWarning"))
        assertTrue(src.contains("isBlockedAreaWarningVisible"))
    }
}
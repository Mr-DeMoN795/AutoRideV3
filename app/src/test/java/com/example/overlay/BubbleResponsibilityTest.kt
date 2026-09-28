package com.example.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BubbleResponsibilityTest {
    private val base = File(if (File("src/main").exists()) "." else "app")
    private fun source(path: String) =
        File(base, "src/main/java/com/example/$path").readText().replace("\r\n", "\n")

    @Test
    fun `bubble owns presentation and close callback only`() {
        val src = source("overlay/OverlayController.kt")
        assertTrue(src.contains("private val onCloseRequested: () -> Unit"))
        assertTrue(src.contains("closeButton.setOnClickListener"))
        assertTrue(src.contains("onCloseRequested()"))
        assertTrue(src.contains("fun showBubble()"))
        assertFalse(src.contains("ClickConfig"))
        assertFalse(src.contains("showRideHold"))
    }

    @Test
    fun `bubble preserves red close control and settings tap`() {
        val src = source("overlay/OverlayController.kt")
        assertTrue(src.contains("ic_close"))
        assertTrue(src.contains("val closeSize = dp(26f)"))
        assertTrue(src.contains("Color.parseColor(\"#E53935\")"))
        assertTrue(src.contains("gravity = Gravity.TOP or Gravity.END"))
        assertTrue(src.contains("showSettingsEditor()"))
    }

    @Test
    fun `condition editor writes active keys only`() {
        val src = source("overlay/OverlayController.kt")
        for (key in listOf("price_condition", "time_condition", "is_price_enabled", "is_price_greater")) {
            assertTrue(src.contains("\"$key\""))
        }
        assertFalse(src.contains("putBoolean(\"is_time_enabled\""))
        assertFalse(src.contains("putBoolean(\"is_time_greater\""))
    }

    @Test
    fun `bubble exposes health and blocked location UI hooks`() {
        val src = source("overlay/OverlayController.kt")
        assertTrue(src.contains("isBubbleAttached()"))
        assertTrue(src.contains("isBubbleHealthy()"))
        assertTrue(src.contains("showBlockedAreaWarning"))
        assertTrue(src.contains("dismissBlockedAreaWarning"))
    }
}

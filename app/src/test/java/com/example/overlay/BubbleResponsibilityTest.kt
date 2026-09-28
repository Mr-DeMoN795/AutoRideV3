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
    fun `bubble keeps presentation close movement and settings behavior`() {
        val src = source("overlay/OverlayController.kt")
        assertTrue(src.contains("private val onCloseRequested: () -> Unit"))
        assertTrue(src.contains("closeButton.setOnClickListener"))
        assertTrue(src.contains("onCloseRequested()"))
        assertTrue(src.contains("fun showBubble()"))
        assertTrue(src.contains("MotionEvent.ACTION_MOVE"))
        assertTrue(src.contains("showSettingsEditor()"))
        assertTrue(src.contains("fun removeWindows()"))
    }

    @Test
    fun `condition editor keeps visible product settings only`() {
        val src = source("overlay/OverlayController.kt")
        for (key in listOf("price_condition", "time_condition", "is_price_enabled", "is_price_greater")) {
            assertTrue(src.contains("\"$key\""))
        }
        assertFalse(src.contains("showBlockedAreaWarning"))
        assertFalse(src.contains("showActiveOrderPause"))
    }

    @Test
    fun `product shell service only connects start stop to bubble`() {
        val src = source("service/ProductShellAccessibilityService.kt")
        assertTrue(src.contains("overlayController.showBubble()"))
        assertTrue(src.contains("overlayController.removeWindows()"))
        assertTrue(src.contains("override fun onAccessibilityEvent"))
        assertFalse(src.contains("dispatchGesture"))
        assertFalse(src.contains("AccessibilityNodeInfo"))
        assertFalse(src.contains("Scanner"))
        assertFalse(src.contains("DecisionEngine"))
    }
}

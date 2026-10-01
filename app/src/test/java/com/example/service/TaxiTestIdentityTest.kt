package com.example.service

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class TaxiTestIdentityTest {
    @Test fun `debug aliases preserve real provider identities`() {
        assertEquals(ProductShellAccessibilityService.JEENY_PACKAGE, TaxiTestIdentity.packageName("com.example.mocktaxi", true))
        assertEquals(ProductShellAccessibilityService.PETRA_PACKAGE, TaxiTestIdentity.packageName("com.aistudio.petraride.kapzmv", true))
        assertEquals(ProductShellAccessibilityService.JEENY_PACKAGE,
            TaxiTestIdentity.packageName(ProductShellAccessibilityService.JEENY_PACKAGE, true))
        assertEquals(ProductShellAccessibilityService.PETRA_PACKAGE,
            TaxiTestIdentity.packageName(ProductShellAccessibilityService.PETRA_PACKAGE, true))
        assertEquals("com.other.app", TaxiTestIdentity.packageName("com.other.app", true))
        assertNull(TaxiTestIdentity.packageName(null, true))
    }
    @Test fun `release never aliases simulator identities or resource IDs`() {
        for (pkg in listOf("com.example.mocktaxi", "com.aistudio.petraride.kapzmv")) {
            assertEquals(pkg, TaxiTestIdentity.packageName(pkg, false))
            assertEquals("$pkg:id/accept_button", TaxiTestIdentity.resourceId("$pkg:id/accept_button", false))
        }
    }
    @Test fun `Petra debug resource IDs preserve all semantic names`() {
        assertEquals(ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON,
            TaxiTestIdentity.resourceId("com.aistudio.petraride.kapzmv:id/accept_button", true))
        assertEquals(ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT,
            TaxiTestIdentity.resourceId("com.aistudio.petraride.kapzmv:id/accept_reject_layout", true))
        assertEquals(ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            TaxiTestIdentity.resourceId("com.aistudio.petraride.kapzmv:id/navigate_with_google_button", true))
        assertEquals("com.PetraRide_Captain:id/mixed_CASE__suffix_42",
            TaxiTestIdentity.resourceId("com.aistudio.petraride.kapzmv:id/mixed_CASE__suffix_42", true))
        assertEquals("other:id/accept_button", TaxiTestIdentity.resourceId("other:id/accept_button", true))
    }
    @Test fun `release and debug accessibility filters are separated`() {
        val release = File("src/main/res/xml/accessibility_service_config.xml").readText()
        val debug = File("src/debug/res/xml/accessibility_service_config.xml").readText()
        assertTrue(release.contains("android:packageNames=\"me.com.easytaxista,com.PetraRide_Captain\""))
        assertFalse(release.contains("com.example.mock"))
        assertFalse(release.contains("com.aistudio.petraride.kapzmv"))
        assertTrue(debug.contains("me.com.easytaxista,com.PetraRide_Captain,com.example.mocktaxi,com.aistudio.petraride.kapzmv"))
    }
    @Test fun `frozen service source is unchanged after removing the explicitly allowed wiring edits`() {
        var src = File("src/main/java/com/example/service/ProductShellAccessibilityService.kt")
            .readText()
            .replace("\r\n", "\n")
        src = Regex("TaxiTestIdentity\\.packageName\\((\\w+\\??\\.packageName\\?\\.toString\\(\\))\\)")
            .replace(src, "$1")
        src = Regex("TaxiTestIdentity\\.resourceId\\((\\w+\\.viewIdResourceName)\\)").replace(src, "$1")
        src = src.replace("        if (!isOverlayActive) return\n\n", "")
            .replace("            ACTION_STOP_OVERLAY -> fullStopAutoRide()", "            ACTION_STOP_OVERLAY -> stopOverlay()")
            .replace("if (!isServiceRunning || !Settings.canDrawOverlays(this))", "if (!Settings.canDrawOverlays(this))")
        src = Regex("(?s)        overlayController = OverlayController\\(this, ::fullStopAutoRide\\).*?\n        automationPrefs").replace(
            src,
            "        overlayController = OverlayController(this, ::stopOverlay)\n        automationPrefs"
        )
        src = Regex("(?s)    public override fun onServiceConnected\\(\\) \\{.*?\n    \\}\n\n    override fun onStartCommand").replace(
            src,
            "    public override fun onServiceConnected() {\n" +
                "        super.onServiceConnected()\n" +
                "        clearAllTransientState()\n" +
                "        isServiceRunning = true\n" +
                "        try {\n" +
                "            ServiceHealth.recordServiceConnected(SystemClock.elapsedRealtime())\n" +
                "        } catch (_: Throwable) {\n" +
                "            // Fail-open\n" +
                "        }\n" +
                "        requestKeepAliveStart()\n" +
                "    }\n\n" +
                "    override fun onStartCommand"
        )
        src = Regex("(?s)    private fun showOverlay\\(\\) \\{.*?\n    \\}\n\n    private fun fullStopAutoRide\\(\\) \\{.*?\n    \\}").replace(
            src,
            "    private fun showOverlay() {\n" +
                "        if (!Settings.canDrawOverlays(this)) {\n" +
                "            isOverlayActive = false\n" +
                "            return\n" +
                "        }\n" +
                "        overlayController.showBubble()\n" +
                "        isOverlayActive = overlayController.isBubbleAttached()\n" +
                "    }\n\n" +
                "    private fun stopOverlay() {\n" +
                "        if (::overlayController.isInitialized) overlayController.removeWindows()\n" +
                "        isOverlayActive = false\n" +
                "    }"
        )
        val sha = MessageDigest.getInstance("SHA-256").digest(src.toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals("079a14c22d7754973dda2f5145bd45d44a8faf8ffdc83006674de33fd9de822e", sha)
    }
}

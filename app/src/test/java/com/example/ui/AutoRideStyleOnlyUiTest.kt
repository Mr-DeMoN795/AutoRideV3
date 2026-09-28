package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AutoRideStyleOnlyUiTest {
    private fun source(path: String) = File("src/main/java/$path").readText()

    @Test fun `condition summary reflects the real pre-redesign model`() {
        assertEquals(
            "Price ≥ 2.50 JOD • ETA ≤ 7 min",
            OrderConditionSummary.format(false, true, true, 2.5f, 7)
        )
        assertEquals(
            "ETA ≤ 7 min",
            OrderConditionSummary.format(false, false, false, 99f, 7)
        )
    }

    @Test fun `black gold screens and requested hierarchy are present`() {
        val ui = source("com/example/ui/AutoRideRedesign.kt")
        assertTrue(ui.contains("Color(0xFF090D10)"))
        assertTrue(ui.contains("Color(0xFFFFB72B)"))
        assertTrue(ui.contains("fun AutoRideHomeScreen"))
        assertTrue(ui.contains("fun BlockedLocationsDraftDialog"))
        assertTrue(ui.contains("fun AutoRideOptionsScreen"))
        assertTrue(ui.contains("fun AutoRideProfileScreen"))
        assertTrue(ui.contains("Profile"))
        assertTrue(ui.contains("Options"))
    }

    @Test fun `home actions delegate to existing authorities`() {
        val main = source("com/example/MainActivity.kt")
        assertTrue(main.contains("ProductShellAccessibilityService.ACTION_START_OVERLAY"))
        assertTrue(main.contains("ProductShellAccessibilityService.ACTION_STOP_OVERLAY"))
        assertTrue(main.contains("TaxiAppPrefs.write(context"))
        assertTrue(main.contains("putBoolean(\"sound_on_accept\""))
        assertTrue(main.contains("RejectSettings.setEnabled(context"))
        assertTrue(main.contains("PostAcceptNavigationPrefs.write(context"))
    }

    @Test fun `reserved tile has no action`() {
        val ui = source("com/example/ui/AutoRideRedesign.kt")
        val tile = ui.substringAfter("private fun ReservedFeatureTile")
            .substringBefore("private fun HomeSummaryRow")
        assertFalse(tile.contains("onClick"))
        assertFalse(tile.contains("clickable"))
    }

    @Test fun `language control lives on home beside options and not inside options`() {
        val ui = source("com/example/ui/AutoRideRedesign.kt")
        val main = source("com/example/MainActivity.kt")
        val home = ui.substringAfter("fun AutoRideHomeScreen")
            .substringBefore("private fun RoundAction")
        val options = ui.substringAfter("fun AutoRideOptionsScreen")
            .substringBefore("private fun ScreenHeader")
        assertTrue(home.contains("LanguageAction(if (isArabic) \"AR\" else \"EN\""))
        assertTrue(home.contains("Icons.Default.Settings"))
        assertTrue(main.contains("onLanguageToggle = {"))
        assertTrue(main.contains("onLanguageChanged(if (appLanguage == \"ar\") \"en\" else \"ar\")"))
        assertFalse(options.contains("Language"))
        assertFalse(options.contains("اللغة"))
        assertFalse(options.contains("onLanguageSelected"))
    }

    @Test fun `home feature layout matches requested screenshot hierarchy`() {
        val ui = source("com/example/ui/AutoRideRedesign.kt")
        val home = ui.substringAfter("fun AutoRideHomeScreen")
            .substringBefore("private fun RoundAction")
        assertTrue(home.contains("Sound on Acceptance"))
        assertTrue(home.contains("Modifier.fillMaxWidth()"))
        assertTrue(home.contains("Auto Opens Map"))
        assertTrue(home.contains("Reject Non-Matching"))
        assertFalse(home.contains("ReservedFeatureTile("))
    }

    @Test fun `blocked location input uses ADD button instead of plus icon`() {
        val ui = source("com/example/ui/AutoRideRedesign.kt")
        val dialog = ui.substringAfter("fun BlockedLocationsDraftDialog")
            .substringBefore("fun AutoRideOptionsScreen")
        assertTrue(dialog.contains("\"ADD\""))
        assertFalse(dialog.contains("Icons.Default.Add"))
    }

    @Test fun `arabic options status and profile subscription direction are localized`() {
        val ui = source("com/example/ui/AutoRideRedesign.kt")
        val permissions = ui.substringAfter("private fun PermissionStatusRow")
            .substringBefore("private fun SettingsRow")
        val profile = ui.substringAfter("fun AutoRideProfileScreen")
            .substringBefore("private fun ProfileValueRow")
        assertTrue(permissions.contains("\"✓ مفعّل\""))
        assertTrue(permissions.contains("\"إصلاح\""))
        assertTrue(profile.contains("LocalLayoutDirection provides"))
        assertTrue(profile.contains("if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr"))
        assertTrue(profile.contains("subscriptionRemaining"))
    }

    @Test fun `run button is green when stopped red when running and Arabic cancel label is updated`() {
        val ui = source("com/example/ui/AutoRideRedesign.kt")
        val home = ui.substringAfter("fun AutoRideHomeScreen")
            .substringBefore("private fun RoundAction")
        assertTrue(home.contains("containerColor = if (isRunning) Danger else Success"))
        assertTrue(home.contains("Tap to Run"))
        assertTrue(home.contains("Tap to Stop"))
        assertTrue(home.contains("الغاء الطلبات"))
    }


    @Test fun `style ui does not contain scanner network or accessibility work`() {
        val ui = source("com/example/ui/AutoRideRedesign.kt")
        assertFalse(ui.contains("Firebase"))
        assertFalse(ui.contains("AutoClickerService"))
        assertFalse(ui.contains("AccessibilityNodeInfo"))
        assertFalse(ui.contains("dispatchGesture"))
        assertFalse(ui.contains("SCAN_THROTTLE_MS"))
        assertFalse(ui.contains("FALLBACK_POLL_DELAY_MS"))
    }

    @Test fun `eta is presentation-only fixed and legacy controls are not persisted`() {
        val main = source("com/example/MainActivity.kt")
        val bubble = source("com/example/overlay/OverlayController.kt")
        assertTrue(main.contains("ETA Condition • Always active"))
        assertFalse(main.contains("tempTimeEnabled"))
        assertFalse(main.contains("tempTimeGreater"))
        assertFalse(main.contains("putBoolean(\"is_time_enabled\""))
        assertFalse(main.contains("putBoolean(\"is_time_greater\""))
        assertFalse(bubble.contains("timeCheckbox"))
        assertFalse(bubble.contains("timeGreaterBtn"))
        assertFalse(bubble.contains("putBoolean(\"is_time_enabled\""))
        assertFalse(bubble.contains("putBoolean(\"is_time_greater\""))
    }

    @Test fun `permission profile and rtl bindings remain delegated`() {
        val main = source("com/example/MainActivity.kt")
        assertTrue(main.contains("overlayGranted = isOverlayEnabled"))
        assertTrue(main.contains("accessibilityGranted = isAccessibilityEnabled"))
        assertTrue(main.contains("LifecycleEventEffect(Lifecycle.Event.ON_START)"))
        assertTrue(main.contains("accountId = profileAccountId"))
        assertTrue(main.contains("subscriptionStatus = subscriptionState.status"))
        assertTrue(main.contains("onLogoutConfirmed"))
        assertTrue(main.contains("isArabic = appLanguage == \"ar\""))
    }
}

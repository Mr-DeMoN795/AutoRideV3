package com.example.service

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TaxiTestIdentityTest {
    @Test fun `debug package allow-list resolves exact providers`() {
        assertEquals(TaxiProviderIdentity.JEENY,
            TaxiTestIdentity.resolveProvider(ProductShellAccessibilityService.JEENY_PACKAGE, true))
        assertEquals(TaxiProviderIdentity.JEENY,
            TaxiTestIdentity.resolveProvider(TaxiTestIdentity.JEENY_TEST, true))
        assertEquals(TaxiProviderIdentity.PETRA,
            TaxiTestIdentity.resolveProvider(ProductShellAccessibilityService.PETRA_PACKAGE, true))
        assertEquals(TaxiProviderIdentity.PETRA,
            TaxiTestIdentity.resolveProvider(TaxiTestIdentity.PETRA_TEST, true))
        assertNull(TaxiTestIdentity.resolveProvider("com.other.app", true))
        assertNull(TaxiTestIdentity.resolveProvider("me.com.easytaxista.extra", true))
        assertNull(TaxiTestIdentity.packageName("com.other.app", true))
    }

    @Test fun `release rejects both simulator packages`() {
        assertNull(TaxiTestIdentity.resolveProvider(TaxiTestIdentity.JEENY_TEST, false))
        assertNull(TaxiTestIdentity.resolveProvider(TaxiTestIdentity.PETRA_TEST, false))
        assertNull(TaxiTestIdentity.packageName(TaxiTestIdentity.JEENY_TEST, false))
        assertNull(TaxiTestIdentity.packageName(TaxiTestIdentity.PETRA_TEST, false))
    }

    @Test fun `approved provider mismatch is rejected`() {
        assertNotEquals(ProductShellAccessibilityService.PETRA_PACKAGE,
            TaxiTestIdentity.packageName(TaxiTestIdentity.JEENY_TEST, true))
        assertNotEquals(ProductShellAccessibilityService.JEENY_PACKAGE,
            TaxiTestIdentity.packageName(TaxiTestIdentity.PETRA_TEST, true))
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

    @Test fun `semantic fallback leaves protected production invariants intact`() {
        val src = File("src/main/java/com/example/service/ProductShellAccessibilityService.kt").readText()
        assertFalse(src.contains("scanJeenyTest"))
        assertFalse(src.contains("scanPetraTest"))
        assertTrue(src.contains("OrderMatcher.matches"))
        assertTrue(src.contains("createTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat(), 50L)"))
        assertTrue(src.contains("const val PETRA_DUPLICATE_WINDOW_MS = 750L"))
        assertTrue(src.contains("const val JEENY_DUPLICATE_ACTION_WINDOW_MS = 750L"))
        assertTrue(src.contains("if (!isOverlayActive) return"))
    }
}

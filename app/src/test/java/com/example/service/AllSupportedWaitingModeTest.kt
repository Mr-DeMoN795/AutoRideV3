package com.example.service

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import com.example.overlay.OverlayController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AllSupportedWaitingModeTest {
    private lateinit var context: Context
    private lateinit var service: ProductShellAccessibilityService

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ShadowSettings.setCanDrawOverlays(true)
        AllSupportedWaitingController.clear()
        service = Robolectric.buildService(ProductShellAccessibilityService::class.java).create().get()
        service.postAcceptScheduler = { _, _ -> }
        service.petraPostAcceptScheduler = { _, _ -> }
        service.keepAliveStopper = {}
    }

    private fun overlay(): OverlayController {
        val field = ProductShellAccessibilityService::class.java.getDeclaredField("overlayController")
        field.isAccessible = true
        return field.get(service) as OverlayController
    }

    @After
    fun cleanup() {
        service.onDestroy()
        AllSupportedWaitingController.clear()
    }

    @Test
    fun `ALL_SUPPORTED confirmed Jeeny accept enters waiting`() {
        TaxiAppPrefs.write(context, TaxiApp.ALL_SUPPORTED)

        service.confirmAccept(ProductShellAccessibilityService.PendingJeenyAction(
            ProductShellAccessibilityService.JeenyActionType.ACCEPT,
            "jeeny-order",
            100L
        ), 200L)

        assertTrue(AllSupportedWaitingController.current.isWaiting)
        assertEquals(AcceptedTaxiProvider.JEENY, AllSupportedWaitingController.current.acceptedProvider)
        assertEquals("jeeny-order", AllSupportedWaitingController.current.acceptedOrderFingerprint)
        assertTrue(overlay().isWaitingPopupOwned())
        assertEquals(1, overlay().waitingPopupAttachCount)
    }

    @Test
    fun `ALL_SUPPORTED confirmed Petra accept enters waiting`() {
        TaxiAppPrefs.write(context, TaxiApp.ALL_SUPPORTED)

        service.confirmPetraAccept(ProductShellAccessibilityService.PendingPetraAccept("petra-order", 100L), 200L)

        assertTrue(AllSupportedWaitingController.current.isWaiting)
        assertEquals(AcceptedTaxiProvider.PETRA, AllSupportedWaitingController.current.acceptedProvider)
        assertEquals("petra-order", AllSupportedWaitingController.current.acceptedOrderFingerprint)
        assertTrue(overlay().isWaitingPopupOwned())
        assertEquals(1, overlay().waitingPopupAttachCount)
    }

    @Test
    fun `single-provider confirmed accepts do not enter waiting`() {
        TaxiAppPrefs.write(context, TaxiApp.JEENY)
        service.confirmAccept(ProductShellAccessibilityService.PendingJeenyAction(
            ProductShellAccessibilityService.JeenyActionType.ACCEPT,
            "jeeny-only",
            100L
        ), 200L)
        assertFalse(AllSupportedWaitingController.current.isWaiting)

        TaxiAppPrefs.write(context, TaxiApp.PETRA_RIDE)
        service.confirmPetraAccept(ProductShellAccessibilityService.PendingPetraAccept("petra-only", 100L), 200L)
        assertFalse(AllSupportedWaitingController.current.isWaiting)
    }

    @Test
    fun `selection alone does not enter waiting and remains persisted`() {
        TaxiAppPrefs.write(context, TaxiApp.ALL_SUPPORTED)

        assertFalse(AllSupportedWaitingController.current.isWaiting)
        assertEquals(TaxiApp.ALL_SUPPORTED, TaxiAppPrefs.read(context))
    }

    @Test
    fun `first confirmed provider owns one waiting session`() {
        TaxiAppPrefs.write(context, TaxiApp.ALL_SUPPORTED)
        service.onJeenyAcceptConfirmed("first", 200L)
        service.onPetraAcceptConfirmed("second", 201L, 100L)

        assertEquals(AcceptedTaxiProvider.JEENY, AllSupportedWaitingController.current.acceptedProvider)
        assertEquals("first", AllSupportedWaitingController.current.acceptedOrderFingerprint)
        assertEquals(1, overlay().waitingPopupAttachCount)
    }

    @Test
    fun `Continue clears only waiting and does not restart or change selection`() {
        TaxiAppPrefs.write(context, TaxiApp.ALL_SUPPORTED)
        ProductShellAccessibilityService.isOverlayActiveFlow.value = true
        AllSupportedWaitingController.enter(AcceptedTaxiProvider.PETRA, "order")

        AllSupportedWaitingController.clear()

        assertFalse(AllSupportedWaitingController.current.isWaiting)
        assertEquals(TaxiApp.ALL_SUPPORTED, TaxiAppPrefs.read(context))
        assertTrue(ProductShellAccessibilityService.isOverlayActiveFlow.value)
    }

    @Test
    fun `STOP clears waiting state`() {
        AllSupportedWaitingController.enter(AcceptedTaxiProvider.JEENY, "order")
        overlay().showAllSupportedWaitingPopup(AcceptedTaxiProvider.JEENY, false) {}
        assertTrue(overlay().isWaitingPopupOwned())

        service.onStartCommand(Intent().setAction(ProductShellAccessibilityService.ACTION_STOP_OVERLAY), 0, 1)

        assertFalse(AllSupportedWaitingController.current.isWaiting)
        assertFalse(overlay().isWaitingPopupOwned())
    }

    @Test
    fun `service reconnect preserves waiting and restores popup`() {
        AllSupportedWaitingController.enter(AcceptedTaxiProvider.PETRA, "order")

        service.onServiceConnected()

        assertTrue(AllSupportedWaitingController.current.isWaiting)
        assertEquals(AcceptedTaxiProvider.PETRA, AllSupportedWaitingController.current.acceptedProvider)
        assertEquals(1, overlay().waitingPopupShowRequestCount)
    }

    @Test
    fun `when in all supported mode and auto open map is on it opens the map for Jeeny and Petra`() {
        AllSupportedWaitingController.enter(AcceptedTaxiProvider.JEENY, "order")
        overlay().showAllSupportedWaitingPopup(AcceptedTaxiProvider.JEENY, false) {}
        assertTrue(overlay().isWaitingPopupOwned())

        service.currentSettings = SettingsSnapshot(
            providerMode = ProviderMode.ALL_SUPPORTED,
            priceCondition = PriceCondition(false, PriceComparison.GREATER_OR_EQUAL, null),
            timeCondition = TimeCondition(null),
            blockedLocations = emptySet<String>(),
            rejectNonMatching = false,
            soundOnAccept = true,
            autoOpenMap = true
        )

        val jeenyTarget = android.view.accessibility.AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Directions"
            isVisibleToUser = true
            isEnabled = true
            setBoundsInScreen(android.graphics.Rect(100, 100, 400, 200))
        }
        service.freshDirectionsRootProvider = { jeenyTarget }
        service.directionsNodeClickPerformer = { true }

        val jeenyResult = service.executePostAcceptDirections(service.currentPostAcceptToken)
        org.junit.Assert.assertNotNull(jeenyResult)
        assertEquals(1, service.directionsClickCount)

        val petraTarget = android.view.accessibility.AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.PETRA_PACKAGE
            viewIdResourceName = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON
            isVisibleToUser = true
            isEnabled = true
            setBoundsInScreen(android.graphics.Rect(100, 100, 400, 200))
        }
        service.freshPetraNavigationRootProvider = { petraTarget }
        service.petraNavigationNodeClickPerformer = { true }

        val petraResult = service.executePetraPostAcceptNavigation(service.currentPetraPostAcceptToken)
        org.junit.Assert.assertNotNull(petraResult)
        assertEquals(1, service.petraNavigationClickCount)
    }
}

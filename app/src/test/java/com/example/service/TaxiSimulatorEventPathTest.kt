package com.example.service

import android.content.Context
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Android event -> acquisition -> unchanged scan/parse/match -> ACTION_CLICK integration.
 * Nodes are Robolectric fixtures; installed simulator APK/device runs are a separate validation. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TaxiSimulatorEventPathTest {
    private lateinit var service: ProductShellAccessibilityService
    private lateinit var context: Context
    private var pkg = TaxiTestIdentity.JEENY_TEST
    private var accepts = 0
    private var rejects = 0
    private val prefs get() = context.getSharedPreferences("taxi_clicker_prefs", 0)

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        AllSupportedWaitingController.clear()
        prefs.edit().clear().putString(TaxiAppPrefs.KEY_SELECTED_TAXI_APP, TaxiApp.ALL_SUPPORTED.name)
            .putBoolean("is_price_enabled", true).putBoolean("is_price_greater", true)
            .putBoolean("is_price_set", true).putFloat("price_condition", 3f)
            .putBoolean("is_time_set", true).putInt("time_condition", 10)
            .putBoolean("sound_on_accept", false).commit()
        service = Robolectric.buildService(ProductShellAccessibilityService::class.java).create().get()
        service.keepAliveStopper = {}
        ProductShellAccessibilityService.isOverlayActiveFlow.value = true
    }
    @After fun cleanup() {
        service.onDestroy()
        AllSupportedWaitingController.clear()
    }

    private fun node(text: String? = null, id: String? = null): AccessibilityNodeInfo =
        AccessibilityNodeInfo.obtain().apply {
            packageName = pkg; this.text = text
            id?.let { viewIdResourceName = "$pkg:id/$it" }
            isEnabled = true; isVisibleToUser = true
            setBoundsInScreen(Rect(10, 10, 300, 400))
        }
    private fun add(parent: AccessibilityNodeInfo, child: AccessibilityNodeInfo) {
        shadowOf(parent).addChild(child)
    }
    private fun card(
        fare: String? = "3.50",
        eta: String = "5 minutes",
        location: String = "University",
        acceptClickSucceeds: Boolean = true,
        jeenyFareText: String? = null,
        jeenyAcceptText: String = "Accept offer"
    ): AccessibilityNodeInfo {
        val petra = TaxiTestIdentity.packageName(pkg) == ProductShellAccessibilityService.PETRA_PACKAGE
        val root = node()
        val container = node(id = if (petra) "accept_reject_layout" else null); add(root, container)
        fare?.let {
            add(container, node(if (petra) it else jeenyFareText ?: "Estimated fare $it JOD", if (petra) "estimated_trip_price" else null))
        }
        add(container, node(eta, if (petra) "estimated_time_to_pick_up" else null))
        val locations = node(id = if (petra) "location_details_card_view" else null); add(container, locations)
        val pickup = node(location, if (petra) "pick_up_location_title_text" else null)
        if (!petra) add(locations, node().apply { contentDescription = "pick up icon" })
        add(locations, pickup)
        val accept = node(if (petra) "Accept" else jeenyAcceptText, "accept_button").apply { isClickable = true }
        val reject = node("Reject", "reject_button").apply { isClickable = true }
        add(container, accept); add(container, reject)
        shadowOf(accept).setOnPerformActionListener { action, _ ->
            if (action == AccessibilityNodeInfo.ACTION_CLICK && acceptClickSucceeds) { accepts++; true } else false
        }
        shadowOf(reject).setOnPerformActionListener { action, _ ->
            if (action == AccessibilityNodeInfo.ACTION_CLICK) { rejects++; true } else false
        }
        return root
    }
    private fun flexibleCard(
        fare: String = "3.50",
        currency: String = "JOD",
        currencyInUnrelatedSubtree: Boolean = false,
        currencyFirst: Boolean = false,
        sameNodeFareText: String? = null,
        includeFareLabel: Boolean = true
    ): AccessibilityNodeInfo {
        val root = node()
        val container = node(); add(root, container)
        val priceField = node(); add(container, priceField)
        if (includeFareLabel) add(priceField, node("Fare"))
        if (sameNodeFareText != null) {
            add(priceField, node(sameNodeFareText))
        } else {
            if (currencyFirst && !currencyInUnrelatedSubtree) add(priceField, node(currency))
            add(priceField, node(fare))
            if (currencyInUnrelatedSubtree) {
                val unrelated = node(); add(container, unrelated); add(unrelated, node(currency))
            } else if (!currencyFirst) {
                add(priceField, node(currency))
            }
        }
        add(container, node("5 minutes", "pickup_time"))
        val accept = node(id = "btn_accept").apply { isClickable = true }
        val reject = node(id = "btn_decline").apply { isClickable = true }
        add(container, accept); add(container, reject)
        shadowOf(accept).setOnPerformActionListener { action, _ ->
            if (action == AccessibilityNodeInfo.ACTION_CLICK) { accepts++; true } else false
        }
        shadowOf(reject).setOnPerformActionListener { action, _ ->
            if (action == AccessibilityNodeInfo.ACTION_CLICK) { rejects++; true } else false
        }
        return root
    }
    private fun event(root: AccessibilityNodeInfo) {
        shadowOf(service).setRootInActiveWindow(root)
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        event.packageName = pkg
        service.onAccessibilityEvent(event)
    }
    private fun useOneJodNineMinuteConditions() {
        prefs.edit().putFloat("price_condition", 1f).putInt("time_condition", 9).commit()
    }

    @Test fun `Jeeny simulator event reaches real accept action`() {
        event(card()); assertEquals(1, accepts); assertEquals(0, rejects)
    }
    @Test fun `Petra simulator event and resource aliases reach real accept action`() {
        pkg = TaxiTestIdentity.PETRA_TEST
        event(card()); assertEquals(1, accepts); assertEquals(0, rejects)
    }
    @Test fun `Jeeny semantic aliases still use the real Jeeny event path`() {
        event(flexibleCard()); assertEquals(1, accepts); assertEquals(0, rejects)
    }
    @Test fun `currency sibling order is irrelevant in the real shared scanner`() {
        useOneJodNineMinuteConditions()
        event(flexibleCard(fare = "1.95", currencyFirst = true))
        assertEquals(1, accepts)
        assertEquals(0, rejects)
    }
    @Test fun `Petra semantic aliases still use the real Petra event path`() {
        pkg = TaxiTestIdentity.PETRA_TEST
        event(flexibleCard()); assertEquals(1, accepts); assertEquals(0, rejects)
    }
    @Test fun `Petra flexible currency-first same-node fare reaches Accept`() {
        pkg = TaxiTestIdentity.PETRA_TEST
        useOneJodNineMinuteConditions()
        event(flexibleCard(sameNodeFareText = "JOD 1.95"))
        assertEquals(1, accepts)
    }
    @Test fun `Petra flexible amount-first same-node fare reaches Accept`() {
        pkg = TaxiTestIdentity.PETRA_TEST
        useOneJodNineMinuteConditions()
        event(flexibleCard(sameNodeFareText = "1.95 JOD"))
        assertEquals(1, accepts)
    }
    @Test fun `Arabic sibling currency validates Petra amount in the real scanner`() {
        pkg = TaxiTestIdentity.PETRA_TEST
        event(flexibleCard(currency = "د.أ")); assertEquals(1, accepts); assertEquals(0, rejects)
    }
    @Test fun `real Jeeny currency-first Arabic offer reaches matching Accept`() {
        pkg = ProductShellAccessibilityService.JEENY_PACKAGE
        useOneJodNineMinuteConditions()
        event(card(
            fare = "1.95",
            eta = "يبعد 6 دقائق",
            jeenyFareText = "JOD 1.95",
            jeenyAcceptText = "قبول العرض"
        ))
        assertEquals(195, ProductShellAccessibilityService.parsePriceMinorUnits("JOD 1.95"))
        assertEquals(6, ProductShellAccessibilityService.parseEtaMinutes("يبعد 6 دقائق"))
        assertEquals(1, accepts)
    }
    @Test fun `second real Jeeny currency-first fare reaches matching Accept`() {
        pkg = ProductShellAccessibilityService.JEENY_PACKAGE
        useOneJodNineMinuteConditions()
        event(card(fare = "1.83", eta = "يبعد 2 دقائق", jeenyFareText = "JOD 1.83"))
        assertEquals(183, ProductShellAccessibilityService.parsePriceMinorUnits("JOD 1.83"))
        assertEquals(1, accepts)
    }
    @Test fun `real Jeeny amount-first fare behaves identically`() {
        pkg = ProductShellAccessibilityService.JEENY_PACKAGE
        useOneJodNineMinuteConditions()
        event(card(fare = "1.95", eta = "يبعد 6 دقائق", jeenyFareText = "1.95 JOD"))
        assertEquals(1, accepts)
    }
    @Test fun `real Petra exact price id remains authoritative`() {
        pkg = ProductShellAccessibilityService.PETRA_PACKAGE
        useOneJodNineMinuteConditions()
        event(card(fare = "1.95", eta = "6 minutes"))
        assertEquals(1, accepts)
    }
    @Test fun `unrelated package remains rejected at the exact package gate`() {
        pkg = "com.example.unrelated"
        event(card())
        assertEquals(0, accepts)
        assertEquals(0, rejects)
    }
    @Test fun `currency in an unrelated subtree does not validate a Jeeny amount`() {
        event(flexibleCard(currencyInUnrelatedSubtree = true, includeFareLabel = false)); assertEquals(0, accepts); assertEquals(0, rejects)
    }
    @Test fun `currency in another offer container does not validate a Petra amount`() {
        pkg = TaxiTestIdentity.PETRA_TEST
        val root = flexibleCard(currency = "", currencyInUnrelatedSubtree = true)
        val otherContainer = node(); add(root, otherContainer); add(otherContainer, node("JOD"))
        event(root); assertEquals(0, accepts); assertEquals(0, rejects)
    }
    @Test fun `Jeeny nonmatching order reaches opt-in reject`() {
        prefs.edit().putBoolean("reject_order_with_x", true).commit()
        event(card(fare = "1.00")); assertEquals(0, accepts); assertEquals(1, rejects)
    }
    @Test fun `Petra nonmatching order reaches opt-in reject`() {
        pkg = TaxiTestIdentity.PETRA_TEST
        prefs.edit().putBoolean("reject_order_with_x", true).commit()
        event(card(eta = "20 minutes")); assertEquals(0, accepts); assertEquals(1, rejects)
    }
    @Test fun `blocked Jeeny pickup prevents both actions`() {
        prefs.edit().putStringSet("blocked_locations", setOf("Airport")).putBoolean("reject_order_with_x", true).commit()
        event(card(location = "Airport Road")); assertEquals(0, accepts); assertEquals(0, rejects)
    }
    @Test fun `blocked Petra pickup prevents both actions`() {
        pkg = TaxiTestIdentity.PETRA_TEST
        prefs.edit().putStringSet("blocked_locations", setOf("Airport")).putBoolean("reject_order_with_x", true).commit()
        event(card(location = "Airport Road")); assertEquals(0, accepts); assertEquals(0, rejects)
    }
    @Test fun `partial card waits for a later event with complete evidence`() {
        event(card(fare = null)); assertEquals(0, accepts)
        event(card()); assertEquals(1, accepts)
    }
    @Test fun `same order update does not create a second accept`() {
        event(card()); event(card()); assertEquals(1, accepts)
    }
    @Test fun `accept dispatched but unconfirmed does not enter waiting`() {
        event(card())
        assertEquals(1, accepts)
        assertFalse(AllSupportedWaitingController.current.isWaiting)
    }
    @Test fun `failed accept does not enter waiting`() {
        event(card(acceptClickSucceeds = false))
        assertEquals(0, accepts)
        assertFalse(AllSupportedWaitingController.current.isWaiting)
    }
    @Test fun `reject does not enter waiting`() {
        prefs.edit().putBoolean("reject_order_with_x", true).commit()
        event(card(fare = "1.00"))
        assertEquals(1, rejects)
        assertFalse(AllSupportedWaitingController.current.isWaiting)
    }
    @Test fun `waiting after Jeeny blocks new Jeeny and Petra offers`() {
        AllSupportedWaitingController.enter(AcceptedTaxiProvider.JEENY, "accepted")
        event(card())
        pkg = TaxiTestIdentity.PETRA_TEST
        event(card())
        assertEquals(0, accepts)
        assertEquals(0, rejects)
    }
    @Test fun `waiting after Petra blocks new Petra and Jeeny offers`() {
        AllSupportedWaitingController.enter(AcceptedTaxiProvider.PETRA, "accepted")
        pkg = TaxiTestIdentity.PETRA_TEST
        event(card())
        pkg = TaxiTestIdentity.JEENY_TEST
        event(card())
        assertEquals(0, accepts)
        assertEquals(0, rejects)
    }
    @Test fun `service reconnect preserves waiting and keeps both scanners blocked`() {
        AllSupportedWaitingController.enter(AcceptedTaxiProvider.JEENY, "accepted")
        service.onServiceConnected()
        event(card())
        pkg = TaxiTestIdentity.PETRA_TEST
        event(card())
        assertTrue(AllSupportedWaitingController.current.isWaiting)
        assertEquals(0, accepts)
        assertEquals(0, rejects)
    }
    @Test fun `Continue resumes Jeeny scanning without RUN`() {
        AllSupportedWaitingController.enter(AcceptedTaxiProvider.PETRA, "accepted")
        event(card())
        AllSupportedWaitingController.clear()
        event(card())
        assertEquals(1, accepts)
        assertTrue(ProductShellAccessibilityService.isOverlayActiveFlow.value)
    }
    @Test fun `Continue resumes Petra scanning without RUN`() {
        AllSupportedWaitingController.enter(AcceptedTaxiProvider.JEENY, "accepted")
        pkg = TaxiTestIdentity.PETRA_TEST
        event(card())
        AllSupportedWaitingController.clear()
        event(card())
        assertEquals(1, accepts)
        assertTrue(ProductShellAccessibilityService.isOverlayActiveFlow.value)
    }
    @Test fun `STOP blocks all real and external test package event processing`() {
        service.onStartCommand(android.content.Intent().setAction(ProductShellAccessibilityService.ACTION_STOP_OVERLAY), 0, 1)
        for (packageName in listOf(
            ProductShellAccessibilityService.JEENY_PACKAGE,
            TaxiTestIdentity.JEENY_TEST,
            ProductShellAccessibilityService.PETRA_PACKAGE,
            TaxiTestIdentity.PETRA_TEST
        )) {
            pkg = packageName
            event(card())
        }
        assertEquals(0, accepts)
        assertEquals(0, rejects)
    }
    @Test fun `provider selection blocks the other simulator`() {
        prefs.edit().putString(TaxiAppPrefs.KEY_SELECTED_TAXI_APP, TaxiApp.PETRA_RIDE.name).commit()
        event(card()); assertEquals(0, accepts)
        pkg = TaxiTestIdentity.PETRA_TEST
        event(card()); assertEquals(1, accepts)
    }
    @Test fun `Petra confirmed trip aliases clear the pending accept`() {
        pkg = TaxiTestIdentity.PETRA_TEST
        event(card()); assertNotNull(service.pendingPetraAccept)
        val trip = node(); add(trip, node("Active trip", "cancel_trip_card"))
        event(trip); assertNull(service.pendingPetraAccept)
    }
}

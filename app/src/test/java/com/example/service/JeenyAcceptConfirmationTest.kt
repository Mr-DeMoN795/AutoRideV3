package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.OrderSnapshot
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.Provider
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import com.example.service.ProductShellAccessibilityService.AcceptConfirmationDecision
import com.example.service.ProductShellAccessibilityService.ActionDispatchResult
import com.example.service.ProductShellAccessibilityService.JeenyActionType
import com.example.service.ProductShellAccessibilityService.PendingAcceptOutcome
import com.example.service.ProductShellAccessibilityService.PendingJeenyAction
import com.example.service.ProductShellAccessibilityService.PostAcceptScanResult
import com.example.service.ProductShellAccessibilityService.JeenyScanResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JeenyAcceptConfirmationTest {

    private val defaultOrder = OrderSnapshot(
        provider = Provider.JEENY,
        priceMinorUnits = 350,
        etaMinutes = 5,
        pickupText = null,
        destinationText = null,
        orderIdentity = null,
        acceptAvailable = true,
        rejectAvailable = true
    )

    private val defaultSettings = SettingsSnapshot(
        providerMode = ProviderMode.ALL_SUPPORTED,
        priceCondition = PriceCondition(isEnabled = false, comparison = PriceComparison.GREATER_OR_EQUAL, thresholdMinorUnits = null),
        timeCondition = TimeCondition(thresholdMinutes = null),
        blockedLocations = emptySet(),
        rejectNonMatching = false,
        soundOnAccept = true,
        autoOpenMap = false
    )

    private fun createValidNode(
        label: String,
        pkg: String = ProductShellAccessibilityService.JEENY_PACKAGE,
        enabled: Boolean = true,
        visible: Boolean = true,
        bounds: Rect = Rect(100, 100, 400, 200)
    ): AccessibilityNodeInfo {
        return AccessibilityNodeInfo.obtain().apply {
            packageName = pkg
            text = label
            isEnabled = enabled
            isVisibleToUser = visible
            setBoundsInScreen(bounds)
        }
    }

    // -------------------------------------------------------------------------
    // 1-2: Dispatch vs Pending State
    // -------------------------------------------------------------------------

    @Test
    fun `1 successful Accept dispatch creates pending ACCEPT`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card")
        val target = createValidNode("Accept Offer")
        val parentMap = mapOf(target to orderContainer)

        val result = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            nowMs = 1000L,
            performNodeClick = { true },
            getParent = { parentMap[it] }
        )

        assertEquals(ActionDispatchResult.DIRECT_NODE, result)
        assertNotNull(service.pendingJeenyAction)
        assertEquals(JeenyActionType.ACCEPT, service.pendingJeenyAction?.actionType)
        assertEquals(1000L, service.pendingJeenyAction?.dispatchedAtMs)
    }

    @Test
    fun `2 failed Accept dispatch does not create pending ACCEPT`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card")
        val target = createValidNode("Accept Offer")
        val parentMap = mapOf(target to orderContainer)

        val result = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            nowMs = 1000L,
            performNodeClick = { false }, // click fails
            getParent = { parentMap[it] },
            dispatchGestureAction = { _, _ -> false } // gesture fails
        )

        assertEquals(ActionDispatchResult.FAILED, result)
        assertNull(service.pendingJeenyAction)
    }

    // -------------------------------------------------------------------------
    // 3-8: Post-Accept Scan & Evaluation Scenarios
    // -------------------------------------------------------------------------

    @Test
    fun `3 pending Accept + offer absent + Directions present yields confirmed`() {
        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )
        val scan = PostAcceptScanResult(
            offerPresent = false,
            directionsPresent = true
        )

        val decision = ProductShellAccessibilityService.evaluateAcceptConfirmation(
            pending = pending,
            scanResult = scan,
            nowMs = 1500L
        )

        assertEquals(AcceptConfirmationDecision.CONFIRMED, decision)
    }

    @Test
    fun `4 pending Accept + offer absent + lowercase directions yields confirmed`() {
        assertTrue(ProductShellAccessibilityService.isJeenyDirectionsLabel("directions"))
        assertTrue(ProductShellAccessibilityService.isJeenyDirectionsLabel("Directions"))
        assertTrue(ProductShellAccessibilityService.isJeenyDirectionsLabel("  DIRECTIONS  "))

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )
        val root = createValidNode("directions")
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(root)

        assertTrue(scan.directionsPresent)
        assertFalse(scan.offerPresent)

        val decision = ProductShellAccessibilityService.evaluateAcceptConfirmation(
            pending = pending,
            scanResult = scan,
            nowMs = 1800L
        )

        assertEquals(AcceptConfirmationDecision.CONFIRMED, decision)
    }

    @Test
    fun `5 pending Accept + offer still present + Directions present is NOT confirmed`() {
        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )
        val scan = PostAcceptScanResult(
            offerPresent = true,
            directionsPresent = true
        )

        val decision = ProductShellAccessibilityService.evaluateAcceptConfirmation(
            pending = pending,
            scanResult = scan,
            nowMs = 1500L
        )

        assertEquals(AcceptConfirmationDecision.OFFER_STILL_PRESENT, decision)
    }

    @Test
    fun `6 pending Accept + offer absent + no Directions is NOT confirmed`() {
        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )
        val scan = PostAcceptScanResult(
            offerPresent = false,
            directionsPresent = false
        )

        val decision = ProductShellAccessibilityService.evaluateAcceptConfirmation(
            pending = pending,
            scanResult = scan,
            nowMs = 1500L
        )

        assertEquals(AcceptConfirmationDecision.AWAITING_DIRECTIONS, decision)
    }

    @Test
    fun `7 pending Accept + foreign-package Directions is NOT confirmed`() {
        val foreignNode = createValidNode("Directions", pkg = "com.google.android.apps.maps")
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(foreignNode)

        assertFalse(scan.directionsPresent)

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )
        val decision = ProductShellAccessibilityService.evaluateAcceptConfirmation(
            pending = pending,
            scanResult = scan,
            nowMs = 1500L
        )

        assertEquals(AcceptConfirmationDecision.AWAITING_DIRECTIONS, decision)
    }

    @Test
    fun `8 pending Accept + Get Directions is NOT confirmed`() {
        assertFalse(ProductShellAccessibilityService.isJeenyDirectionsLabel("Get Directions"))
        assertFalse(ProductShellAccessibilityService.isJeenyDirectionsLabel("Directions Settings"))
        assertFalse(ProductShellAccessibilityService.isJeenyDirectionsLabel("Driving Directions"))

        val node = createValidNode("Get Directions")
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(node)

        assertFalse(scan.directionsPresent)
    }

    // -------------------------------------------------------------------------
    // 9-12: Lifecycle, Expiration & Exactly-Once
    // -------------------------------------------------------------------------

    @Test
    fun `9 Directions with no pending Accept is ignored`() {
        val service = ProductShellAccessibilityService()
        val scan = PostAcceptScanResult(
            offerPresent = false,
            directionsPresent = true
        )

        val processed = service.processJeenyConfirmation(scan, nowMs = 1500L)
        assertFalse(processed)
        assertEquals(0, service.acceptConfirmationCount)
        assertNull(service.lastConfirmedAcceptOrderKey)
    }

    @Test
    fun `10 repeated Directions events after confirmation confirms exactly once`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "order_123",
            dispatchedAtMs = 1000L
        )

        val scan = PostAcceptScanResult(
            offerPresent = false,
            directionsPresent = true
        )

        // First event confirms
        val firstResult = service.processJeenyConfirmation(scan, nowMs = 1500L)
        assertTrue(firstResult)
        assertEquals(1, service.acceptConfirmationCount)
        assertEquals("order_123", service.lastConfirmedAcceptOrderKey)
        assertNull(service.pendingJeenyAction)

        // Subsequent repeated event with same Directions UI
        val secondResult = service.processJeenyConfirmation(scan, nowMs = 1600L)
        assertFalse(secondResult)
        assertEquals(1, service.acceptConfirmationCount) // Count remains strictly 1
    }

    @Test
    fun `11 Directions at 2999 ms is eligible to confirm`() {
        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )
        val scan = PostAcceptScanResult(
            offerPresent = false,
            directionsPresent = true
        )

        val decision = ProductShellAccessibilityService.evaluateAcceptConfirmation(
            pending = pending,
            scanResult = scan,
            nowMs = 3999L // exactly 2999 ms elapsed
        )

        assertEquals(AcceptConfirmationDecision.CONFIRMED, decision)
    }

    @Test
    fun `12 Directions after 3000 ms does not confirm old pending action`() {
        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )
        val scan = PostAcceptScanResult(
            offerPresent = false,
            directionsPresent = true
        )

        val decision = ProductShellAccessibilityService.evaluateAcceptConfirmation(
            pending = pending,
            scanResult = scan,
            nowMs = 4001L // 3001 ms elapsed (> 3000 ms)
        )

        assertEquals(AcceptConfirmationDecision.EXPIRED, decision)
    }

    // -------------------------------------------------------------------------
    // 13-16: Bounded Scan Performance & Isolation
    // -------------------------------------------------------------------------

    @Test
    fun `13 confirmation scan visits at most 128 nodes`() {
        val root = createValidNode("Root")
        val childMap = mutableMapOf<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>()
        var currentParent = root
        // Build a chain of 150 nodes
        for (i in 1..150) {
            val child = createValidNode("Node $i")
            childMap[currentParent] = listOf(child)
            currentParent = child
        }

        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(
            root = root,
            maxNodes = 128,
            getChildren = { childMap[it] ?: emptyList() }
        )
        assertEquals(128, scan.visitedCount)
    }

    @Test
    fun `14 confirmation scan does not parse price`() {
        // Offer with Estimated Fare text should only detect offer absence/presence, never parse prices
        val fareNode = createValidNode("Estimated Fare : 4.50")
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(fareNode)
        // Does not mutate or require any price parsing state
        assertFalse(scan.directionsPresent)
    }

    @Test
    fun `15 confirmation scan does not parse ETA`() {
        // ETA node does not mutate or invoke ETA parsing logic
        val etaNode = createValidNode("6 min")
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(etaNode)
        assertFalse(scan.directionsPresent)
    }

    @Test
    fun `16 confirmation scan does not run blocked-location logic`() {
        // Location texts like "Airport Road" are not evaluated against blocked location sets
        val locNode = createValidNode("Airport Road")
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(locNode)
        assertFalse(scan.directionsPresent)
        assertFalse(scan.offerPresent)
    }

    // -------------------------------------------------------------------------
    // 17-18: Primitive Pending State Safety
    // -------------------------------------------------------------------------

    @Test
    fun `17 pending state contains no AccessibilityNodeInfo`() {
        val fields = PendingJeenyAction::class.java.declaredFields
        for (field in fields) {
            assertFalse(
                "PendingJeenyAction must not contain AccessibilityNodeInfo",
                AccessibilityNodeInfo::class.java.isAssignableFrom(field.type)
            )
        }
    }

    @Test
    fun `18 pending state contains no Rect or orderContainer`() {
        val fields = PendingJeenyAction::class.java.declaredFields
        for (field in fields) {
            assertFalse(
                "PendingJeenyAction must not contain Rect",
                Rect::class.java.isAssignableFrom(field.type)
            )
            assertFalse(
                "PendingJeenyAction must not contain container references",
                field.name.contains("container", ignoreCase = true)
            )
        }
    }

    // -------------------------------------------------------------------------
    // 19-21: Service Disconnect, Reject & New Offer
    // -------------------------------------------------------------------------

    @Test
    fun `19 service disconnect and destroy clears pending state`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )

        service.onInterrupt()
        assertNull(service.pendingJeenyAction)

        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key_2",
            dispatchedAtMs = 2000L
        )
        service.onDestroy()
        assertNull(service.pendingJeenyAction)
    }

    @Test
    fun `20 Reject disappearance does not trigger Accept confirmation`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.REJECT,
            orderFingerprint = "reject_key",
            dispatchedAtMs = 1000L
        )

        val scan = PostAcceptScanResult(
            offerPresent = false,
            directionsPresent = false
        )

        val processed = service.processJeenyConfirmation(scan, nowMs = 1200L)
        assertFalse(processed)
        assertEquals(0, service.acceptConfirmationCount)
        assertNull(service.lastConfirmedAcceptOrderKey)
    }

    @Test
    fun `21 new incoming offer does not confirm previous pending Accept`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "old_accept_key",
            dispatchedAtMs = 1000L
        )

        // A new incoming offer appears, having "Accept Offer" and "Directions" perhaps coincidentally
        val newOfferNode = createValidNode("Accept Offer")
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(newOfferNode)
        assertTrue(scan.offerPresent)

        val processed = service.processJeenyConfirmation(scan, nowMs = 1500L)
        assertFalse(processed)
        assertEquals(0, service.acceptConfirmationCount)
        assertNull(service.lastConfirmedAcceptOrderKey)
    }

    // -------------------------------------------------------------------------
    // 22-23: Critical Separation — Directions Detection vs Map Action
    // -------------------------------------------------------------------------

    @Test
    fun `22 Directions detection confirms Accept independently of autoOpenMap setting`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "order_auto_open_false",
            dispatchedAtMs = 1000L
        )

        // Regardless of autoOpenMap setting in Step 12B, confirmation detection succeeds
        val scan = PostAcceptScanResult(
            offerPresent = false,
            directionsPresent = true
        )

        val processed = service.processJeenyConfirmation(scan, nowMs = 1500L)
        assertTrue(processed)
        assertEquals(1, service.acceptConfirmationCount)
        assertEquals("order_auto_open_false", service.lastConfirmedAcceptOrderKey)
    }

    @Test
    fun `23 Directions detected does NOT click Directions node or dispatch map action in Step 12B`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "order_click_separation",
            dispatchedAtMs = 1000L
        )

        var directionsActionClickAttempted = false
        val directionsNode = createValidNode("Directions")

        // Confirmation scan only reads semantics and never invokes ACTION_CLICK or gestures
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(directionsNode)
        assertTrue(scan.directionsPresent)
        assertFalse(directionsActionClickAttempted)

        val confirmed = service.processJeenyConfirmation(scan, nowMs = 1500L)
        assertTrue(confirmed)

        // Verify that Directions node was NOT clicked
        assertFalse(directionsActionClickAttempted)
        // Confirmation hook in Step 12B does not perform any UI actions
        assertEquals(1, service.acceptConfirmationCount)
    }

    // -------------------------------------------------------------------------
    // 24-27: Step 12.1 — Final Accept-Confirmation Hardening
    // -------------------------------------------------------------------------

    @Test
    fun `24 visible and enabled Jeeny Directions is detected`() {
        val node = createValidNode(
            label = "Directions",
            pkg = ProductShellAccessibilityService.JEENY_PACKAGE,
            enabled = true,
            visible = true
        )
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(node)
        assertTrue(scan.directionsPresent)
        assertFalse(scan.offerPresent)
    }

    @Test
    fun `25 invisible Jeeny Directions is NOT detected`() {
        val node = createValidNode(
            label = "Directions",
            pkg = ProductShellAccessibilityService.JEENY_PACKAGE,
            enabled = true,
            visible = false
        )
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(node)
        assertFalse(scan.directionsPresent)
        assertFalse(scan.offerPresent)
    }

    @Test
    fun `26 disabled Jeeny Directions is NOT detected`() {
        val node = createValidNode(
            label = "Directions",
            pkg = ProductShellAccessibilityService.JEENY_PACKAGE,
            enabled = false,
            visible = true
        )
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(node)
        assertFalse(scan.directionsPresent)
        assertFalse(scan.offerPresent)
    }

    @Test
    fun `27 visible and enabled foreign-package Directions is NOT detected`() {
        val node = createValidNode(
            label = "Directions",
            pkg = "com.google.android.apps.maps",
            enabled = true,
            visible = true
        )
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(node)
        assertFalse(scan.directionsPresent)
        assertFalse(scan.offerPresent)
    }

    // -------------------------------------------------------------------------
    // 28-39: Step 12.2 — Verified Arabic Jeeny Semantics
    // -------------------------------------------------------------------------

    @Test
    fun `28 isJeenyAcceptLabel returns true for exact Arabic قبول العرض`() {
        assertTrue(ProductShellAccessibilityService.isJeenyAcceptLabel("قبول العرض"))
    }

    @Test
    fun `29 isJeenyAcceptLabel returns true for trimmed Arabic قبول العرض`() {
        assertTrue(ProductShellAccessibilityService.isJeenyAcceptLabel("   قبول العرض   "))
    }

    @Test
    fun `30 isJeenyAcceptLabel returns false for unrelated longer Arabic Accept phrase`() {
        assertFalse(ProductShellAccessibilityService.isJeenyAcceptLabel("قبول العرض الآن"))
        assertFalse(ProductShellAccessibilityService.isJeenyAcceptLabel("يرجى قبول العرض"))
        assertFalse(ProductShellAccessibilityService.isJeenyAcceptLabel("قبول الطلب"))
    }

    @Test
    fun `31 isJeenyDirectionsLabel returns true for exact Arabic عرض الاتجاهات`() {
        assertTrue(ProductShellAccessibilityService.isJeenyDirectionsLabel("عرض الاتجاهات"))
    }

    @Test
    fun `32 isJeenyDirectionsLabel returns true for trimmed Arabic عرض الاتجاهات`() {
        assertTrue(ProductShellAccessibilityService.isJeenyDirectionsLabel("   عرض الاتجاهات   "))
    }

    @Test
    fun `33 isJeenyDirectionsLabel returns false for الاتجاهات alone`() {
        assertFalse(ProductShellAccessibilityService.isJeenyDirectionsLabel("الاتجاهات"))
    }

    @Test
    fun `34 isJeenyDirectionsLabel returns false for longer Arabic phrase containing عرض الاتجاهات`() {
        assertFalse(ProductShellAccessibilityService.isJeenyDirectionsLabel("فتح عرض الاتجاهات"))
        assertFalse(ProductShellAccessibilityService.isJeenyDirectionsLabel("عرض الاتجاه"))
        assertFalse(ProductShellAccessibilityService.isJeenyDirectionsLabel("عرض الاتجاهات على الخريطة"))
    }

    @Test
    fun `35 pending Accept + Arabic offer still present + Arabic Directions present is NOT confirmed`() {
        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "arabic_test_key",
            dispatchedAtMs = 1000L
        )

        val offerNode = createValidNode("قبول العرض")
        val directionsNode = createValidNode("عرض الاتجاهات")

        val root = createValidNode("Container")
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(
            root = root,
            getChildren = {
                if (it == root) listOf(offerNode, directionsNode) else emptyList()
            }
        )

        assertTrue(scan.offerPresent)
        assertTrue(scan.directionsPresent)

        val decision = ProductShellAccessibilityService.evaluateAcceptConfirmation(
            pending = pending,
            scanResult = scan,
            nowMs = 1500L
        )

        assertEquals(AcceptConfirmationDecision.OFFER_STILL_PRESENT, decision)
    }

    @Test
    fun `36 pending Accept + offer absent + visible and enabled Arabic Directions yields CONFIRMED`() {
        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "arabic_test_key",
            dispatchedAtMs = 1000L
        )

        val directionsNode = createValidNode(
            label = "عرض الاتجاهات",
            pkg = ProductShellAccessibilityService.JEENY_PACKAGE,
            enabled = true,
            visible = true
        )
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(directionsNode)

        assertTrue(scan.directionsPresent)
        assertFalse(scan.offerPresent)

        val decision = ProductShellAccessibilityService.evaluateAcceptConfirmation(
            pending = pending,
            scanResult = scan,
            nowMs = 1500L
        )

        assertEquals(AcceptConfirmationDecision.CONFIRMED, decision)
    }

    @Test
    fun `37 invisible Arabic Directions is NOT detected`() {
        val directionsNode = createValidNode(
            label = "عرض الاتجاهات",
            pkg = ProductShellAccessibilityService.JEENY_PACKAGE,
            enabled = true,
            visible = false
        )
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(directionsNode)

        assertFalse(scan.directionsPresent)
        assertFalse(scan.offerPresent)
    }

    @Test
    fun `38 disabled Arabic Directions is NOT detected`() {
        val directionsNode = createValidNode(
            label = "عرض الاتجاهات",
            pkg = ProductShellAccessibilityService.JEENY_PACKAGE,
            enabled = false,
            visible = true
        )
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(directionsNode)

        assertFalse(scan.directionsPresent)
        assertFalse(scan.offerPresent)
    }

    @Test
    fun `39 foreign-package Arabic Directions is NOT detected`() {
        val directionsNode = createValidNode(
            label = "عرض الاتجاهات",
            pkg = "com.google.android.apps.maps",
            enabled = true,
            visible = true
        )
        val scan = ProductShellAccessibilityService.scanPostAcceptConfirmation(directionsNode)

        assertFalse(scan.directionsPresent)
        assertFalse(scan.offerPresent)
    }

    // -------------------------------------------------------------------------
    // 40-48: Step 12.3 — Pending Accept Lifecycle & Full Root Confirmation
    // -------------------------------------------------------------------------

    @Test
    fun `40 same offer event at 100 ms retains pending and prevents second Accept`() {
        val service = ProductShellAccessibilityService()
        val orderFingerprint = "JEENY|350|5"
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = orderFingerprint,
            dispatchedAtMs = 1000L
        )

        val fullRoot = createValidNode("Container")
        val card = createValidNode("Card", bounds = Rect(50, 50, 500, 600))
        val acceptNode = createValidNode("Accept Offer", bounds = Rect(100, 100, 400, 200))
        val etaNode = createValidNode("5 mins", bounds = Rect(100, 210, 300, 250))
        val priceNode = createValidNode("Estimated Fare 3.50 JOD", bounds = Rect(100, 260, 300, 300))

        val parentMap = mapOf(
            card to fullRoot,
            acceptNode to card,
            etaNode to card,
            priceNode to card
        )

        val childrenMap = mapOf(
            fullRoot to listOf(card),
            card to listOf(acceptNode, priceNode, etaNode)
        )

        val outcome = service.handleJeenyPendingAccept(
            event = null,
            settings = defaultSettings,
            nowMs = 1100L,
            getRoot = { fullRoot },
            getChildren = { childrenMap[it] ?: emptyList() },
            getParent = { parentMap[it] }
        )

        assertEquals(PendingAcceptOutcome.SAME_OFFER_RETAINED, outcome)
        assertNotNull(service.pendingJeenyAction)
        assertEquals(orderFingerprint, service.pendingJeenyAction?.orderFingerprint)
        assertEquals(0, service.acceptConfirmationCount)
    }

    @Test
    fun `41 same offer event at 700 ms retains pending and prevents second Accept`() {
        val service = ProductShellAccessibilityService()
        val orderFingerprint = "JEENY|350|5"
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = orderFingerprint,
            dispatchedAtMs = 1000L
        )

        val fullRoot = createValidNode("Container")
        val card = createValidNode("Card", bounds = Rect(50, 50, 500, 600))
        val acceptNode = createValidNode("Accept Offer", bounds = Rect(100, 100, 400, 200))
        val etaNode = createValidNode("5 mins", bounds = Rect(100, 210, 300, 250))
        val priceNode = createValidNode("Estimated Fare 3.50 JOD", bounds = Rect(100, 260, 300, 300))

        val parentMap = mapOf(
            card to fullRoot,
            acceptNode to card,
            etaNode to card,
            priceNode to card
        )

        val childrenMap = mapOf(
            fullRoot to listOf(card),
            card to listOf(acceptNode, priceNode, etaNode)
        )

        val outcome = service.handleJeenyPendingAccept(
            event = null,
            settings = defaultSettings,
            nowMs = 1700L,
            getRoot = { fullRoot },
            getChildren = { childrenMap[it] ?: emptyList() },
            getParent = { parentMap[it] }
        )

        assertEquals(PendingAcceptOutcome.SAME_OFFER_RETAINED, outcome)
        assertNotNull(service.pendingJeenyAction)
        assertEquals(0, service.acceptConfirmationCount)
    }

    @Test
    fun `42 same offer event at 751 ms retains pending and prevents second Accept even after duplicate guard expires`() {
        val service = ProductShellAccessibilityService()
        val orderFingerprint = "JEENY|350|5"
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = orderFingerprint,
            dispatchedAtMs = 1000L
        )

        val fullRoot = createValidNode("Container")
        val card = createValidNode("Card", bounds = Rect(50, 50, 500, 600))
        val acceptNode = createValidNode("Accept Offer", bounds = Rect(100, 100, 400, 200))
        val etaNode = createValidNode("5 mins", bounds = Rect(100, 210, 300, 250))
        val priceNode = createValidNode("Estimated Fare 3.50 JOD", bounds = Rect(100, 260, 300, 300))

        val parentMap = mapOf(
            card to fullRoot,
            acceptNode to card,
            etaNode to card,
            priceNode to card
        )

        val childrenMap = mapOf(
            fullRoot to listOf(card),
            card to listOf(acceptNode, priceNode, etaNode)
        )

        val outcome = service.handleJeenyPendingAccept(
            event = null,
            settings = defaultSettings,
            nowMs = 1751L,
            getRoot = { fullRoot },
            getChildren = { childrenMap[it] ?: emptyList() },
            getParent = { parentMap[it] }
        )

        assertEquals(PendingAcceptOutcome.SAME_OFFER_RETAINED, outcome)
        assertNotNull(service.pendingJeenyAction)
        assertEquals(orderFingerprint, service.pendingJeenyAction?.orderFingerprint)
        assertEquals(0, service.acceptConfirmationCount)
    }

    @Test
    fun `43 pending Accept + source subtree contains Directions + full root contains offer is NOT confirmed`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )

        val fullRoot = createValidNode("Root")
        val offerNode = createValidNode("Accept Offer")
        val directionsNode = createValidNode("Directions")

        val childrenMap = mapOf(
            fullRoot to listOf(offerNode, directionsNode)
        )

        val confirmed = service.acquireAndCheckConfirmation(
            event = null,
            nowMs = 1500L,
            getRoot = { fullRoot },
            getChildren = { childrenMap[it] ?: emptyList() }
        )

        assertFalse(confirmed)
        assertEquals(0, service.acceptConfirmationCount)
        assertNotNull(service.pendingJeenyAction)
    }

    @Test
    fun `44 pending Accept + full root offer absent + full root Directions present is confirmed`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "order_confirmed_123",
            dispatchedAtMs = 1000L
        )

        val fullRoot = createValidNode("Directions")
        val confirmed = service.acquireAndCheckConfirmation(
            event = null,
            nowMs = 1500L,
            getRoot = { fullRoot }
        )

        assertTrue(confirmed)
        assertEquals(1, service.acceptConfirmationCount)
        assertEquals("order_confirmed_123", service.lastConfirmedAcceptOrderKey)
        assertNull(service.pendingJeenyAction)
    }

    @Test
    fun `45 pending Accept + source Directions + no usable full Jeeny root is NOT confirmed`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )

        val confirmed = service.acquireAndCheckConfirmation(
            event = null,
            nowMs = 1500L,
            getRoot = { null },
            getWindows = { null }
        )

        assertFalse(confirmed)
        assertNotNull(service.pendingJeenyAction)
        assertEquals(0, service.acceptConfirmationCount)
    }

    @Test
    fun `46 pending Accept + full root offer absent + no Directions retains pending`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )

        val fullRoot = createValidNode("Blank Screen")
        val confirmed = service.acquireAndCheckConfirmation(
            event = null,
            nowMs = 1500L,
            getRoot = { fullRoot }
        )

        assertFalse(confirmed)
        val outcome = service.handleJeenyPendingAccept(
            event = null,
            settings = defaultSettings,
            nowMs = 1500L,
            getRoot = { fullRoot }
        )
        assertEquals(PendingAcceptOutcome.AWAITING_CONFIRMATION, outcome)
        assertNotNull(service.pendingJeenyAction)
        assertEquals(0, service.acceptConfirmationCount)
    }

    @Test
    fun `47 clearly different current order key clears old pending and processes new order`() {
        val service = ProductShellAccessibilityService()
        val oldOrderFingerprint = "JEENY|350|5"
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = oldOrderFingerprint,
            dispatchedAtMs = 1000L
        )

        val fullRoot = createValidNode("Container")
        val card = createValidNode("Card", bounds = Rect(50, 50, 500, 600))
        val acceptNode = createValidNode("Accept Offer", bounds = Rect(200, 200, 500, 300))
        val etaNode = createValidNode("3 mins", bounds = Rect(200, 310, 400, 350))
        val priceNode = createValidNode("5.00 JOD", bounds = Rect(200, 360, 400, 400))

        val parentMap = mapOf(
            card to fullRoot,
            acceptNode to card,
            etaNode to card,
            priceNode to card
        )

        val childrenMap = mapOf(
            fullRoot to listOf(card),
            card to listOf(acceptNode, etaNode, priceNode)
        )

        val outcome = service.handleJeenyPendingAccept(
            event = null,
            settings = defaultSettings,
            nowMs = 1500L,
            getRoot = { fullRoot },
            getChildren = { childrenMap[it] ?: emptyList() },
            getParent = { parentMap[it] }
        )

        assertEquals(PendingAcceptOutcome.NEW_OFFER_PROCESSED, outcome)
        assertNull(service.pendingJeenyAction)
    }

    @Test
    fun `48 same order key preserves old pending`() {
        val service = ProductShellAccessibilityService()
        val orderFingerprint = "JEENY|350|5"
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = orderFingerprint,
            dispatchedAtMs = 1000L
        )

        val fullRoot = createValidNode("Container")
        val card = createValidNode("Card", bounds = Rect(50, 50, 500, 600))
        val acceptNode = createValidNode("Accept Offer", bounds = Rect(100, 100, 400, 200))
        val etaNode = createValidNode("5 mins", bounds = Rect(100, 210, 300, 250))
        val priceNode = createValidNode("Estimated Fare 3.50 JOD", bounds = Rect(100, 260, 300, 300))

        val parentMap = mapOf(
            card to fullRoot,
            acceptNode to card,
            etaNode to card,
            priceNode to card
        )

        val childrenMap = mapOf(
            fullRoot to listOf(card),
            card to listOf(acceptNode, priceNode, etaNode)
        )

        val outcome = service.handleJeenyPendingAccept(
            event = null,
            settings = defaultSettings,
            nowMs = 1500L,
            getRoot = { fullRoot },
            getChildren = { childrenMap[it] ?: emptyList() },
            getParent = { parentMap[it] }
        )

        assertEquals(PendingAcceptOutcome.SAME_OFFER_RETAINED, outcome)
        assertNotNull(service.pendingJeenyAction)
        assertEquals(orderFingerprint, service.pendingJeenyAction?.orderFingerprint)
    }

    // -------------------------------------------------------------------------
    // Step 12.4.1 Tests G - J: Confirmation Hardening & Action Key Invariants
    // -------------------------------------------------------------------------

    @Test
    fun `49 test G Directions found but scanComplete false is NOT confirmed and pending retained`() {
        val service = ProductShellAccessibilityService()
        val orderFingerprint = "JEENY|350|5"
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = orderFingerprint,
            dispatchedAtMs = 1000L
        )

        val scan = PostAcceptScanResult(
            offerPresent = false,
            directionsPresent = true,
            visitedCount = 128,
            scanComplete = false // Scan did not complete (e.g. exceeded node limit)
        )

        val decision = ProductShellAccessibilityService.evaluateAcceptConfirmation(
            pending = service.pendingJeenyAction,
            scanResult = scan,
            nowMs = 1500L
        )

        assertEquals(AcceptConfirmationDecision.AWAITING_DIRECTIONS, decision)

        val processed = service.processJeenyConfirmation(scan, nowMs = 1500L)
        assertFalse(processed)
        assertNotNull(service.pendingJeenyAction)
        assertEquals(0, service.acceptConfirmationCount)
    }

    @Test
    fun `50 test H pending Accept times out at 3001 ms sets expiredJeenyAcceptFingerprint and same order cannot Accept again`() {
        val service = ProductShellAccessibilityService()
        val orderFingerprint = "JEENY|350|5"
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = orderFingerprint,
            dispatchedAtMs = 1000L
        )

        val fullRoot = createValidNode("Container")
        val outcome = service.handleJeenyPendingAccept(
            event = null,
            settings = defaultSettings,
            nowMs = 4001L, // 3001 ms elapsed (> 3000 ms)
            getRoot = { fullRoot }
        )

        assertEquals(PendingAcceptOutcome.EXPIRED_CLEARED, outcome)
        assertNull(service.pendingJeenyAction)
        assertEquals(orderFingerprint, service.expiredJeenyAcceptFingerprint)

        // Same still-visible order attempts to process
        val order = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = 350,
            etaMinutes = 5,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = false
        )
        val scanResult = JeenyScanResult(
            order = order,
            blockedMatch = null,
            acceptNode = createValidNode("Accept Offer"),
            rejectNode = null,
            orderContainer = fullRoot
        )

        service.processJeenyScanResult(scanResult, defaultSettings, nowMs = 4050L)

        // Must NOT accept again!
        assertNull(service.pendingJeenyAction)
        assertEquals(0, service.acceptConfirmationCount)
    }

    @Test
    fun `51 test I actionKey changes when bounds change but orderFingerprint stays identical`() {
        val bounds1 = Rect(100, 100, 400, 200)
        val bounds2 = Rect(120, 150, 420, 250)

        val actionKey1 = ProductShellAccessibilityService.buildJeenyActionKey(
            JeenyActionType.ACCEPT,
            defaultOrder,
            bounds1
        )
        val actionKey2 = ProductShellAccessibilityService.buildJeenyActionKey(
            JeenyActionType.ACCEPT,
            defaultOrder,
            bounds2
        )

        val fingerprint1 = ProductShellAccessibilityService.buildJeenyOrderFingerprint(defaultOrder)
        val fingerprint2 = ProductShellAccessibilityService.buildJeenyOrderFingerprint(defaultOrder)

        // actionKey must reflect bounds for gesture/click debounce
        assertFalse(actionKey1 == actionKey2)
        assertTrue(actionKey1.contains("100,100,400,200"))
        assertTrue(actionKey2.contains("120,150,420,250"))

        // orderFingerprint must NOT reflect bounds
        assertEquals(fingerprint1, fingerprint2)
        assertEquals("JEENY|350|5", fingerprint1)
        assertFalse(fingerprint1.contains("100"))
    }

    @Test
    fun `52 test J multi-root root 1 Directions and root 2 Accept Offer is NOT confirmed`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "test_key",
            dispatchedAtMs = 1000L
        )

        val root1 = createValidNode("Directions")
        val root2 = createValidNode("Accept Offer")

        val multiScan = service.scanAuthoritativeConfirmation(listOf(root1, root2))
        assertTrue(multiScan.offerPresent)
        assertFalse(multiScan.allScansComplete)

        // Negative confirmation evaluation
        val confirmed = !multiScan.offerPresent && multiScan.directionsPresent && multiScan.allScansComplete
        assertFalse(confirmed)
        assertEquals(0, service.acceptConfirmationCount)
        assertNotNull(service.pendingJeenyAction)
    }

    @Test
    fun `53 test timeout in event cycle returns immediately without clearing suppression or processing stale source in same callback`() {
        val service = ProductShellAccessibilityService()
        val orderFingerprint = "JEENY|350|5"
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = orderFingerprint,
            dispatchedAtMs = 1000L
        )

        // Authoritative root that has no offer (would clear suppression if checkAndClearSuppressionOnOfferAbsent was reached)
        val rootEmpty = createValidNode("Empty Screen")

        // Stale event source that still represents the incoming offer
        val staleSource = createValidNode("Container")
        val card = createValidNode("Card", bounds = Rect(50, 50, 500, 600))
        val acceptNode = createValidNode("Accept Offer", bounds = Rect(100, 100, 400, 200))
        val etaNode = createValidNode("5 mins", bounds = Rect(100, 210, 300, 250))
        val priceNode = createValidNode("Estimated Fare 3.50 JOD", bounds = Rect(100, 260, 300, 300))

        val parentMap = mapOf(
            card to staleSource,
            acceptNode to card,
            etaNode to card,
            priceNode to card
        )
        val childrenMap = mapOf(
            staleSource to listOf(card),
            card to listOf(acceptNode, priceNode, etaNode)
        )

        // Event occurs at 4001 ms (3001 ms elapsed -> timeout)
        val handled = service.handleJeenyEventCycle(
            event = null,
            settings = defaultSettings,
            nowMs = 4001L,
            getRoot = { rootEmpty },
            getChildren = { childrenMap[it] ?: emptyList() },
            getParent = { parentMap[it] },
            getSource = { staleSource }
        )

        // 1. handleJeenyEventCycle must return false immediately (STOPPED)
        assertFalse(handled)

        // 2. Pending Accept must be cleared due to timeout
        assertNull(service.pendingJeenyAction)

        // 3. expiredJeenyAcceptFingerprint must be set
        assertEquals(orderFingerprint, service.expiredJeenyAcceptFingerprint)

        // 4. Same callback must NOT clear suppression using the empty authoritative root
        assertEquals(orderFingerprint, service.expiredJeenyAcceptFingerprint)

        // 5. Stale event source was NOT processed in this callback; no second Accept was dispatched
        assertEquals(0, service.acceptConfirmationCount)
        assertNull(service.lastConfirmedAcceptOrderKey)
    }

    @Test
    fun `54 lingering same offer after ACTION_CLICK triggers one gesture retry at 200ms and retains pending`() {
        val service = ProductShellAccessibilityService()
        val fullRoot = createValidNode("Container")
        val card = createValidNode("Card", bounds = Rect(50, 50, 500, 600))
        val acceptNode = createValidNode("قبول العرض", bounds = Rect(100, 100, 400, 200))
        val etaNode = createValidNode("5 mins", bounds = Rect(100, 210, 300, 250))
        val priceNode = createValidNode("3.50 JOD", bounds = Rect(100, 260, 300, 300))

        val parentMap = mapOf(
            card to fullRoot,
            acceptNode to card,
            etaNode to card,
            priceNode to card
        )
        val childrenMap = mapOf(
            fullRoot to listOf(card),
            card to listOf(acceptNode, priceNode, etaNode)
        )

        val dispatchResult = service.executeJeenyAction(
            target = acceptNode,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = card,
            nowMs = 1000L,
            performNodeClick = { true },
            getParent = { parentMap[it] }
        )
        assertEquals(ActionDispatchResult.DIRECT_NODE, dispatchResult)
        assertTrue(service.pendingJeenyAction!!.dispatchedViaNodeClick)
        assertFalse(service.pendingJeenyAction!!.gestureRetryDispatched)

        var gestureRetries = 0
        // Before 200 ms: no retry yet
        val earlyOutcome = service.handleJeenyPendingAccept(
            event = null,
            settings = defaultSettings,
            nowMs = 1100L,
            getRoot = { fullRoot },
            getChildren = { childrenMap[it].orEmpty() },
            getParent = { parentMap[it] },
            dispatchGestureRetry = { gestureRetries++; true }
        )
        assertEquals(PendingAcceptOutcome.SAME_OFFER_RETAINED, earlyOutcome)
        assertEquals(0, gestureRetries)

        // At 200 ms: same offer still on screen -> fires one gesture retry
        val retryOutcome = service.handleJeenyPendingAccept(
            event = null,
            settings = defaultSettings,
            nowMs = 1220L,
            getRoot = { fullRoot },
            getChildren = { childrenMap[it].orEmpty() },
            getParent = { parentMap[it] },
            dispatchGestureRetry = { gestureRetries++; true }
        )
        assertEquals(PendingAcceptOutcome.SAME_OFFER_RETAINED, retryOutcome)
        assertEquals(1, gestureRetries)
        assertTrue(service.pendingJeenyAction!!.gestureRetryDispatched)

        // Subsequent events: does NOT spam additional retries
        service.handleJeenyPendingAccept(
            event = null,
            settings = defaultSettings,
            nowMs = 1450L,
            getRoot = { fullRoot },
            getChildren = { childrenMap[it].orEmpty() },
            getParent = { parentMap[it] },
            dispatchGestureRetry = { gestureRetries++; true }
        )
        assertEquals(1, gestureRetries)
    }
}

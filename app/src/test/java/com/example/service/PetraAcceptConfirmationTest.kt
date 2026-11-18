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
import com.example.service.ProductShellAccessibilityService.PendingPetraAccept
import com.example.service.ProductShellAccessibilityService.PetraPendingAcceptOutcome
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
class PetraAcceptConfirmationTest {

    private val service = ProductShellAccessibilityService()

    private fun createSettings(
        rejectNonMatching: Boolean = false,
        maxEta: Int? = null,
        blockedLocations: Set<String> = emptySet(),
        priceEnabled: Boolean = false,
        priceThresholdMinorUnits: Int? = null
    ): SettingsSnapshot {
        return SettingsSnapshot(
            providerMode = ProviderMode.ALL_SUPPORTED,
            priceCondition = PriceCondition(
                isEnabled = priceEnabled,
                comparison = PriceComparison.GREATER_OR_EQUAL,
                thresholdMinorUnits = priceThresholdMinorUnits
            ),
            timeCondition = TimeCondition(thresholdMinutes = maxEta),
            blockedLocations = blockedLocations,
            rejectNonMatching = rejectNonMatching,
            soundOnAccept = false,
            autoOpenMap = false
        )
    }

    private fun createNode(
        id: String? = null,
        text: String? = null,
        desc: String? = null,
        pkg: String = ProductShellAccessibilityService.PETRA_PACKAGE,
        enabled: Boolean = true,
        visible: Boolean = true,
        clickable: Boolean = false,
        bounds: Rect? = null
    ): AccessibilityNodeInfo {
        return AccessibilityNodeInfo.obtain().apply {
            packageName = pkg
            id?.let { viewIdResourceName = it }
            text?.let { this.text = it }
            desc?.let { contentDescription = it }
            isEnabled = enabled
            isVisibleToUser = visible
            isClickable = clickable
            bounds?.let { setBoundsInScreen(it) }
        }
    }

    data class TestHierarchy(
        val root: AccessibilityNodeInfo,
        val container: AccessibilityNodeInfo,
        val acceptNode: AccessibilityNodeInfo?,
        val rejectNode: AccessibilityNodeInfo?,
        val children: Map<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>,
        val parents: Map<AccessibilityNodeInfo, AccessibilityNodeInfo>
    )

    private fun buildPetraOfferHierarchy(
        priceText: String? = "3.50",
        etaText: String? = "5 min",
        pickupText: String? = "7th Circle",
        destinationText: String? = "Abdali Mall",
        includeAccept: Boolean = true,
        includeReject: Boolean = true
    ): TestHierarchy {
        val rootPkg = ProductShellAccessibilityService.PETRA_PACKAGE
        val root = createNode(pkg = rootPkg)
        val container = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT, pkg = rootPkg)
        val priceNode = priceText?.let { createNode(id = ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TRIP_PRICE, text = it, pkg = rootPkg) }
        val etaNode = etaText?.let { createNode(id = ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TIME_TO_PICK_UP, text = it, pkg = rootPkg) }

        val acceptNode = if (includeAccept) {
            createNode(
                id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON,
                text = "Accept",
                pkg = rootPkg,
                clickable = true
            )
        } else null

        val rejectNode = if (includeReject) {
            createNode(
                id = ProductShellAccessibilityService.ID_PETRA_REJECT_BUTTON,
                text = "Reject",
                pkg = rootPkg,
                clickable = true
            )
        } else null

        val locationCard = createNode(id = ProductShellAccessibilityService.ID_PETRA_LOCATION_DETAILS_CARD_VIEW, pkg = rootPkg)
        val pickupNode = pickupText?.let { createNode(id = ProductShellAccessibilityService.ID_PETRA_PICK_UP_LOCATION_TITLE_TEXT, text = it, pkg = rootPkg) }
        val dropOffLayout = createNode(id = ProductShellAccessibilityService.ID_PETRA_DROP_OFF_CONTENT_LAYOUT, pkg = rootPkg)
        val destNode = destinationText?.let { createNode(id = ProductShellAccessibilityService.ID_PETRA_DROP_OFF_LOCATION_TITLE_LABEL, text = it, pkg = rootPkg) }

        val locationCardChildren = mutableListOf<AccessibilityNodeInfo>()
        pickupNode?.let { locationCardChildren.add(it) }
        locationCardChildren.add(dropOffLayout)

        val dropOffChildren = mutableListOf<AccessibilityNodeInfo>()
        destNode?.let { dropOffChildren.add(it) }

        val containerChildren = mutableListOf<AccessibilityNodeInfo>()
        priceNode?.let { containerChildren.add(it) }
        etaNode?.let { containerChildren.add(it) }
        acceptNode?.let { containerChildren.add(it) }
        rejectNode?.let { containerChildren.add(it) }
        containerChildren.add(locationCard)

        val rootChildren = listOf(container)

        val childrenMap = mutableMapOf<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>(
            root to rootChildren,
            container to containerChildren,
            locationCard to locationCardChildren,
            dropOffLayout to dropOffChildren
        )

        val parentMap = mutableMapOf<AccessibilityNodeInfo, AccessibilityNodeInfo>()
        for ((parent, children) in childrenMap) {
            for (child in children) {
                parentMap[child] = parent
            }
        }

        return TestHierarchy(root, container, acceptNode, rejectNode, childrenMap, parentMap)
    }

    private fun createStandardOrder(
        priceMinorUnits: Int? = 350,
        etaMinutes: Int? = 5
    ) = OrderSnapshot(
        provider = Provider.PETRA,
        priceMinorUnits = priceMinorUnits,
        etaMinutes = etaMinutes,
        pickupText = "7th Circle",
        destinationText = "Abdali Mall",
        orderIdentity = null,
        acceptAvailable = true,
        rejectAvailable = true
    )

    @Test
    fun `1 successful Accept creates pending Petra state`() {
        val hierarchy = buildPetraOfferHierarchy()
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )

        val result = service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1000L
        )

        assertTrue(result)
        assertNotNull(service.pendingPetraAccept)
        val expectedFingerprint = ProductShellAccessibilityService.buildPetraOrderFingerprint(scanResult.order)
        assertEquals(expectedFingerprint, service.pendingPetraAccept?.orderFingerprint)
        assertEquals(1000L, service.pendingPetraAccept?.dispatchedAtMs)
    }

    @Test
    fun `2 failed Accept creates no pending state`() {
        val hierarchy = buildPetraOfferHierarchy()
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )

        val result = service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { false },
            getParent = { null },
            nowMs = 1000L,
            getRoot = { null }
        )

        assertFalse(result)
        assertNull(service.pendingPetraAccept)
    }

    @Test
    fun `3 Reject creates no pending state`() {
        val hierarchy = buildPetraOfferHierarchy()
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )

        val result = service.attemptPetraReject(
            result = scanResult,
            performNodeClick = { true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1000L
        )

        assertTrue(result)
        assertNull(service.pendingPetraAccept)
    }

    @Test
    fun `4 same incoming offer remains yields not confirmed`() {
        val hierarchy = buildPetraOfferHierarchy(priceText = "3.50", etaText = "5 min")
        val order = createStandardOrder(priceMinorUnits = 350, etaMinutes = 5)
        val fingerprint = ProductShellAccessibilityService.buildPetraOrderFingerprint(order)
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 1500L,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] }
        )

        assertEquals(PetraPendingAcceptOutcome.SAME_OFFER_RETAINED, outcome)
        assertNotNull(service.pendingPetraAccept)
        assertEquals(fingerprint, service.pendingPetraAccept?.orderFingerprint)
        assertEquals(0, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `5 complete scan and cancel_trip_card and no offer yields confirmed`() {
        val fingerprint = "PETRA|350|5"
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val root = createNode()
        val cancelCard = createNode(id = ProductShellAccessibilityService.ID_PETRA_CANCEL_TRIP_CARD)
        val children = mapOf(root to listOf(cancelCard))

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 1500L,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() }
        )

        assertEquals(PetraPendingAcceptOutcome.CONFIRMED, outcome)
        assertNull(service.pendingPetraAccept)
        assertEquals(fingerprint, service.lastConfirmedPetraOrderKey)
        assertEquals(1, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `6 complete scan and trip_help_layout and no offer yields confirmed`() {
        val fingerprint = "PETRA|350|5"
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val root = createNode()
        val helpLayout = createNode(id = ProductShellAccessibilityService.ID_PETRA_TRIP_HELP_LAYOUT)
        val children = mapOf(root to listOf(helpLayout))

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 1500L,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() }
        )

        assertEquals(PetraPendingAcceptOutcome.CONFIRMED, outcome)
        assertNull(service.pendingPetraAccept)
        assertEquals(fingerprint, service.lastConfirmedPetraOrderKey)
        assertEquals(1, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `7 complete scan and navigate_with_google_button and no offer yields confirmed`() {
        val fingerprint = "PETRA|350|5"
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val root = createNode()
        val navButton = createNode(id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON)
        val children = mapOf(root to listOf(navButton))

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 1500L,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() }
        )

        assertEquals(PetraPendingAcceptOutcome.CONFIRMED, outcome)
        assertNull(service.pendingPetraAccept)
        assertEquals(fingerprint, service.lastConfirmedPetraOrderKey)
        assertEquals(1, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `8 anchor present but incoming offer still present yields not confirmed`() {
        val hierarchy = buildPetraOfferHierarchy(priceText = "3.50", etaText = "5 min")
        val order = createStandardOrder(priceMinorUnits = 350, etaMinutes = 5)
        val fingerprint = ProductShellAccessibilityService.buildPetraOrderFingerprint(order)
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val cancelCard = createNode(id = ProductShellAccessibilityService.ID_PETRA_CANCEL_TRIP_CARD)
        val updatedRootChildren = listOf(hierarchy.container, cancelCard)
        val childrenMap = hierarchy.children.toMutableMap()
        childrenMap[hierarchy.root] = updatedRootChildren

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 1500L,
            getRoot = { hierarchy.root },
            getChildren = { childrenMap[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] }
        )

        assertEquals(PetraPendingAcceptOutcome.SAME_OFFER_RETAINED, outcome)
        assertNotNull(service.pendingPetraAccept)
        assertEquals(0, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `9 truncated confirmation scan yields not confirmed`() {
        val fingerprint = "PETRA|350|5"
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val root = createNode()
        val cancelCard = createNode(id = ProductShellAccessibilityService.ID_PETRA_CANCEL_TRIP_CARD)

        // Generate 150 nodes to exceed MAX_PETRA_POST_ACCEPT_NODES (128)
        val extraNodes = (1..150).map { createNode(text = "Extra $it") }
        val rootChildren = mutableListOf(cancelCard)
        rootChildren.addAll(extraNodes)
        val childrenMap = mapOf(root to rootChildren)

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 1500L,
            getRoot = { root },
            getChildren = { childrenMap[it] ?: emptyList() }
        )

        assertEquals(PetraPendingAcceptOutcome.AWAITING_CONFIRMATION, outcome)
        assertNotNull(service.pendingPetraAccept)
        assertEquals(0, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `10 no usable authoritative root yields pending retained`() {
        val fingerprint = "PETRA|350|5"
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 1500L,
            getRoot = { null },
            getWindows = { emptyList() }
        )

        assertEquals(PetraPendingAcceptOutcome.NO_USABLE_ROOT_RETAINED, outcome)
        assertNotNull(service.pendingPetraAccept)
        assertEquals(0, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `11 exactly 3000ms yields confirmation allowed`() {
        val fingerprint = "PETRA|350|5"
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val root = createNode()
        val cancelCard = createNode(id = ProductShellAccessibilityService.ID_PETRA_CANCEL_TRIP_CARD)
        val children = mapOf(root to listOf(cancelCard))

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 4000L, // 3000 ms elapsed exactly
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() }
        )

        assertEquals(PetraPendingAcceptOutcome.CONFIRMED, outcome)
        assertNull(service.pendingPetraAccept)
        assertEquals(1, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `12 greater than 3000ms yields pending cleared and not confirmed`() {
        val fingerprint = "PETRA|350|5"
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val root = createNode()
        val cancelCard = createNode(id = ProductShellAccessibilityService.ID_PETRA_CANCEL_TRIP_CARD)
        val children = mapOf(root to listOf(cancelCard))

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 4001L, // 3001 ms elapsed (> 3000 ms)
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() }
        )

        assertEquals(PetraPendingAcceptOutcome.EXPIRED_CLEARED, outcome)
        assertNull(service.pendingPetraAccept)
        assertEquals(0, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `13 negative elapsed yields pending cleared`() {
        val fingerprint = "PETRA|350|5"
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val root = createNode()
        val cancelCard = createNode(id = ProductShellAccessibilityService.ID_PETRA_CANCEL_TRIP_CARD)
        val children = mapOf(root to listOf(cancelCard))

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 999L, // -1 ms elapsed
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() }
        )

        assertEquals(PetraPendingAcceptOutcome.EXPIRED_CLEARED, outcome)
        assertNull(service.pendingPetraAccept)
        assertEquals(0, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `14 different new offer clears old pending and may be processed normally`() {
        val oldFingerprint = "PETRA|350|5"
        service.pendingPetraAccept = PendingPetraAccept(oldFingerprint, 1000L)

        val newHierarchy = buildPetraOfferHierarchy(priceText = "5.00", etaText = "8 min")
        val settings = createSettings(maxEta = 10)
        var newOrderClicked = false

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = settings,
            nowMs = 1500L,
            getRoot = { newHierarchy.root },
            getChildren = { newHierarchy.children[it] ?: emptyList() },
            getParent = { newHierarchy.parents[it] },
            performNodeClick = {
                newOrderClicked = true
                true
            }
        )

        assertEquals(PetraPendingAcceptOutcome.NEW_OFFER_PROCESSED, outcome)
        assertTrue("New matching offer should be clicked", newOrderClicked)
        // A new successful Accept would create a new pending accept with new fingerprint
        assertNotNull(service.pendingPetraAccept)
        val newFingerprint = service.pendingPetraAccept?.orderFingerprint
        assertTrue("New pending should not be old fingerprint", newFingerprint != oldFingerprint)
    }

    @Test
    fun `15 service reset or destroy clears pending`() {
        service.pendingPetraAccept = PendingPetraAccept("PETRA|350|5", 1000L)
        assertNotNull(service.pendingPetraAccept)

        service.clearAllTransientState()
        assertNull("clearAllTransientState must clear pendingPetraAccept", service.pendingPetraAccept)

        service.pendingPetraAccept = PendingPetraAccept("PETRA|350|5", 1000L)
        assertNotNull(service.pendingPetraAccept)

        service.onInterrupt()
        assertNull("onInterrupt must clear pendingPetraAccept", service.pendingPetraAccept)

        service.pendingPetraAccept = PendingPetraAccept("PETRA|350|5", 1000L)
        service.onDestroy()
        assertNull("onDestroy must clear pendingPetraAccept", service.pendingPetraAccept)
    }

    @Test
    fun `16 repeated confirmation events do not confirm twice`() {
        val fingerprint = "PETRA|350|5"
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val root = createNode()
        val cancelCard = createNode(id = ProductShellAccessibilityService.ID_PETRA_CANCEL_TRIP_CARD)
        val children = mapOf(root to listOf(cancelCard))

        // Event 1 confirms
        val outcome1 = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 1200L,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() }
        )
        assertEquals(PetraPendingAcceptOutcome.CONFIRMED, outcome1)
        assertEquals(1, service.petraAcceptConfirmationCount)
        assertNull(service.pendingPetraAccept)

        // Event 2 with same screen
        val outcome2 = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 1500L,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() }
        )
        assertNull("No pending accept should result in null outcome", outcome2)
        assertEquals("Confirmation count should not increment twice", 1, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `17 hidden accept_reject_layout is NOT an incoming offer indicator`() {
        val hiddenLayout = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT,
            visible = false,
            enabled = true
        )
        assertFalse(
            "Hidden accept_reject_layout must not be an incoming offer indicator",
            service.isPetraIncomingOfferIndicator(hiddenLayout)
        )
    }

    @Test
    fun `18 disabled accept_reject_layout is NOT an incoming offer indicator`() {
        val disabledLayout = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT,
            visible = true,
            enabled = false
        )
        assertFalse(
            "Disabled accept_reject_layout must not be an incoming offer indicator",
            service.isPetraIncomingOfferIndicator(disabledLayout)
        )
    }

    @Test
    fun `19 visible plus enabled accept_reject_layout IS an incoming offer indicator`() {
        val visibleEnabledLayout = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT,
            visible = true,
            enabled = true
        )
        assertTrue(
            "Visible and enabled accept_reject_layout must be an incoming offer indicator",
            service.isPetraIncomingOfferIndicator(visibleEnabledLayout)
        )
    }

    @Test
    fun `20 hidden stale accept_reject_layout plus valid active-trip anchor plus complete scan yields confirmation succeeds`() {
        val fingerprint = "PETRA|350|5"
        service.pendingPetraAccept = PendingPetraAccept(fingerprint, 1000L)

        val root = createNode()
        val staleHiddenLayout = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT,
            visible = false,
            enabled = true
        )
        val cancelCard = createNode(id = ProductShellAccessibilityService.ID_PETRA_CANCEL_TRIP_CARD, visible = true, enabled = true)
        val children = mapOf(root to listOf(staleHiddenLayout, cancelCard))

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = createSettings(),
            nowMs = 1500L,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() }
        )

        assertEquals(PetraPendingAcceptOutcome.CONFIRMED, outcome)
        assertNull(service.pendingPetraAccept)
        assertEquals(fingerprint, service.lastConfirmedPetraOrderKey)
        assertEquals(1, service.petraAcceptConfirmationCount)
    }
}

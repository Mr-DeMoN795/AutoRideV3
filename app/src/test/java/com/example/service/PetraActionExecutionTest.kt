package com.example.service

import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.OrderMatcher
import com.example.automation.OrderSnapshot
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.Provider
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PetraActionExecutionTest {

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
        clickable: Boolean = false
    ): AccessibilityNodeInfo {
        return AccessibilityNodeInfo.obtain().apply {
            packageName = pkg
            id?.let { viewIdResourceName = it }
            text?.let { this.text = it }
            desc?.let { contentDescription = it }
            isEnabled = enabled
            isVisibleToUser = visible
            isClickable = clickable
        }
    }

    data class PetraHierarchy(
        val root: AccessibilityNodeInfo,
        val container: AccessibilityNodeInfo,
        val acceptNode: AccessibilityNodeInfo?,
        val rejectNode: AccessibilityNodeInfo?,
        val children: Map<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>,
        val parents: Map<AccessibilityNodeInfo, AccessibilityNodeInfo>
    )

    private fun buildPetraHierarchy(
        priceText: String? = "3.50",
        etaText: String? = "5 min",
        pickupText: String? = "7th Circle",
        destinationText: String? = "Abdali Mall",
        includeAccept: Boolean = true,
        includeReject: Boolean = true,
        rejectInsideContainer: Boolean = false,
        acceptPkg: String = ProductShellAccessibilityService.PETRA_PACKAGE,
        acceptEnabled: Boolean = true,
        acceptVisible: Boolean = true,
        rejectPkg: String = ProductShellAccessibilityService.PETRA_PACKAGE,
        rejectEnabled: Boolean = true,
        rejectVisible: Boolean = true,
        acceptOutsideContainer: Boolean = false
    ): PetraHierarchy {
        val rootPkg = ProductShellAccessibilityService.PETRA_PACKAGE
        val root = createNode(pkg = rootPkg)
        val container = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT, pkg = rootPkg)
        val priceNode = priceText?.let { createNode(id = ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TRIP_PRICE, text = it, pkg = rootPkg) }
        val etaNode = etaText?.let { createNode(id = ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TIME_TO_PICK_UP, text = it, pkg = rootPkg) }

        val acceptNode = if (includeAccept) {
            createNode(
                id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON,
                text = "Accept",
                pkg = acceptPkg,
                enabled = acceptEnabled,
                visible = acceptVisible
            )
        } else null

        val rejectNode = if (includeReject) {
            createNode(
                id = ProductShellAccessibilityService.ID_PETRA_REJECT_BUTTON,
                text = "Reject",
                pkg = rejectPkg,
                enabled = rejectEnabled,
                visible = rejectVisible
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
        if (!acceptOutsideContainer && acceptNode != null) {
            containerChildren.add(acceptNode)
        }
        if (rejectInsideContainer && rejectNode != null) {
            containerChildren.add(rejectNode)
        }
        containerChildren.add(locationCard)

        val rootChildren = mutableListOf<AccessibilityNodeInfo>()
        rootChildren.add(container)
        if (acceptOutsideContainer && acceptNode != null) {
            rootChildren.add(acceptNode)
        }
        if (!rejectInsideContainer && rejectNode != null) {
            rootChildren.add(rejectNode)
        }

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

        return PetraHierarchy(root, container, acceptNode, rejectNode, childrenMap, parentMap)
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
    fun `1 blocked order produces no click`() {
        val hierarchy = buildPetraHierarchy(
            pickupText = "Airport Road",
            destinationText = "Abdali Mall"
        )
        val settings = createSettings(
            blockedLocations = setOf("Airport"),
            maxEta = 10
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        val result = service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] },
            performNodeClick = { clicked.add(it); true }
        )

        assertNotNull(result)
        assertTrue(result!!.blocked)
        assertTrue("No click should occur on blocked order", clicked.isEmpty())
    }

    @Test
    fun `2 unevaluable order produces no click`() {
        val hierarchy = buildPetraHierarchy(
            priceText = null,
            etaText = "5 min"
        )
        val settings = createSettings(
            priceEnabled = true,
            priceThresholdMinorUnits = 500,
            maxEta = 10
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(priceMinorUnits = null, etaMinutes = 5),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container,
            scanComplete = true
        )

        // Verify: OrderMatcher.canEvaluate(result.order, settings) == false
        assertFalse(OrderMatcher.canEvaluate(scanResult.order, settings))

        val decisionResult = service.processPetraScanResult(
            result = scanResult,
            settings = settings,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] }
        )

        assertEquals(scanResult, decisionResult)
        assertSame(scanResult, decisionResult)
        assertTrue("No click should occur on unevaluable order", clicked.isEmpty())
    }

    @Test
    fun `3 matching order routes to Accept ACTION_CLICK once`() {
        val hierarchy = buildPetraHierarchy(
            priceText = "3.50",
            etaText = "5 min"
        )
        val settings = createSettings(maxEta = 10)
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        val result = service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] },
            performNodeClick = { clicked.add(it); true }
        )

        assertNotNull(result)
        assertTrue(OrderMatcher.matches(result!!.order, settings))
        assertEquals(1, clicked.size)
        assertEquals(hierarchy.acceptNode, clicked.first())
    }

    @Test
    fun `4 wrong-package Accept produces no click`() {
        val hierarchy = buildPetraHierarchy(
            acceptPkg = "com.other.app"
        )
        val settings = createSettings(maxEta = 10)
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] },
            performNodeClick = { clicked.add(it); true }
        )
        assertTrue("handlePetraEventCycle must produce no click for wrong-package accept", clicked.isEmpty())

        // Also verify attemptPetraAccept directly
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )
        val directClicked = mutableListOf<AccessibilityNodeInfo>()
        val accepted = service.attemptPetraAccept(
            scanResult,
            performNodeClick = { directClicked.add(it); true },
            getParent = { hierarchy.parents[it] }
        )
        assertFalse("attemptPetraAccept must reject wrong-package accept node", accepted)
        assertTrue("Direct click list must remain empty", directClicked.isEmpty())
    }

    @Test
    fun `5 invisible Accept produces no click`() {
        val hierarchy = buildPetraHierarchy(
            acceptVisible = false
        )
        val settings = createSettings(maxEta = 10)
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] },
            performNodeClick = { clicked.add(it); true }
        )
        assertTrue("handlePetraEventCycle must produce no click for invisible accept", clicked.isEmpty())

        // Also verify attemptPetraAccept directly
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )
        val directClicked = mutableListOf<AccessibilityNodeInfo>()
        val accepted = service.attemptPetraAccept(
            scanResult,
            performNodeClick = { directClicked.add(it); true },
            getParent = { hierarchy.parents[it] }
        )
        assertFalse("attemptPetraAccept must reject invisible accept node", accepted)
        assertTrue("Direct click list must remain empty", directClicked.isEmpty())
    }

    @Test
    fun `6 disabled Accept produces no click`() {
        val hierarchy = buildPetraHierarchy(
            acceptEnabled = false
        )
        val settings = createSettings(maxEta = 10)
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] },
            performNodeClick = { clicked.add(it); true }
        )
        assertTrue("handlePetraEventCycle must produce no click for disabled accept", clicked.isEmpty())

        // Also verify attemptPetraAccept directly
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )
        val directClicked = mutableListOf<AccessibilityNodeInfo>()
        val accepted = service.attemptPetraAccept(
            scanResult,
            performNodeClick = { directClicked.add(it); true },
            getParent = { hierarchy.parents[it] }
        )
        assertFalse("attemptPetraAccept must reject disabled accept node", accepted)
        assertTrue("Direct click list must remain empty", directClicked.isEmpty())
    }

    @Test
    fun `7 Accept outside orderContainer produces no click`() {
        val hierarchy = buildPetraHierarchy(
            acceptOutsideContainer = true
        )
        val settings = createSettings(maxEta = 10)
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] },
            performNodeClick = { clicked.add(it); true }
        )
        assertTrue("handlePetraEventCycle must produce no click for accept outside container", clicked.isEmpty())

        // Also verify attemptPetraAccept directly
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )
        val directClicked = mutableListOf<AccessibilityNodeInfo>()
        val accepted = service.attemptPetraAccept(
            scanResult,
            performNodeClick = { directClicked.add(it); true },
            getParent = { hierarchy.parents[it] }
        )
        assertFalse("attemptPetraAccept must reject accept outside container", accepted)
        assertTrue("Direct click list must remain empty", directClicked.isEmpty())
    }

    @Test
    fun `8 nonmatching order with Reject OFF produces no click`() {
        val hierarchy = buildPetraHierarchy(
            etaText = "15 min"
        )
        val settings = createSettings(
            maxEta = 5,
            rejectNonMatching = false
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        val result = service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] },
            performNodeClick = { clicked.add(it); true }
        )

        assertNotNull(result)
        assertFalse(OrderMatcher.matches(result!!.order, settings))
        assertTrue("Nonmatching order with reject OFF must produce no click", clicked.isEmpty())
    }

    @Test
    fun `9 nonmatching order with Reject ON and valid Reject routes to Reject once`() {
        val hierarchy = buildPetraHierarchy(
            etaText = "15 min"
        )
        val settings = createSettings(
            maxEta = 5,
            rejectNonMatching = true
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        val result = service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] },
            performNodeClick = { clicked.add(it); true }
        )

        assertNotNull(result)
        assertFalse(OrderMatcher.matches(result!!.order, settings))
        assertEquals(1, clicked.size)
        assertEquals(hierarchy.rejectNode, clicked.first())
    }

    @Test
    fun `10 Reject outside orderContainer is allowed`() {
        val hierarchy = buildPetraHierarchy(
            etaText = "15 min",
            rejectInsideContainer = false
        )
        val settings = createSettings(
            maxEta = 5,
            rejectNonMatching = true
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        val result = service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] },
            performNodeClick = { clicked.add(it); true }
        )

        assertNotNull(result)
        assertFalse(OrderMatcher.matches(result!!.order, settings))
        assertEquals(1, clicked.size)
        assertEquals(hierarchy.rejectNode, clicked.first())
    }

    @Test
    fun `11 missing Reject produces no click`() {
        val hierarchy = buildPetraHierarchy(
            etaText = "15 min",
            includeReject = false
        )
        val settings = createSettings(
            maxEta = 5,
            rejectNonMatching = true
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        val result = service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] },
            performNodeClick = { clicked.add(it); true }
        )

        assertNotNull(result)
        assertFalse(OrderMatcher.matches(result!!.order, settings))
        assertTrue("Missing reject node must produce no click", clicked.isEmpty())
    }

    @Test
    fun `12 wrong-package Reject produces no click`() {
        val hierarchy = buildPetraHierarchy(
            etaText = "15 min",
            rejectPkg = "com.other.app"
        )
        val settings = createSettings(
            maxEta = 5,
            rejectNonMatching = true
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { hierarchy.root },
            getChildren = { hierarchy.children[it] ?: emptyList() },
            getParent = { hierarchy.parents[it] },
            performNodeClick = { clicked.add(it); true }
        )
        assertTrue("handlePetraEventCycle must produce no click for wrong-package reject", clicked.isEmpty())

        // Also verify attemptPetraReject directly
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(etaMinutes = 15),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )
        val directClicked = mutableListOf<AccessibilityNodeInfo>()
        val rejected = service.attemptPetraReject(
            scanResult,
            performNodeClick = { directClicked.add(it); true }
        )
        assertFalse("attemptPetraReject must reject wrong-package reject node", rejected)
        assertTrue("Direct click list must remain empty", directClicked.isEmpty())
    }

    @Test
    fun `13 invisible or disabled Reject produces no click`() {
        // Sub-case A: invisible reject
        val invisibleHierarchy = buildPetraHierarchy(
            etaText = "15 min",
            rejectVisible = false
        )
        val settings = createSettings(
            maxEta = 5,
            rejectNonMatching = true
        )
        val clickedA = mutableListOf<AccessibilityNodeInfo>()

        service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { invisibleHierarchy.root },
            getChildren = { invisibleHierarchy.children[it] ?: emptyList() },
            getParent = { invisibleHierarchy.parents[it] },
            performNodeClick = { clickedA.add(it); true }
        )
        assertTrue("Invisible reject node must not be clicked in handlePetraEventCycle", clickedA.isEmpty())

        val invisibleScanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(etaMinutes = 15),
            blockedMatch = null,
            acceptNode = invisibleHierarchy.acceptNode,
            rejectNode = invisibleHierarchy.rejectNode,
            orderContainer = invisibleHierarchy.container
        )
        val directClickedA = mutableListOf<AccessibilityNodeInfo>()
        val rejectedA = service.attemptPetraReject(
            invisibleScanResult,
            performNodeClick = { directClickedA.add(it); true }
        )
        assertFalse("attemptPetraReject must reject invisible reject node", rejectedA)
        assertTrue(directClickedA.isEmpty())

        // Sub-case B: disabled reject
        val disabledHierarchy = buildPetraHierarchy(
            etaText = "15 min",
            rejectEnabled = false
        )
        val clickedB = mutableListOf<AccessibilityNodeInfo>()

        service.handlePetraEventCycle(
            event = null,
            settings = settings,
            getRoot = { disabledHierarchy.root },
            getChildren = { disabledHierarchy.children[it] ?: emptyList() },
            getParent = { disabledHierarchy.parents[it] },
            performNodeClick = { clickedB.add(it); true }
        )
        assertTrue("Disabled reject node must not be clicked in handlePetraEventCycle", clickedB.isEmpty())

        val disabledScanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(etaMinutes = 15),
            blockedMatch = null,
            acceptNode = disabledHierarchy.acceptNode,
            rejectNode = disabledHierarchy.rejectNode,
            orderContainer = disabledHierarchy.container
        )
        val directClickedB = mutableListOf<AccessibilityNodeInfo>()
        val rejectedB = service.attemptPetraReject(
            disabledScanResult,
            performNodeClick = { directClickedB.add(it); true }
        )
        assertFalse("attemptPetraReject must reject disabled reject node", rejectedB)
        assertTrue(directClickedB.isEmpty())
    }

    @Test
    fun `14 Accept direct fails yields clickable ancestor succeeds`() {
        val root = createNode()
        val container = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT)
        val clickableParent = createNode(clickable = true)
        val acceptButton = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON,
            text = "Accept",
            clickable = false
        )

        val parents = mapOf(
            acceptButton to clickableParent,
            clickableParent to container,
            container to root
        )

        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = acceptButton,
            rejectNode = null,
            orderContainer = container
        )

        val clicked = mutableListOf<AccessibilityNodeInfo>()
        val result = service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { node ->
                if (node == acceptButton) false else { clicked.add(node); true }
            },
            getParent = { parents[it] }
        )

        assertTrue("attemptPetraAccept should succeed via clickable ancestor", result)
        assertEquals(1, clicked.size)
        assertEquals(clickableParent, clicked.first())
        assertNotNull(service.lastPetraActionKey)
    }

    @Test
    fun `15 Accept ancestor search max 6`() {
        val root = createNode()
        val container = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT)
        val acceptButton = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON, text = "Accept")

        // Case A: 6th ancestor is clickable -> succeeds
        val a1 = createNode(clickable = false)
        val a2 = createNode(clickable = false)
        val a3 = createNode(clickable = false)
        val a4 = createNode(clickable = false)
        val a5 = createNode(clickable = false)
        val a6 = createNode(clickable = true)

        val parentsA = mapOf(
            acceptButton to a1,
            a1 to a2,
            a2 to a3,
            a3 to a4,
            a4 to a5,
            a5 to a6,
            a6 to container,
            container to root
        )

        val scanResultA = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = acceptButton,
            rejectNode = null,
            orderContainer = container
        )

        val clickedA = mutableListOf<AccessibilityNodeInfo>()
        val resultA = service.attemptPetraAccept(
            result = scanResultA,
            performNodeClick = { node ->
                if (node == acceptButton) false else { clickedA.add(node); true }
            },
            getParent = { parentsA[it] }
        )
        assertTrue("6th ancestor should be reached and clicked", resultA)
        assertEquals(1, clickedA.size)
        assertEquals(a6, clickedA.first())

        // Case B: 7th ancestor is clickable -> search stops at 6, fails
        service.clearAllTransientState()
        val a7 = createNode(clickable = true)
        val a6NonClickable = createNode(clickable = false)
        val parentsB = mapOf(
            acceptButton to a1,
            a1 to a2,
            a2 to a3,
            a3 to a4,
            a4 to a5,
            a5 to a6NonClickable,
            a6NonClickable to a7,
            a7 to container,
            container to root
        )
        val clickedB = mutableListOf<AccessibilityNodeInfo>()
        val resultB = service.attemptPetraAccept(
            result = scanResultA,
            performNodeClick = { node ->
                if (node == acceptButton) false else { clickedB.add(node); true }
            },
            getParent = { parentsB[it] }
        )
        assertFalse("7th ancestor should NOT be clicked as max search depth is 6", resultB)
        assertTrue(clickedB.isEmpty())
    }

    @Test
    fun `16 Accept never clicks orderContainer`() {
        val root = createNode()
        val container = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT,
            clickable = true
        )
        val acceptButton = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON,
            text = "Accept"
        )
        val parents = mapOf(
            acceptButton to container,
            container to root
        )

        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = acceptButton,
            rejectNode = null,
            orderContainer = container
        )

        val clicked = mutableListOf<AccessibilityNodeInfo>()
        val result = service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { node ->
                if (node == acceptButton) false else { clicked.add(node); true }
            },
            getParent = { parents[it] }
        )

        assertFalse("Accept must never click orderContainer itself", result)
        assertTrue(clicked.isEmpty())
    }

    @Test
    fun `17 Accept cannot escape orderContainer`() {
        val root = createNode(clickable = true)
        val outsideNode = createNode(clickable = true)
        val container = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT)
        val acceptButton = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON,
            text = "Accept"
        )

        val parents = mapOf(
            acceptButton to container,
            container to outsideNode,
            outsideNode to root
        )

        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = acceptButton,
            rejectNode = null,
            orderContainer = container
        )

        val clicked = mutableListOf<AccessibilityNodeInfo>()
        val result = service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { node ->
                if (node == acceptButton) false else { clicked.add(node); true }
            },
            getParent = { parents[it] }
        )

        assertFalse("Accept cannot escape orderContainer", result)
        assertTrue(clicked.isEmpty())
    }

    @Test
    fun `18 Reject direct fails yields clickable ancestor succeeds`() {
        val root = createNode()
        val container = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT)
        val clickableParent = createNode(clickable = true)
        val rejectButton = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_REJECT_BUTTON,
            text = "Reject"
        )

        val parents = mapOf(
            rejectButton to clickableParent,
            clickableParent to root,
            container to root
        )

        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = null,
            rejectNode = rejectButton,
            orderContainer = container
        )

        val clicked = mutableListOf<AccessibilityNodeInfo>()
        val result = service.attemptPetraReject(
            result = scanResult,
            performNodeClick = { node ->
                if (node == rejectButton) false else { clicked.add(node); true }
            },
            getParent = { parents[it] }
        )

        assertTrue("attemptPetraReject should succeed via clickable ancestor", result)
        assertEquals(1, clicked.size)
        assertEquals(clickableParent, clicked.first())
        assertNotNull(service.lastPetraActionKey)
    }

    @Test
    fun `19 Reject ancestor may be outside orderContainer`() {
        val root = createNode()
        val container = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT)
        val outsideAncestor = createNode(clickable = true)
        val rejectButton = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_REJECT_BUTTON,
            text = "Reject"
        )

        val parents = mapOf(
            rejectButton to outsideAncestor,
            outsideAncestor to root,
            container to root
        )

        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = null,
            rejectNode = rejectButton,
            orderContainer = container
        )

        val clicked = mutableListOf<AccessibilityNodeInfo>()
        val result = service.attemptPetraReject(
            result = scanResult,
            performNodeClick = { node ->
                if (node == rejectButton) false else { clicked.add(node); true }
            },
            getParent = { parents[it] }
        )

        assertTrue("Reject ancestor outside orderContainer is allowed", result)
        assertEquals(1, clicked.size)
        assertEquals(outsideAncestor, clicked.first())
    }

    @Test
    fun `20 Reject ancestor search max 6`() {
        val root = createNode()
        val container = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT)
        val rejectButton = createNode(id = ProductShellAccessibilityService.ID_PETRA_REJECT_BUTTON, text = "Reject")

        val r1 = createNode(clickable = false)
        val r2 = createNode(clickable = false)
        val r3 = createNode(clickable = false)
        val r4 = createNode(clickable = false)
        val r5 = createNode(clickable = false)
        val r6 = createNode(clickable = true)

        val parentsA = mapOf(
            rejectButton to r1,
            r1 to r2,
            r2 to r3,
            r3 to r4,
            r4 to r5,
            r5 to r6,
            r6 to root,
            container to root
        )

        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = null,
            rejectNode = rejectButton,
            orderContainer = container
        )

        val clickedA = mutableListOf<AccessibilityNodeInfo>()
        val resultA = service.attemptPetraReject(
            result = scanResult,
            performNodeClick = { node ->
                if (node == rejectButton) false else { clickedA.add(node); true }
            },
            getParent = { parentsA[it] }
        )
        assertTrue("6th reject ancestor should be reached and clicked", resultA)
        assertEquals(1, clickedA.size)
        assertEquals(r6, clickedA.first())

        service.clearAllTransientState()
        val r7 = createNode(clickable = true)
        val r6NonClickable = createNode(clickable = false)
        val parentsB = mapOf(
            rejectButton to r1,
            r1 to r2,
            r2 to r3,
            r3 to r4,
            r4 to r5,
            r5 to r6NonClickable,
            r6NonClickable to r7,
            r7 to root,
            container to root
        )
        val clickedB = mutableListOf<AccessibilityNodeInfo>()
        val resultB = service.attemptPetraReject(
            result = scanResult,
            performNodeClick = { node ->
                if (node == rejectButton) false else { clickedB.add(node); true }
            },
            getParent = { parentsB[it] }
        )
        assertFalse("7th reject ancestor should NOT be clicked", resultB)
        assertTrue(clickedB.isEmpty())
    }

    @Test
    fun `21 package change stops ancestor climb`() {
        val root = createNode()
        val container = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT)
        val rejectButton = createNode(id = ProductShellAccessibilityService.ID_PETRA_REJECT_BUTTON, text = "Reject")

        val p1 = createNode(pkg = ProductShellAccessibilityService.PETRA_PACKAGE, clickable = false)
        val p2Foreign = createNode(pkg = "com.other.foreign.app", clickable = false)
        val p3 = createNode(pkg = ProductShellAccessibilityService.PETRA_PACKAGE, clickable = true)

        val parents = mapOf(
            rejectButton to p1,
            p1 to p2Foreign,
            p2Foreign to p3,
            p3 to root,
            container to root
        )

        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = null,
            rejectNode = rejectButton,
            orderContainer = container
        )

        val clicked = mutableListOf<AccessibilityNodeInfo>()
        val result = service.attemptPetraReject(
            result = scanResult,
            performNodeClick = { node ->
                if (node == rejectButton) false else { clicked.add(node); true }
            },
            getParent = { parents[it] }
        )

        assertFalse("Package change must stop ancestor climb", result)
        assertTrue(clicked.isEmpty())
    }

    @Test
    fun `22 same Accept within less than 750ms yields second suppressed`() {
        val hierarchy = buildPetraHierarchy()
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        val firstResult = service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1000L
        )
        assertTrue("First accept should succeed", firstResult)
        assertEquals(1, clicked.size)
        assertEquals(1000L, service.lastPetraActionAtMs)

        val secondResult = service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1500L
        )
        assertFalse("Duplicate accept within 750ms must be suppressed", secondResult)
        assertEquals("No new click should occur", 1, clicked.size)
        assertEquals("Timestamp must remain from original success", 1000L, service.lastPetraActionAtMs)
    }

    @Test
    fun `23 same Reject within less than 750ms yields second suppressed`() {
        val hierarchy = buildPetraHierarchy()
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        val firstResult = service.attemptPetraReject(
            result = scanResult,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1000L
        )
        assertTrue("First reject should succeed", firstResult)
        assertEquals(1, clicked.size)
        assertEquals(1000L, service.lastPetraActionAtMs)

        val secondResult = service.attemptPetraReject(
            result = scanResult,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1749L
        )
        assertFalse("Duplicate reject within 750ms must be suppressed", secondResult)
        assertEquals("No new click should occur", 1, clicked.size)
        assertEquals("Timestamp must remain from original success", 1000L, service.lastPetraActionAtMs)
    }

    @Test
    fun `24 same action at greater or equal 750ms yields allowed`() {
        val hierarchy = buildPetraHierarchy()
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        val firstResult = service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1000L
        )
        assertTrue(firstResult)
        assertEquals(1, clicked.size)

        val secondResult = service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1750L
        )
        assertTrue("Action at >= 750ms must be allowed", secondResult)
        assertEquals(2, clicked.size)
        assertEquals(1750L, service.lastPetraActionAtMs)
    }

    @Test
    fun `25 failed click yields duplicate state NOT recorded`() {
        val hierarchy = buildPetraHierarchy()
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
            getParent = { hierarchy.parents[it] },
            nowMs = 1000L
        )

        assertFalse(result)
        assertNull("Failed click must not set lastPetraActionKey", service.lastPetraActionKey)
        assertEquals("Failed click must not update lastPetraActionAtMs", 0L, service.lastPetraActionAtMs)

        val clicked = mutableListOf<AccessibilityNodeInfo>()
        val retryResult = service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1010L
        )
        assertTrue(retryResult)
        assertEquals(1, clicked.size)
    }

    @Test
    fun `26 different Petra order inside 750ms yields allowed`() {
        val hierarchy = buildPetraHierarchy()
        val orderA = createStandardOrder(priceMinorUnits = 350, etaMinutes = 5)
        val orderB = createStandardOrder(priceMinorUnits = 500, etaMinutes = 8)

        val scanResultA = ProductShellAccessibilityService.PetraScanResult(
            order = orderA,
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )
        val scanResultB = ProductShellAccessibilityService.PetraScanResult(
            order = orderB,
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )

        val clicked = mutableListOf<AccessibilityNodeInfo>()
        val resultA = service.attemptPetraAccept(
            result = scanResultA,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1000L
        )
        assertTrue(resultA)
        assertEquals(1, clicked.size)

        val resultB = service.attemptPetraAccept(
            result = scanResultB,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1200L
        )
        assertTrue("Different order within 750ms must be allowed", resultB)
        assertEquals(2, clicked.size)
        assertEquals(1200L, service.lastPetraActionAtMs)
    }

    @Test
    fun `27 ACCEPT and REJECT keys are distinct`() {
        val hierarchy = buildPetraHierarchy()
        val order = createStandardOrder()
        val acceptNode = hierarchy.acceptNode!!
        val rejectNode = hierarchy.rejectNode!!

        val acceptKey = ProductShellAccessibilityService.buildPetraActionKey(
            ProductShellAccessibilityService.ACTION_TYPE_ACCEPT,
            order,
            acceptNode
        )
        val rejectKey = ProductShellAccessibilityService.buildPetraActionKey(
            ProductShellAccessibilityService.ACTION_TYPE_REJECT,
            order,
            rejectNode
        )

        assertTrue("Accept key must start with ACCEPT", acceptKey.startsWith("ACCEPT|"))
        assertTrue("Reject key must start with REJECT", rejectKey.startsWith("REJECT|"))
        assertFalse("ACCEPT and REJECT keys must be distinct", acceptKey == rejectKey)

        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = order,
            blockedMatch = null,
            acceptNode = acceptNode,
            rejectNode = rejectNode,
            orderContainer = hierarchy.container
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()
        service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1000L
        )
        assertEquals(1, clicked.size)

        val rejectResult = service.attemptPetraReject(
            result = scanResult,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1200L
        )
        assertTrue("Reject should not be suppressed by prior Accept", rejectResult)
        assertEquals(2, clicked.size)
    }

    @Test
    fun `28 service reset or destroy clears Petra duplicate state`() {
        val hierarchy = buildPetraHierarchy()
        val scanResult = ProductShellAccessibilityService.PetraScanResult(
            order = createStandardOrder(),
            blockedMatch = null,
            acceptNode = hierarchy.acceptNode,
            rejectNode = hierarchy.rejectNode,
            orderContainer = hierarchy.container
        )
        val clicked = mutableListOf<AccessibilityNodeInfo>()

        service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1000L
        )
        assertNotNull(service.lastPetraActionKey)
        assertEquals(1000L, service.lastPetraActionAtMs)

        service.onDestroy()

        assertNull("onDestroy must clear lastPetraActionKey", service.lastPetraActionKey)
        assertEquals("onDestroy must clear lastPetraActionAtMs", 0L, service.lastPetraActionAtMs)

        val retryResult = service.attemptPetraAccept(
            result = scanResult,
            performNodeClick = { clicked.add(it); true },
            getParent = { hierarchy.parents[it] },
            nowMs = 1200L
        )
        assertTrue("Action must be allowed after reset", retryResult)
        assertEquals(2, clicked.size)
    }
}

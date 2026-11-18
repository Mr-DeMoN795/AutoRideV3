package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PetraScannerTest {

    private val service = ProductShellAccessibilityService()

    private fun createNode(
        id: String? = null,
        text: String? = null,
        desc: String? = null,
        pkg: String = ProductShellAccessibilityService.PETRA_PACKAGE,
        enabled: Boolean = true,
        visible: Boolean = true
    ): AccessibilityNodeInfo {
        return AccessibilityNodeInfo.obtain().apply {
            packageName = pkg
            id?.let { viewIdResourceName = it }
            text?.let { this.text = it }
            desc?.let { contentDescription = it }
            isEnabled = enabled
            isVisibleToUser = visible
        }
    }

    private fun createSettings(
        providerMode: ProviderMode = ProviderMode.PETRA,
        priceEnabled: Boolean = false,
        priceThreshold: Int? = null,
        timeThreshold: Int? = null,
        blockedLocations: Set<String> = emptySet(),
        rejectNonMatching: Boolean = false
    ): SettingsSnapshot {
        return SettingsSnapshot(
            providerMode = providerMode,
            priceCondition = PriceCondition(
                isEnabled = priceEnabled,
                comparison = PriceComparison.GREATER_OR_EQUAL,
                thresholdMinorUnits = priceThreshold
            ),
            timeCondition = TimeCondition(thresholdMinutes = timeThreshold),
            blockedLocations = blockedLocations,
            rejectNonMatching = rejectNonMatching,
            soundOnAccept = true,
            autoOpenMap = false
        )
    }

    private fun buildStandardPetraHierarchy(
        priceText: String? = "3.50",
        etaText: String? = "5 min",
        pickupText: String? = "Airport Road",
        destinationText: String? = "Abdali Mall",
        includeAccept: Boolean = true,
        includeReject: Boolean = true,
        rejectInsideContainer: Boolean = false,
        rootPkg: String = ProductShellAccessibilityService.PETRA_PACKAGE
    ): Quadruple<AccessibilityNodeInfo, Map<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>, Map<AccessibilityNodeInfo, AccessibilityNodeInfo>, StandardPetraNodes> {
        val root = createNode(pkg = rootPkg)
        val container = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT, pkg = rootPkg)
        val priceNode = priceText?.let { createNode(id = ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TRIP_PRICE, text = it, pkg = rootPkg) }
        val etaNode = etaText?.let { createNode(id = ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TIME_TO_PICK_UP, text = it, pkg = rootPkg) }
        val acceptNode = if (includeAccept) createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON, text = "Accept", pkg = rootPkg) else null
        val rejectNode = if (includeReject) createNode(id = ProductShellAccessibilityService.ID_PETRA_REJECT_BUTTON, text = "Reject", pkg = rootPkg) else null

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
        if (rejectInsideContainer && rejectNode != null) {
            containerChildren.add(rejectNode)
        }
        containerChildren.add(locationCard)

        val rootChildren = mutableListOf<AccessibilityNodeInfo>()
        rootChildren.add(container)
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

        val nodes = StandardPetraNodes(
            root = root,
            container = container,
            priceNode = priceNode,
            etaNode = etaNode,
            acceptNode = acceptNode,
            rejectNode = rejectNode,
            pickupNode = pickupNode,
            destNode = destNode
        )

        return Quadruple(root, childrenMap, parentMap, nodes)
    }

    data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    data class StandardPetraNodes(
        val root: AccessibilityNodeInfo,
        val container: AccessibilityNodeInfo,
        val priceNode: AccessibilityNodeInfo?,
        val etaNode: AccessibilityNodeInfo?,
        val acceptNode: AccessibilityNodeInfo?,
        val rejectNode: AccessibilityNodeInfo?,
        val pickupNode: AccessibilityNodeInfo?,
        val destNode: AccessibilityNodeInfo?
    )

    // -------------------------------------------------------------------------
    // 1-5: Package and Provider Mode Routing
    // -------------------------------------------------------------------------

    @Test
    fun `1 correct Petra package is accepted`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(rootPkg = ProductShellAccessibilityService.PETRA_PACKAGE)
        val settings = createSettings(providerMode = ProviderMode.PETRA)

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertEquals(Provider.PETRA, result?.order?.provider)
    }

    @Test
    fun `2 wrong package is rejected immediately`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(rootPkg = "com.other.app")
        val settings = createSettings(providerMode = ProviderMode.PETRA)

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNull(result)
    }

    @Test
    fun `3 provider mode JEENY prevents Petra scanning`() {
        var rootCalled = false
        val (root, children, parents, _) = buildStandardPetraHierarchy()
        val settings = createSettings(providerMode = ProviderMode.JEENY)

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = {
                rootCalled = true
                root
            },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNull(result)
        assertFalse(rootCalled)
    }

    @Test
    fun `4 provider mode PETRA allows Petra scanning`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy()
        val settings = createSettings(providerMode = ProviderMode.PETRA)

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
    }

    @Test
    fun `5 ALL_SUPPORTED allows Petra scanning`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy()
        val settings = createSettings(providerMode = ProviderMode.ALL_SUPPORTED)

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
    }

    // -------------------------------------------------------------------------
    // 6-10: Order Container and Price Parsing
    // -------------------------------------------------------------------------

    @Test
    fun `6 exact accept_reject_layout is recognized`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy()
        val settings = createSettings()

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertEquals(nodes.container, result?.orderContainer)
    }

    @Test
    fun `7 exact estimated_trip_price is parsed`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(priceText = "4.50")
        val settings = createSettings()

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertEquals(450, result?.order?.priceMinorUnits)
    }

    @Test
    fun `8 price integer minor units are correct`() {
        val (root1, children1, parents1, _) = buildStandardPetraHierarchy(priceText = "10")
        val (root2, children2, parents2, _) = buildStandardPetraHierarchy(priceText = "3.5")
        val settings = createSettings()

        val result1 = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root1 },
            getChildren = { children1[it] ?: emptyList() },
            getParent = { parents1[it] },
            getSource = { null }
        )
        val result2 = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root2 },
            getChildren = { children2[it] ?: emptyList() },
            getParent = { parents2[it] },
            getSource = { null }
        )

        assertEquals(1000, result1?.order?.priceMinorUnits)
        assertEquals(350, result2?.order?.priceMinorUnits)
    }

    @Test
    fun `9 Arabic digit price parsing`() {
        val (root1, children1, parents1, _) = buildStandardPetraHierarchy(priceText = "٣.٥٠")
        val (root2, children2, parents2, _) = buildStandardPetraHierarchy(priceText = "١٠")
        val settings = createSettings()

        val result1 = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root1 },
            getChildren = { children1[it] ?: emptyList() },
            getParent = { parents1[it] },
            getSource = { null }
        )
        val result2 = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root2 },
            getChildren = { children2[it] ?: emptyList() },
            getParent = { parents2[it] },
            getSource = { null }
        )

        assertEquals(350, result1?.order?.priceMinorUnits)
        assertEquals(1000, result2?.order?.priceMinorUnits)
    }

    @Test
    fun `10 decimal price parsing`() {
        val (rootDot, childrenDot, parentsDot, _) = buildStandardPetraHierarchy(priceText = "3.50")
        val (rootComma, childrenComma, parentsComma, _) = buildStandardPetraHierarchy(priceText = "3,50")
        val (rootArabicComma, childrenArabicComma, parentsArabicComma, _) = buildStandardPetraHierarchy(priceText = "3٫50")
        val settings = createSettings()

        val resultDot = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { rootDot },
            getChildren = { childrenDot[it] ?: emptyList() },
            getParent = { parentsDot[it] },
            getSource = { null }
        )
        val resultComma = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { rootComma },
            getChildren = { childrenComma[it] ?: emptyList() },
            getParent = { parentsComma[it] },
            getSource = { null }
        )
        val resultArabicComma = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { rootArabicComma },
            getChildren = { childrenArabicComma[it] ?: emptyList() },
            getParent = { parentsArabicComma[it] },
            getSource = { null }
        )

        assertEquals(350, resultDot?.order?.priceMinorUnits)
        assertEquals(350, resultComma?.order?.priceMinorUnits)
        assertEquals(350, resultArabicComma?.order?.priceMinorUnits)
    }

    // -------------------------------------------------------------------------
    // 11-15: ETA and Price Requirements
    // -------------------------------------------------------------------------

    @Test
    fun `11 exact estimated_time_to_pick_up is parsed`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(etaText = "7 min")
        val settings = createSettings()

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertEquals(7, result?.order?.etaMinutes)
    }

    @Test
    fun `12 Arabic digit ETA parsing`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(etaText = "٥ دقائق")
        val settings = createSettings()

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertEquals(5, result?.order?.etaMinutes)
    }

    @Test
    fun `13 ETA missing yields incomplete and no order result`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(etaText = null)
        val settings = createSettings()

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNull(result)
    }

    @Test
    fun `14 price required and price missing yields incomplete`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(priceText = null)
        val settings = createSettings(priceEnabled = true, priceThreshold = 300)

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNull(result)
    }

    @Test
    fun `15 price disabled and price missing allows scanner to produce valid order`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(priceText = null)
        val settings = createSettings(priceEnabled = false)

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertNull(result?.order?.priceMinorUnits)
        assertEquals(5, result?.order?.etaMinutes)
    }

    // -------------------------------------------------------------------------
    // 16-19: Accept and Reject Identification & Correlation
    // -------------------------------------------------------------------------

    @Test
    fun `16 exact accept_button is recognized`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy()
        val settings = createSettings()

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertEquals(nodes.acceptNode, result?.acceptNode)
        assertTrue(result?.order?.acceptAvailable == true)
    }

    @Test
    fun `17 random Accept-like control outside valid order context is NOT accepted`() {
        val root = createNode()
        val outsideAccept = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON, text = "Accept")
        val container = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT)
        val priceNode = createNode(id = ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TRIP_PRICE, text = "3.50")
        val etaNode = createNode(id = ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TIME_TO_PICK_UP, text = "5 min")

        // outsideAccept is a child of root, NOT inside container!
        val rootChildren = listOf(container, outsideAccept)
        val containerChildren = listOf(priceNode, etaNode) // NO accept button inside container

        val childrenMap = mapOf(
            root to rootChildren,
            container to containerChildren
        )
        val parentMap = mapOf(
            container to root,
            outsideAccept to root,
            priceNode to container,
            etaNode to container
        )

        val settings = createSettings()
        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { childrenMap[it] ?: emptyList() },
            getParent = { parentMap[it] },
            getSource = { null }
        )

        // Must be null because Accept is not in the order container
        assertNull(result)
    }

    @Test
    fun `18 reject_button outside order container but in same authoritative Petra root is correlated correctly`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy(
            includeReject = true,
            rejectInsideContainer = false // Outside container!
        )
        val settings = createSettings()

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertEquals(nodes.rejectNode, result?.rejectNode)
        assertTrue(result?.order?.rejectAvailable == true)
    }

    @Test
    fun `19 Reject from a different wrong package root is NOT correlated`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(includeReject = false)
        val wrongPkgReject = createNode(id = ProductShellAccessibilityService.ID_PETRA_REJECT_BUTTON, text = "Reject", pkg = "com.other.app")
        val newRootChildren = (children[root] ?: emptyList()) + wrongPkgReject
        val newChildren = children + (root to newRootChildren)
        val newParents = parents + (wrongPkgReject to root)

        val settings = createSettings()
        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { newChildren[it] ?: emptyList() },
            getParent = { newParents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertNull(result?.rejectNode)
        assertFalse(result?.order?.rejectAvailable == true)
    }

    // -------------------------------------------------------------------------
    // 20-25: Location Scoping and Blocked Locations
    // -------------------------------------------------------------------------

    @Test
    fun `20 pickup text extracted from Petra location scope`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(pickupText = "7th Circle")
        val settings = createSettings()

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertEquals("7th Circle", result?.order?.pickupText)
    }

    @Test
    fun `21 destination text extracted from Petra location scope`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(destinationText = "Abdali Mall")
        val settings = createSettings()

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertEquals("Abdali Mall", result?.order?.destinationText)
    }

    @Test
    fun `22 blocked location inside pickup yields blocked match`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(pickupText = "Queen Alia Airport")
        val settings = createSettings(blockedLocations = setOf("Airport"))

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertTrue(result?.blocked == true)
        assertEquals("Airport", result?.blockedMatch?.configuredBlockedText)
    }

    @Test
    fun `23 blocked location inside destination yields blocked match`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(destinationText = "Sweifieh Village")
        val settings = createSettings(blockedLocations = setOf("Sweifieh"))

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertTrue(result?.blocked == true)
        assertEquals("Sweifieh", result?.blockedMatch?.configuredBlockedText)
    }

    @Test
    fun `24 blocked keyword in unrelated control outside location scope is NOT blocked`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(
            pickupText = "7th Circle",
            destinationText = "Abdali Mall"
        )
        // Add an unrelated control with blocked word "VIP"
        val unrelatedNode = createNode(id = "com.PetraRide_Captain:id/driver_status", text = "VIP Driver")
        val newRootChildren = (children[root] ?: emptyList()) + unrelatedNode
        val newChildren = children + (root to newRootChildren)
        val newParents = parents + (unrelatedNode to root)

        val settings = createSettings(blockedLocations = setOf("VIP"))

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { newChildren[it] ?: emptyList() },
            getParent = { newParents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertFalse(result?.blocked == true)
        assertNull(result?.blockedMatch)
    }

    @Test
    fun `25 empty blocked-location settings skip blocked-location work`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(pickupText = "Airport")
        val settings = createSettings(blockedLocations = emptySet())

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertFalse(result?.blocked == true)
        assertNull(result?.blockedMatch)
    }

    // -------------------------------------------------------------------------
    // 26-31: Fast Path, Active Root & Window Fallbacks
    // -------------------------------------------------------------------------

    @Test
    fun `26 complete event source path avoids root fallback`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy()
        val settings = createSettings()

        var getRootCalled = false
        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = {
                getRootCalled = true
                root
            },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { nodes.acceptNode } // Pass acceptNode as event.source
        )

        assertNotNull(result)
        assertFalse("getRoot should NOT be called when event.source path is complete", getRootCalled)
    }

    @Test
    fun `27 incomplete event source triggers rootInActiveWindow fallback`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy()
        val settings = createSettings(priceEnabled = true, priceThreshold = 300)

        // Event source is an unrelated node that does not have accept_reject_layout in ancestors
        val unrelatedSource = createNode(id = "com.PetraRide_Captain:id/unrelated_bar", text = "Hello")

        var getRootCalled = false
        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = {
                getRootCalled = true
                root
            },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { unrelatedSource }
        )

        assertNotNull(result)
        assertTrue("getRoot should be called when event.source path is incomplete", getRootCalled)
    }

    private fun createWindow(
        active: Boolean = true,
        focused: Boolean = false,
        rootNode: AccessibilityNodeInfo? = null
    ): AccessibilityWindowInfo {
        val window = AccessibilityWindowInfo.obtain()
        val shadow = org.robolectric.Shadows.shadowOf(window)
        shadow.setActive(active)
        shadow.setFocused(focused)
        rootNode?.let { shadow.setRoot(it) }
        return window
    }

    @Test
    fun `28 bad or null active root triggers window fallback`() {
        val (windowRoot, windowChildren, windowParents, _) = buildStandardPetraHierarchy()
        val settings = createSettings()

        var getWindowsCalled = false
        val window = createWindow(active = true, rootNode = windowRoot)

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { null }, // active root is null
            getWindows = {
                getWindowsCalled = true
                listOf(window)
            },
            getChildren = { windowChildren[it] ?: emptyList() },
            getParent = { windowParents[it] },
            getSource = { null }
        )

        assertTrue(getWindowsCalled)
        assertNotNull(result)
        assertEquals(Provider.PETRA, result?.order?.provider)
    }

    @Test
    fun `29 window fallback only uses active or focused Petra roots`() {
        val (activeRoot, children, parents, _) = buildStandardPetraHierarchy()
        val settings = createSettings()

        val inactiveWindow = createWindow(active = false, focused = false, rootNode = activeRoot)
        val activeWindow = createWindow(active = true, focused = false, rootNode = activeRoot)

        var getWindowsCalled = false
        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { null },
            getWindows = {
                getWindowsCalled = true
                listOf(inactiveWindow, activeWindow)
            },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertTrue(getWindowsCalled)
        assertNotNull(result)
    }

    @Test
    fun `30 window inspection stops at maximum 8`() {
        val settings = createSettings()
        // 9 eligible active/focused windows
        // Windows 1..8 have null root or non-Petra nodes
        // Window 9 has a valid Petra order hierarchy
        val (window9Root, window9Children, window9Parents, _) = buildStandardPetraHierarchy()
        var window9Inspected = false

        val windows = (1..8).map {
            createWindow(active = true, focused = false, rootNode = null)
        } + createWindow(active = true, focused = false, rootNode = window9Root)

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { null },
            getWindows = { windows },
            getChildren = { node ->
                if (node == window9Root) {
                    window9Inspected = true
                }
                window9Children[node] ?: emptyList()
            },
            getParent = { window9Parents[it] },
            getSource = { null }
        )

        assertFalse("Window 9 must not be inspected because maximum 8 eligible windows were reached", window9Inspected)
        assertNull("Result must be null because window 9 with valid order was never reached", result)
    }

    @Test
    fun `31 same root is not fully scanned twice`() {
        val (root, children, parents, _) = buildStandardPetraHierarchy(etaText = null) // missing ETA -> incomplete
        val settings = createSettings()

        val window = createWindow(active = true, focused = false, rootNode = root)

        var rootScanCount = 0
        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getWindows = { listOf(window) },
            getChildren = { node ->
                if (node == root) {
                    rootScanCount++
                }
                children[node] ?: emptyList()
            },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNull(result)
        assertEquals("activeRoot appearing in windows must not be scanned twice", 1, rootScanCount)
    }

    // -------------------------------------------------------------------------
    // 32-35: Limits, Bounds Exclusion & Zero Persistence
    // -------------------------------------------------------------------------

    @Test
    fun `32 bounded source scan never exceeds 64`() {
        val root = createNode(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT)
        val children = (1..80).map { createNode(text = "Node $it") }
        val childrenMap = mapOf(root to children)

        var visited = 0
        service.scanPetra(
            root = root,
            settings = createSettings(),
            maxNodes = ProductShellAccessibilityService.MAX_PETRA_SOURCE_VISITED_NODES,
            getChildren = { node ->
                visited++
                childrenMap[node] ?: emptyList()
            },
            isSourceScan = true
        )

        assertTrue("Visited count must not exceed 64", visited <= 64)
    }

    @Test
    fun `33 bounded full scan never exceeds 256`() {
        val root = createNode()
        val children = (1..300).map { createNode(text = "Node $it") }
        val childrenMap = mapOf(root to children)

        var visited = 0
        service.scanPetra(
            root = root,
            settings = createSettings(),
            maxNodes = ProductShellAccessibilityService.MAX_PETRA_VISITED_NODES,
            getChildren = { node ->
                visited++
                childrenMap[node] ?: emptyList()
            },
            isSourceScan = false
        )

        assertTrue("Visited count must not exceed 256", visited <= 256)
    }

    @Test
    fun `34 Petra fingerprint does not contain bounds`() {
        val order = OrderSnapshot(
            provider = Provider.PETRA,
            priceMinorUnits = 350,
            etaMinutes = 5,
            pickupText = "Airport Road",
            destinationText = "Abdali",
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = true
        )

        val fingerprint = ProductShellAccessibilityService.buildPetraOrderFingerprint(order)
        assertEquals("PETRA|350|5|airport road|abdali", fingerprint)
        assertFalse(fingerprint.contains(","))
        assertFalse(fingerprint.contains("Rect"))
    }

    @Test
    fun `35 no Petra AccessibilityNodeInfo or Rect is persisted in service fields`() {
        val fields = ProductShellAccessibilityService::class.java.declaredFields
        for (field in fields) {
            val name = field.name.lowercase()
            if (name.contains("petra")) {
                assertFalse(
                    "Field ${field.name} must not be AccessibilityNodeInfo",
                    AccessibilityNodeInfo::class.java.isAssignableFrom(field.type)
                )
                assertFalse(
                    "Field ${field.name} must not be Rect",
                    Rect::class.java.isAssignableFrom(field.type)
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // 36-41: Step 14.1.1 Hardening Regressions
    // -------------------------------------------------------------------------

    @Test
    fun `36 blocked intermediate stop in stop_points_recycler yields blocked match`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy(
            pickupText = "7th Circle",
            destinationText = "Abdali Mall"
        )
        val locationCard = children[nodes.container]!!.first { it.viewIdResourceName == ProductShellAccessibilityService.ID_PETRA_LOCATION_DETAILS_CARD_VIEW }
        val stopRecycler = createNode(id = ProductShellAccessibilityService.ID_PETRA_STOP_POINTS_RECYCLER)
        val stopItem = createNode(text = "Sweifieh Village")

        val newLocationChildren = children[locationCard]!! + stopRecycler
        val newChildren = children.toMutableMap()
        newChildren[locationCard] = newLocationChildren
        newChildren[stopRecycler] = listOf(stopItem)

        val newParents = parents.toMutableMap()
        newParents[stopRecycler] = locationCard
        newParents[stopItem] = stopRecycler

        val settings = createSettings(blockedLocations = setOf("Sweifieh"))

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { newChildren[it] ?: emptyList() },
            getParent = { newParents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertTrue(result?.blocked == true)
        assertEquals("Sweifieh", result?.blockedMatch?.configuredBlockedText)
        assertEquals("Sweifieh Village", result?.blockedMatch?.matchedOrderText)
    }

    @Test
    fun `37 disabled or invisible intermediate stop is NOT matched as blocked`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy(
            pickupText = "7th Circle",
            destinationText = "Abdali Mall"
        )
        val locationCard = children[nodes.container]!!.first { it.viewIdResourceName == ProductShellAccessibilityService.ID_PETRA_LOCATION_DETAILS_CARD_VIEW }
        val stopRecycler = createNode(id = ProductShellAccessibilityService.ID_PETRA_STOP_POINTS_RECYCLER)
        val stopItemInvisible = createNode(text = "Sweifieh Village", visible = false)

        val newLocationChildren = children[locationCard]!! + stopRecycler
        val newChildren = children.toMutableMap()
        newChildren[locationCard] = newLocationChildren
        newChildren[stopRecycler] = listOf(stopItemInvisible)

        val newParents = parents.toMutableMap()
        newParents[stopRecycler] = locationCard
        newParents[stopItemInvisible] = stopRecycler

        val settings = createSettings(blockedLocations = setOf("Sweifieh"))

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { newChildren[it] ?: emptyList() },
            getParent = { newParents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertFalse(result?.blocked == true)
        assertNull(result?.blockedMatch)
    }

    @Test
    fun `38 64-node truncation falls back to active root when blocked settings exist`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy(
            pickupText = "7th Circle",
            destinationText = "Abdali Mall"
        )
        val extraNodes = (1..70).map { createNode(text = "Extra Node $it") }
        val newContainerChildren = children[nodes.container]!! + extraNodes
        val newChildren = children.toMutableMap()
        newChildren[nodes.container] = newContainerChildren
        val newParents = parents.toMutableMap()
        for (extra in extraNodes) {
            newParents[extra] = nodes.container
        }

        val settings = createSettings(blockedLocations = setOf("Airport"))

        var activeRootScanned = false
        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = {
                activeRootScanned = true
                root
            },
            getChildren = { newChildren[it] ?: emptyList() },
            getParent = { newParents[it] },
            getSource = { nodes.acceptNode }
        )

        assertNotNull(result)
        assertTrue("Source scan was truncated and blocked settings exist; active root must be scanned as fallback", activeRootScanned)
        assertTrue(result?.scanComplete == true)
    }

    @Test
    fun `39 256-node truncated authoritative scan returns null when blocked settings exist`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy(
            pickupText = "7th Circle",
            destinationText = "Abdali Mall"
        )
        val extraNodes = (1..300).map { createNode(text = "Extra Node $it") }
        val newContainerChildren = children[nodes.container]!! + extraNodes
        val newChildren = children.toMutableMap()
        newChildren[nodes.container] = newContainerChildren
        val newParents = parents.toMutableMap()
        for (extra in extraNodes) {
            newParents[extra] = nodes.container
        }

        val settings = createSettings(blockedLocations = setOf("Airport"))

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getWindows = { null },
            getChildren = { newChildren[it] ?: emptyList() },
            getParent = { newParents[it] },
            getSource = { null }
        )

        assertNull("Truncated 256-node scan cannot be trusted when blocked settings exist; must return null", result)
    }

    @Test
    fun `40 early blocked match works even when truncated`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy(
            pickupText = "Airport Road",
            destinationText = "Abdali Mall"
        )
        val extraNodes = (1..70).map { createNode(text = "Extra Node $it") }
        val newChildren = children.toMutableMap()
        newChildren[nodes.destNode!!] = extraNodes
        val newParents = parents.toMutableMap()
        for (extra in extraNodes) {
            newParents[extra] = nodes.destNode
        }

        val settings = createSettings(blockedLocations = setOf("Airport"))

        val sourceResult = service.scanPetra(
            root = nodes.container,
            settings = settings,
            maxNodes = ProductShellAccessibilityService.MAX_PETRA_SOURCE_VISITED_NODES,
            getChildren = { newChildren[it] ?: emptyList() },
            getParent = { newParents[it] },
            isSourceScan = true
        )

        assertNotNull(sourceResult)
        assertFalse("Source scan should be truncated (scanComplete=false)", sourceResult!!.scanComplete)
        assertTrue("Early blocked match should be found despite truncation", sourceResult.blocked)
        assertEquals("Airport", sourceResult.blockedMatch?.configuredBlockedText)

        var activeRootScanned = false
        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = {
                activeRootScanned = true
                root
            },
            getChildren = { newChildren[it] ?: emptyList() },
            getParent = { newParents[it] },
            getSource = { nodes.acceptNode }
        )

        assertNotNull(result)
        assertTrue(result?.blocked == true)
        assertFalse("Active root should NOT be scanned because early blocked match was returned immediately", activeRootScanned)
    }

    @Test
    fun `41 empty blocked settings retain fast source path even when truncated`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy(
            pickupText = "7th Circle",
            destinationText = "Abdali Mall"
        )
        val extraNodes = (1..70).map { createNode(text = "Extra Node $it") }
        val newContainerChildren = children[nodes.container]!! + extraNodes
        val newChildren = children.toMutableMap()
        newChildren[nodes.container] = newContainerChildren
        val newParents = parents.toMutableMap()
        for (extra in extraNodes) {
            newParents[extra] = nodes.container
        }

        val settings = createSettings(blockedLocations = emptySet())

        var activeRootScanned = false
        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = {
                activeRootScanned = true
                root
            },
            getChildren = { newChildren[it] ?: emptyList() },
            getParent = { newParents[it] },
            getSource = { nodes.acceptNode }
        )

        assertNotNull(result)
        assertFalse("Active root should NOT be called when blocked settings are empty and source matches", activeRootScanned)
    }

    // -------------------------------------------------------------------------
    // 42-45: Step 14.1.2 Final Hardening Regressions
    // -------------------------------------------------------------------------

    @Test
    fun `42 hidden pickup text does NOT trigger blocked match`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy(
            pickupText = "Queen Alia Airport",
            destinationText = "Abdali Mall"
        )
        nodes.pickupNode!!.isVisibleToUser = false

        val settings = createSettings(blockedLocations = setOf("Airport"))

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertFalse("Hidden pickup must not trigger blocked match", result?.blocked == true)
        assertNull(result?.blockedMatch)
        assertEquals("Queen Alia Airport", result?.order?.pickupText)
    }

    @Test
    fun `43 disabled destination text does NOT trigger blocked match`() {
        val (root, children, parents, nodes) = buildStandardPetraHierarchy(
            pickupText = "7th Circle",
            destinationText = "Sweifieh Village"
        )
        nodes.destNode!!.isEnabled = false

        val settings = createSettings(blockedLocations = setOf("Sweifieh"))

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() },
            getParent = { parents[it] },
            getSource = { null }
        )

        assertNotNull(result)
        assertFalse("Disabled destination must not trigger blocked match", result?.blocked == true)
        assertNull(result?.blockedMatch)
        assertEquals("Sweifieh Village", result?.order?.destinationText)
    }

    @Test
    fun `44 at most one distinct Petra fallback root is scanned per event`() {
        val (activeRoot, activeChildren, activeParents, _) = buildStandardPetraHierarchy(etaText = null)
        val (fallback1Root, fallback1Children, fallback1Parents, fallback1Nodes) = buildStandardPetraHierarchy(
            pickupText = "7th Circle",
            destinationText = "Abdali Mall"
        )
        val extraNodes = (1..300).map { createNode(text = "Extra Node $it") }
        val newFallback1ContainerChildren = fallback1Children[fallback1Nodes.container]!! + extraNodes
        val newFallback1Children = fallback1Children.toMutableMap()
        newFallback1Children[fallback1Nodes.container] = newFallback1ContainerChildren
        val newFallback1Parents = fallback1Parents.toMutableMap()
        for (extra in extraNodes) {
            newFallback1Parents[extra] = fallback1Nodes.container
        }

        val (fallback2Root, fallback2Children, fallback2Parents, _) = buildStandardPetraHierarchy()

        val settings = createSettings(blockedLocations = setOf("Airport"))

        val window1 = createWindow(active = true, focused = false, rootNode = activeRoot)
        val window2 = createWindow(active = true, focused = false, rootNode = fallback1Root)
        val window3 = createWindow(active = true, focused = false, rootNode = fallback2Root)

        var fallback1Scanned = false
        var fallback2Scanned = false

        val allChildren = mutableMapOf<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>()
        allChildren.putAll(activeChildren)
        allChildren.putAll(newFallback1Children)
        allChildren.putAll(fallback2Children)

        val allParents = mutableMapOf<AccessibilityNodeInfo, AccessibilityNodeInfo>()
        allParents.putAll(activeParents)
        allParents.putAll(newFallback1Parents)
        allParents.putAll(fallback2Parents)

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { activeRoot },
            getWindows = { listOf(window1, window2, window3) },
            getChildren = { node ->
                if (node == fallback1Root) fallback1Scanned = true
                if (node == fallback2Root) fallback2Scanned = true
                allChildren[node] ?: emptyList()
            },
            getParent = { allParents[it] },
            getSource = { null }
        )

        assertTrue("Fallback root 1 must be scanned", fallback1Scanned)
        assertFalse("Fallback root 2 must NOT be scanned because at most one distinct fallback root is allowed", fallback2Scanned)
        assertNull("Result must be null because fallback root 1 was untrusted and no more fallback roots are allowed", result)
    }

    @Test
    fun `45 one distinct fallback root can succeed and avoids scanning later roots`() {
        val (activeRoot, activeChildren, activeParents, _) = buildStandardPetraHierarchy(etaText = null)
        val (fallback1Root, fallback1Children, fallback1Parents, _) = buildStandardPetraHierarchy(
            pickupText = "7th Circle",
            destinationText = "Abdali Mall"
        )
        val (fallback2Root, fallback2Children, fallback2Parents, _) = buildStandardPetraHierarchy(
            pickupText = "Airport",
            destinationText = "Abdali Mall"
        )

        val settings = createSettings(blockedLocations = setOf("Airport"))

        val window1 = createWindow(active = true, focused = false, rootNode = fallback1Root)
        val window2 = createWindow(active = true, focused = false, rootNode = fallback2Root)

        var fallback1Scanned = false
        var fallback2Scanned = false

        val allChildren = mutableMapOf<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>()
        allChildren.putAll(activeChildren)
        allChildren.putAll(fallback1Children)
        allChildren.putAll(fallback2Children)

        val allParents = mutableMapOf<AccessibilityNodeInfo, AccessibilityNodeInfo>()
        allParents.putAll(activeParents)
        allParents.putAll(fallback1Parents)
        allParents.putAll(fallback2Parents)

        val result = service.acquireAndScanPetra(
            event = null,
            settings = settings,
            getRoot = { activeRoot },
            getWindows = { listOf(window1, window2) },
            getChildren = { node ->
                if (node == fallback1Root) fallback1Scanned = true
                if (node == fallback2Root) fallback2Scanned = true
                allChildren[node] ?: emptyList()
            },
            getParent = { allParents[it] },
            getSource = { null }
        )

        assertTrue("Fallback root 1 must be scanned", fallback1Scanned)
        assertFalse("Fallback root 2 must NOT be scanned", fallback2Scanned)
        assertNotNull("Result must succeed from fallback root 1", result)
        assertEquals("7th Circle", result?.order?.pickupText)
        assertFalse(result?.blocked == true)
    }
}

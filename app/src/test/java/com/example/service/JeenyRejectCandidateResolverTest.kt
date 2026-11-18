package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.OrderMatcher
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import com.example.service.ProductShellAccessibilityService.ActionDispatchResult
import com.example.service.ProductShellAccessibilityService.JeenyActionType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JeenyRejectCandidateResolverTest {
    private val service = ProductShellAccessibilityService()

    private val rejectEnabledSettings = SettingsSnapshot(
        providerMode = ProviderMode.ALL_SUPPORTED,
        priceCondition = PriceCondition(true, PriceComparison.GREATER_OR_EQUAL, 200),
        timeCondition = TimeCondition(5),
        blockedLocations = emptySet(),
        rejectNonMatching = true,
        soundOnAccept = false,
        autoOpenMap = false
    )

    @Before fun setUp() = LastTaxiScanDiagnostics.clear()
    @After fun tearDown() = LastTaxiScanDiagnostics.clear()

    private fun node(
        text: String? = null,
        desc: String? = null,
        id: String? = null,
        clickable: Boolean = false,
        bounds: Rect = Rect(0, 0, 1080, 2200),
        pkg: String = ProductShellAccessibilityService.JEENY_PACKAGE
    ) = AccessibilityNodeInfo.obtain().apply {
        packageName = pkg
        this.text = text
        contentDescription = desc
        viewIdResourceName = id
        isClickable = clickable
        isEnabled = true
        isVisibleToUser = true
        setBoundsInScreen(bounds)
    }

    private data class ComposeOrderCardTree(
        val root: AccessibilityNodeInfo,
        val headerMenuIcon: AccessibilityNodeInfo,
        val sheet: AccessibilityNodeInfo,
        val contentColumn: AccessibilityNodeInfo,
        val xButton: AccessibilityNodeInfo?,
        val acceptButton: AccessibilityNodeInfo,
        val children: Map<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>,
        val parents: Map<AccessibilityNodeInfo, AccessibilityNodeInfo>
    )

    private fun buildLiveStyleJeenyTree(
        xText: String? = null,
        xDesc: String? = null,
        xId: String? = null,
        xClickable: Boolean = true,
        includeX: Boolean = true,
        xInsideOuterSheetOnly: Boolean = true,
        flatUnderRoot: Boolean = false,
        fareText: String = "JOD 1.20"
    ): ComposeOrderCardTree {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        val header = node(
            id = "me.com.easytaxista:id/cl_header_bar_view_compose",
            bounds = Rect(0, 60, 1080, 220)
        )
        val stopButton = node(text = "إيقاف", clickable = true, bounds = Rect(40, 80, 280, 190))
        val wallet = node(text = "+ JOD 4.75", bounds = Rect(350, 80, 720, 190))
        val headerMenuIcon = node(clickable = true, bounds = Rect(890, 80, 1010, 200))

        val sheet = node(bounds = Rect(0, 880, 1080, 2320))
        val xButton = if (includeX) {
            node(
                text = xText,
                desc = xDesc,
                id = xId,
                clickable = xClickable,
                bounds = Rect(56, 920, 168, 1032)
            )
        } else {
            null
        }
        val contentColumn = node(bounds = Rect(0, 920, 1080, 2320))
        val ecolitePill = node(text = "Ecolite", clickable = true, bounds = Rect(790, 930, 1010, 1010))
        val eta = node(text = "يبعُد 1 دقائق", bounds = Rect(520, 1080, 1020, 1170))
        val distance = node(text = "يبعُد 846م", bounds = Rect(760, 1190, 1020, 1260))
        val fare = node(text = fareText, bounds = Rect(760, 1340, 1020, 1430))
        val pickupDot = node(desc = "Pick Up Icon", clickable = false, bounds = Rect(950, 1520, 1010, 1580))
        val pickupAddr = node(text = "شارع شجرة الدر، 22", bounds = Rect(420, 1520, 930, 1590))
        val dropoffDot = node(desc = "Destination Icon", clickable = false, bounds = Rect(950, 1660, 1010, 1720))
        val dropoffAddr = node(text = "Near Tariaq Bedon Esm", bounds = Rect(360, 1660, 930, 1730))
        val accept = node(text = "قبول العرض", clickable = true, bounds = Rect(56, 2080, 1024, 2220))

        val children = mutableMapOf<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>()
        val parents = mutableMapOf<AccessibilityNodeInfo, AccessibilityNodeInfo>()

        children[header] = listOf(stopButton, wallet, headerMenuIcon)
        listOf(stopButton, wallet, headerMenuIcon).forEach { parents[it] = header }

        val contentChildren = mutableListOf(ecolitePill, eta, distance, fare, pickupDot, pickupAddr, dropoffDot, dropoffAddr, accept)
        if (xButton != null && !xInsideOuterSheetOnly && !flatUnderRoot) {
            contentChildren.add(0, xButton)
        }
        children[contentColumn] = contentChildren
        contentChildren.forEach { parents[it] = contentColumn }

        if (flatUnderRoot) {
            val rootKids = mutableListOf(header)
            if (xButton != null) {
                rootKids.add(xButton)
                parents[xButton] = root
            }
            rootKids.add(contentColumn)
            children[root] = rootKids
            parents[header] = root
            parents[contentColumn] = root
        } else {
            val sheetKids = mutableListOf<AccessibilityNodeInfo>()
            if (xButton != null && xInsideOuterSheetOnly) {
                sheetKids.add(xButton)
                parents[xButton] = sheet
            }
            sheetKids.add(contentColumn)
            children[sheet] = sheetKids
            parents[contentColumn] = sheet

            children[root] = listOf(header, sheet)
            parents[header] = root
            parents[sheet] = root
        }

        return ComposeOrderCardTree(
            root = root,
            headerMenuIcon = headerMenuIcon,
            sheet = sheet,
            contentColumn = contentColumn,
            xButton = xButton,
            acceptButton = accept,
            children = children,
            parents = parents
        )
    }

    @Test
    fun `unlabeled top-left X button in outer Compose sheet is found and clicked when order fails matcher`() {
        val tree = buildLiveStyleJeenyTree(
            xText = null,
            xDesc = null,
            xId = null,
            xClickable = true,
            xInsideOuterSheetOnly = true
        )

        val result = service.scanJeeny(
            root = tree.root,
            settings = rejectEnabledSettings,
            maxNodes = 256,
            getChildren = { tree.children[it].orEmpty() },
            getParent = { tree.parents[it] }
        )

        assertNotNull(result)
        assertEquals(120, result!!.order.priceMinorUnits)
        assertEquals(1, result.order.etaMinutes)
        assertFalse(OrderMatcher.matches(result.order, rejectEnabledSettings))
        assertTrue(result.order.rejectAvailable)
        assertEquals(tree.xButton, result.rejectNode)
        assertTrue(result.allowStructuralCloseReject)

        var clickedNode: AccessibilityNodeInfo? = null
        val dispatchResult = service.executeJeenyAction(
            target = result.rejectNode,
            actionType = JeenyActionType.REJECT,
            order = result.order,
            orderContainer = result.orderContainer,
            performNodeClick = { clickedNode = it; true },
            getParent = { tree.parents[it] },
            allowStructuralCloseTarget = result.allowStructuralCloseReject
        )

        assertEquals(ActionDispatchResult.DIRECT_NODE, dispatchResult)
        assertEquals(tree.xButton, clickedNode)
    }

    @Test
    fun `labeled close X and dismiss controls inside Jeeny sheet resolve as reject`() {
        for ((text, desc, id) in listOf(
            Triple("×", null, null),
            Triple(null, "Close", null),
            Triple(null, "إغلاق", null),
            Triple(null, "Cancel", null),
            Triple(null, null, "me.com.easytaxista:id/btn_close")
        )) {
            val tree = buildLiveStyleJeenyTree(
                xText = text,
                xDesc = desc,
                xId = id,
                xClickable = true,
                xInsideOuterSheetOnly = true
            )
            val result = service.scanJeeny(
                root = tree.root,
                settings = rejectEnabledSettings,
                maxNodes = 256,
                getChildren = { tree.children[it].orEmpty() },
                getParent = { tree.parents[it] }
            )
            assertNotNull("Expected scan result for $text/$desc/$id", result)
            assertEquals("Expected X button for $text/$desc/$id", tree.xButton, result!!.rejectNode)
            assertTrue(result.order.rejectAvailable)
        }
    }

    @Test
    fun `flat Compose tree under root selects card X button and ignores header menu icon`() {
        val tree = buildLiveStyleJeenyTree(
            xText = null,
            xDesc = null,
            xClickable = true,
            flatUnderRoot = true
        )

        val result = service.scanJeeny(
            root = tree.root,
            settings = rejectEnabledSettings,
            maxNodes = 256,
            getChildren = { tree.children[it].orEmpty() },
            getParent = { tree.parents[it] }
        )

        assertNotNull(result)
        assertEquals(tree.xButton, result!!.rejectNode)
        assertTrue(result.order.rejectAvailable)
    }

    @Test
    fun `acquireAndScanJeeny falls back from partial event source to active root to find outer X button`() {
        val tree = buildLiveStyleJeenyTree(
            xText = null,
            xDesc = null,
            xClickable = true,
            xInsideOuterSheetOnly = true
        )

        val result = service.acquireAndScanJeeny(
            event = null,
            settings = rejectEnabledSettings,
            getRoot = { tree.root },
            getWindows = { null },
            getChildren = { tree.children[it].orEmpty() },
            getParent = { tree.parents[it] },
            getSource = { tree.contentColumn }
        )

        assertNotNull(result)
        assertEquals(tree.xButton, result!!.rejectNode)
        assertTrue(result.order.rejectAvailable)
    }

    @Test
    fun `missing X button does not mistakenly select header menu icon or card badges`() {
        val tree = buildLiveStyleJeenyTree(includeX = false)

        val result = service.scanJeeny(
            root = tree.root,
            settings = rejectEnabledSettings,
            maxNodes = 256,
            getChildren = { tree.children[it].orEmpty() },
            getParent = { tree.parents[it] }
        )

        assertNotNull(result)
        assertNull(result!!.rejectNode)
        assertFalse(result.order.rejectAvailable)
    }

    @Test
    fun `acceptNode remains rejected for REJECT action even when allowStructuralCloseTarget is true`() {
        val acceptNode = node(text = "قبول العرض", clickable = true, bounds = Rect(60, 2000, 1020, 2150))
        assertFalse(
            ProductShellAccessibilityService.isTargetValidForAction(
                target = acceptNode,
                actionType = JeenyActionType.REJECT,
                allowStructuralCloseTarget = true
            )
        )
    }

    @Test
    fun `header icon fails isTargetValidForAction even with allowStructuralCloseTarget`() {
        val header = node(id = "me.com.easytaxista:id/cl_header_bar_view_compose", bounds = Rect(0, 0, 1080, 200))
        val menuIcon = node(clickable = true, bounds = Rect(900, 50, 1020, 170))
        // When checked directly without parent context, isCompactUnlabeledCloseNode requires parent/scope check in resolver;
        // when header resourceId is present on ancestor/node, header scope blocks it immediately.
        assertTrue(ProductShellAccessibilityService.isInsideJeenyHeaderScope(menuIcon) { if (it == menuIcon) header else null })
        assertFalse(
            ProductShellAccessibilityService.isTargetValidForAction(
                target = header,
                actionType = JeenyActionType.REJECT,
                allowStructuralCloseTarget = true
            )
        )
    }

    @Test
    fun `unrecognized icon contentDescription on top-left X still resolves and passes target validation`() {
        val tree = buildLiveStyleJeenyTree(
            xText = null,
            xDesc = "dismiss ride offer card",
            xId = null,
            xClickable = true,
            xInsideOuterSheetOnly = true
        )

        val result = service.scanJeeny(
            root = tree.root,
            settings = rejectEnabledSettings,
            maxNodes = 256,
            getChildren = { tree.children[it].orEmpty() },
            getParent = { tree.parents[it] }
        )

        assertNotNull(result)
        assertEquals(tree.xButton, result!!.rejectNode)
        assertTrue(result.allowStructuralCloseReject)
        assertTrue(
            ProductShellAccessibilityService.isTargetValidForAction(
                target = result.rejectNode,
                actionType = JeenyActionType.REJECT,
                allowStructuralCloseTarget = result.allowStructuralCloseReject
            )
        )
    }

    @Test
    fun `non-clickable compact top-left corner X icon resolves for gesture tap fallback`() {
        val tree = buildLiveStyleJeenyTree(
            xText = null,
            xDesc = null,
            xId = null,
            xClickable = false,
            xInsideOuterSheetOnly = true
        )

        val result = service.scanJeeny(
            root = tree.root,
            settings = rejectEnabledSettings,
            maxNodes = 256,
            getChildren = { tree.children[it].orEmpty() },
            getParent = { tree.parents[it] }
        )

        assertNotNull(result)
        assertEquals(tree.xButton, result!!.rejectNode)
        assertTrue(result.allowStructuralCloseReject)
        assertTrue(result.topCardCandidates.isNotEmpty())
    }

    @Test
    fun `headerless modal bottom sheet with deep Compose wrappers still resolves X button`() {
        val root = node(bounds = Rect(0, 840, 1080, 2340))
        val xButton = node(clickable = true, bounds = Rect(56, 920, 168, 1032))
        val w1 = node(bounds = Rect(0, 880, 1080, 2320))
        val w2 = node(bounds = Rect(0, 900, 1080, 2320))
        val w3 = node(bounds = Rect(0, 920, 1080, 2320))
        val w4 = node(bounds = Rect(0, 940, 1080, 2320))
        val w5 = node(bounds = Rect(0, 960, 1080, 2320))
        val eta = node(text = "يبعُد 8 دقائق", bounds = Rect(520, 1080, 1020, 1170))
        val fare = node(text = "1.20 JOD", bounds = Rect(760, 1340, 1020, 1430))
        val accept = node(text = "قبول العرض", clickable = true, bounds = Rect(56, 2080, 1024, 2220))

        val children = mapOf(
            root to listOf(xButton, w1),
            w1 to listOf(w2),
            w2 to listOf(w3),
            w3 to listOf(w4),
            w4 to listOf(w5),
            w5 to listOf(eta, fare, accept)
        )
        val parents = mapOf(
            xButton to root,
            w1 to root,
            w2 to w1,
            w3 to w2,
            w4 to w3,
            w5 to w4,
            eta to w5,
            fare to w5,
            accept to w5
        )

        val result = service.scanJeeny(
            root = root,
            settings = rejectEnabledSettings,
            maxNodes = 384,
            getChildren = { children[it].orEmpty() },
            getParent = { parents[it] }
        )

        assertNotNull(result)
        assertEquals(xButton, result!!.rejectNode)
        assertTrue(result.order.rejectAvailable)
    }
}

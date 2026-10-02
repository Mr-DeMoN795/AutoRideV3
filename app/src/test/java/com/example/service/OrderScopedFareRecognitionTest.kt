package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.OrderMatcher
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OrderScopedFareRecognitionTest {
    private val service = ProductShellAccessibilityService()
    private val settings = SettingsSnapshot(
        providerMode = ProviderMode.ALL_SUPPORTED,
        priceCondition = PriceCondition(true, PriceComparison.GREATER_OR_EQUAL, 100),
        timeCondition = TimeCondition(9),
        blockedLocations = emptySet(),
        rejectNonMatching = false,
        soundOnAccept = true,
        autoOpenMap = false
    )

    @Before fun setUp() = LastTaxiScanDiagnostics.clear()
    @After fun tearDown() = LastTaxiScanDiagnostics.clear()

    private fun node(
        text: String? = null,
        desc: String? = null,
        id: String? = null,
        pkg: String = ProductShellAccessibilityService.JEENY_PACKAGE
    ) = AccessibilityNodeInfo.obtain().apply {
        packageName = pkg
        this.text = text
        contentDescription = desc
        viewIdResourceName = id
        isEnabled = true
        isVisibleToUser = true
        setBoundsInScreen(Rect(10, 10, 500, 200))
    }

    private data class Tree(
        val root: AccessibilityNodeInfo,
        val children: Map<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>,
        val parents: Map<AccessibilityNodeInfo, AccessibilityNodeInfo>,
        val offer: AccessibilityNodeInfo?,
        val accept: AccessibilityNodeInfo?
    )

    private fun jeenyTree(
        wallet: String? = "JOD 2.30",
        offerPrice: String? = "JOD 2.02",
        priceDescription: Boolean = false,
        priceId: String? = null,
        includeAccept: Boolean = true,
        includeEta: Boolean = true
    ): Tree {
        val root = node()
        val header = node(id = "me.com.easytaxista:id/cl_header_bar_view_compose")
        val walletNode = wallet?.let { node(text = it) }
        val offer = node(id = "me.com.easytaxista:id/cv_estimated_fare_distance_ride_offer")
        val price = offerPrice?.let {
            if (priceDescription) node(desc = it, id = priceId) else node(text = it, id = priceId)
        }
        val eta = if (includeEta) node(text = "يبعد 5 دقائق") else null
        val accept = if (includeAccept) node(text = "قبول العرض") else null

        val rootChildren = mutableListOf(header, offer)
        val headerChildren = walletNode?.let { listOf(it) } ?: emptyList()
        val offerChildren = listOfNotNull(price, eta, accept)
        val children = mutableMapOf<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>(
            root to rootChildren,
            header to headerChildren,
            offer to offerChildren
        )
        val parents = mutableMapOf<AccessibilityNodeInfo, AccessibilityNodeInfo>(
            header to root,
            offer to root
        )
        walletNode?.let { parents[it] = header }
        offerChildren.forEach { parents[it] = offer }
        return Tree(root, children, parents, offer, accept)
    }

    private fun scan(tree: Tree) = service.scanJeeny(
        root = tree.root,
        settings = settings,
        maxNodes = 128,
        getChildren = { tree.children[it].orEmpty() },
        getParent = { tree.parents[it] }
    )

    private fun expandedTree(
        fareTexts: List<String> = listOf("JOD 3.29"),
        expansionDepth: Int = 1,
        fareAreaId: String? = null,
        includeFare: Boolean = true
    ): Tree {
        val root = node()
        val header = node(id = "me.com.easytaxista:id/cl_header_bar_view_compose")
        val wallet = node(text = "JOD 2.30")
        val rideOfferRoot = node(id = "me.com.easytaxista:id/ride_offer_root")
        val fareSection = node(id = fareAreaId)
        val fareNodes = if (includeFare) fareTexts.map { node(text = it) } else emptyList()
        val actionSection = node(id = "me.com.easytaxista:id/action_section")
        val eta = node(text = "يبعد 1 دقيقة")
        val accept = node(text = "قبول العرض")
        val reject = node(text = "رفض")

        val children = mutableMapOf<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>(
            root to listOf(header, rideOfferRoot),
            header to listOf(wallet),
            fareSection to fareNodes,
            actionSection to listOf(eta, accept, reject)
        )
        val parents = mutableMapOf<AccessibilityNodeInfo, AccessibilityNodeInfo>(
            header to root,
            wallet to header,
            rideOfferRoot to root,
            fareSection to rideOfferRoot,
            eta to actionSection,
            accept to actionSection,
            reject to actionSection
        )
        fareNodes.forEach { parents[it] = fareSection }

        var actionBranch: AccessibilityNodeInfo = actionSection
        repeat((expansionDepth - 1).coerceAtLeast(0)) { index ->
            val wrapper = node(id = "me.com.easytaxista:id/action_wrapper_$index")
            children[wrapper] = listOf(actionBranch)
            parents[actionBranch] = wrapper
            actionBranch = wrapper
        }
        children[rideOfferRoot] = listOf(fareSection, actionBranch)
        parents[actionBranch] = rideOfferRoot
        return Tree(root, children, parents, rideOfferRoot, accept)
    }

    @Test fun `Jeeny home wallet is not an order fare and does not create a diagnostic`() {
        val tree = jeenyTree(offerPrice = null, includeAccept = false, includeEta = false)
        assertNull(scan(tree))
        assertNull(LastTaxiScanDiagnostics.current)
    }

    @Test fun `home wallet does not overwrite a meaningful failed offer diagnostic`() {
        val previous = TaxiScanDiagnosticFactory.failedScan(
            TaxiDiagnosticProvider.JEENY,
            ProductShellAccessibilityService.JEENY_PACKAGE,
            settings,
            acceptFound = true,
            rejectFound = false,
            priceMinorUnits = null,
            etaMinutes = 5,
            containerFound = false,
            paymentMethod = PaymentMethodDiagnostic.NOT_FOUND
        )
        LastTaxiScanDiagnostics.record(previous)
        assertNull(scan(jeenyTree(offerPrice = null, includeAccept = false, includeEta = false)))
        assertSame(previous, LastTaxiScanDiagnostics.current)
    }

    @Test fun `wallet plus currency-first real offer selects scoped 202 and reaches Accept path`() {
        val tree = jeenyTree(offerPrice = "JOD 2.02")
        val result = scan(tree)
        assertNotNull(result)
        assertEquals(202, result!!.order.priceMinorUnits)
        assertEquals(PriceSourceDiagnostic.SPATIAL_CURRENCY_DISTANCE, result.priceSource)
        assertEquals(5, result.order.etaMinutes)
        assertTrue(OrderMatcher.matches(result.order, settings))
        val action = service.executeJeenyAction(
            result.acceptNode,
            ProductShellAccessibilityService.JeenyActionType.ACCEPT,
            result.order,
            result.orderContainer,
            performNodeClick = { true },
            getParent = { tree.parents[it] }
        )
        assertEquals(ProductShellAccessibilityService.ActionDispatchResult.DIRECT_NODE, action)
    }

    @Test fun `wallet plus amount-first real offer selects scoped 202`() {
        assertEquals(202, scan(jeenyTree(offerPrice = "2.02 JOD"))!!.order.priceMinorUnits)
    }

    @Test fun `authoritative Jeeny fare ID uses existing parser`() {
        val tree = jeenyTree(
            wallet = null,
            offerPrice = "JOD 2.02",
            priceId = "me.com.easytaxista:id/tv_estimated_fare"
        )
        val result = scan(tree)!!
        assertEquals(202, result.order.priceMinorUnits)
        assertEquals(PriceSourceDiagnostic.SPATIAL_CURRENCY_DISTANCE, result.priceSource)
    }

    @Test fun `scoped content description supplies fare when text is null`() {
        assertEquals(202, scan(jeenyTree(offerPrice = "JOD 2.02", priceDescription = true))!!.order.priceMinorUnits)
    }

    @Test fun `global wallet cannot fill missing offer fare`() {
        val result = scan(jeenyTree(offerPrice = null))
        assertNull(result)
        val diagnostic = LastTaxiScanDiagnostics.current
        assertNotNull(diagnostic)
        assertFalse(diagnostic!!.priceFound)
        assertEquals(EvidenceStatus.FOUND, diagnostic.orderContainerStatus)
        assertEquals(TaxiScanFailureReason.PRICE_NOT_FOUND, diagnostic.failureReason)
    }

    @Test fun `price is diagnosed without ETA while incomplete offer remains non-actionable`() {
        val result = scan(jeenyTree(offerPrice = "JOD 2.02", includeEta = false))

        assertNull(result)
        val diagnostic = LastTaxiScanDiagnostics.current
        assertNotNull(diagnostic)
        assertTrue(diagnostic!!.priceFound)
        assertEquals(202, diagnostic.priceMinorUnits)
        assertFalse(diagnostic.etaFound)
        assertEquals(TaxiScanFailureReason.ETA_NOT_FOUND, diagnostic.failureReason)
    }

    @Test fun `first global JOD loses to later scoped offer JOD`() {
        assertEquals(525, scan(jeenyTree(wallet = "JOD 2.30", offerPrice = "JOD 5.25"))!!.order.priceMinorUnits)
    }

    @Test fun `Arabic currency works before and after Arabic digit amount`() {
        for (fare in listOf("د.أ ٢٫٠٢", "٢٫٠٢ د.أ", "د.ا ٢٫٠٢", "٢٫٠٢ د.ا")) {
            assertEquals(fare, 202, scan(jeenyTree(wallet = null, offerPrice = fare))!!.order.priceMinorUnits)
        }
    }

    @Test fun `distance remains ETA-adjacent evidence and never becomes price`() {
        val tree = jeenyTree(wallet = null, offerPrice = "JOD 2.02")
        val distance = node(text = "يبعد 2.1 كم")
        val mutableChildren = tree.children.toMutableMap()
        mutableChildren[tree.offer!!] = listOf(distance) + mutableChildren[tree.offer].orEmpty()
        val mutableParents = tree.parents.toMutableMap()
        mutableParents[distance] = tree.offer
        val result = service.scanJeeny(tree.root, settings, 128, { mutableChildren[it].orEmpty() }, { mutableParents[it] })
        assertEquals(202, result!!.order.priceMinorUnits)
        assertEquals(5, result.order.etaMinutes)
    }

    @Test fun `real Jeeny sibling fare is found one ancestor above action scope`() {
        val result = scan(expandedTree())
        assertNotNull(result)
        assertEquals(329, result!!.order.priceMinorUnits)
        assertEquals(1, result.order.etaMinutes)
        assertTrue(result.order.acceptAvailable)
        assertTrue(result.order.rejectAvailable)
        assertTrue(OrderMatcher.matches(result.order, settings))
    }

    @Test fun `reverse and Arabic sibling fares work after scope expansion`() {
        for (fare in listOf("3.29 JOD", "د.أ ٣٫٢٩", "٣٫٢٩ د.أ", "د.ا ٣٫٢٩", "٣٫٢٩ د.ا")) {
            assertEquals(fare, 329, scan(expandedTree(fareTexts = listOf(fare)))!!.order.priceMinorUnits)
        }
    }

    @Test fun `fare is found exactly two ancestors above action scope`() {
        assertEquals(329, scan(expandedTree(expansionDepth = 2))!!.order.priceMinorUnits)
    }

    @Test fun `fare search stops beyond two ancestor expansions`() {
        val result = scan(expandedTree(expansionDepth = 3))
        assertNull(result)
        assertEquals(TaxiScanFailureReason.PRICE_NOT_FOUND, LastTaxiScanDiagnostics.current!!.failureReason)
    }

    @Test fun `known Jeeny fare area is preferred within expanded scope`() {
        val result = scan(expandedTree(fareAreaId = "me.com.easytaxista:id/cv_estimated_fare_distance_ride_offer"))
        assertEquals(329, result!!.order.priceMinorUnits)
    }

    @Test fun `split currency and amount siblings work in either traversal order`() {
        assertEquals(329, scan(expandedTree(fareTexts = listOf("JOD", "3.29")))!!.order.priceMinorUnits)
        assertEquals(329, scan(expandedTree(fareTexts = listOf("3.29", "JOD")))!!.order.priceMinorUnits)
    }

    @Test fun `expanded scope excludes header wallet and keeps missing fare diagnostic container`() {
        val result = scan(expandedTree(includeFare = false))
        assertNull(result)
        val diagnostic = LastTaxiScanDiagnostics.current!!
        assertFalse(diagnostic.priceFound)
        assertEquals(EvidenceStatus.FOUND, diagnostic.orderContainerStatus)
        assertEquals(TaxiScanFailureReason.PRICE_NOT_FOUND, diagnostic.failureReason)
    }

    @Test fun `Petra balance outside offer cannot replace estimated trip price`() {
        val pkg = ProductShellAccessibilityService.PETRA_PACKAGE
        val root = node(pkg = pkg)
        val wallet = node(text = "JOD 50.00", pkg = pkg)
        val container = node(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_REJECT_LAYOUT, pkg = pkg)
        val price = node(id = ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TRIP_PRICE, text = "JOD 3.00", pkg = pkg)
        val eta = node(id = ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TIME_TO_PICK_UP, text = "4 min", pkg = pkg)
        val accept = node(id = ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON, text = "Accept", pkg = pkg)
        val children = mapOf(root to listOf(wallet, container), container to listOf(price, eta, accept))
        val parents = mapOf(wallet to root, container to root, price to container, eta to container, accept to container)
        val result = service.scanPetra(root, settings, 128, { children[it].orEmpty() }, { parents[it] }, false)
        assertEquals(300, result!!.order.priceMinorUnits)
        assertEquals(4, result.order.etaMinutes)
    }
}

package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JeenyPriceCandidateResolverTest {
    private val service = ProductShellAccessibilityService()
    private val settings = SettingsSnapshot(
        providerMode = ProviderMode.ALL_SUPPORTED,
        priceCondition = PriceCondition(true, PriceComparison.GREATER_OR_EQUAL, 100),
        timeCondition = TimeCondition(9),
        blockedLocations = emptySet(),
        rejectNonMatching = false,
        soundOnAccept = false,
        autoOpenMap = false
    )

    private fun node(
        text: String? = null,
        desc: String? = null,
        id: String? = null,
        pkg: String = ProductShellAccessibilityService.JEENY_PACKAGE
    ) = AccessibilityNodeInfo.obtain().apply {
        packageName = pkg
        className = "android.view.View"
        this.text = text
        contentDescription = desc
        viewIdResourceName = id
        isVisibleToUser = true
        isEnabled = true
        setBoundsInScreen(Rect(10, 10, 500, 200))
    }

    private data class ResolverTree(
        val root: AccessibilityNodeInfo,
        val accept: AccessibilityNodeInfo,
        val eta: AccessibilityNodeInfo,
        val nodes: List<AccessibilityNodeInfo>,
        val parents: Map<AccessibilityNodeInfo, AccessibilityNodeInfo>
    )

    private fun cardTree(
        fareNodes: List<AccessibilityNodeInfo>,
        fareArea: Boolean = false,
        actionWrappers: Int = 0,
        wallet: AccessibilityNodeInfo? = null
    ): ResolverTree {
        val root = node()
        val card = node(id = "me.com.easytaxista:id/ride_offer")
        val fareBranch = node(id = if (fareArea) "me.com.easytaxista:id/cv_estimated_fare_distance_ride_offer" else "me.com.easytaxista:id/fare_branch")
        val action = node(id = "me.com.easytaxista:id/action_section")
        val eta = node(text = "5 minutes")
        val accept = node(text = "Accept offer")
        val parents = mutableMapOf<AccessibilityNodeInfo, AccessibilityNodeInfo>()
        parents[card] = root
        parents[fareBranch] = card
        parents[eta] = action
        parents[accept] = action
        fareNodes.forEach { parents[it] = fareBranch }
        var actionTop = action
        repeat(actionWrappers) {
            val wrapper = node(id = "me.com.easytaxista:id/action_wrapper_$it")
            parents[actionTop] = wrapper
            actionTop = wrapper
        }
        parents[actionTop] = card
        wallet?.let {
            val header = node(id = "me.com.easytaxista:id/cl_header_bar_view_compose")
            parents[header] = root
            parents[it] = header
        }
        return ResolverTree(root, accept, eta, listOfNotNull(root, card, fareBranch, action, eta, accept, wallet) + fareNodes, parents)
    }

    private fun resolve(tree: ResolverTree) = JeenyPriceCandidateResolver.resolve(
        scanRoot = tree.root,
        approvedNodes = tree.nodes,
        acceptNode = tree.accept,
        etaNode = tree.eta,
        getParent = { tree.parents[it] }
    )

    private fun splitMeasurementTree(
        measurementAmount: String,
        measurementUnit: String,
        fareAmount: String
    ): ResolverTree {
        val tree = cardTree(emptyList())
        val fareBranch = tree.nodes.first {
            OfferSignalResolver.resourceSuffix(it.viewIdResourceName) == "fare_branch"
        }
        val measurementGroup = node(id = "me.com.easytaxista:id/measurement_group")
        val measurementAmountNode = node(text = measurementAmount)
        val measurementUnitNode = node(text = measurementUnit)
        val currencyNode = node(text = "JOD")
        val fareAmountNode = node(text = fareAmount)
        val priceNodes = listOf(currencyNode, fareAmountNode)
        val parents = tree.parents.toMutableMap().apply {
            this[measurementGroup] = fareBranch
            this[measurementAmountNode] = measurementGroup
            this[measurementUnitNode] = measurementGroup
            priceNodes.forEach { this[it] = fareBranch }
        }
        return tree.copy(
            nodes = tree.nodes + listOf(measurementGroup, measurementAmountNode, measurementUnitNode) + priceNodes,
            parents = parents
        )
    }

    @Test fun `same-node currency formats resolve through existing parser`() {
        for (raw in listOf("JOD 2.02", "2.02 JOD", "JD 2.02", "J.O.D 2.02", "د.أ ٢٫٠٢", "٢٫٠٢ د.أ", "د.ا ٢٫٠٢", "٢٫٠٢ د.ا")) {
            val result = resolve(cardTree(listOf(node(text = raw))))!!
            assertEquals(raw, 202, result.minorUnits)
            assertEquals(PriceSourceDiagnostic.FRAGMENT_SAME_NODE, result.source)
        }
    }

    @Test fun `exact fare IDs accept naked text and content description`() {
        for (fare in listOf(
            node(text = "2.02", id = "me.com.easytaxista:id/tv_estimated_fare"),
            node(desc = "2.02", id = "me.com.easytaxista:id/estimated_fare")
        )) {
            val result = resolve(cardTree(listOf(fare)))!!
            assertEquals(202, result.minorUnits)
            assertEquals(PriceSourceDiagnostic.EXACT_FARE_ID, result.source)
        }
    }

    @Test fun `known fare area accepts currency evidence but rejects distance`() {
        val result = resolve(cardTree(listOf(node(text = "2.1 km"), node(text = "JOD 2.02")), fareArea = true))!!
        assertEquals(202, result.minorUnits)
        assertEquals(PriceSourceDiagnostic.FARE_CONTAINER, result.source)
        assertNull(resolve(cardTree(listOf(node(text = "2.1 km"), node(text = "1.8 كم")), fareArea = true)))
    }

    @Test fun `split currency fragments work in both orders`() {
        for (values in listOf(listOf("JOD", "2.02"), listOf("2.02", "JOD"))) {
            val result = resolve(cardTree(values.map { node(text = it) }))!!
            assertEquals(202, result.minorUnits)
            assertEquals(PriceSourceDiagnostic.FRAGMENT_SIBLING, result.source)
        }
    }

    @Test fun `Arabic distance split cannot steal JOD from 195 fare`() {
        assertEquals(195, resolve(splitMeasurementTree("1.8", "كم", "1.95"))!!.minorUnits)
    }

    @Test fun `English distance split cannot steal JOD from 202 fare`() {
        assertEquals(202, resolve(splitMeasurementTree("2.1", "km", "2.02"))!!.minorUnits)
    }

    @Test fun `Arabic time split cannot steal JOD from 202 fare`() {
        assertEquals(202, resolve(splitMeasurementTree("5", "دقائق", "2.02"))!!.minorUnits)
    }

    @Test fun `English time split cannot steal JOD from 195 fare`() {
        assertEquals(195, resolve(splitMeasurementTree("6", "minutes", "1.95"))!!.minorUnits)
    }

    @Test fun `currency-first split fare remains valid after measurement hardening`() {
        assertEquals(195, resolve(cardTree(listOf(node(text = "JOD"), node(text = "1.95"))))!!.minorUnits)
    }

    @Test fun `amount-first split fare remains valid after measurement hardening`() {
        assertEquals(195, resolve(cardTree(listOf(node(text = "1.95"), node(text = "JOD"))))!!.minorUnits)
    }

    @Test fun `split fragments allow one small nested wrapper`() {
        val currency = node(text = "JOD")
        val amount = node(text = "2.02")
        val wrapper = node()
        val tree = cardTree(listOf(currency, wrapper, amount))
        val fareBranch = tree.parents[currency]!!
        val parents = tree.parents.toMutableMap().apply {
            this[wrapper] = fareBranch
            this[amount] = wrapper
        }
        val nested = tree.copy(parents = parents)
        val result = resolve(nested)!!
        assertEquals(202, result.minorUnits)
        assertEquals(PriceSourceDiagnostic.FRAGMENT_SIBLING, result.source)
    }

    @Test fun `unrelated currency and amount branches never combine`() {
        val tree = cardTree(emptyList())
        val currencyBranch = node()
        val amountBranch = node()
        val currency = node(text = "JOD")
        val amount = node(text = "2.02")
        val parents = tree.parents.toMutableMap().apply {
            this[currencyBranch] = tree.root
            this[amountBranch] = tree.root
            this[currency] = currencyBranch
            this[amount] = amountBranch
        }
        assertNull(resolve(tree.copy(nodes = tree.nodes + listOf(currencyBranch, amountBranch, currency, amount), parents = parents)))
    }

    @Test fun `fare keyword supports same-node and nearby naked amount`() {
        val same = resolve(cardTree(listOf(node(text = "Estimated Fare 2.02"))))!!
        assertEquals(202, same.minorUnits)
        assertEquals(PriceSourceDiagnostic.FARE_KEYWORD, same.source)
        val nearby = resolve(cardTree(listOf(node(text = "Fare"), node(text = "2.02"))))!!
        assertEquals(202, nearby.minorUnits)
        assertEquals(PriceSourceDiagnostic.FARE_KEYWORD, nearby.source)
    }

    @Test fun `wallet is hard excluded and wallet-only screen has no fare`() {
        val wallet = node(text = "JOD 2.30")
        val order = resolve(cardTree(listOf(node(text = "JOD 2.02")), wallet = wallet))!!
        assertEquals(202, order.minorUnits)
        assertNull(resolve(cardTree(emptyList(), wallet = wallet)))
    }

    @Test fun `time distance rating and percentage are never naked fares`() {
        for (raw in listOf("5 minutes", "6 دقائق", "2.1 km", "1.8 كم", "4.9", "25%", "x1.5")) {
            assertNull(raw, resolve(cardTree(listOf(node(text = raw)))))
        }
    }

    @Test fun `fare in sibling branch of action section shares the order card`() {
        val result = resolve(cardTree(listOf(node(text = "JOD 1.95"))))!!
        assertEquals(195, result.minorUnits)
        assertEquals(PriceSourceDiagnostic.FRAGMENT_SAME_NODE, result.source)
    }

    @Test fun `generic evidence meeting actions only at app root is rejected`() {
        val root = node()
        val action = node()
        val accept = node(text = "Accept offer")
        val eta = node(text = "5 minutes")
        val genericFare = node(text = "JOD 2.02")
        val exactFare = node(text = "2.02", id = "me.com.easytaxista:id/tv_estimated_fare")
        val baseParents = mapOf(action to root, accept to action, eta to action, genericFare to root)
        assertNull(JeenyPriceCandidateResolver.resolve(root, listOf(root, action, accept, eta, genericFare), accept, eta, { baseParents[it] }))
        val exactParents = baseParents + (exactFare to root)
        val exact = JeenyPriceCandidateResolver.resolve(root, listOf(root, action, accept, eta, exactFare), accept, eta, { exactParents[it] })
        assertEquals(202, exact!!.minorUnits)
        assertEquals(PriceSourceDiagnostic.EXACT_FARE_ID, exact.source)
    }

    @Test fun `two scope expansions remain allowed and three remain rejected`() {
        assertEquals(202, resolve(cardTree(listOf(node(text = "JOD 2.02")), actionWrappers = 1))!!.minorUnits)
        assertNull(resolve(cardTree(listOf(node(text = "JOD 2.02")), actionWrappers = 2)))
    }

    @Test fun `real card cases resolve ETA price and Accept`() {
        for ((etaRaw, distance, fareRaw, expectedEta, expectedFare) in listOf(
            listOf("5 دقائق", "2.1 كم", "JOD 2.02", 5, 202),
            listOf("6 دقائق", "1.8 كم", "JOD 1.95", 6, 195)
        )) {
            val root = node()
            val card = node(id = "me.com.easytaxista:id/ride_offer")
            val eta = node(text = etaRaw as String)
            val distanceNode = node(text = distance as String)
            val fare = node(text = fareRaw as String)
            val accept = node(text = "Accept offer")
            val children = mapOf(root to listOf(card), card to listOf(eta, distanceNode, fare, accept))
            val parents = mapOf(card to root, eta to card, distanceNode to card, fare to card, accept to card)
            val result = service.scanJeeny(root, settings, 128, { children[it].orEmpty() }, { parents[it] })
            assertNotNull(result)
            assertEquals(expectedEta as Int, result!!.order.etaMinutes)
            assertEquals(expectedFare as Int, result.order.priceMinorUnits)
            assertTrue(result.order.acceptAvailable)
        }
    }

    @Test fun `fragment collection is capped at 64`() {
        val fragments = JeenyPriceCandidateResolver.collectFragments(List(80) { node(text = "value-$it") }, { null })
        assertEquals(MAX_JEENY_PRICE_FRAGMENTS, fragments.size)
    }

    @Test fun `resolver reuses approved nodes and adds no root traversal or tree diagnostic`() {
        val serviceSource = File("src/main/java/com/example/service/ProductShellAccessibilityService.kt").readText()
        val resolverSource = File("src/main/java/com/example/service/JeenyPriceCandidateResolver.kt").readText()
        val uiSource = File("src/main/java/com/example/ui/ServiceHealthCard.kt").readText()
        assertTrue(serviceSource.contains("approvedNodes = approvedNodes"))
        assertFalse(serviceSource.contains("findAccessibilityNodeInfosByViewId"))
        assertFalse(resolverSource.contains("getChild("))
        assertFalse(resolverSource.contains("findAccessibilityNodeInfosByViewId"))
        assertFalse(File("src/main/java/com/example/service/JeenyAccessibilityTreeDiagnostics.kt").exists())
        listOf("JeenyAccessibilityTreeDiagnostics", "Jeeny Accessibility Tree", "Tree View", "Copy Tree", "Clear Tree", "MAX_JEENY_DIAGNOSTIC_TREE_NODES")
            .forEach { removed -> assertFalse(uiSource.contains(removed) || serviceSource.contains(removed)) }
    }
}

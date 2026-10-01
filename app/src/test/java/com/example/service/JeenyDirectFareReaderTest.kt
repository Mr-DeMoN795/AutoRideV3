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
class JeenyDirectFareReaderTest {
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

    private data class Fixture(
        val root: AccessibilityNodeInfo,
        val exact: List<AccessibilityNodeInfo>,
        val containers: List<AccessibilityNodeInfo>,
        val children: Map<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>,
        val parents: Map<AccessibilityNodeInfo, AccessibilityNodeInfo>
    )

    private fun lookup(fixture: Fixture) =
        ProductShellAccessibilityService.findJeenyPriceByKnownViews(
            root = fixture.root,
            getParent = { fixture.parents[it] },
            getChildren = { fixture.children[it].orEmpty() },
            findByViewId = { _, id ->
                when (id) {
                    ProductShellAccessibilityService.ID_JEENY_ESTIMATED_FARE -> fixture.exact
                    ProductShellAccessibilityService.ID_JEENY_FARE_CONTAINER -> fixture.containers
                    else -> emptyList()
                }
            }
        )

    private fun exactFixture(text: String? = null, desc: String? = null): Fixture {
        val root = node()
        val exact = node(text, desc, ProductShellAccessibilityService.ID_JEENY_ESTIMATED_FARE)
        return Fixture(root, listOf(exact), emptyList(), emptyMap(), emptyMap())
    }

    private fun containerFixture(vararg values: AccessibilityNodeInfo): Fixture {
        val root = node()
        val container = node(id = ProductShellAccessibilityService.ID_JEENY_FARE_CONTAINER)
        val children = mapOf(container to values.toList())
        val parents = values.associateWith { container }
        return Fixture(root, emptyList(), listOf(container), children, parents)
    }

    @Test fun `exact fare ID accepts currency-backed and naked amounts`() {
        for (raw in listOf("JOD 3.29", "3.29")) {
            val result = lookup(exactFixture(text = raw))!!
            assertEquals(raw, 329, result.priceMinorUnits)
            assertEquals(PriceSourceDiagnostic.EXACT_FARE_ID, result.source)
        }
    }

    @Test fun `exact fare ID reads content description`() {
        val result = lookup(exactFixture(desc = "JOD 3.29"))!!
        assertEquals(329, result.priceMinorUnits)
        assertEquals(PriceSourceDiagnostic.EXACT_FARE_ID, result.source)
    }

    @Test fun `wallet cannot beat exact fare ID`() {
        val root = node()
        val header = node(id = "me.com.easytaxista:id/cl_header_bar_view_compose")
        val wallet = node(text = "JOD 2.30")
        val fare = node(text = "JOD 3.29", id = ProductShellAccessibilityService.ID_JEENY_ESTIMATED_FARE)
        val fixture = Fixture(
            root = root,
            exact = listOf(fare, wallet),
            containers = emptyList(),
            children = emptyMap(),
            parents = mapOf(wallet to header, header to root, fare to root)
        )
        assertEquals(329, lookup(fixture)!!.priceMinorUnits)
    }

    @Test fun `known fare container supports both currency orders`() {
        for (raw in listOf("JOD 3.29", "3.29 JOD", "JD 3.29", "3.29 JD")) {
            val result = lookup(containerFixture(node(text = raw)))!!
            assertEquals(raw, 329, result.priceMinorUnits)
            assertEquals(PriceSourceDiagnostic.FARE_CONTAINER, result.source)
        }
    }

    @Test fun `known fare container supports split currency and amount in either order`() {
        for (values in listOf(listOf("JOD", "3.29"), listOf("3.29", "JOD"))) {
            val result = lookup(containerFixture(*values.map { node(text = it) }.toTypedArray()))!!
            assertEquals(values.toString(), 329, result.priceMinorUnits)
            assertEquals(PriceSourceDiagnostic.FARE_CONTAINER, result.source)
        }
    }

    @Test fun `known fare container preserves Arabic currency and digit formats`() {
        for (raw in listOf("د.أ ٣٫٢٩", "٣٫٢٩ د.أ", "د.ا ٣٫٢٩", "٣٫٢٩ د.ا")) {
            assertEquals(raw, 329, lookup(containerFixture(node(text = raw)))!!.priceMinorUnits)
        }
    }

    @Test fun `distance in fare container never becomes fare`() {
        assertNull(lookup(containerFixture(node(text = "2.1 km"))))
        assertNull(lookup(containerFixture(node(text = "2.1 كم"))))
        val result = lookup(containerFixture(node(text = "2.1 km"), node(text = "JOD 3.29")))
        assertEquals(329, result!!.priceMinorUnits)
    }

    @Test fun `known fare container search is capped at 32 nodes`() {
        val root = node()
        val container = node(id = ProductShellAccessibilityService.ID_JEENY_FARE_CONTAINER)
        val nodes = List(40) { node(text = "distance-$it") }
        val children = mutableMapOf<AccessibilityNodeInfo, List<AccessibilityNodeInfo>>()
        val parents = mutableMapOf<AccessibilityNodeInfo, AccessibilityNodeInfo>()
        children[container] = listOf(nodes.first())
        parents[nodes.first()] = container
        nodes.zipWithNext().forEach { (parent, child) ->
            children[parent] = listOf(child)
            parents[child] = parent
        }
        var childReads = 0
        val result = ProductShellAccessibilityService.findJeenyPriceByKnownViews(
            root = root,
            getParent = { parents[it] },
            getChildren = { childReads++; children[it].orEmpty() },
            findByViewId = { _, id -> if (id == ProductShellAccessibilityService.ID_JEENY_FARE_CONTAINER) listOf(container) else emptyList() }
        )
        assertNull(result)
        assertEquals(ProductShellAccessibilityService.MAX_JEENY_KNOWN_FARE_CONTAINER_NODES, childReads)
    }

    @Test fun `source subtree without fare falls through to authoritative full root`() {
        val sourceRoot = node()
        val sourceOffer = node()
        val sourceEta = node(text = "1 min")
        val sourceAccept = node(text = "Accept offer")
        val fullRoot = node()
        val fullOffer = node(id = "me.com.easytaxista:id/ride_offer")
        val fare = node(text = "3.29", id = ProductShellAccessibilityService.ID_JEENY_ESTIMATED_FARE)
        val fullEta = node(text = "1 min")
        val fullAccept = node(text = "Accept offer")
        val children = mapOf(
            sourceRoot to listOf(sourceOffer), sourceOffer to listOf(sourceEta, sourceAccept),
            fullRoot to listOf(fullOffer), fullOffer to listOf(fare, fullEta, fullAccept)
        )
        val parents = mapOf(
            sourceOffer to sourceRoot, sourceEta to sourceOffer, sourceAccept to sourceOffer,
            fullOffer to fullRoot, fare to fullOffer, fullEta to fullOffer, fullAccept to fullOffer
        )
        val result = service.acquireAndScanJeeny(
            event = null,
            settings = settings,
            getRoot = { fullRoot },
            getWindows = { emptyList() },
            getChildren = { children[it].orEmpty() },
            getParent = { parents[it] },
            getSource = { sourceRoot }
        )
        assertNotNull(result)
        assertEquals(329, result!!.order.priceMinorUnits)
        assertEquals(PriceSourceDiagnostic.EXACT_FARE_ID, result.priceSource)
    }

    @Test fun `real-only known view lookup preserves debug alias package gate`() {
        val aliasRoot = node(pkg = TaxiTestIdentity.JEENY_TEST)
        val exact = node(text = "3.29", id = ProductShellAccessibilityService.ID_JEENY_ESTIMATED_FARE, pkg = TaxiTestIdentity.JEENY_TEST)
        val result = ProductShellAccessibilityService.findJeenyPriceByKnownViews(
            aliasRoot,
            findByViewId = { _, _ -> listOf(exact) }
        )
        assertNull(result)
        assertTrue(TaxiTestIdentity.resolveProvider(TaxiTestIdentity.JEENY_TEST) == TaxiProviderIdentity.JEENY)
    }

    @Test fun `tree diagnostic files UI and service hooks are removed`() {
        assertFalse(File("src/main/java/com/example/service/JeenyAccessibilityTreeDiagnostics.kt").exists())
        assertFalse(File("src/test/java/com/example/service/JeenyAccessibilityTreeDiagnosticsTest.kt").exists())
        val ui = File("src/main/java/com/example/ui/ServiceHealthCard.kt").readText()
        val serviceSource = File("src/main/java/com/example/service/ProductShellAccessibilityService.kt").readText()
        listOf("Jeeny Accessibility Tree", "Tree View", "Copy Tree", "Clear Tree", "MAX_JEENY_DIAGNOSTIC_TREE_NODES")
            .forEach { removed ->
                assertFalse("UI still contains $removed", ui.contains(removed))
                assertFalse("service still contains $removed", serviceSource.contains(removed))
            }
    }

    @Test fun `accessibility service reports view IDs without losing window retrieval`() {
        val config = File("src/main/res/xml/accessibility_service_config.xml").readText()
        assertTrue(config.contains("flagReportViewIds"))
        assertTrue(config.contains("flagRetrieveInteractiveWindows"))
    }
}

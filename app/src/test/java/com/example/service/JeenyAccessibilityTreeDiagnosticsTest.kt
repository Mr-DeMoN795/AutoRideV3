package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JeenyAccessibilityTreeDiagnosticsTest {
    private val settings = SettingsSnapshot(
        providerMode = ProviderMode.ALL_SUPPORTED,
        priceCondition = PriceCondition(true, PriceComparison.GREATER_OR_EQUAL, 100),
        timeCondition = TimeCondition(9),
        blockedLocations = emptySet(),
        rejectNonMatching = false,
        soundOnAccept = false,
        autoOpenMap = false
    )

    @Before fun setUp() {
        JeenyAccessibilityTreeDiagnostics.clear()
        LastTaxiScanDiagnostics.clear()
    }

    @After fun tearDown() {
        JeenyAccessibilityTreeDiagnostics.clear()
        LastTaxiScanDiagnostics.clear()
    }

    private fun node(
        text: String? = null,
        desc: String? = null,
        id: String? = null,
        pkg: String = ProductShellAccessibilityService.JEENY_PACKAGE,
        className: String = "android.view.View"
    ) = AccessibilityNodeInfo.obtain().apply {
        packageName = pkg
        this.className = className
        this.text = text
        contentDescription = desc
        viewIdResourceName = id
        isEnabled = true
        isVisibleToUser = true
        setBoundsInScreen(Rect(10, 20, 300, 400))
    }

    private fun add(parent: AccessibilityNodeInfo, child: AccessibilityNodeInfo) {
        shadowOf(parent).addChild(child)
    }

    @Test fun `meaningful Jeeny capture preserves hierarchy indexes raw fields and flags`() {
        val root = node(className = "android.widget.FrameLayout")
        val group = node(id = "me.com.easytaxista:id/offer_group", className = "android.view.ViewGroup")
        val offer = node(text = "د.أ ٣٫٢٩", desc = "يبعد 1 دقيقة", id = "me.com.easytaxista:id/fare").apply {
            isClickable = true
            isLongClickable = true
            isFocusable = true
            isFocused = true
            isSelected = true
            isScrollable = true
            isCheckable = true
            isChecked = true
            paneTitle = "Offer pane"
            stateDescription = "Ready"
            tooltipText = "Fare tooltip"
            addAction(AccessibilityNodeInfo.AccessibilityAction(9001, "Custom action"))
        }
        add(root, group)
        add(group, offer)

        assertTrue(JeenyAccessibilityTreeDiagnostics.recordIfMeaningful(root, true, true, false, true, capturedAtMs = 1L))
        val snapshot = JeenyAccessibilityTreeDiagnostics.current!!
        assertEquals(listOf(0, 1, 2), snapshot.nodes.map { it.index })
        assertEquals(listOf(0, 1, 2), snapshot.nodes.map { it.depth })
        assertFalse(snapshot.truncated)
        assertEquals(1, root.childCount)
        assertEquals(1, snapshot.nodes[0].childCount)
        val report = JeenyAccessibilityTreeDiagnostics.generateReport(snapshot)
        listOf(
            "[0] android.widget.FrameLayout",
            "  [1] android.view.ViewGroup",
            "    [2] android.view.View",
            "id=me.com.easytaxista:id/fare",
            "text=د.أ ٣٫٢٩",
            "contentDescription=يبعد 1 دقيقة",
            "bounds=[10,20][300,400]",
            "visible=true enabled=true clickable=true longClickable=true",
            "focusable=true focused=true selected=true scrollable=true checkable=true checked=true",
            "paneTitle=Offer pane",
            "stateDescription=Ready",
            "tooltipText=Fare tooltip",
            "9001:Custom action"
        ).forEach { expected -> assertTrue("missing $expected", report.contains(expected)) }
    }

    @Test fun `real style Accept and ETA without price captures scanner root including raw wallet`() {
        val root = node(className = "android.widget.FrameLayout")
        val header = node(id = "me.com.easytaxista:id/cl_header_bar_view_compose")
        val wallet = node(text = "JOD 2.30")
        val offer = node(id = "me.com.easytaxista:id/ride_offer_root")
        val eta = node(text = "يبعد 1 دقيقة")
        val accept = node(text = "قبول العرض")
        val reject = node(text = "رفض")
        val children = mapOf(
            root to listOf(header, offer),
            header to listOf(wallet),
            offer to listOf(eta, accept, reject)
        )
        val parents = mapOf(
            header to root, wallet to header, offer to root,
            eta to offer, accept to offer, reject to offer
        )

        val result = ProductShellAccessibilityService().scanJeeny(
            root, settings, 128, { children[it].orEmpty() }, { parents[it] }
        )
        assertNull(result)
        val snapshot = JeenyAccessibilityTreeDiagnostics.current
        assertNotNull(snapshot)
        val report = JeenyAccessibilityTreeDiagnostics.generateReport(snapshot)
        assertTrue(report.contains("text=JOD 2.30"))
        assertTrue(report.contains("text=يبعد 1 دقيقة"))
        assertTrue(report.contains("text=قبول العرض"))
        assertEquals(TaxiScanFailureReason.PRICE_NOT_FOUND, LastTaxiScanDiagnostics.current!!.failureReason)
    }

    @Test fun `wallet only home does not overwrite latest meaningful tree`() {
        val meaningful = node(text = "قبول العرض")
        JeenyAccessibilityTreeDiagnostics.recordIfMeaningful(meaningful, true, false, false, false, capturedAtMs = 10L)
        val previous = JeenyAccessibilityTreeDiagnostics.current
        val walletRoot = node(text = "JOD 2.30")

        assertFalse(JeenyAccessibilityTreeDiagnostics.recordIfMeaningful(walletRoot, false, false, false, false, capturedAtMs = 20L))
        assertSame(previous, JeenyAccessibilityTreeDiagnostics.current)
    }

    @Test fun `debug Jeeny alias captures while unrelated AutoRide and Petra packages cannot`() {
        assertTrue(JeenyAccessibilityTreeDiagnostics.recordIfMeaningful(
            node(pkg = TaxiTestIdentity.JEENY_TEST), true, false, false, false
        ))
        val aliasSnapshot = JeenyAccessibilityTreeDiagnostics.current
        for (pkg in listOf("com.other.app", "com.aistudio.autoclicker.arclick", ProductShellAccessibilityService.PETRA_PACKAGE, TaxiTestIdentity.PETRA_TEST)) {
            assertFalse(JeenyAccessibilityTreeDiagnostics.recordIfMeaningful(node(pkg = pkg), true, true, true, true))
            assertSame(aliasSnapshot, JeenyAccessibilityTreeDiagnostics.current)
        }
    }

    @Test fun `password text and content description are redacted`() {
        val password = node(text = "secret text", desc = "secret description").apply { isPassword = true }
        JeenyAccessibilityTreeDiagnostics.recordIfMeaningful(password, true, false, false, false)
        val report = JeenyAccessibilityTreeDiagnostics.generateReport()
        assertTrue(report.contains("text=<REDACTED_PASSWORD>"))
        assertTrue(report.contains("contentDescription=<REDACTED_PASSWORD>"))
        assertFalse(report.contains("secret text"))
        assertFalse(report.contains("secret description"))
    }

    @Test fun `capture is bounded at 512 nodes and marks truncation`() {
        val nodes = List(MAX_JEENY_DIAGNOSTIC_TREE_NODES + 1) { index -> node(text = "node-$index") }
        val children = nodes.zipWithNext().associate { (parent, child) -> parent to listOf(child) }
        JeenyAccessibilityTreeDiagnostics.recordIfMeaningful(
            nodes.first(), true, false, false, false, getChildren = { children[it].orEmpty() }
        )
        val snapshot = JeenyAccessibilityTreeDiagnostics.current!!
        assertEquals(MAX_JEENY_DIAGNOSTIC_TREE_NODES, snapshot.nodes.size)
        assertTrue(snapshot.truncated)
        assertEquals(MAX_JEENY_DIAGNOSTIC_TREE_NODES - 1, snapshot.nodes.last().index)
    }

    @Test fun `Clear Tree leaves Last Taxi Scan untouched`() {
        val scan = TaxiScanDiagnosticFactory.failedScan(
            TaxiDiagnosticProvider.JEENY,
            ProductShellAccessibilityService.JEENY_PACKAGE,
            settings,
            acceptFound = true,
            rejectFound = false,
            priceMinorUnits = null,
            etaMinutes = 1,
            containerFound = true,
            paymentMethod = PaymentMethodDiagnostic.NOT_FOUND
        )
        LastTaxiScanDiagnostics.record(scan)
        JeenyAccessibilityTreeDiagnostics.recordIfMeaningful(node(), true, false, false, false)
        JeenyAccessibilityTreeDiagnostics.clear()
        assertNull(JeenyAccessibilityTreeDiagnostics.current)
        assertSame(scan, LastTaxiScanDiagnostics.current)
    }

    @Test fun `Service Health tree view is DEBUG only and uses stored report for display and clipboard`() {
        val source = File("src/main/java/com/example/ui/ServiceHealthCard.kt").readText()
        assertTrue(source.contains("if (com.example.BuildConfig.DEBUG)"))
        assertTrue(source.contains("Jeeny Accessibility Tree"))
        assertTrue(source.contains("Tree View"))
        assertTrue(source.contains("Copy Tree"))
        assertTrue(source.contains("Clear Tree"))
        assertTrue(source.contains("JeenyAccessibilityTreeDiagnostics.generateReport(currentTree)"))
        assertTrue(source.contains("setPrimaryClip(ClipData.newPlainText(\"Jeeny Accessibility Tree\", report))"))
        val treeSection = source.substringAfter("Jeeny Accessibility Tree")
        assertFalse(treeSection.contains("scanJeeny("))
    }
}

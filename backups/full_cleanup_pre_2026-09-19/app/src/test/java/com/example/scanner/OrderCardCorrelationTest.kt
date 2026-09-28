package com.example.scanner

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.service.ScanResultClassifier
import com.example.service.ScanResultState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

/**
 * Stage 1 — Wrong/Phantom Accept Protection.
 *
 * RED-first regression tests for the order-card correlation guard. A real Jeeny ride accept
 * requires the Accept control AND at least one price/ETA evidence node to share a bounded,
 * non-root UI card. An accept-word anywhere on screen (dashboard "قبول الطلبات", chat, terms)
 * plus an unrelated price/ETA elsewhere must NEVER click.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class OrderCardCorrelationTest {

    private fun node(text: String, pkg: String, clickable: Boolean = false) =
        AccessibilityNodeInfo.obtain().apply {
            this.text = text
            packageName = pkg
            isClickable = clickable
            isEnabled = true
            isVisibleToUser = true
        }

    private fun root() = node("", "me.com.easytaxista").apply {
        setBoundsInScreen(Rect(0, 0, 1000, 2000))
    }

    // ==================================================================
    // Correlation: accept + evidence must share a bounded non-root card
    // ==================================================================

    @Test
    fun `accept and price in the same bounded card is a real order`() {
        val root = root()
        val card = node("", "me.com.easytaxista").apply { setBoundsInScreen(Rect(100, 1000, 900, 1900)) }
        val price = node("5 SAR", "me.com.easytaxista").apply { setBoundsInScreen(Rect(150, 1200, 400, 1300)) }
        val accept = node("قبول", "me.com.easytaxista", true).apply { setBoundsInScreen(Rect(200, 1700, 800, 1800)) }
        Shadows.shadowOf(card).addChild(price)
        Shadows.shadowOf(card).addChild(accept)
        Shadows.shadowOf(root).addChild(card)

        assertTrue(OrderCardCorrelation.isInSameOrderCard(root, accept, listOf(price)))
    }

    @Test
    fun `accept and ETA in the same bounded card is a real order`() {
        val root = root()
        val card = node("", "me.com.easytaxista").apply { setBoundsInScreen(Rect(100, 1000, 900, 1900)) }
        val eta = node("7 دقائق", "me.com.easytaxista").apply { setBoundsInScreen(Rect(150, 1300, 400, 1400)) }
        val accept = node("قبول", "me.com.easytaxista", true).apply { setBoundsInScreen(Rect(200, 1700, 800, 1800)) }
        Shadows.shadowOf(card).addChild(eta)
        Shadows.shadowOf(card).addChild(accept)
        Shadows.shadowOf(root).addChild(card)

        assertTrue(OrderCardCorrelation.isInSameOrderCard(root, accept, listOf(eta)))
    }

    @Test
    fun `accept word in settings and unrelated price in header are NOT correlated`() {
        val root = root()
        val settingsCard = node("", "me.com.easytaxista").apply { setBoundsInScreen(Rect(100, 100, 900, 500)) }
        val settingsAccept = node("قبول الطلبات", "me.com.easytaxista").apply { setBoundsInScreen(Rect(200, 300, 600, 400)) }
        val headerCard = node("", "me.com.easytaxista").apply { setBoundsInScreen(Rect(100, 600, 900, 800)) }
        val price = node("5 SAR", "me.com.easytaxista").apply { setBoundsInScreen(Rect(150, 700, 400, 800)) }
        Shadows.shadowOf(settingsCard).addChild(settingsAccept)
        Shadows.shadowOf(headerCard).addChild(price)
        Shadows.shadowOf(root).addChild(settingsCard)
        Shadows.shadowOf(root).addChild(headerCard)

        assertFalse("dashboard accept-word + unrelated header price is a phantom accept",
            OrderCardCorrelation.isInSameOrderCard(root, settingsAccept, listOf(price)))
    }

    @Test
    fun `accept node from a different package is never correlated`() {
        val root = root()
        val card = node("", "me.com.easytaxista").apply { setBoundsInScreen(Rect(100, 1000, 900, 1900)) }
        val price = node("5 SAR", "me.com.easytaxista").apply { setBoundsInScreen(Rect(150, 1200, 400, 1300)) }
        val foreignAccept = node("قبول", "com.attacker.fake").apply { setBoundsInScreen(Rect(200, 1700, 800, 1800)) }
        Shadows.shadowOf(card).addChild(price)
        Shadows.shadowOf(card).addChild(foreignAccept)
        Shadows.shadowOf(root).addChild(card)

        assertFalse("a known foreign-package accept node must fail-closed",
            OrderCardCorrelation.isInSameOrderCard(root, foreignAccept, listOf(price)))
    }

    @Test
    fun `accept word in settings and unrelated ETA in header are NOT correlated`() {
        val root = root()
        val settingsCard = node("", "me.com.easytaxista").apply { setBoundsInScreen(Rect(100, 100, 900, 500)) }
        val settingsAccept = node("وافق على الطلبات", "me.com.easytaxista").apply { setBoundsInScreen(Rect(200, 300, 600, 400)) }
        val headerCard = node("", "me.com.easytaxista").apply { setBoundsInScreen(Rect(100, 600, 900, 800)) }
        val eta = node("7 دقائق", "me.com.easytaxista").apply { setBoundsInScreen(Rect(150, 700, 400, 800)) }
        Shadows.shadowOf(settingsCard).addChild(settingsAccept)
        Shadows.shadowOf(headerCard).addChild(eta)
        Shadows.shadowOf(root).addChild(settingsCard)
        Shadows.shadowOf(root).addChild(headerCard)

        assertFalse("dashboard accept-word + unrelated header ETA is a phantom accept",
            OrderCardCorrelation.isInSameOrderCard(root, settingsAccept, listOf(eta)))
    }

    @Test
    fun `accept and price as direct children of the root window are NOT a real order`() {
        val root = root()
        val accept = node("قبول", "me.com.easytaxista", true).apply { setBoundsInScreen(Rect(100, 1600, 800, 1700)) }
        val price = node("5 SAR", "me.com.easytaxista").apply { setBoundsInScreen(Rect(100, 500, 400, 600)) }
        Shadows.shadowOf(root).addChild(accept)
        Shadows.shadowOf(root).addChild(price)

        assertFalse("a whole-window container is never a bounded order card",
            OrderCardCorrelation.isInSameOrderCard(root, accept, listOf(price)))
    }

    @Test
    fun `accept control with no price or ETA evidence is never correlated`() {
        val root = root()
        val card = node("", "me.com.easytaxista").apply { setBoundsInScreen(Rect(100, 1000, 900, 1900)) }
        val accept = node("قبول", "me.com.easytaxista", true).apply { setBoundsInScreen(Rect(200, 1700, 800, 1800)) }
        Shadows.shadowOf(card).addChild(accept)
        Shadows.shadowOf(root).addChild(card)

        assertFalse("no evidence nodes means no correlating order card",
            OrderCardCorrelation.isInSameOrderCard(root, accept, emptyList()))
    }

    @Test
    fun `accept feeding its own node as evidence is not correlated`() {
        val root = root()
        val card = node("", "me.com.easytaxista").apply { setBoundsInScreen(Rect(100, 1000, 900, 1900)) }
        val accept = node("قبول", "me.com.easytaxista", true).apply { setBoundsInScreen(Rect(200, 1700, 800, 1800)) }
        Shadows.shadowOf(card).addChild(accept)
        Shadows.shadowOf(root).addChild(card)

        assertFalse("the accept node cannot be its own order-card evidence",
            OrderCardCorrelation.isInSameOrderCard(root, accept, listOf(accept)))
    }

    // ==================================================================
    // Existing decision gates preserved (no behavior regression)
    // ==================================================================

    @Test
    fun `accept plus evidence with fields ready classifies COMPLETE as before`() {
        assertEquals(
            ScanResultState.COMPLETE,
            ScanResultClassifier.classify(isMainSettingsScreen = false, hasActionTarget = true, hasOrderEvidence = true, requiredFieldsReady = true)
        )
    }

    @Test
    fun `accept word without any order evidence is never COMPLETE`() {
        assertNotEquals(
            ScanResultState.COMPLETE,
            ScanResultClassifier.classify(isMainSettingsScreen = false, hasActionTarget = true, hasOrderEvidence = false, requiredFieldsReady = true)
        )
    }

    @Test
    fun `order evidence without any accept target is never COMPLETE`() {
        assertNotEquals(
            ScanResultState.COMPLETE,
            ScanResultClassifier.classify(isMainSettingsScreen = false, hasActionTarget = false, hasOrderEvidence = true, requiredFieldsReady = true)
        )
    }

    // ==================================================================
    // Source guards: the accept funnel and live pre-click verification
    // must both run the correlation gate (fails RED until implemented)
    // ==================================================================

    @Test
    fun `initial accept funnel requires the order-card correlation gate`() {
        assertTrue(
            "scanAndAcceptOrderInternal must gate the accept path on shared-card correlation",
            compact(autoClickerSource()).contains("OrderCardCorrelation.isInSameOrderCard(rootNode,acceptButtonNode,orderEvidenceNodes)")
        )
    }

    @Test
    fun `live pre-click verification re-checks correlation before any click`() {
        assertTrue(
            "the fresh live verification must re-run shared-card correlation immediately before clicking",
            compact(autoClickerSource()).contains("OrderCardCorrelation.isInSameOrderCard(liveRoot,freshAccept,liveScan.orderEvidenceNodes)")
        )
    }

    @Test
    fun `queued gesture fallback re-checks correlation before dispatching a tap`() {
        assertTrue(
            "the queued accept gesture must re-run shared-card correlation before dispatching",
            compact(autoClickerSource()).contains("OrderCardCorrelation.isInSameOrderCard(liveRoot,candidate,live.orderEvidenceNodes)")
        )
    }

    @Test
    fun `correlation rejects a whole-window container`() {
        val src = compact(correlationSource())
        assertTrue("correlation must enforce the bounded non-root card rule", src.contains("isWholeRoot"))
    }

    @Test
    fun `correlation failure is fail-closed and treated as no actionable order`() {
        assertTrue(
            "phantom accept must be reported via onNoActionableOrder so the guard's state stays clean",
            compact(autoClickerSource()).contains("acceptedOrderGuard.onNoActionableOrder(currentPackage)")
        )
    }

    private fun compact(text: String): String = text.filter { !it.isWhitespace() }

    private fun autoClickerSource(): String =
        readModuleFile("src/main/java/com/example/service/AutoClickerService.kt")

    private fun correlationSource(): String =
        readModuleFile("src/main/java/com/example/scanner/OrderCardCorrelation.kt")

    private fun readModuleFile(relativePath: String): String {
        for (candidate in listOf(relativePath, "app/$relativePath", "../app/$relativePath")) {
            val file = File(System.getProperty("user.dir"), candidate)
            if (file.exists()) return file.readText()
        }
        error("Could not locate $relativePath")
    }
}
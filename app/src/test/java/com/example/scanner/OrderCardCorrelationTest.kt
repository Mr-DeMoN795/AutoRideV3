package com.example.scanner

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

/**
 * Wrong/Phantom Accept Protection.
 *
 * Regression tests for the order-card correlation guard. A real Jeeny ride accept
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
    // Rebuild wiring guards
    // ==================================================================

    @Test
    fun `Jeeny semantic fallback still requires shared-card correlation`() {
        val src = compact(jeenyScannerSource())
        assertTrue(
            "fallback evidence must stay correlated to the detected Accept card",
            src.contains("OrderCardCorrelation.isInSameOrderCard(root,accept,listOf(node))")
        )
    }

    @Test
    fun `rebuilt accept executor rescans a fresh provider root before clicking`() {
        val src = compact(rebuildAcceptExecutorSource())
        assertTrue(src.contains("rootResolver.findPackageRoot(snapshot.packageName)"))
        assertTrue(src.contains("RebuildProviderScanner.scan(it,configProvider(),isDebug)"))
        assertTrue(src.contains("fresh.fingerprint!=fingerprint"))
        assertTrue(src.contains("fresh.acceptNode==null"))
    }

    @Test
    fun `rebuilt gesture fallback validates a fresh target and active package`() {
        val src = compact(rebuildClickExecutorSource())
        assertTrue(src.contains("TaxiClickTargetSafety.resolve(node,expectedPackage,accepting)"))
        assertTrue(src.contains("target.refresh()"))
        assertTrue(src.contains("rootResolver.isPackageActive(expectedPackage)"))
        assertTrue(src.contains("performGesture(rect.centerX(),rect.centerY(),GESTURE_DURATION_MS)"))
    }

    @Test
    fun `correlation rejects a whole-window container`() {
        val src = compact(correlationSource())
        assertTrue("correlation must enforce the bounded non-root card rule", src.contains("isWholeRoot"))
    }

    private fun compact(text: String): String = text.filter { !it.isWhitespace() }

    private fun jeenyScannerSource(): String =
        readModuleFile("src/main/java/com/example/rebuild/automation/jeeny/JeenyScanner.kt")

    private fun rebuildAcceptExecutorSource(): String =
        readModuleFile("src/main/java/com/example/rebuild/automation/RebuildAcceptExecutor.kt")

    private fun rebuildClickExecutorSource(): String =
        readModuleFile("src/main/java/com/example/rebuild/automation/click/RebuildClickExecutor.kt")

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
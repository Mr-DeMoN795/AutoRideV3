package com.example.scanner

import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.Rect
import android.content.Context
import com.example.accept.AcceptanceConditions
import com.example.cancel.CancelDetector
import com.example.cancel.CancelScorer
import com.example.petra.PetraOrderEvaluator
import com.example.petra.PetraOrderScanner
import com.example.service.*
import com.example.service.TaxiClickTargetSafety
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TaxiTargetAuditTest {
    private fun node(text: String, pkg: String, clickable: Boolean = false) = AccessibilityNodeInfo.obtain().apply {
        this.text = text; packageName = pkg; isClickable = clickable; isEnabled = true; isVisibleToUser = true
    }

    @Test fun `Jeeny confirm arrival and unrelated confirm controls are never accept`() {
        for (text in listOf("Confirm Arrival", "Confirm Start Trip", "Confirm Complete Ride", "Confirm navigation", "تأكيد الوصول", "تأكيد بدء الرحلة", "تأكيد إنهاء الرحلة", "Accept or Decline")) {
            assertNull(text, OrderScanner.scan(node(text, "me.com.easytaxista")).acceptButtonNode)
        }
        assertNotNull(OrderScanner.scan(node("Accept", "me.com.easytaxista")).acceptButtonNode)
    }

    @Test fun `Petra production post accept screen has neither accept nor reject target`() {
        for (text in listOf("Driver Arrived", "Start Trip", "Complete Ride", "Confirm Arrival", "وصلت إلى الراكب")) {
            val scan = PetraOrderScanner.scan(node(text, "com.PetraRide_Captain"))
            assertNull(scan.acceptButtonNode)
            assertNull(scan.rejectButtonNode)
        }
    }

    @Test fun `clickable ancestor cannot contain competing action and invalid nodes are denied`() {
        val pkg = "com.PetraRide_Captain"
        val parent = node("", pkg, true)
        val accept = node("قبول", pkg)
        Shadows.shadowOf(parent).addChild(accept)
        assertEquals(parent, TaxiClickTargetSafety.resolve(accept, pkg, true))
        Shadows.shadowOf(parent).addChild(node("رفض", pkg))
        assertNull(TaxiClickTargetSafety.resolve(accept, pkg, true))
        accept.isEnabled = false
        assertNull(TaxiClickTargetSafety.resolve(accept, pkg, true))
        assertNull(TaxiClickTargetSafety.resolve(accept, "me.com.easytaxista", true))
    }

    @Test fun `native production accept and reject each click only their first target`() {
        for (pkg in listOf("me.com.easytaxista", "com.PetraRide_Captain")) for (accepting in listOf(true, false)) {
            val leaf = node(if (accepting) "قبول" else "رفض", pkg)
            val parent = node("", pkg, true)
            val outer = node("", pkg, true)
            Shadows.shadowOf(parent).addChild(leaf)
            Shadows.shadowOf(outer).addChild(parent)
            var count = 0
            assertFalse(TaxiClickTargetSafety.clickNative(leaf, pkg, accepting, { true }, { true }) {
                assertEquals(parent, it); count++; false
            })
            assertEquals("failure must not escalate to the outer container", 1, count)
            count = 0
            assertTrue(TaxiClickTargetSafety.clickNative(leaf, pkg, accepting, { true }, { true }) { count++; true })
            assertEquals(1, count)
            count = 0
            assertFalse(TaxiClickTargetSafety.clickNative(leaf, pkg, accepting, { false }, { true }) { count++; true })
            assertFalse(TaxiClickTargetSafety.clickNative(leaf, pkg, accepting, { true }, { false }) { count++; true })
            assertFalse(TaxiClickTargetSafety.clickNative(leaf, "unsupported", accepting, { true }, { true }) { count++; true })
            assertEquals(0, count)
        }
    }

    @Test fun `production package scanner evaluator and target execute one accept or reject`() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("audit", Context.MODE_PRIVATE)
        for (pkg in listOf("me.com.easytaxista", "com.PetraRide_Captain")) for (accepting in listOf(true, false)) {
            val mode = TaxiAppPolicy.sourceTaxiForPackage(pkg)!!
            assertTrue(TaxiAppPolicy.mayReachScanner(mode, pkg, false))
            prefs.edit().clear().putBoolean("is_price_enabled", true).putBoolean("is_price_greater", true)
                .putFloat("price_condition", if (accepting) 2f else 10f).putBoolean("is_time_enabled", false).commit()
            val root = node("", pkg).apply { setBoundsInScreen(Rect(0, 0, 1000, 2000)) }
            val accept = node("قبول", pkg, true).apply { setBoundsInScreen(Rect(100, 1600, 800, 1700)) }
            val reject = node(if (mode == TaxiApp.JEENY) "Decline" else "رفض", pkg, true).apply {
                setBoundsInScreen(Rect(850, 300, 920, 370))
                viewIdResourceName = "$pkg:id/reject"
            }
            val price = node(if (mode == TaxiApp.JEENY) "5 JOD" else "5 د.أ", pkg).apply {
                setBoundsInScreen(Rect(100, 500, 400, 600))
            }
            for (child in listOf(accept, reject, price)) Shadows.shadowOf(root).addChild(child)
            val target: AccessibilityNodeInfo
            if (mode == TaxiApp.JEENY) {
                val scan = OrderScanner.scan(root)
                assertNotNull(scan.acceptButtonNode)
                assertTrue(OrderActionChecks.fieldsReady(prefs, scan.detectedPrice, scan.detectedTime))
                val decision = AcceptanceConditions.decideOrder(AcceptanceConditions.matches(prefs, scan.detectedPrice, scan.detectedTime),
                    false, true, true)
                assertEquals(if (accepting) AcceptanceConditions.OrderAction.ACCEPT else AcceptanceConditions.OrderAction.REJECT, decision.action)
                if (accepting) target = scan.acceptButtonNode!! else {
                    val scope = CancelDetector.OrderScope(root, Rect(0, 250, 1000, 1800), accept, root, pkg)
                    val cancel = CancelDetector.detectCancelButton(scope, pkg)!!
                    assertTrue(cancel.score >= CancelScorer.MIN_CANCEL_SCORE)
                    target = cancel.clickNode
                }
            } else {
                val scan = PetraOrderScanner.scan(root)
                assertTrue(OrderActionChecks.fieldsReady(prefs, scan.detectedPrice, scan.detectedTimeMinutes))
                assertEquals(accepting, PetraOrderEvaluator.matches(prefs, scan.detectedPrice, scan.detectedTimeMinutes))
                target = if (accepting) scan.acceptButtonNode!! else scan.rejectButtonNode!!
            }
            assertEquals(if (accepting) accept else reject, target)
            val guard = AcceptedOrderGuard()
            var clicks = 0
            repeat(2) {
                if (guard.mayProcess(pkg, "A") && TaxiClickTargetSafety.clickNative(target, pkg, accepting,
                        { TaxiAppPolicy.mayReachScanner(mode, pkg, false) }, { true }) { clicks++; true }) {
                    guard.markHandled(pkg, "A")
                }
            }
            assertEquals(1, clicks)
        }
    }
}

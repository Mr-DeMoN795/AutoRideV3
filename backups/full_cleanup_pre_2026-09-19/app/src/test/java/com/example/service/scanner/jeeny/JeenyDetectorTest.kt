package com.example.service.scanner.jeeny

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.scanner.OrderCardCorrelation
import com.example.service.ScanConfigSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

// R2B — JeenyDetector extraction tests. These pin the synchronous Jeeny child contract
// that JeenyDetector must satisfy once the Jeeny detection/evidence logic is extracted from
// AutoClickerService:
//   1. It supplies full Jeeny order evidence (accept candidate + price/time + evidence nodes).
//   2. Father routing: Petra packages are dispatched to PetraDetector before the Jeeny path.
//   3. It operates only on a SUPPLIED root (never rootInActiveWindow).
//   4. NO_ORDER for settings screens.
//   5–6. INCOMPLETE / COMPLETE classification inputs match the existing inline funnel.
//   7–9. Price, time, and accept-candidate extraction parity.
//  10. Settings/menu text is flagged via the scan result.
//  11. Missing fields preserves INCOMPLETE (requiredFieldsReady = false).
//  12. Fake foreign-package routing invariants are father-owned (see test 2).
//  13. No click / coroutine / root acquisition in the child (source contract).
//  14. Deterministic for identical inputs.
//  15. Evidence nodes populated in scan result.
//  16. visibleTextNodes populated.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class JeenyDetectorTest {

    private companion object {
        const val JEENY_PACKAGE = "me.com.easytaxista"
        val DEFAULTS = ScanConfigSnapshot.DEFAULTS
    }

    private fun node(
        text: String? = null,
        clickable: Boolean = false,
        pkg: String? = JEENY_PACKAGE,
        viewId: String? = null
    ): AccessibilityNodeInfo {
        val info = AccessibilityNodeInfo.obtain()
        info.text = text
        info.packageName = pkg
        info.isClickable = clickable
        info.isEnabled = true
        info.isVisibleToUser = true
        viewId?.let { info.viewIdResourceName = it }
        return info
    }

    private fun link(parent: AccessibilityNodeInfo, childInfo: AccessibilityNodeInfo) {
        Shadows.shadowOf(parent).addChild(childInfo)
    }

    private fun fullJeenyOrder(
        price: String = "4.72 د.أ",
        time: String = "3.47 دقيقة",
        acceptText: String = "قبول"
    ): AccessibilityNodeInfo {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = acceptText, clickable = true, pkg = JEENY_PACKAGE))
        link(root, node(text = price))
        link(root, node(text = time))
        return root
    }

    @Test
    fun `detect produces full evidence for a valid Jeeny order card`() {
        val detection = JeenyDetector.detect(fullJeenyOrder(), DEFAULTS)
        assertNotNull(detection.acceptCandidate)
        assertNotNull(detection.scan.detectedPrice)
        assertNotNull(detection.scan.detectedTime)
        assertTrue(detection.hasOrderEvidence)
        assertTrue(detection.requiredFieldsReady)
    }

    @Test
    fun `father routes Petra packages before the Jeeny detector call`() {
        val src = File("src/main/java/com/example/service/AutoClickerService.kt").readText()
        val petraBranch = src.indexOf("handlePetraOrder(rootNode, currentPackage)")
        val jeenyCall = src.indexOf("JeenyDetector.detect(")
        assertTrue(
            "Petra dispatch must return before the Jeeny detector is invoked",
            petraBranch in 0 until jeenyCall
        )
    }

    @Test
    fun `detect uses the supplied root and is independent of the window root`() {
        val customRoot = fullJeenyOrder()
        val detection = JeenyDetector.detect(customRoot, DEFAULTS)
        assertEquals(4.72f, detection.scan.detectedPrice!!)
    }

    @Test
    fun `detect reports NO_ORDER for a settings screen`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "تعديل الشروط"))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertTrue(detection.scan.isMainSettingsScreen)
        assertNull(detection.acceptCandidate)
        assertFalse(detection.hasOrderEvidence)
    }

    @Test
    fun `detect reports INCOMPLETE inputs when price present but time missing`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "قبول", clickable = true))
        link(root, node(text = "4.72 د.أ"))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertNotNull(detection.acceptCandidate)
        assertNotNull(detection.scan.detectedPrice)
        assertNull(detection.scan.detectedTime)
        assertTrue(detection.hasOrderEvidence)
        assertFalse(detection.requiredFieldsReady)
    }

    @Test
    fun `detect reports COMPLETE inputs for a full Jeeny order card`() {
        val detection = JeenyDetector.detect(fullJeenyOrder(), DEFAULTS)
        assertNotNull(detection.acceptCandidate)
        assertTrue(detection.hasOrderEvidence)
        assertTrue(detection.requiredFieldsReady)
    }

    @Test
    fun `detect extracts the exact price from a currency text node`() {
        val detection = JeenyDetector.detect(fullJeenyOrder(), DEFAULTS)
        assertEquals(4.72f, detection.scan.detectedPrice!!)
    }

    @Test
    fun `detect extracts the time in minutes from a time text node`() {
        val detection = JeenyDetector.detect(fullJeenyOrder(), DEFAULTS)
        assertEquals(3, detection.scan.detectedTime!!)
    }

    @Test
    fun `detect returns the exact accept node as the candidate`() {
        val detection = JeenyDetector.detect(fullJeenyOrder(), DEFAULTS)
        assertEquals("قبول", detection.acceptCandidate?.text?.toString())
    }

    @Test
    fun `detect sets isMainSettingsScreen when settings keywords are present`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "قبول الطلبات"))
        link(root, node(text = "تعديل الشروط"))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertTrue(detection.scan.isMainSettingsScreen)
    }

    @Test
    fun `detect preserves INCOMPLETE when fields are not ready`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "قبول", clickable = true))
        link(root, node(text = "4.72 د.أ"))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertFalse(detection.requiredFieldsReady)
    }

    @Test
    fun `source contract - detector is a synchronous child with zero service capabilities`() {
        val src = File("src/main/java/com/example/service/scanner/jeeny/JeenyDetector.kt")
            .readText().replace(Regex("\\s+"), " ")
        val forbidden = listOf(
            "rootInActiveWindow",
            "serviceScope",
            "launch(",
            "dispatchGesture",
            "performAction",
            "ACTION_CLICK",
            "SharedPreferences",
            "getSharedPreferences",
            "TaxiAppPrefs",
            "RejectSettings",
            "AcceptedOrderGuard",
            "CancellationTombstones",
            "taxiActionSafety",
            "acquireTaxiAction",
            "finishAcceptAction",
            "markHandled",
            "markAccepted",
            "onNoActionableOrder",
            "clickResolvedNative",
            "clickNode",
            "private var",
            "android.util.Log",
            "Log.d(",
            "Log.i(",
            "Log.w(",
            "Log.e(",
            "println("
        )
        for (token in forbidden) {
            assertFalse("JeenyDetector must not contain '$token'", src.contains(token))
        }
    }

    @Test
    fun `detect is deterministic for identical roots`() {
        val root = fullJeenyOrder()
        val d1 = JeenyDetector.detect(root, DEFAULTS)
        val d2 = JeenyDetector.detect(root, DEFAULTS)
        assertEquals(d1.scan.detectedPrice, d2.scan.detectedPrice)
        assertEquals(d1.scan.detectedTime, d2.scan.detectedTime)
        assertEquals(d1.hasOrderEvidence, d2.hasOrderEvidence)
        assertEquals(d1.requiredFieldsReady, d2.requiredFieldsReady)
    }

    @Test
    fun `detect populates orderEvidenceNodes when price and time are detected`() {
        val detection = JeenyDetector.detect(fullJeenyOrder(), DEFAULTS)
        assertTrue("must have at least 2 evidence nodes", detection.scan.orderEvidenceNodes.size >= 2)
    }

    @Test
    fun `detect returns visibleTextNodes from the underlying scan`() {
        val detection = JeenyDetector.detect(fullJeenyOrder(), DEFAULTS)
        assertTrue(detection.scan.visibleTextNodes.isNotEmpty())
    }

    // STAGE 3A — Jeeny resource-ID fast path. These pin: an exact, package-validated
    // fully-qualified "<package>:id/<name>" accept/fare/ETA resource id carries MORE weight than
    // the cheap text scan, while any foreign/malformed/clue-only id is fail-closed ignored and the
    // text fallback stays intact whenever a resource id is hidden or absent.

    @Test
    fun `accept resource id is preferred over a later text accept candidate`() {
        val root = node(pkg = JEENY_PACKAGE)
        val idAccept = node(text = "قبول", clickable = true, viewId = "$JEENY_PACKAGE:id/ride_offer_accept")
        link(root, idAccept)
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = "3.47 دقيقة"))
        link(root, node(text = "قبول", clickable = true))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertEquals(idAccept, detection.acceptCandidate)
    }

    @Test
    fun `foreign package ride_offer_accept resource id is ignored`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "FOO", clickable = true, pkg = "com.attacker.fake",
            viewId = "com.attacker.fake:id/ride_offer_accept"))
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = "3.47 دقيقة"))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertNull("a foreign package resource id must never select an accept target",
            detection.acceptCandidate)
    }

    @Test
    fun `unavailable or hidden resource ids fall back to the text accept candidate`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "1.4 كم", viewId = "$JEENY_PACKAGE:id/ride_offer_distance"))
        link(root, node(text = "قبول", clickable = true))
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = "3.47 دقيقة"))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertEquals("قبول", detection.acceptCandidate?.text?.toString())
        assertEquals("distance clue must not be parsed as time", 3, detection.scan.detectedTime!!)
    }

    @Test
    fun `arabic accept fallback still works when resource ids are missing`() {
        val detection = JeenyDetector.detect(fullJeenyOrder(acceptText = "قبول"), DEFAULTS)
        assertEquals("قبول", detection.acceptCandidate?.text?.toString())
        assertTrue(detection.requiredFieldsReady)
    }

    @Test
    fun `english accept fallback still works when resource ids are missing`() {
        val detection = JeenyDetector.detect(
            fullJeenyOrder(price = "fare 4.72 jod", time = "12 min", acceptText = "Accept"), DEFAULTS
        )
        assertEquals("Accept", detection.acceptCandidate?.text?.toString())
        assertEquals(4.72f, detection.scan.detectedPrice!!)
        assertEquals(12, detection.scan.detectedTime!!)
        assertTrue(detection.requiredFieldsReady)
    }

    @Test
    fun `exact fare resource id is recognized when its text has no currency keyword`() {
        val root = node(pkg = JEENY_PACKAGE)
        val fareId = node(text = "4.72", viewId = "$JEENY_PACKAGE:id/estimated_fare")
        link(root, fareId)
        link(root, node(text = "قبول", clickable = true))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertNotNull("text scan alone sees no currency, so only the id can rescue the fare",
            detection.scan.detectedPrice)
        assertEquals(4.72f, detection.scan.detectedPrice!!)
        assertTrue(detection.hasOrderEvidence)
        assertTrue("fare id node must join the evidence set",
            detection.scan.orderEvidenceNodes.contains(fareId))
        assertFalse(detection.requiredFieldsReady)
    }

    @Test
    fun `exact eta resource id is recognized when its text has no minute keyword`() {
        val root = node(pkg = JEENY_PACKAGE)
        val etaId = node(text = "12", viewId = "$JEENY_PACKAGE:id/ride_offer_eta")
        link(root, etaId)
        link(root, node(text = "قبول", clickable = true))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertNotNull(detection.scan.detectedTime)
        assertEquals(12, detection.scan.detectedTime!!)
        assertTrue(detection.scan.orderEvidenceNodes.contains(etaId))
    }

    @Test
    fun `inconsistent package prefix in a view id fails closed`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "FOO", clickable = true, pkg = JEENY_PACKAGE,
            viewId = "com.attacker.fake:id/ride_offer_accept"))
        link(root, node(text = "FOO", clickable = true, pkg = "com.attacker.fake",
            viewId = "$JEENY_PACKAGE:id/ride_offer_accept"))
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = "3.47 دقيقة"))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertNull("neither mismatched node package nor mismatched view-id prefix may select an accept",
            detection.acceptCandidate)
    }

    @Test
    fun `resource id accept candidate still correlates with same card evidence`() {
        val root = node(pkg = JEENY_PACKAGE).apply { setBoundsInScreen(Rect(0, 0, 1000, 2000)) }
        val card = node(pkg = JEENY_PACKAGE).apply { setBoundsInScreen(Rect(0, 300, 1000, 1700)) }
        val idAccept = node(text = "قبول", clickable = true,
            viewId = "$JEENY_PACKAGE:id/ride_offer_accept")
            .apply { setBoundsInScreen(Rect(100, 1600, 800, 1700)) }
        val price = node(text = "4.72 د.أ").apply { setBoundsInScreen(Rect(100, 500, 400, 600)) }
        val time = node(text = "3.47 دقيقة").apply { setBoundsInScreen(Rect(100, 700, 400, 800)) }
        for (child in listOf(idAccept, price, time)) Shadows.shadowOf(card).addChild(child)
        Shadows.shadowOf(root).addChild(card)
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertEquals(idAccept, detection.acceptCandidate)
        assertTrue("the id-resolved accept must still pass the Stage-1 card correlation",
            OrderCardCorrelation.isInSameOrderCard(
                root, detection.acceptCandidate!!, detection.scan.orderEvidenceNodes
            ))
    }

    @Test
    fun `lookalike resource id names never fire the id fast path`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "FOO", clickable = true, viewId = "$JEENY_PACKAGE:id/ride_offer_accept_extra"))
        link(root, node(text = "قبول", clickable = true))
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = "3.47 دقيقة"))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertEquals("a lookalike suffix id must not replace the text candidate",
            "قبول", detection.acceptCandidate?.text?.toString())
    }

    @Test
    fun `resource id matching adds no root acquisition and stays deterministic`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "قبول", clickable = true, viewId = "$JEENY_PACKAGE:id/ride_offer_accept"))
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = "3.47 دقيقة"))
        val d1 = JeenyDetector.detect(root, DEFAULTS)
        val d2 = JeenyDetector.detect(root, DEFAULTS)
        assertEquals(d1.acceptCandidate, d2.acceptCandidate)
        assertEquals(d1.scan.detectedPrice, d2.scan.detectedPrice)
        assertEquals(d1.scan.detectedTime, d2.scan.detectedTime)
        assertEquals(d1.hasOrderEvidence, d2.hasOrderEvidence)
        assertEquals(d1.requiredFieldsReady, d2.requiredFieldsReady)
    }

    @Test
    fun `resource id matching keeps the child free of clicks coroutines and root acquisition`() {
        val src = File("src/main/java/com/example/service/scanner/jeeny/JeenyDetector.kt")
            .readText().replace(Regex("\\s+"), " ")
        val forbidden = listOf(
            "rootInActiveWindow", "serviceScope", "launch(", "dispatchGesture", "performAction",
            "ACTION_CLICK", "taxiActionSafety", "acquireTaxiAction", "finishAcceptAction",
            "markHandled", "markAccepted", "clickNode", "clickResolvedNative",
            "android.util.Log", "Log.d(", "Log.i(", "Log.w(", "Log.e(", "println("
        )
        for (token in forbidden) {
            assertFalse("resource id path must not add '$token'", src.contains(token))
        }
    }

    @Test
    fun `fare resource id with surge multiplier text is never a price`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "1.3x", viewId = "$JEENY_PACKAGE:id/estimated_fare"))
        link(root, node(text = "قبول", clickable = true))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertNull("a surge multiplier must not be parsed as a fare", detection.scan.detectedPrice)
        assertFalse(detection.hasOrderEvidence)
    }

    @Test
    fun `fare resource id with distance text is never a price`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "2 كم", viewId = "$JEENY_PACKAGE:id/estimated_fare"))
        link(root, node(text = "قبول", clickable = true))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertNull("distance text must not be parsed as a fare", detection.scan.detectedPrice)
        assertFalse(detection.hasOrderEvidence)
    }

    @Test
    fun `existing text price is never overridden by a conflicting fare id`() {
        val root = node(pkg = JEENY_PACKAGE)
        val conflictingFare = node(text = "9.99", viewId = "$JEENY_PACKAGE:id/estimated_fare")
        link(root, node(text = "4.72 د.أ"))
        link(root, conflictingFare)
        link(root, node(text = "قبول", clickable = true))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertEquals("the text-detected price stays authoritative", 4.72f, detection.scan.detectedPrice!!)
        assertFalse("an id value must never replace or join the text evidence",
            detection.scan.orderEvidenceNodes.contains(conflictingFare))
    }

    @Test
    fun `disabled or not visible resource id nodes are never used`() {
        val root = node(pkg = JEENY_PACKAGE)
        val hiddenAccept = node(text = "قبول", clickable = true,
            viewId = "$JEENY_PACKAGE:id/ride_offer_accept").apply { isVisibleToUser = false }
        val disabledFare = node(text = "4.72", viewId = "$JEENY_PACKAGE:id/estimated_fare")
            .apply { isEnabled = false }
        val invisibleFare = node(text = "7.77", viewId = "$JEENY_PACKAGE:id/estimated_fare")
            .apply { isVisibleToUser = false }
        val visibleAccept = node(text = "قبول", clickable = true)
        link(root, hiddenAccept)
        link(root, disabledFare)
        link(root, invisibleFare)
        link(root, visibleAccept)
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertEquals("an invisible id accept must not win over the visible text accept",
            visibleAccept, detection.acceptCandidate)
        assertNull("neither a disabled nor an invisible fare id may provide a price",
            detection.scan.detectedPrice)
        assertFalse(detection.hasOrderEvidence)
    }

    @Test
    fun `both fare and eta resource ids fill power a single scan with one evidence copy`() {
        val root = node(pkg = JEENY_PACKAGE)
        val fareId = node(text = "4.72", viewId = "$JEENY_PACKAGE:id/estimated_fare")
        val etaId = node(text = "12", viewId = "$JEENY_PACKAGE:id/ride_offer_eta")
        link(root, fareId)
        link(root, etaId)
        link(root, node(text = "قبول", clickable = true))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertEquals(4.72f, detection.scan.detectedPrice!!)
        assertEquals(12, detection.scan.detectedTime!!)
        assertTrue(detection.scan.orderEvidenceNodes.contains(fareId))
        assertTrue(detection.scan.orderEvidenceNodes.contains(etaId))
        assertTrue(detection.hasOrderEvidence)
        assertTrue(detection.requiredFieldsReady)
    }

    @Test
    fun `eta resource id with surge multiplier text is never a time`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "1.3x", viewId = "$JEENY_PACKAGE:id/ride_offer_eta"))
        link(root, node(text = "قبول", clickable = true))
        link(root, node(text = "4.72 د.أ"))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertNull("a surge multiplier must not be parsed as an ETA", detection.scan.detectedTime)
        assertEquals("the text-detected price is untouched", 4.72f, detection.scan.detectedPrice!!)
    }

    @Test
    fun `null root package ignores resource ids yet still scans text`() {
        val root = node(text = null, pkg = null)
        link(root, node(text = "قبول", clickable = true,
            viewId = "me.com.easytaxista:id/ride_offer_accept"))
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = "3.47 دقيقة"))
        val detection = JeenyDetector.detect(root, DEFAULTS)
        assertEquals("text scanning must not be blocked by a null root package",
            "قبول", detection.acceptCandidate?.text?.toString())
        assertEquals(4.72f, detection.scan.detectedPrice!!)
        assertEquals(3, detection.scan.detectedTime!!)
    }
}
package com.example.service

import android.view.accessibility.AccessibilityNodeInfo
import com.example.accept.AcceptanceConditions
import com.example.service.scanner.jeeny.JeenyDetector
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

/**
 * Stage 3B — Jeeny live re-verification parity only.
 *
 * Pins the only meaningful change of the stage: the immediate pre-click live re-verification uses
 * `JeenyDetector.detect(liveRoot, scanConfig)` instead of `OrderScanner.scan(liveRoot)`, so the
 * Stage 3A ID-aware detection feeds BOTH the initial funnel and the live verification with the
 * exact same semantics (parity, no scanner redesign).
 *
 * Invariants verified here:
 *   - the live re-verify span performs exactly one JeenyDetector.detect on the live root and NO
 *     direct OrderScanner.scan (tests 1, 12) while retaining every downstream guard unchanged
 *     (Stage-1 correlation, fingerprint equality, handled-abort, freshAccept click — tests 7-10);
 *   - the father and child root counts stay 14/0/0 and the live span adds no acquisition (test 11);
 *   - JeenyDetector keeps zero clicks/coroutines/roots (tests 13, contract);
 *   - behavioral: ID-derived accept/fare/ETA survive into the live inputs, foreign-package IDs fail
 *     closed, text-only fallback is untouched, and initial vs live detections produce identical
 *     ID-aware fingerprint inputs with no tolerance relaxation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class Stage3BLiveVerifyTest {

    private companion object {
        const val JEENY_PACKAGE = "me.com.easytaxista"
        const val STAGE1_ROOT_COUNT = 14
        val DEFAULTS = ScanConfigSnapshot.DEFAULTS
        // Price-only acceptance config: time disabled so matches() is governed solely by the price.
        val PRICE_ONLY = ScanConfigSnapshot(
            selectedMode = TaxiApp.JEENY,
            rejectEnabled = false,
            blockedLocations = emptySet(),
            isPriceEnabled = true,
            isPriceGreater = true,
            priceCondition = 2.50f,
            isTimeEnabled = false,
            isTimeGreater = false,
            timeCondition = 0
        )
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

    private fun src(path: String): String =
        File("src/main/java/$path").readText()

    private fun compact(text: String): String =
        text.replace(Regex("\\s+"), " ")

    // The immediate pre-click live re-verification block (T6_VERIFY_START..T7_LIVE_TARGET_FOUND).
    private fun liveVerifySpan(): String {
        val c = compact(src("com/example/service/AutoClickerService.kt"))
        val start = c.indexOf("timing(\"T6_VERIFY_START\"")
        val end = c.indexOf("timing(\"T7_LIVE_TARGET_FOUND\"")
        assertTrue("live verify span must exist in the service", start >= 0 && end > start)
        return c.substring(start, end)
    }

    // ── Father wiring: the live re-verify uses the detector, guards unchanged ──

    @Test
    fun `immediate jeeny live reverify uses JeenyDetector detect not a direct scan`() {
        val span = liveVerifySpan()
        assertTrue(
            "live reverify must call JeenyDetector on the live root",
            span.contains("JeenyDetector.detect(liveRoot, scanConfig)")
        )
        assertTrue(
            "liveScan must alias the detection result for downstream guards",
            span.contains("val liveScan = liveDetection.scan")
        )
        assertTrue(
            "freshAccept must come from the detector, not the old acceptButtonNode",
            span.contains("val freshAccept = liveDetection.acceptCandidate")
        )
        assertFalse(
            "no direct scan call must remain inside the live reverify block",
            span.contains("OrderScanner.scan(")
        )
    }

    @Test
    fun `stage one correlation still executes after the detector result in the live block`() {
        val span = liveVerifySpan()
        val detectIdx = span.indexOf("JeenyDetector.detect(liveRoot, scanConfig)")
        val corrIdx = span.indexOf(
            "OrderCardCorrelation.isInSameOrderCard(liveRoot, freshAccept, liveScan.orderEvidenceNodes)"
        )
        assertTrue("correlation must still run on the live tree after the detector", corrIdx > detectIdx)
    }

    @Test
    fun `mismatched live order still aborts via the fingerprint equality`() {
        val span = liveVerifySpan()
        val detectIdx = span.indexOf("JeenyDetector.detect(liveRoot, scanConfig)")
        val fpIdx = span.indexOf("liveId != orderId")
        assertTrue("fingerprint guard must still exist after the detect call", fpIdx > detectIdx)
    }

    @Test
    fun `stale accept still aborts before the click`() {
        val c = compact(src("com/example/service/AutoClickerService.kt"))
        val start = c.indexOf("timing(\"T6_VERIFY_START\"")
        val end = c.indexOf("finishAcceptAction(", start)
        assertTrue("live verify span must exist in the service", start >= 0 && end > start)
        val span = c.substring(start, end)
        val fpIdx = span.indexOf("liveId != orderId")
        val clickIdx = Regex("clickNode\\(\\s*freshAccept").find(span)?.range?.first ?: -1
        assertTrue("click must happen after the stale-order fingerprint abort", clickIdx > fpIdx)
        assertTrue(
            "freshAccept must still be passed into clickNode",
            Regex("clickNode\\(\\s*freshAccept").containsMatchIn(span)
        )
    }

    @Test
    fun `handled order still aborts in the live reverify`() {
        assertTrue(
            "acceptedOrderGuard must remain in the live reverify span",
            liveVerifySpan().contains("acceptedOrderGuard.isHandled(currentPackage, orderId)")
        )
    }

    @Test
    fun `no additional root acquisition anywhere in the live reverify block`() {
        val span = liveVerifySpan()
        assertEquals(
            "exactly one rootInActiveWindow in the live verify span",
            1, Regex("rootInActiveWindow").findAll(span).count()
        )
        assertEquals(
            "father must keep the Stage 1 root count unchanged",
            STAGE1_ROOT_COUNT, Regex("rootInActiveWindow").findAll(
                compact(src("com/example/service/AutoClickerService.kt"))
            ).count()
        )
    }

    @Test
    fun `the live reverify performs exactly one Jeeny detector traversal and no direct scan`() {
        val span = liveVerifySpan()
        assertEquals(
            "exactly one JeenyDetector.detect(liveRoot, scanConfig) in the reverify block",
            1, Regex("JeenyDetector\\.detect\\(liveRoot, scanConfig\\)").findAll(span).count()
        )
        assertEquals(
            "zero direct OrderScanner.scan calls must remain in the reverify block",
            0, Regex("OrderScanner\\.scan\\(").findAll(span).count()
        )
        assertEquals(
            "JeenyDetector must still own exactly one internal scan",
            1, Regex("OrderScanner\\.scan\\(rootNode\\)").findAll(
                compact(src("com/example/service/scanner/jeeny/JeenyDetector.kt"))
            ).count()
        )
    }

    @Test
    fun `jeeny detector retains zero clicks coroutines and roots after stage 3b`() {
        val s = compact(src("com/example/service/scanner/jeeny/JeenyDetector.kt"))
        val forbidden = listOf(
            "rootInActiveWindow", "serviceScope", "launch(", "dispatchGesture",
            "performAction", "ACTION_CLICK", "taxiActionSafety", "acquireTaxiAction",
            "finishAcceptAction", "markHandled", "markAccepted", "clickNode", "clickResolvedNative",
            "android.util.Log", "Log.d(", "Log.i(", "Log.w(", "Log.e(", "println(", "private var"
        )
        for (token in forbidden) {
            assertFalse("JeenyDetector must not contain '$token'", s.contains(token))
        }
    }

    // ── Behavioral: ID-derived candidates survive into the live verification ──

    @Test
    fun `id based accept survives into the live verification inputs`() {
        val root = node(pkg = JEENY_PACKAGE)
        val idAccept = node(
            text = "قبول",
            clickable = true,
            viewId = "$JEENY_PACKAGE:id/ride_offer_accept"
        )
        link(root, idAccept)
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = "3.47 دقيقة"))
        val liveDetection = JeenyDetector.detect(root, DEFAULTS)
        assertEquals("the live inputs must carry the ID accept target", idAccept, liveDetection.acceptCandidate)
        assertTrue("live detection must still have order evidence", liveDetection.hasOrderEvidence)
        assertTrue("live detection must still report required fields ready", liveDetection.requiredFieldsReady)
    }

    @Test
    fun `foreign package id still fails closed in the live verification inputs`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(
            root,
            node(
                text = "FOO",
                clickable = true,
                pkg = "com.attacker.fake",
                viewId = "com.attacker.fake:id/ride_offer_accept"
            )
        )
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = "3.47 دقيقة"))
        val liveDetection = JeenyDetector.detect(root, DEFAULTS)
        assertNull("foreign-package IDs must never become the accept candidate", liveDetection.acceptCandidate)
    }

    @Test
    fun `text only accept still succeeds in the live verification when ids are absent`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "قبول", clickable = true))
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = "3.47 دقيقة"))
        val liveDetection = JeenyDetector.detect(root, DEFAULTS)
        assertNotNull("text-only accept must still reach live verification", liveDetection.acceptCandidate)
        assertTrue("required fields must still be ready without IDs", liveDetection.requiredFieldsReady)
    }

    @Test
    fun `id rescued fare participates in the same live fields and condition checks`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "4.72", viewId = "$JEENY_PACKAGE:id/estimated_fare"))
        link(root, node(text = "3.47 دقيقة"))
        link(root, node(text = "قبول", clickable = true))
        val liveDetection = JeenyDetector.detect(root, DEFAULTS)
        assertEquals("rescued fare must appear in the live scan", 4.72f, liveDetection.scan.detectedPrice!!)
        assertTrue(
            "fieldsReady must accept the ID-rescued fare",
            OrderActionChecks.fieldsReady(PRICE_ONLY, liveDetection.scan.detectedPrice, liveDetection.scan.detectedTime)
        )
        assertTrue(
            "AcceptanceConditions must accept the ID-rescued fare",
            AcceptanceConditions.matches(PRICE_ONLY, liveDetection.scan.detectedPrice, liveDetection.scan.detectedTime)
        )
        assertTrue("requiredFieldsReady must reflect the ID-rescued fare", liveDetection.requiredFieldsReady)
    }

    @Test
    fun `id rescued eta participates in the same live fields and condition checks`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "12", viewId = "$JEENY_PACKAGE:id/ride_offer_eta"))
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = "قبول", clickable = true))
        val liveDetection = JeenyDetector.detect(root, DEFAULTS)
        assertEquals("rescued ETA must appear in the live scan", 12, liveDetection.scan.detectedTime!!)
        assertTrue("requiredFieldsReady must reflect the ID-rescued ETA", liveDetection.requiredFieldsReady)
        val timeOnly = ScanConfigSnapshot(
            selectedMode = TaxiApp.JEENY,
            rejectEnabled = false,
            blockedLocations = emptySet(),
            isPriceEnabled = false,  // legacy key: never consulted, price is always evaluated
            isPriceGreater = true,
            priceCondition = 1.0f,   // detected 4.72 >= 1.0 -> price passes
            isTimeEnabled = true,
            isTimeGreater = true,    // legacy key: never consulted, ETA is always Less or Equal
            timeCondition = 12       // detected ETA 12 <= 12 -> passes
        )
        assertTrue(
            "AcceptanceConditions must accept the ID-rescued ETA",
            AcceptanceConditions.matches(timeOnly, liveDetection.scan.detectedPrice, liveDetection.scan.detectedTime)
        )
    }

    @Test
    fun `initial and live detection produce identical id aware fingerprint inputs`() {
        fun buildRoot() = node(pkg = JEENY_PACKAGE).also { root ->
            link(root, node(text = "4.72", viewId = "$JEENY_PACKAGE:id/estimated_fare"))
            link(root, node(text = "12", viewId = "$JEENY_PACKAGE:id/ride_offer_eta"))
            link(root, node(text = "قبول", clickable = true, viewId = "$JEENY_PACKAGE:id/ride_offer_accept"))
        }
        val initial = JeenyDetector.detect(buildRoot(), DEFAULTS)
        val live = JeenyDetector.detect(buildRoot(), DEFAULTS)
        assertEquals(
            "detected price must match identically between initial and live",
            initial.scan.detectedPrice, live.scan.detectedPrice
        )
        assertEquals(
            "detected time must match identically between initial and live",
            initial.scan.detectedTime, live.scan.detectedTime
        )
        assertEquals(
            "accept candidate must be the same viewId in initial and live",
            initial.acceptCandidate?.viewIdResourceName,
            live.acceptCandidate?.viewIdResourceName
        )
        assertEquals(
            "required fields readiness must match",
            initial.requiredFieldsReady, live.requiredFieldsReady
        )
    }
}
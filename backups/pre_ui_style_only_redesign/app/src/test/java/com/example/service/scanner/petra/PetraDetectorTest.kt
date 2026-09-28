package com.example.service.scanner.petra

import android.view.accessibility.AccessibilityNodeInfo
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

// R2A — PetraChild extraction tests. These pin the NEW synchronous child contract that
// PetraDetector must satisfy once the Petra detection/evaluation logic is extracted from
// AutoClickerService:
//   1. It NEVER runs on a Jeeny package/root: whole-window Jeeny text (substring "قبول",
//      plain numbers, non-JOD amounts) must yield NO petra accept evidence or evaluation.
//   2. It operates only on a SUPPLIED root; it never acquires one (asserted in source below).
//   3. It preserves the existing Petra scan/evaluation result exactly (PetraOrderScanner/Evaluator -
//      it only ORCHESTRATES those existing helpers, never duplicates them).
//   4. ACCEPT / 5. REJECT / 6. NO_ORDER / 7. INCOMPLETE all match the current inline funnel logic.
//   8. No action (click/gesture/lock/guard/prefs) happens inside the detector.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PetraDetectorTest {

    private companion object {
        const val PETRA_PACKAGE = "com.aistudio.petraride.kapzmv"
        const val JEENY_PACKAGE = "me.com.easytaxista"
        const val ACCEPT = "قبول"
        const val REJECT = "رفض"
        val DEFAULTS = ScanConfigSnapshot.DEFAULTS

        // A snapshot under which a 3.47-minute/1.4-km order with price 4.72 JOD MATCHES:
        // price enabled >= 2.50, time enabled with a 10-minute threshold (ETA is always
        // Less or Equal, so 3.47 <= 10 passes). isTimeGreater is deliberately left as the legacy
        // true value to prove the detector honors the always-Less-or-Equal rule over the flag.
        val MATCHING = ScanConfigSnapshot(
            selectedMode = com.example.service.TaxiApp.PETRA_RIDE,
            rejectEnabled = true,
            blockedLocations = emptySet(),
            isPriceEnabled = true,
            isPriceGreater = true,
            priceCondition = 2.50f,
            isTimeEnabled = true,
            isTimeGreater = true,
            timeCondition = 10
        )
    }

    private fun node(
        text: String? = null,
        clickable: Boolean = false,
        pkg: String = PETRA_PACKAGE
    ): AccessibilityNodeInfo {
        val info = AccessibilityNodeInfo.obtain()
        info.text = text
        info.packageName = pkg
        info.isClickable = clickable
        info.isEnabled = true
        info.isVisibleToUser = true
        return info
    }

    private fun link(parent: AccessibilityNodeInfo, childInfo: AccessibilityNodeInfo) {
        Shadows.shadowOf(parent).addChild(childInfo)
    }

    private fun petraOrderCard(
        price: String = "4.72 د.أ",
        time: String = "3.47 دقيقة • 1.4 كم",
        reject: String? = null
    ): AccessibilityNodeInfo {
        val root = node(pkg = PETRA_PACKAGE)
        link(root, node(text = price, pkg = PETRA_PACKAGE))
        link(root, node(text = time, pkg = PETRA_PACKAGE))
        if (reject != null) {
            val header = node(clickable = true, pkg = PETRA_PACKAGE)
            link(header, node(text = reject, pkg = PETRA_PACKAGE))
            link(root, header)
        }
        link(root, node(text = ACCEPT, clickable = true, pkg = PETRA_PACKAGE))
        return root
    }

    // --- 1. Never runs on a Jeeny package/root ---------------------------------

    @Test
    fun `jeeny window text never yields a petra accept or order evidence`() {
        val root = node(pkg = JEENY_PACKAGE)
        link(root, node(text = "قبول الطلبات", pkg = JEENY_PACKAGE))
        link(root, node(text = "نسبة القبول", pkg = JEENY_PACKAGE))
        link(root, node(text = "500", pkg = JEENY_PACKAGE))
        link(root, node(text = "أبراج مدينة الشرق", pkg = JEENY_PACKAGE))

        val detection = PetraDetector.detect(root, DEFAULTS, PETRA_PACKAGE)

        assertNull(detection.scan.acceptButtonNode)
        assertNull(detection.orderFingerprint)
        assertFalse(detection.hasOrderEvidence)
        assertFalse(detection.requiredFieldsReady)
        assertFalse(detection.matched)
    }

    // --- 2/3. Operates on the supplied root; preserves existing scan/eval result --

    @Test
    fun `detect uses the supplied root only and preserves the existing scan result`() {
        val root = petraOrderCard()
        val detection = PetraDetector.detect(root, MATCHING, PETRA_PACKAGE)

        assertEquals(ACCEPT, detection.scan.acceptButtonNode?.text?.toString())
        assertEquals(4.72, detection.scan.detectedPrice!!, 1e-9)
        assertEquals(3.47, detection.scan.detectedTimeMinutes!!, 1e-9)
        assertTrue(detection.hasOrderEvidence)
        assertTrue(detection.requiredFieldsReady)
        assertTrue(detection.matched)
        assertNotNull(detection.orderFingerprint)
    }

    @Test
    fun `detect fingerprint is deterministic and matches the helper`() {
        val detection = PetraDetector.detect(petraOrderCard(), MATCHING, PETRA_PACKAGE)
        val recomputed = PetraDetector.orderFingerprint(
            PETRA_PACKAGE,
            detection.scan.acceptButtonNode!!,
            detection.scan.detectedPrice?.toString(),
            detection.scan.detectedTimeMinutes?.toString()
        )
        assertEquals(recomputed, detection.orderFingerprint)
    }

    // --- 4. ACCEPT decision ------------------------------------------------------

    @Test
    fun `detect yields an ACCEPT decision for a matching petra card`() {
        val detection = PetraDetector.detect(petraOrderCard(), MATCHING, PETRA_PACKAGE)
        assertTrue(detection.hasOrderEvidence)
        assertTrue(detection.requiredFieldsReady)
        assertTrue(detection.matched)
        assertNotNull(detection.orderFingerprint)
    }

    // --- 5. REJECT decision ------------------------------------------------------

    @Test
    fun `detect yields a REJECT decision for a non-matching petra card`() {
        val root = petraOrderCard(price = "1.20 د.أ", reject = REJECT)
        val detection = PetraDetector.detect(root, DEFAULTS, PETRA_PACKAGE)

        assertTrue(detection.hasOrderEvidence)
        assertTrue(detection.requiredFieldsReady)
        assertFalse(detection.matched)
        assertEquals(REJECT, detection.scan.rejectButtonNode?.text?.toString())
    }

    // --- 6. NO_ORDER -------------------------------------------------------------

    @Test
    fun `detect yields NO_ORDER for an idle petra window without evidence`() {
        val root = node(pkg = PETRA_PACKAGE)
        link(root, node(text = "أنت متصل • بانتظار الطلبات...", pkg = PETRA_PACKAGE))
        link(root, node(text = "500", pkg = PETRA_PACKAGE))
        link(root, node(text = "قبول الطلبات", pkg = PETRA_PACKAGE))

        val detection = PetraDetector.detect(root, DEFAULTS, PETRA_PACKAGE)

        assertFalse(detection.hasOrderEvidence)
        assertFalse(detection.requiredFieldsReady)
        assertFalse(detection.matched)
        assertNull(detection.scan.acceptButtonNode)
        assertNull(detection.orderFingerprint)
    }

    // --- 7. INCOMPLETE evidence --------------------------------------------------

    @Test
    fun `detect reports INCOMPLETE fields when required evidence is missing`() {
        val root = node(pkg = PETRA_PACKAGE)
        link(root, node(text = "4.72 د.أ"))
        link(root, node(text = ACCEPT, clickable = true))

        val detection = PetraDetector.detect(root, DEFAULTS, PETRA_PACKAGE)

        assertTrue(detection.hasOrderEvidence)
        assertFalse(detection.requiredFieldsReady)
        assertNotNull(detection.orderFingerprint)
    }

    // --- 8. Live accept re-verification (supplied live root only) ----------------

    @Test
    fun `reVerifyAccept confirms the same live card for a matching order`() {
        val prior = PetraDetector.detect(petraOrderCard(), MATCHING, PETRA_PACKAGE)
        val review = PetraDetector.reVerifyAccept(
            petraOrderCard(), MATCHING, PETRA_PACKAGE, prior.orderFingerprint!!,
            prior.scan.detectedPrice, prior.scan.detectedTimeMinutes
        )

        assertTrue(review.valid)
        assertNull(review.reason)
        assertEquals(ACCEPT, review.freshAccept?.text?.toString())
    }

    @Test
    fun `reVerifyAccept aborts when the live accept node disappears`() {
        val prior = PetraDetector.detect(petraOrderCard(), MATCHING, PETRA_PACKAGE)
        val stale = node(pkg = PETRA_PACKAGE)
        link(stale, node(text = "4.72 د.أ"))
        link(stale, node(text = "3.47 دقيقة • 1.4 كم"))

        val review = PetraDetector.reVerifyAccept(
            stale, MATCHING, PETRA_PACKAGE, prior.orderFingerprint!!,
            prior.scan.detectedPrice, prior.scan.detectedTimeMinutes
        )

        assertFalse(review.valid)
        assertEquals(PetraDetector.PetraAbortReason.ACCEPT_NODE_STALE, review.reason)
    }

    @Test
    fun `reVerifyAccept aborts when the live order context is lost`() {
        val prior = PetraDetector.detect(petraOrderCard(), MATCHING, PETRA_PACKAGE)
        val review = PetraDetector.reVerifyAccept(
            node(pkg = PETRA_PACKAGE), MATCHING, PETRA_PACKAGE, prior.orderFingerprint!!,
            prior.scan.detectedPrice, prior.scan.detectedTimeMinutes
        )

        assertFalse(review.valid)
        assertEquals(PetraDetector.PetraAbortReason.ORDER_CONTEXT_LOST, review.reason)
    }

    @Test
    fun `reVerifyAccept aborts when the live card is a different order`() {
        val prior = PetraDetector.detect(petraOrderCard(price = "1.20 د.أ"), MATCHING, PETRA_PACKAGE)
        val review = PetraDetector.reVerifyAccept(
            petraOrderCard(price = "4.72 د.أ"), MATCHING, PETRA_PACKAGE, prior.orderFingerprint!!,
            prior.scan.detectedPrice, prior.scan.detectedTimeMinutes
        )

        assertFalse(review.valid)
        assertEquals(PetraDetector.PetraAbortReason.FIELDS_OR_FINGERPRINT, review.reason)
    }

    @Test
    fun `reVerifyAccept aborts on a live main settings screen`() {
        val prior = PetraDetector.detect(petraOrderCard(), MATCHING, PETRA_PACKAGE)
        val mainScreen = node(pkg = PETRA_PACKAGE)
        link(mainScreen, node(text = "تعديل الشروط"))

        val review = PetraDetector.reVerifyAccept(
            mainScreen, MATCHING, PETRA_PACKAGE, prior.orderFingerprint!!,
            prior.scan.detectedPrice, prior.scan.detectedTimeMinutes
        )

        assertFalse(review.valid)
        assertEquals(PetraDetector.PetraAbortReason.MAIN_SETTINGS_SCREEN, review.reason)
    }

    // --- 8b. Live reject re-verification (opt-in REJECT path) ---------------------

    @Test
    fun `reVerifyReject livelifes the exact reject node while the decision is still REJECT`() {
        val prior = PetraDetector.detect(
            petraOrderCard(price = "1.20 د.أ", reject = REJECT), DEFAULTS, PETRA_PACKAGE
        )
        assertNotNull(prior.scan.rejectButtonNode)

        val review = PetraDetector.reVerifyReject(
            petraOrderCard(price = "1.20 د.أ", reject = REJECT), DEFAULTS, PETRA_PACKAGE,
            prior.orderFingerprint!!, prior.scan.detectedPrice, prior.scan.detectedTimeMinutes
        )

        assertTrue(review.valid)
        assertNull(review.reason)
        assertEquals(REJECT, review.freshReject?.text?.toString())
    }

    @Test
    fun `reVerifyReject aborts when the live reject node is missing`() {
        val prior = PetraDetector.detect(
            petraOrderCard(price = "1.20 د.أ", reject = REJECT), DEFAULTS, PETRA_PACKAGE
        )

        val review = PetraDetector.reVerifyReject(
            petraOrderCard(price = "1.20 د.أ", reject = null), DEFAULTS, PETRA_PACKAGE,
            prior.orderFingerprint!!, prior.scan.detectedPrice, prior.scan.detectedTimeMinutes
        )

        assertFalse(review.valid)
        assertEquals(PetraDetector.PetraAbortReason.REJECT_NODE_STALE, review.reason)
    }

    @Test
    fun `reVerifyReject aborts when the live accept node is gone`() {
        val prior = PetraDetector.detect(
            petraOrderCard(price = "1.20 د.أ", reject = REJECT), DEFAULTS, PETRA_PACKAGE
        )
        val live = node(pkg = PETRA_PACKAGE)
        link(live, node(text = "1.20 د.أ"))
        link(live, node(text = "3.47 دقيقة • 1.4 كم"))
        val header = node(clickable = true, pkg = PETRA_PACKAGE)
        link(header, node(text = REJECT, pkg = PETRA_PACKAGE))
        link(live, header)

        val review = PetraDetector.reVerifyReject(
            live, DEFAULTS, PETRA_PACKAGE, prior.orderFingerprint!!,
            prior.scan.detectedPrice, prior.scan.detectedTimeMinutes
        )

        assertFalse(review.valid)
        assertEquals(PetraDetector.PetraAbortReason.ACCEPT_NODE_STALE, review.reason)
    }

    @Test
    fun `reVerifyReject aborts on a live main settings screen`() {
        val prior = PetraDetector.detect(
            petraOrderCard(price = "1.20 د.أ", reject = REJECT), MATCHING, PETRA_PACKAGE
        )
        val mainScreen = node(pkg = PETRA_PACKAGE)
        link(mainScreen, node(text = "تعديل الشروط"))

        val review = PetraDetector.reVerifyReject(
            mainScreen, MATCHING, PETRA_PACKAGE, prior.orderFingerprint!!,
            prior.scan.detectedPrice, prior.scan.detectedTimeMinutes
        )

        assertFalse(review.valid)
        assertEquals(PetraDetector.PetraAbortReason.MAIN_SETTINGS_SCREEN, review.reason)
    }

    @Test
    fun `reVerifyReject yields FIELDS_OR_FINGERPRINT when live fields are no longer ready`() {
        val prior = PetraDetector.detect(
            petraOrderCard(price = "1.20 د.أ", reject = REJECT), MATCHING, PETRA_PACKAGE
        )
        val liveNoTime = node(pkg = PETRA_PACKAGE)
        val acceptHeader = node(clickable = true, pkg = PETRA_PACKAGE)
        link(acceptHeader, node(text = ACCEPT, pkg = PETRA_PACKAGE))
        link(liveNoTime, acceptHeader)
        link(liveNoTime, node(text = "1.20 د.أ"))
        val rejectHeader = node(clickable = true, pkg = PETRA_PACKAGE)
        link(rejectHeader, node(text = REJECT, pkg = PETRA_PACKAGE))
        link(liveNoTime, rejectHeader)

        val review = PetraDetector.reVerifyReject(
            liveNoTime, MATCHING, PETRA_PACKAGE, prior.orderFingerprint!!,
            prior.scan.detectedPrice, prior.scan.detectedTimeMinutes
        )

        assertFalse(review.valid)
        assertEquals(PetraDetector.PetraAbortReason.FIELDS_OR_FINGERPRINT, review.reason)
    }

    // --- Source contract: synchronous child, supplied root, NO capabilities -------

    @Test
    fun `source contract - detector is a synchronous child with zero service capabilities`() {
        val src = File("src/main/java/com/example/service/scanner/petra/PetraDetector.kt")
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
            assertFalse("PetraDetector must not contain '$token'", src.contains(token))
        }
    }

    @Test
    fun `source contract - detector uses only the observed snapshot overloads`() {
        val src = File("src/main/java/com/example/service/scanner/petra/PetraDetector.kt")
            .readText().replace(Regex("\\s+"), " ")
        assertTrue(
            "petra funnel + accept re-verify + reject re-verify must use the snapshot overload",
            Regex("PetraOrderEvaluator\\.matches\\(\\s*scanConfig,").findAll(src).count() >= 3
        )
        assertTrue(
            "detector must evaluate fields via the snapshot overload in the funnel and both live re-verifications",
            Regex("OrderActionChecks\\.fieldsReady\\(\\s*scanConfig,").findAll(src).count() >= 2
        )
    }
}
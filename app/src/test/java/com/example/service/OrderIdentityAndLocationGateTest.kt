package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.cancel.CancelDetector
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Characterization tests for the stable, privacy-safe order identity helpers still reused by the rebuilt scanner.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class OrderIdentityAndLocationGateTest {

    private fun scope(rect: Rect?, pkg: String? = null): CancelDetector.OrderScope =
        CancelDetector.OrderScope(
            containerNode = null,
            scopeRect = rect,
            acceptNode = null,
            rootNode = null,
            currentPackage = pkg
        )

    private fun node(bounds: Rect): AccessibilityNodeInfo = AccessibilityNodeInfo.obtain().apply {
        setBoundsInScreen(bounds)
    }

    // --- OrderIdentity.maskForDiag ------------------------------------------

    @Test
    fun `maskForDiag returns question mark for null`() {
        assertEquals("?", OrderIdentity.maskForDiag(null))
    }

    @Test
    fun `maskForDiag passes short entries through unchanged`() {
        assertEquals("short", OrderIdentity.maskForDiag("short"))
    }

    @Test
    fun `maskForDiag truncates long entries to 15 chars plus ellipsis`() {
        assertEquals("ABCDEFGHIJKLMNO…", OrderIdentity.maskForDiag("ABCDEFGHIJKLMNOPQRST"))
    }

    // --- OrderIdentity.acceptLatencyCandidateKey ----------------------------

    @Test
    fun `acceptLatencyCandidateKey quantizes accept bounds`() {
        assertEquals("jeeny|0,0,2,1", OrderIdentity.acceptLatencyCandidateKey("jeeny", node(Rect(0, 0, 100, 40))))
    }

    // --- OrderIdentity fingerprint helpers -----------------------------------

    @Test
    fun `currentOrderFingerprint quantizes scope bounds and embeds price and eta`() {
        val fp = OrderIdentity.currentOrderFingerprint("jeeny", scope(Rect(0, 0, 100, 40)), "25.0", "10")
        assertEquals("jeeny|25.0|10|0,0,2,1", fp)
    }

    @Test
    fun `currentOrderFingerprint uses dash placeholders when price or eta missing`() {
        val fp = OrderIdentity.currentOrderFingerprint("jeeny", scope(Rect(0, 0, 100, 40)), null, null)
        assertEquals("jeeny|-|-|0,0,2,1", fp)
    }

    @Test
    fun `blockedOrderFingerprint embeds normalized matched entry and quantized bounds`() {
        val fp = OrderIdentity.blockedOrderFingerprint("jeeny", scope(Rect(0, 0, 100, 40)), "Shaala Quarter", 25.0f, 10)
        assertEquals("jeeny|shaala quarter|25.0|10|0,0,2,1", fp)
    }

}

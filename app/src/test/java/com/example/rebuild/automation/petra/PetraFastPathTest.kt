package com.example.rebuild.automation.petra

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.service.ScanConfigSnapshot
import com.example.service.TaxiApp
import com.example.service.TaxiAppPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PetraFastPathTest {
    private val pkg = TaxiAppPolicy.PETRA_RIDE_PACKAGE

    private fun node(
        text: String? = null,
        packageName: String = pkg,
        bounds: Rect = Rect(0, 0, 200, 100)
    ) = AccessibilityNodeInfo.obtain().apply {
        this.text = text
        this.packageName = packageName
        isEnabled = true
        isVisibleToUser = true
        setBoundsInScreen(bounds)
    }

    private fun link(parent: AccessibilityNodeInfo, vararg children: AccessibilityNodeInfo) {
        children.forEach { Shadows.shadowOf(parent).addChild(it) }
    }

    @Test
    fun `strict Petra signals produce a fast candidate`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        val accept = node("قبول", bounds = Rect(700, 2100, 1000, 2250))
        val reject = node("رفض", bounds = Rect(850, 200, 1000, 320))
        val price = node("4.72 د.أ", bounds = Rect(100, 1200, 350, 1320))
        val eta = node("3.47 دقيقة • 1.4 كم", bounds = Rect(100, 1400, 500, 1520))
        link(root, reject, price, eta, accept)

        val candidate = PetraFastPath.probe(root)

        assertNotNull(candidate)
        assertEquals(4.72, candidate!!.price, 0.001)
        assertEquals(3.47, candidate.etaMinutes, 0.001)
        assertNotNull(candidate.rejectNode)
    }

    @Test
    fun `reject control is not required for a fast candidate`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        val accept = node("قبول", bounds = Rect(700, 2100, 1000, 2250))
        val price = node("4.72 د.أ", bounds = Rect(100, 1200, 350, 1320))
        val eta = node("3.47 دقيقة • 1.4 كم", bounds = Rect(100, 1400, 500, 1520))
        link(root, price, eta, accept)

        val candidate = PetraFastPath.probe(root)

        assertNotNull(candidate)
        assertNull(candidate!!.rejectNode)
        assertEquals(4.72, candidate.price, 0.001)
        assertEquals(3.47, candidate.etaMinutes, 0.001)
    }

    @Test
    fun `accept substring is never enough`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        link(
            root,
            node("نسبة القبول"),
            node("4.72 د.أ"),
            node("3.47 دقيقة • 1.4 كم")
        )

        assertNull(PetraFastPath.probe(root))
    }

    @Test
    fun `plain number without JOD pairing is never a fare`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        link(root, node("قبول"), node("4.72"), node("3.47 دقيقة • 1.4 كم"))

        assertNull(PetraFastPath.probe(root))
    }

    @Test
    fun `foreign package evidence is ignored`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        link(
            root,
            node("قبول"),
            node("4.72 د.أ", packageName = "foreign.app"),
            node("3.47 دقيقة • 1.4 كم")
        )

        assertNull(PetraFastPath.probe(root))
    }

    @Test
    fun `reject enabled does not force a matching Petra order off the fast path`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        val card = node(bounds = Rect(40, 900, 1040, 2300))
        val accept = node("قبول", bounds = Rect(700, 2100, 1000, 2250))
        val price = node("4.72 د.أ", bounds = Rect(100, 1200, 350, 1320))
        val eta = node("3.47 دقيقة • 1.4 كم", bounds = Rect(100, 1400, 500, 1520))
        link(card, price, eta, accept)
        link(root, card)

        val config = ScanConfigSnapshot(
            selectedMode = TaxiApp.PETRA_RIDE,
            rejectEnabled = true,
            blockedLocations = emptySet(),
            isPriceEnabled = true,
            isPriceGreater = true,
            priceCondition = 2.5f,
            isTimeEnabled = true,
            isTimeGreater = false,
            timeCondition = 10
        )

        val snapshot = PetraScanner.scan(root, config)

        assertEquals(true, snapshot.fastPath)
        assertEquals(true, snapshot.complete)
        assertNull(snapshot.rejectNode)
    }

}

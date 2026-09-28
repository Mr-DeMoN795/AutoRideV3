package com.example.rebuild.automation.petra

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.cancel.CancelDetector
import com.example.service.TaxiAppPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PetraCancelTest {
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

    private fun scope(root: AccessibilityNodeInfo, rect: Rect) =
        CancelDetector.OrderScope(null, rect, null, root, pkg)

    @Test
    fun `fallback finds only exact Petra reject label`() {
        val root = node()
        val wrong = node("رفض الطلب")
        val exact = node("رفض")
        link(root, wrong, exact)

        assertEquals(exact, PetraCancel.resolveFallback(root, pkg, scope(root, Rect(0, 0, 200, 100))))
    }

    @Test
    fun `fallback ignores foreign package reject`() {
        val root = node()
        link(root, node("رفض", packageName = "foreign.app"))

        assertNull(PetraCancel.resolveFallback(root, pkg, scope(root, Rect(0, 0, 200, 100))))
    }

    @Test
    fun `fallback never selects reject from another order card`() {
        val root = node(bounds = Rect(0, 0, 1000, 1200))
        val otherCard = node(bounds = Rect(0, 100, 800, 500))
        val currentCard = node(bounds = Rect(0, 600, 800, 1000))
        val wrongReject = node("رفض", bounds = Rect(20, 120, 120, 180))
        val correctReject = node("رفض", bounds = Rect(20, 620, 120, 680))
        link(root, otherCard, currentCard)
        link(otherCard, wrongReject)
        link(currentCard, correctReject)

        assertEquals(
            correctReject,
            PetraCancel.resolveFallback(root, pkg, scope(root, Rect(0, 600, 800, 1000)))
        )
        assertNull(
            PetraCancel.resolveFallback(root, pkg, scope(root, Rect(850, 600, 950, 1000)))
        )
    }

    @Test
    fun `fallback fails closed without a correlated order scope`() {
        val root = node()
        link(root, node("رفض"))

        assertNull(PetraCancel.resolveFallback(root, pkg, null))
    }

    @Test
    fun `unique header reject is allowed for one correlated order`() {
        val root = node(bounds = Rect(0, 0, 1000, 1200))
        val card = node(bounds = Rect(0, 600, 800, 1000))
        val accept = node("قبول", bounds = Rect(400, 800, 700, 900))
        val headerReject = node("رفض", bounds = Rect(850, 100, 950, 180))
        link(card, accept)
        link(root, headerReject, card)
        val orderScope = CancelDetector.OrderScope(
            card, Rect(0, 600, 800, 1000), accept, root, pkg
        )

        assertEquals(headerReject, PetraCancel.resolveFallback(root, pkg, orderScope))

        // A second exact Accept makes the header action ambiguous.
        link(root, node("قبول", bounds = Rect(20, 200, 200, 280)))
        assertNull(PetraCancel.resolveFallback(root, pkg, orderScope))
    }

    @Test
    fun `fallback rejects wrong root package`() {
        val root = node(packageName = "foreign.app")
        link(root, node("رفض", packageName = "foreign.app"))

        assertNull(PetraCancel.resolveFallback(root, pkg, scope(root, Rect(0, 0, 200, 100))))
    }
}

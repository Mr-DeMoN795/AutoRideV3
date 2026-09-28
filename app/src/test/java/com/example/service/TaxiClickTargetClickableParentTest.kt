package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TaxiClickTargetClickableParentTest {
    private companion object {
        const val PKG = "me.com.easytaxista"
    }

    private fun node(text: String? = null, clickable: Boolean = false): AccessibilityNodeInfo {
        val info = AccessibilityNodeInfo.obtain()
        info.text = text
        info.packageName = PKG
        info.isClickable = clickable
        info.isEnabled = true
        info.isVisibleToUser = true
        info.setBoundsInScreen(Rect(0, 0, 1000, 2000))
        return info
    }

    private fun link(parent: AccessibilityNodeInfo, child: AccessibilityNodeInfo) {
        Shadows.shadowOf(parent).addChild(child)
    }

    @Test
    fun `a non clickable accept text child resolves to its nearest safe clickable parent`() {
        val parent = node(clickable = true)
        val child = node(text = "قبول")
        link(parent, child)
        val resolved = TaxiClickTargetSafety.resolve(child, PKG, accepting = true)
        assertEquals("the nearest clickable ancestor must be the click target", parent, resolved)
        assertNotEquals("the non-clickable text child must never be its own target", child, resolved)
        assertFalse(child.isClickable)
    }

    @Test
    fun `the resolved clickable parent receives the action click without coordinates`() {
        val parent = node(clickable = true)
        val child = node(text = "قبول")
        link(parent, child)
        val clicked = mutableListOf<AccessibilityNodeInfo>()
        val ok = TaxiClickTargetSafety.clickNative(
            node = child,
            pkg = PKG,
            accepting = true,
            mayAct = { true },
            refresh = { true },
            click = { node ->
                clicked += node
                true
            }
        )
        assertTrue("the native click must succeed through the ancestor", ok)
        assertEquals("the click must target the clickable parent, not the text child", listOf(parent), clicked)
    }

    @Test
    fun `a clickable parent carrying ride state vocabulary is never an accepted target`() {
        val parent = node(clickable = true, text = "بدء الرحلة")
        val child = node(text = "قبول")
        link(parent, child)
        assertNull(
            "ride-state vocabulary on the ancestor must fail the safe tree",
            TaxiClickTargetSafety.resolve(child, PKG, accepting = true)
        )
    }

    @Test
    fun `ride state evidence detection reuses the provider safe vocabulary`() {
        assertTrue(TaxiClickTargetSafety.hasRideStateEvidence(listOf("بدء الرحلة الآن", "details")))
        assertTrue(TaxiClickTargetSafety.hasRideStateEvidence(listOf("Start trip")))
        assertTrue(TaxiClickTargetSafety.hasRideStateEvidence(listOf("إكمال الرحلة")))
        assertTrue(TaxiClickTargetSafety.hasRideStateEvidence(listOf("navigation")))
        assertFalse(TaxiClickTargetSafety.hasRideStateEvidence(listOf("قبول الطلبات", "menu")))
        assertFalse(TaxiClickTargetSafety.hasRideStateEvidence(emptyList()))
    }
}
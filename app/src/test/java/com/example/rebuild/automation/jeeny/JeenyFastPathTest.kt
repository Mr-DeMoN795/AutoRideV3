package com.example.rebuild.automation.jeeny

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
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
class JeenyFastPathTest {

    private fun node(
        text: String? = null,
        pkg: String = JeenyFastPath.PACKAGE_NAME,
        viewId: String? = null,
        bounds: Rect = Rect(0, 0, 300, 120)
    ) = AccessibilityNodeInfo.obtain().apply {
        this.text = text
        packageName = pkg
        isEnabled = true
        isVisibleToUser = true
        viewId?.let { viewIdResourceName = it }
        setBoundsInScreen(bounds)
    }

    private fun link(parent: AccessibilityNodeInfo, vararg children: AccessibilityNodeInfo) {
        children.forEach { Shadows.shadowOf(parent).addChild(it) }
    }

    @Test
    fun `exact Jeeny ids produce a complete fast candidate`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        val accept = node(
            text = "قبول",
            viewId = JeenyFastPath.ACCEPT_ID,
            bounds = Rect(700, 2100, 1000, 2250)
        )
        val fare = node(
            text = "4.72 JOD",
            viewId = JeenyFastPath.FARE_ID,
            bounds = Rect(100, 1200, 350, 1320)
        )
        val eta = node(
            text = "3 min",
            viewId = JeenyFastPath.ETA_ID,
            bounds = Rect(100, 1400, 350, 1520)
        )
        link(root, fare, eta, accept)

        val candidate = JeenyFastPath.probe(root)

        assertNotNull(candidate)
        assertEquals(4.72f, candidate!!.price, 0.001f)
        assertEquals(3, candidate.etaMinutes)
        assertEquals(180, candidate.etaSeconds)
        assertEquals(JeenyFastPath.ACCEPT_ID, candidate.acceptNode.viewIdResourceName)
    }

    @Test
    fun `missing exact ETA id fails closed to semantic fallback`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        link(
            root,
            node("قبول", viewId = JeenyFastPath.ACCEPT_ID),
            node("4.72 JOD", viewId = JeenyFastPath.FARE_ID),
            node("3 min")
        )

        assertNull(JeenyFastPath.probe(root))
    }

    @Test
    fun `foreign package exact-looking nodes are rejected`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        link(
            root,
            node("قبول", pkg = "com.attacker.fake", viewId = JeenyFastPath.ACCEPT_ID),
            node("4.72 JOD", viewId = JeenyFastPath.FARE_ID),
            node("3 min", viewId = JeenyFastPath.ETA_ID)
        )

        assertNull(JeenyFastPath.probe(root))
    }

    @Test
    fun `Arabic decimal separator fare parses on exact fare id`() {
        val root = node(bounds = Rect(0, 0, 1080, 2400))
        link(
            root,
            node("قبول", viewId = JeenyFastPath.ACCEPT_ID),
            node("٤٫٧٢ د.أ", viewId = JeenyFastPath.FARE_ID),
            node("٣ دقائق", viewId = JeenyFastPath.ETA_ID)
        )

        val candidate = JeenyFastPath.probe(root)

        assertNotNull(candidate)
        assertEquals(4.72f, candidate!!.price, 0.001f)
        assertEquals(180, candidate.etaSeconds)
    }
}

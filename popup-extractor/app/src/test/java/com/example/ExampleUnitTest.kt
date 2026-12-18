package com.example

import com.example.extractor.domain.NodeTreeParser
import com.example.extractor.model.BoundingBoxPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Local JVM unit tests for price parsing, tap point jitter clamping, and threshold checks.
 */
class ExampleUnitTest {
    @Test
    fun parsePriceAmount_handlesEnglishAndArabicFormats() {
        val p1 = NodeTreeParser.parsePriceAmount("1.50 JOD")
        assertEquals(1.50, p1!!, 0.0001)
        assertTrue(p1 < 2.0)

        val p2 = NodeTreeParser.parsePriceAmount("١٫٧٥ دينار")
        assertEquals(1.75, p2!!, 0.0001)
        assertTrue(p2 < 2.0)

        val p3 = NodeTreeParser.parsePriceAmount("1,99 JD")
        assertEquals(1.99, p3!!, 0.0001)
        assertTrue(p3 < 2.0)

        val p4 = NodeTreeParser.parsePriceAmount("2.00 JOD")
        assertEquals(2.0, p4!!, 0.0001)
        assertFalse(p4 < 2.0)

        val p5 = NodeTreeParser.parsePriceAmount("3.50 د.أ")
        assertEquals(3.5, p5!!, 0.0001)
        assertFalse(p5 < 2.0)

        assertNull(NodeTreeParser.parsePriceAmount(null))
        assertNull(NodeTreeParser.parsePriceAmount(""))
        assertNull(NodeTreeParser.parsePriceAmount("No price"))
    }

    @Test
    fun computeHumanTapPoint_clampsJitterInsideBoundsAndRejectsEmpty() {
        val buttonBounds = BoundingBoxPx(left = 520, top = 820, right = 860, bottom = 920)
        val point = NodeTreeParser.computeHumanTapPoint(buttonBounds, jitterX = 5, jitterY = -4)
        assertNotNull(point)
        assertEquals(695f, point!!.first, 0.001f)
        assertEquals(866f, point.second, 0.001f)

        val tinyBounds = BoundingBoxPx(left = 100, top = 200, right = 104, bottom = 204)
        val clampedLow = NodeTreeParser.computeHumanTapPoint(tinyBounds, jitterX = -6, jitterY = -6)
        assertEquals(100f, clampedLow!!.first, 0.001f)
        assertEquals(200f, clampedLow.second, 0.001f)

        val clampedHigh = NodeTreeParser.computeHumanTapPoint(tinyBounds, jitterX = 6, jitterY = 6)
        assertEquals(103f, clampedHigh!!.first, 0.001f)
        assertEquals(203f, clampedHigh.second, 0.001f)

        assertNull(NodeTreeParser.computeHumanTapPoint(BoundingBoxPx(0, 0, 0, 0)))
        assertNull(NodeTreeParser.computeHumanTapPoint(BoundingBoxPx(200, 200, 200, 250)))
    }

    @Test
    fun computeHumanTapPoint_clampsNegativeSlideBoundsInsideScreenAndRedBox() {
        val redBox = BoundingBoxPx(left = 100, top = 1200, right = 980, bottom = 2100)

        // Partially slid-in from left (left < 0) overlapping redBox
        val slidingBounds = BoundingBoxPx(left = -300, top = 1850, right = 420, bottom = 1950)
        val slidingPoint = NodeTreeParser.computeHumanTapPoint(
            bounds = slidingBounds,
            screenWidth = 1080,
            screenHeight = 2400,
            redBoundingBoxPx = redBox,
            jitterX = 0,
            jitterY = 0
        )
        assertNotNull(slidingPoint)
        assertTrue(slidingPoint!!.first in 100f..419f)
        assertTrue(slidingPoint.second in 1850f..1949f)

        // Completely negative X during slide animation still clamps safely on-screen inside redBox
        val offscreenLeft = BoundingBoxPx(left = -600, top = 1850, right = -100, bottom = 1950)
        val clampedLeft = NodeTreeParser.computeHumanTapPoint(
            bounds = offscreenLeft,
            screenWidth = 1080,
            screenHeight = 2400,
            redBoundingBoxPx = redBox,
            jitterX = -5,
            jitterY = 2
        )
        assertNotNull(clampedLeft)
        assertTrue(clampedLeft!!.first in 8f..1072f)
        assertTrue(clampedLeft.second in 8f..2392f)
        assertEquals(100f, clampedLeft.first, 0.001f)

        // Bounds extending past right/bottom screen edges clamp inside [8, w-8] x [8, h-8]
        val overflowRightBottom = BoundingBoxPx(left = 1075, top = 2395, right = 1200, bottom = 2500)
        val clampedEdge = NodeTreeParser.computeHumanTapPoint(
            bounds = overflowRightBottom,
            screenWidth = 1080,
            screenHeight = 2400,
            redBoundingBoxPx = null,
            jitterX = 6,
            jitterY = 6
        )
        assertNotNull(clampedEdge)
        assertTrue(clampedEdge!!.first in 8f..1072f)
        assertTrue(clampedEdge.second in 8f..2392f)
    }

    @Test
    fun normalizeVisibleText_stripsInvisibleBidiAndSpaceMarks() {
        val dirtyPrice = " \u200f\u202b1.75\u00a0JD\u202c\u200e "
        assertEquals("1.75 JD", NodeTreeParser.normalizeVisibleText(dirtyPrice))
        assertEquals(1.75, NodeTreeParser.parsePriceAmount(dirtyPrice)!!, 0.0001)

        val lroWrapped = "\u202d 2.30\u00a0د.أ \u202e"
        assertEquals("2.30 د.أ", NodeTreeParser.normalizeVisibleText(lroWrapped))
    }
}


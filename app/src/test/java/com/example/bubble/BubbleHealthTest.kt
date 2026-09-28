package com.example.bubble

import com.example.bubble.BubbleHealth.WmLiveness
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleHealthTest {

    @Test
    fun `healthy attached visible bubble requires no repair`() {
        assertFalse(
            BubbleHealth.needsRepair(
                viewNull = false,
                attached = true,
                hasToken = true,
                overlapFraction = 1.0,
                wmLiveness = WmLiveness.NORMAL
            )
        )
    }

    @Test
    fun `missing view always needs repair`() {
        assertTrue(
            BubbleHealth.needsRepair(
                viewNull = true,
                attached = false,
                hasToken = false,
                overlapFraction = 0.0,
                wmLiveness = WmLiveness.PROBE_THREW
            )
        )
    }

    @Test
    fun `detached view needs repair even with a token`() {
        assertTrue(
            BubbleHealth.needsRepair(
                viewNull = false,
                attached = false,
                hasToken = true,
                overlapFraction = 1.0,
                wmLiveness = WmLiveness.NORMAL
            )
        )
    }

    @Test
    fun `missing window token needs repair`() {
        assertTrue(
            BubbleHealth.needsRepair(
                viewNull = false,
                attached = true,
                hasToken = false,
                overlapFraction = 1.0,
                wmLiveness = WmLiveness.NORMAL
            )
        )
    }

    @Test
    fun `probe threw means the window manager lost the window even when the view still claims attachment`() {
        assertTrue(
            BubbleHealth.needsRepair(
                viewNull = false,
                attached = true,
                hasToken = true,
                overlapFraction = 1.0,
                wmLiveness = WmLiveness.PROBE_THREW
            )
        )
    }

    @Test
    fun `fully off-screen bubble needs repair`() {
        assertTrue(
            BubbleHealth.needsRepair(
                viewNull = false,
                attached = true,
                hasToken = true,
                overlapFraction = 0.0,
                wmLiveness = WmLiveness.NORMAL
            )
        )
    }

    @Test
    fun `mostly off-screen bubble below threshold needs repair`() {
        assertTrue(
            BubbleHealth.needsRepair(
                viewNull = false,
                attached = true,
                hasToken = true,
                overlapFraction = 0.2,
                wmLiveness = WmLiveness.NORMAL
            )
        )
    }

    @Test
    fun `overlap at the threshold boundary is acceptable`() {
        assertFalse(
            BubbleHealth.needsRepair(
                viewNull = false,
                attached = true,
                hasToken = true,
                overlapFraction = 0.25,
                wmLiveness = WmLiveness.NORMAL
            )
        )
    }

    @Test
    fun `edge-visible bubble is acceptable`() {
        assertFalse(
            BubbleHealth.needsRepair(
                viewNull = false,
                attached = true,
                hasToken = true,
                overlapFraction = 0.9,
                wmLiveness = WmLiveness.NORMAL
            )
        )
    }

    @Test
    fun `any failure condition overrides an otherwise healthy view`() {
        for (overlap in listOf(1.0, 0.5, 0.25)) {
            assertTrue(
                BubbleHealth.needsRepair(
                    viewNull = false,
                    attached = true,
                    hasToken = true,
                    overlapFraction = overlap,
                    wmLiveness = WmLiveness.PROBE_THREW
                )
            )
        }
    }
}
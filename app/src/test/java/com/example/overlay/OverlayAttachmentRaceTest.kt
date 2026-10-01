package com.example.overlay

import android.content.Context
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.example.service.ProductShellAccessibilityService
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OverlayAttachmentRaceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun cleanup() {
        ProductShellAccessibilityService.isOverlayActiveFlow.value = false
    }

    @Test
    fun `attach callback fired synchronously inside addView publishes canonical active state`() {
        ProductShellAccessibilityService.isOverlayActiveFlow.value = false
        val controller = OverlayController(context, {}) { attached ->
            ProductShellAccessibilityService.isOverlayActiveFlow.value = attached
        }
        val container = FrameLayout(context)

        controller.attachOwnedBubble(container) {
            // Simulates WindowManager.addView dispatching onViewAttachedToWindow before returning.
            controller.onBubbleAttached(container)
        }

        assertTrue(ProductShellAccessibilityService.isOverlayActiveFlow.value)
    }

    @Test
    fun `failed addView clears ownership publishes false and does not throw`() {
        ProductShellAccessibilityService.isOverlayActiveFlow.value = true
        val controller = OverlayController(context, {}) { attached ->
            ProductShellAccessibilityService.isOverlayActiveFlow.value = attached
        }

        controller.attachOwnedBubble(FrameLayout(context)) {
            throw IllegalStateException("simulated WindowManager failure")
        }

        assertFalse(ProductShellAccessibilityService.isOverlayActiveFlow.value)
        assertFalse(controller.isBubbleAttached())
    }
}

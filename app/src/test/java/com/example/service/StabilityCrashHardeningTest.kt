package com.example.service

import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StabilityCrashHardeningTest {

    @Test
    fun `isDescendantOf handles null nodes gracefully without crashing`() {
        assertFalse(ProductShellAccessibilityService.isDescendantOf(null, null))
        val node = AccessibilityNodeInfo.obtain()
        assertFalse(ProductShellAccessibilityService.isDescendantOf(node, null))
        assertFalse(ProductShellAccessibilityService.isDescendantOf(null, node))
    }

    @Test
    fun `findOrderContainer handles null etaNode gracefully without crashing`() {
        val acceptNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
        }
        val result = ProductShellAccessibilityService.findOrderContainer(
            acceptNode = acceptNode,
            etaNode = null,
            priceNode = null,
            priceRequired = false,
            getParent = { null }
        )
        assertNull(result)
    }

    @Test
    fun `scanJeeny does not crash with NPE when accept is found but eta is null`() {
        val service = ProductShellAccessibilityService()
        val root = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "قبول العرض"
            isClickable = true
        }
        val settings = SettingsSnapshot(
            providerMode = ProviderMode.ALL_SUPPORTED,
            priceCondition = PriceCondition(
                isEnabled = false,
                comparison = PriceComparison.GREATER_OR_EQUAL,
                thresholdMinorUnits = 0
            ),
            timeCondition = TimeCondition(thresholdMinutes = 10),
            blockedLocations = emptySet(),
            rejectNonMatching = false,
            soundOnAccept = false,
            autoOpenMap = false
        )

        val result = service.scanJeeny(
            root = root,
            settings = settings,
            maxNodes = 20,
            getChildren = { emptyList() },
            getParent = { null }
        )
        // With eta missing and time filter active, order is not ready and must return null safely without throwing NPE
        assertNull(result)
    }

    @Test
    fun `onAccessibilityEvent wraps all execution in top level try catch`() {
        val service = ProductShellAccessibilityService()
        // Calling with null or dummy event must never crash or throw uncaught exception
        service.onAccessibilityEvent(null)
    }
}

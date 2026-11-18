package com.example.service

import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PetraAcceptVerificationAndTimingTest {

    private val petraSettings = SettingsSnapshot(
        providerMode = ProviderMode.PETRA,
        priceCondition = PriceCondition(isEnabled = false, comparison = PriceComparison.GREATER_OR_EQUAL, thresholdMinorUnits = null),
        timeCondition = TimeCondition(thresholdMinutes = 10),
        blockedLocations = emptySet(),
        rejectNonMatching = false,
        soundOnAccept = true,
        autoOpenMap = true
    )

    @Test
    fun `scanPetra detects order with pure text and no resource IDs`() {
        val service = ProductShellAccessibilityService()
        val root = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.PETRA_PACKAGE
            isEnabled = true
            isVisibleToUser = true
        }
        val acceptNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.PETRA_PACKAGE
            text = "قبول"
            isEnabled = true
            isVisibleToUser = true
        }
        val priceNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.PETRA_PACKAGE
            text = "4.72 د.أ"
            isEnabled = true
            isVisibleToUser = true
        }
        val etaNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.PETRA_PACKAGE
            text = "4 دقيقة - 1.6 كم"
            isEnabled = true
            isVisibleToUser = true
        }

        val result = service.scanPetra(
            root = root,
            settings = petraSettings,
            maxNodes = 20,
            getChildren = { parent ->
                if (parent == root) listOf(acceptNode, priceNode, etaNode) else emptyList()
            },
            getParent = { node ->
                if (node != root) root else null
            },
            isSourceScan = false
        )

        assertNotNull("Order must be detected from pure text without IDs", result)
        assertEquals(472, result?.order?.priceMinorUnits)
        assertEquals(4, result?.order?.etaMinutes)
        assertEquals("قبول", result?.acceptNode?.text?.toString())
    }

    @Test
    fun `isPetraActiveTripAnchor detects Google Maps button and arrive button`() {
        val service = ProductShellAccessibilityService()

        val mapButtonWithHamza = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.PETRA_PACKAGE
            text = "التنقل بإستخدام جوجل"
            isEnabled = true
            isVisibleToUser = true
        }
        assertTrue(service.isPetraActiveTripAnchor(mapButtonWithHamza))

        val mapButtonWithoutHamza = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.PETRA_PACKAGE
            text = "التنقل باستخدام جوجل"
            isEnabled = true
            isVisibleToUser = true
        }
        assertTrue(service.isPetraActiveTripAnchor(mapButtonWithoutHamza))

        val arriveButton = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.PETRA_PACKAGE
            text = "الوصول"
            isEnabled = true
            isVisibleToUser = true
        }
        assertTrue(service.isPetraActiveTripAnchor(arriveButton))
    }

    @Test
    fun `handlePetraPendingAccept confirms when map button is visible and schedules 2s sound and 3s navigation`() {
        val service = ProductShellAccessibilityService()
        val nowMs = 100_000L
        service.pendingPetraAccept = ProductShellAccessibilityService.PendingPetraAccept("test-order-key", nowMs)

        val mapRoot = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.PETRA_PACKAGE
            text = "التنقل بإستخدام جوجل"
            isEnabled = true
            isVisibleToUser = true
        }

        val outcome = service.handlePetraPendingAccept(
            event = null,
            settings = petraSettings,
            nowMs = nowMs + 100L,
            getRoot = { mapRoot },
            getWindows = { null },
            getChildren = { emptyList() },
            getParent = { null }
        )

        assertEquals(ProductShellAccessibilityService.PetraPendingAcceptOutcome.CONFIRMED, outcome)
        // Dispatched at 100_000, confirmed at 100_100 -> elapsed = 100ms
        // Sound remaining: 2000 - 100 = 1900ms
        // Navigation remaining: 3000 - 100 = 2900ms
        assertEquals(1900L, service.lastScheduledPetraSoundDelayMs)
        assertEquals(2900L, service.lastScheduledPetraNavigationDelayMs)
    }
}

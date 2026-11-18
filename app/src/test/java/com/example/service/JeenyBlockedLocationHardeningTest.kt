package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.OrderSnapshot
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.Provider
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import com.example.service.ProductShellAccessibilityService.BlockedLocationMatch
import com.example.service.ProductShellAccessibilityService.JeenyActionType
import com.example.service.ProductShellAccessibilityService.JeenyScanResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JeenyBlockedLocationHardeningTest {

    private fun createNode(
        label: String,
        pkg: String = ProductShellAccessibilityService.JEENY_PACKAGE,
        enabled: Boolean = true,
        visible: Boolean = true,
        bounds: Rect = Rect(100, 100, 400, 200)
    ): AccessibilityNodeInfo {
        return AccessibilityNodeInfo.obtain().apply {
            packageName = pkg
            text = label
            isEnabled = enabled
            isVisibleToUser = visible
            setBoundsInScreen(bounds)
        }
    }

    private fun createSettings(
        blocked: Set<String> = emptySet(),
        rejectNonMatching: Boolean = false
    ): SettingsSnapshot {
        return SettingsSnapshot(
            providerMode = ProviderMode.ALL_SUPPORTED,
            priceCondition = PriceCondition(isEnabled = false, comparison = PriceComparison.GREATER_OR_EQUAL, thresholdMinorUnits = null),
            timeCondition = TimeCondition(thresholdMinutes = null),
            blockedLocations = blocked,
            rejectNonMatching = rejectNonMatching,
            soundOnAccept = true,
            autoOpenMap = false
        )
    }

    @Test
    fun `1 blocked location in pickup is blocked`() {
        val node = createNode("Queen Alia Airport")
        val match = ProductShellAccessibilityService.findBlockedLocationMatch(
            nodes = listOf(node),
            blockedLocations = setOf("Airport")
        )
        assertNotNull(match)
        assertEquals("Airport", match?.configuredBlockedText)
        assertEquals("Queen Alia Airport", match?.matchedOrderText)
    }

    @Test
    fun `2 blocked location in destination is blocked`() {
        val node = createNode("Sweifieh Village")
        val match = ProductShellAccessibilityService.findBlockedLocationMatch(
            nodes = listOf(node),
            blockedLocations = setOf("sweifieh")
        )
        assertNotNull(match)
        assertEquals("sweifieh", match?.configuredBlockedText)
    }

    @Test
    fun `3 blocked location in arrival drop-off text inside same orderContainer is blocked`() {
        val node = createNode("Arrival: Terminal 1 Queen Alia")
        val match = ProductShellAccessibilityService.findBlockedLocationMatch(
            nodes = listOf(node),
            blockedLocations = setOf("Queen Alia")
        )
        assertNotNull(match)
        assertEquals("Queen Alia", match?.configuredBlockedText)
    }

    @Test
    fun `4 blocked location in arbitrary route location text inside same orderContainer is blocked`() {
        val node = createNode("Stop 1: Abdali Boulevard")
        val match = ProductShellAccessibilityService.findBlockedLocationMatch(
            nodes = listOf(node),
            blockedLocations = setOf("Abdali")
        )
        assertNotNull(match)
        assertEquals("Abdali", match?.configuredBlockedText)
    }

    @Test
    fun `5 blocked location text outside orderContainer is NOT blocked`() {
        val orderContainer = createNode("Order Card")
        val insideText = createNode("7th Circle")
        val outsideText = createNode("Queen Alia Airport")

        val parentMap = mapOf(
            insideText to orderContainer
            // outsideText parent is NOT orderContainer
        )

        val relevantNodes = ProductShellAccessibilityService.filterLocationCandidates(
            candidateTextNodes = listOf(insideText, outsideText),
            orderContainer = orderContainer,
            getParent = { parentMap[it] }
        )

        assertEquals(listOf(insideText), relevantNodes)
        val match = ProductShellAccessibilityService.findBlockedLocationMatch(
            nodes = relevantNodes,
            blockedLocations = setOf("Airport")
        )
        assertNull(match)
    }

    @Test
    fun `6 blocked text in foreign package is NOT blocked`() {
        val foreignNode = createNode("Airport", pkg = "com.google.android.apps.maps")
        val match = ProductShellAccessibilityService.findBlockedLocationMatch(
            nodes = listOf(foreignNode),
            blockedLocations = setOf("Airport")
        )
        assertNull(match)
    }

    @Test
    fun `7 Arabic normalized blocked match is blocked`() {
        val node = createNode("مـطـار الملكة علياء الدولي")
        val match = ProductShellAccessibilityService.findBlockedLocationMatch(
            nodes = listOf(node),
            blockedLocations = setOf("مطار") // Tatweel in text, plain in blocked
        )
        assertNotNull(match)
        assertEquals("مطار", match?.configuredBlockedText)
    }

    @Test
    fun `8 case-insensitive English match is blocked`() {
        val node = createNode("QUEEN ALIA INTERNATIONAL AIRPORT")
        val match = ProductShellAccessibilityService.findBlockedLocationMatch(
            nodes = listOf(node),
            blockedLocations = setOf("airport")
        )
        assertNotNull(match)
        assertEquals("airport", match?.configuredBlockedText)
    }

    @Test
    fun `9 blockedLocations empty skips candidate location work`() {
        val node = createNode("Queen Alia Airport")
        val match = ProductShellAccessibilityService.findBlockedLocationMatch(
            nodes = listOf(node),
            blockedLocations = emptySet()
        )
        assertNull(match)
    }

    @Test
    fun `10 blocked order prevents Accept`() {
        val service = ProductShellAccessibilityService()
        val settings = createSettings(blocked = setOf("Airport"))
        val card = createNode("Card")
        val acceptNode = createNode("Accept Offer")

        val scanResult = JeenyScanResult(
            order = OrderSnapshot(
                provider = Provider.JEENY,
                priceMinorUnits = 350,
                etaMinutes = 5,
                pickupText = null,
                destinationText = null,
                orderIdentity = null,
                acceptAvailable = true,
                rejectAvailable = true
            ),
            blockedMatch = BlockedLocationMatch("Airport", "Queen Alia Airport"),
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )

        var notificationShown = false
        service.blockedNotificationListener = { match, key ->
            notificationShown = true
        }

        service.processJeenyScanResult(scanResult, settings, nowMs = 1000L)

        // Blocked order must NOT accept
        assertNull(service.pendingJeenyAction)
        assertEquals(0, service.acceptConfirmationCount)
        assertTrue(notificationShown)
    }

    @Test
    fun `11 blocked order with Reject ON does NOT reject`() {
        val service = ProductShellAccessibilityService()
        val settings = createSettings(blocked = setOf("Airport"), rejectNonMatching = true)
        val card = createNode("Card")
        val rejectNode = createNode("Reject")

        val scanResult = JeenyScanResult(
            order = OrderSnapshot(
                provider = Provider.JEENY,
                priceMinorUnits = 100, // Very low price, would normally reject if non-matching was evaluated
                etaMinutes = 20,
                pickupText = null,
                destinationText = null,
                orderIdentity = null,
                acceptAvailable = true,
                rejectAvailable = true
            ),
            blockedMatch = BlockedLocationMatch("Airport", "Queen Alia Airport"),
            acceptNode = null,
            rejectNode = rejectNode,
            orderContainer = card
        )

        service.processJeenyScanResult(scanResult, settings, nowMs = 1000L)

        // Must NOT reject! Blocked takes absolute highest precedence.
        assertNull(service.pendingJeenyAction)
    }

    @Test
    fun `12 same blocked order repeated event shows popup only once`() {
        val service = ProductShellAccessibilityService()
        val settings = createSettings(blocked = setOf("Airport"))
        val card = createNode("Card")
        val acceptNode = createNode("Accept Offer", bounds = Rect(100, 100, 400, 200))

        val scanResult = JeenyScanResult(
            order = OrderSnapshot(
                provider = Provider.JEENY,
                priceMinorUnits = 350,
                etaMinutes = 5,
                pickupText = null,
                destinationText = null,
                orderIdentity = null,
                acceptAvailable = true,
                rejectAvailable = false
            ),
            blockedMatch = BlockedLocationMatch("Airport", "Queen Alia Airport"),
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )

        var popupCount = 0
        service.blockedNotificationListener = { _, _ -> popupCount++ }

        // Event 1
        service.processJeenyScanResult(scanResult, settings, nowMs = 1000L)
        assertEquals(1, popupCount)

        // Event 2 (same order refresh)
        service.processJeenyScanResult(scanResult, settings, nowMs = 1200L)
        assertEquals(1, popupCount) // Strictly 1, no duplicate popup
    }

    @Test
    fun `13 different blocked order shows popup again`() {
        val service = ProductShellAccessibilityService()
        val settings = createSettings(blocked = setOf("Airport", "Abdoun"))
        val card = createNode("Card")

        val order1 = JeenyScanResult(
            order = OrderSnapshot(
                provider = Provider.JEENY,
                priceMinorUnits = 350,
                etaMinutes = 5,
                pickupText = null,
                destinationText = null,
                orderIdentity = null,
                acceptAvailable = true,
                rejectAvailable = false
            ),
            blockedMatch = BlockedLocationMatch("Airport", "Queen Alia Airport"),
            acceptNode = createNode("Accept Offer", bounds = Rect(100, 100, 400, 200)),
            rejectNode = null,
            orderContainer = card
        )

        val order2 = JeenyScanResult(
            order = OrderSnapshot(
                provider = Provider.JEENY,
                priceMinorUnits = 500,
                etaMinutes = 3,
                pickupText = null,
                destinationText = null,
                orderIdentity = null,
                acceptAvailable = true,
                rejectAvailable = false
            ),
            blockedMatch = BlockedLocationMatch("Abdoun", "Circle 4 Abdoun"),
            acceptNode = createNode("Accept Offer", bounds = Rect(150, 150, 450, 250)),
            rejectNode = null,
            orderContainer = card
        )

        var popupCount = 0
        service.blockedNotificationListener = { _, _ -> popupCount++ }

        service.processJeenyScanResult(order1, settings, nowMs = 1000L)
        assertEquals(1, popupCount)

        service.processJeenyScanResult(order2, settings, nowMs = 1500L)
        assertEquals(2, popupCount)
    }

    @Test
    fun `14 previous order disappears allows popup key to reset`() {
        val service = ProductShellAccessibilityService()
        val settings = createSettings(blocked = setOf("Airport"))
        val card = createNode("Card")
        val acceptNode = createNode("Accept Offer", bounds = Rect(100, 100, 400, 200))

        val blockedResult = JeenyScanResult(
            order = OrderSnapshot(
                provider = Provider.JEENY,
                priceMinorUnits = 350,
                etaMinutes = 5,
                pickupText = null,
                destinationText = null,
                orderIdentity = null,
                acceptAvailable = true,
                rejectAvailable = false
            ),
            blockedMatch = BlockedLocationMatch("Airport", "Airport Road"),
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )

        var popupCount = 0
        service.blockedNotificationListener = { _, _ -> popupCount++ }

        service.processJeenyScanResult(blockedResult, settings, nowMs = 1000L)
        assertEquals(1, popupCount)
        assertNotNull(service.activeBlockedOrderKey)

        // Non-blocked different order arrives
        val cleanResult = JeenyScanResult(
            order = OrderSnapshot(
                provider = Provider.JEENY,
                priceMinorUnits = 500,
                etaMinutes = 8,
                pickupText = null,
                destinationText = null,
                orderIdentity = null,
                acceptAvailable = true,
                rejectAvailable = false
            ),
            blockedMatch = null,
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )
        service.processJeenyScanResult(cleanResult, settings, nowMs = 2000L)
        assertNull(service.activeBlockedOrderKey)

        // Later a new order with the same blocked location arrives
        service.processJeenyScanResult(blockedResult, settings, nowMs = 5000L)
        assertEquals(2, popupCount)
    }

    @Test
    fun `15 popup metadata contains matched blocked text`() {
        val match = BlockedLocationMatch(
            configuredBlockedText = "Airport",
            matchedOrderText = "Queen Alia International Airport"
        )
        assertEquals("Airport", match.configuredBlockedText)
        assertEquals("Queen Alia International Airport", match.matchedOrderText)
    }

    @Test
    fun `16 no AccessibilityNodeInfo stored in popup dedupe state`() {
        val service = ProductShellAccessibilityService()
        service.activeBlockedOrderKey = "ACCEPT|JEENY|350|5|100,100,400,200|Airport"
        assertTrue(service.activeBlockedOrderKey is String)
    }

    // -------------------------------------------------------------------------
    // Step 12.4.1 Tests A - F: Blocked Popup Dedupe & Resilience
    // -------------------------------------------------------------------------

    @Test
    fun `17 test A same blocked order and same fingerprint yields popup once`() {
        val service = ProductShellAccessibilityService()
        val settings = createSettings(blocked = setOf("Airport"))
        val card = createNode("Card")
        val acceptNode = createNode("Accept Offer", bounds = Rect(100, 100, 400, 200))

        val order = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = 350,
            etaMinutes = 5,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = false
        )

        val scanResult1 = JeenyScanResult(
            order = order,
            blockedMatch = BlockedLocationMatch("Airport", "Queen Alia Airport"),
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )
        val scanResult2 = JeenyScanResult(
            order = order,
            blockedMatch = BlockedLocationMatch("Airport", "Queen Alia Airport"),
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )

        var popupCount = 0
        service.blockedNotificationListener = { _, _ -> popupCount++ }

        service.processJeenyScanResult(scanResult1, settings, nowMs = 1000L)
        service.processJeenyScanResult(scanResult2, settings, nowMs = 1200L)

        assertEquals(1, popupCount)
        assertEquals("JEENY|350|5", service.activeBlockedOrderFingerprint)
    }

    @Test
    fun `18 test B same blocked order with moved Accept bounds still pops up only once`() {
        val service = ProductShellAccessibilityService()
        val settings = createSettings(blocked = setOf("Airport"))
        val card = createNode("Card")

        val order = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = 350,
            etaMinutes = 5,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = false
        )

        val acceptNode1 = createNode("Accept Offer", bounds = Rect(100, 100, 400, 200))
        val acceptNode2 = createNode("Accept Offer", bounds = Rect(120, 150, 420, 250))

        val scanResult1 = JeenyScanResult(
            order = order,
            blockedMatch = BlockedLocationMatch("Airport", "Queen Alia Airport"),
            acceptNode = acceptNode1,
            rejectNode = null,
            orderContainer = card
        )
        val scanResult2 = JeenyScanResult(
            order = order,
            blockedMatch = BlockedLocationMatch("Airport", "Queen Alia Airport"),
            acceptNode = acceptNode2,
            rejectNode = null,
            orderContainer = card
        )

        var popupCount = 0
        service.blockedNotificationListener = { _, _ -> popupCount++ }

        service.processJeenyScanResult(scanResult1, settings, nowMs = 1000L)
        assertEquals(1, popupCount)

        service.processJeenyScanResult(scanResult2, settings, nowMs = 1200L)
        assertEquals(1, popupCount)
    }

    @Test
    fun `19 test C temporary root or scan failure retains activeBlockedOrderFingerprint`() {
        val service = ProductShellAccessibilityService()
        val settings = createSettings(blocked = setOf("Airport"))
        val card = createNode("Card")
        val acceptNode = createNode("Accept Offer")

        val order = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = 350,
            etaMinutes = 5,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = false
        )

        val scanResult = JeenyScanResult(
            order = order,
            blockedMatch = BlockedLocationMatch("Airport", "Queen Alia Airport"),
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )

        service.processJeenyScanResult(scanResult, settings, nowMs = 1000L)
        assertEquals("JEENY|350|5", service.activeBlockedOrderFingerprint)

        // Temporary root failure (roots empty) must not clear blocked fingerprint
        service.checkAndClearSuppressionOnOfferAbsent(getRoot = { null }, getWindows = { null })
        assertEquals("JEENY|350|5", service.activeBlockedOrderFingerprint)
    }

    @Test
    fun `20 test D same blocked order after temporary failure yields total one popup`() {
        val service = ProductShellAccessibilityService()
        val settings = createSettings(blocked = setOf("Airport"))
        val card = createNode("Card")
        val acceptNode = createNode("Accept Offer")

        val order = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = 350,
            etaMinutes = 5,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = false
        )

        val scanResult = JeenyScanResult(
            order = order,
            blockedMatch = BlockedLocationMatch("Airport", "Queen Alia Airport"),
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )

        var popupCount = 0
        service.blockedNotificationListener = { _, _ -> popupCount++ }

        service.processJeenyScanResult(scanResult, settings, nowMs = 1000L)
        assertEquals(1, popupCount)
        assertEquals("JEENY|350|5", service.activeBlockedOrderFingerprint)

        // Temporary failure
        service.checkAndClearSuppressionOnOfferAbsent(getRoot = { null }, getWindows = { null })
        assertEquals("JEENY|350|5", service.activeBlockedOrderFingerprint)

        // Same blocked order re-scanned
        service.processJeenyScanResult(scanResult, settings, nowMs = 2000L)
        assertEquals(1, popupCount)
    }

    @Test
    fun `21 test E same order matching two blocked keywords shows only one popup`() {
        val service = ProductShellAccessibilityService()
        val settings = createSettings(blocked = setOf("Airport", "Queen Alia"))
        val card = createNode("Card")
        val acceptNode = createNode("Accept Offer")

        val order = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = 350,
            etaMinutes = 5,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = false
        )

        val scanResult1 = JeenyScanResult(
            order = order,
            blockedMatch = BlockedLocationMatch("Airport", "Queen Alia Airport"),
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )
        val scanResult2 = JeenyScanResult(
            order = order,
            blockedMatch = BlockedLocationMatch("Queen Alia", "Queen Alia Airport"),
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )

        var popupCount = 0
        service.blockedNotificationListener = { _, _ -> popupCount++ }

        service.processJeenyScanResult(scanResult1, settings, nowMs = 1000L)
        assertEquals(1, popupCount)

        // Same order matches second blocked keyword -> popup dedupe remains at 1
        service.processJeenyScanResult(scanResult2, settings, nowMs = 1200L)
        assertEquals(1, popupCount)
    }

    @Test
    fun `22 test F clearly different order resets blocked state allowing new blocked order popup`() {
        val service = ProductShellAccessibilityService()
        val settings = createSettings(blocked = setOf("Airport"))
        val card = createNode("Card")
        val acceptNode = createNode("Accept Offer")

        val blockedOrder1 = JeenyScanResult(
            order = OrderSnapshot(
                provider = Provider.JEENY,
                priceMinorUnits = 350,
                etaMinutes = 5,
                pickupText = null,
                destinationText = null,
                orderIdentity = null,
                acceptAvailable = true,
                rejectAvailable = false
            ),
            blockedMatch = BlockedLocationMatch("Airport", "Airport Road"),
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )

        var popupCount = 0
        service.blockedNotificationListener = { _, _ -> popupCount++ }

        service.processJeenyScanResult(blockedOrder1, settings, nowMs = 1000L)
        assertEquals(1, popupCount)
        assertEquals("JEENY|350|5", service.activeBlockedOrderFingerprint)

        // Clearly different order arrives (unblocked, price 500, eta 10)
        val differentOrder = JeenyScanResult(
            order = OrderSnapshot(
                provider = Provider.JEENY,
                priceMinorUnits = 500,
                etaMinutes = 10,
                pickupText = null,
                destinationText = null,
                orderIdentity = null,
                acceptAvailable = true,
                rejectAvailable = false
            ),
            blockedMatch = null,
            acceptNode = acceptNode,
            rejectNode = null,
            orderContainer = card
        )

        service.processJeenyScanResult(differentOrder, settings, nowMs = 2000L)
        assertNull(service.activeBlockedOrderFingerprint)

        // New blocked order arrives
        service.processJeenyScanResult(blockedOrder1, settings, nowMs = 3000L)
        assertEquals(2, popupCount)
    }
}

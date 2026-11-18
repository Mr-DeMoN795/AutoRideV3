package com.example.service

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class JeenyFastScanParsingTest {

    // -------------------------------------------------------------------------
    // 1-4: Core Data Completeness Tests (Price ON/OFF + ETA rules)
    // -------------------------------------------------------------------------

    @Test
    fun `1 Price ON + Accept + ETA + Price completes core data`() {
        val ready = ProductShellAccessibilityService.isCoreOrderReady(
            acceptFound = true,
            etaMinutes = 6,
            priceRequired = true,
            priceMinorUnits = 350
        )
        assertTrue(ready)
    }

    @Test
    fun `2 Price ON + Accept + ETA + missing Price is incomplete`() {
        val ready = ProductShellAccessibilityService.isCoreOrderReady(
            acceptFound = true,
            etaMinutes = 6,
            priceRequired = true,
            priceMinorUnits = null
        )
        assertFalse(ready)
    }

    @Test
    fun `3 Price OFF + Accept + ETA + missing Price is allowed`() {
        val ready = ProductShellAccessibilityService.isCoreOrderReady(
            acceptFound = true,
            etaMinutes = 6,
            priceRequired = false,
            priceMinorUnits = null
        )
        assertTrue(ready)
    }

    @Test
    fun `4 missing ETA is incomplete regardless of Price setting`() {
        val readyPriceOn = ProductShellAccessibilityService.isCoreOrderReady(
            acceptFound = true,
            etaMinutes = null,
            priceRequired = true,
            priceMinorUnits = 350
        )
        assertFalse(readyPriceOn)

        val readyPriceOff = ProductShellAccessibilityService.isCoreOrderReady(
            acceptFound = true,
            etaMinutes = null,
            priceRequired = false,
            priceMinorUnits = 350
        )
        assertFalse(readyPriceOff)

        val readyAcceptMissing = ProductShellAccessibilityService.isCoreOrderReady(
            acceptFound = false,
            etaMinutes = 5,
            priceRequired = false,
            priceMinorUnits = null
        )
        assertFalse(readyAcceptMissing)
    }

    // -------------------------------------------------------------------------
    // 5-6: Reject Semantic Label Recognition Tests
    // -------------------------------------------------------------------------

    @Test
    fun `5 exact Reject Button and exact labels recognized`() {
        assertTrue(ProductShellAccessibilityService.isJeenyRejectLabel("Reject Button"))
        assertTrue(ProductShellAccessibilityService.isJeenyRejectLabel("reject button"))
        assertTrue(ProductShellAccessibilityService.isJeenyRejectLabel("Reject"))
        assertTrue(ProductShellAccessibilityService.isJeenyRejectLabel("reject"))
        assertTrue(ProductShellAccessibilityService.isJeenyRejectLabel("رفض"))
    }

    @Test
    fun `6 broad or random Reject-containing sentence is not recognized`() {
        assertFalse(ProductShellAccessibilityService.isJeenyRejectLabel("Do not reject this order"))
        assertFalse(ProductShellAccessibilityService.isJeenyRejectLabel("Order was rejected"))
        assertFalse(ProductShellAccessibilityService.isJeenyRejectLabel("Please reject"))
        assertFalse(ProductShellAccessibilityService.isJeenyRejectLabel("cancel"))
    }

    // -------------------------------------------------------------------------
    // Accept Semantic Recognition Tests
    // -------------------------------------------------------------------------

    @Test
    fun `isJeenyAcceptLabel matches expected labels and rejects non-matching`() {
        assertTrue(ProductShellAccessibilityService.isJeenyAcceptLabel("Accept Offer"))
        assertTrue(ProductShellAccessibilityService.isJeenyAcceptLabel("accept offer"))
        assertTrue(ProductShellAccessibilityService.isJeenyAcceptLabel("Accept"))
        assertTrue(ProductShellAccessibilityService.isJeenyAcceptLabel("قبول"))

        assertFalse(ProductShellAccessibilityService.isJeenyAcceptLabel("Offer accepted"))
        assertFalse(ProductShellAccessibilityService.isJeenyAcceptLabel("Do not accept this"))
    }

    // -------------------------------------------------------------------------
    // Price / ETA Semantic Candidate Tests
    // -------------------------------------------------------------------------

    @Test
    fun `isJeenyPriceLabel matches fare labels and rejects non-fare labels`() {
        assertTrue(ProductShellAccessibilityService.isJeenyPriceLabel("Estimated Fare : 3.50"))
        assertTrue(ProductShellAccessibilityService.isJeenyPriceLabel("estimated fare : 3.50"))
        assertTrue(ProductShellAccessibilityService.isJeenyPriceLabel("ESTIMATED FARE : 3.50"))

        assertFalse(ProductShellAccessibilityService.isJeenyPriceLabel("3.50 km"))
        assertFalse(ProductShellAccessibilityService.isJeenyPriceLabel("6 mins away"))
    }

    @Test
    fun `isJeenyEtaLabel matches ETA labels and rejects non-ETA labels`() {
        assertTrue(ProductShellAccessibilityService.isJeenyEtaLabel("6 min"))
        assertTrue(ProductShellAccessibilityService.isJeenyEtaLabel("6 mins away"))
        assertTrue(ProductShellAccessibilityService.isJeenyEtaLabel("10 minutes"))
        assertTrue(ProductShellAccessibilityService.isJeenyEtaLabel("٦ دقائق"))

        assertFalse(ProductShellAccessibilityService.isJeenyEtaLabel("5 km"))
        assertFalse(ProductShellAccessibilityService.isJeenyEtaLabel("Estimated Fare : 5"))
    }

    // -------------------------------------------------------------------------
    // Location Anchor Recognition & Tightening Tests
    // -------------------------------------------------------------------------

    @Test
    fun `isJeenyPickupAnchor recognizes exact and case-insensitive pick up icon`() {
        assertTrue(ProductShellAccessibilityService.isJeenyPickupAnchor("Pick Up Icon"))
        assertTrue(ProductShellAccessibilityService.isJeenyPickupAnchor("pick up icon"))
        assertFalse(ProductShellAccessibilityService.isJeenyPickupAnchor("Pick Up"))
        assertFalse(ProductShellAccessibilityService.isJeenyPickupAnchor("Pickup address"))
    }

    @Test
    fun `isJeenyDestinationAnchor recognizes single and double space destination icon`() {
        assertTrue(ProductShellAccessibilityService.isJeenyDestinationAnchor("Destination  Icon"))
        assertTrue(ProductShellAccessibilityService.isJeenyDestinationAnchor("Destination Icon"))
        assertTrue(ProductShellAccessibilityService.isJeenyDestinationAnchor("destination  icon"))
        assertTrue(ProductShellAccessibilityService.isJeenyDestinationAnchor("destination icon"))
        assertFalse(ProductShellAccessibilityService.isJeenyDestinationAnchor("Destination"))
    }

    @Test
    fun `order container tightening requires pickup and destination anchors when present`() {
        val card = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val acceptNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(100, 750, 450, 850))
        }
        val etaNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(100, 250, 300, 320))
        }
        val pickupAnchor = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(100, 400, 150, 450))
        }
        val destinationAnchor = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(100, 500, 150, 550))
        }

        val parentMapInside = mapOf(
            acceptNode to card,
            etaNode to card,
            pickupAnchor to card,
            destinationAnchor to card
        )

        val containerInside = ProductShellAccessibilityService.findOrderContainer(
            acceptNode = acceptNode,
            etaNode = etaNode,
            priceNode = null,
            priceRequired = false,
            pickupAnchor = pickupAnchor,
            destinationAnchor = destinationAnchor,
            getParent = { parentMapInside[it] }
        )
        assertNotNull(containerInside)
        assertEquals(card, containerInside)

        // When destination anchor is outside the card, container must fail to correlate
        val outsideCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(0, 0, 1080, 150))
        }
        val parentMapOutside = mapOf(
            acceptNode to card,
            etaNode to card,
            pickupAnchor to card,
            destinationAnchor to outsideCard
        )

        val containerOutside = ProductShellAccessibilityService.findOrderContainer(
            acceptNode = acceptNode,
            etaNode = etaNode,
            priceNode = null,
            priceRequired = false,
            pickupAnchor = pickupAnchor,
            destinationAnchor = destinationAnchor,
            getParent = { parentMapOutside[it] }
        )
        assertNull(containerOutside)
    }

    // -------------------------------------------------------------------------
    // 7-10: Structural Same-Order and Container Validation Tests
    // -------------------------------------------------------------------------

    @Test
    fun `7 valid Accept ETA Price in same order structure finds container`() {
        val root = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(0, 0, 1080, 1920))
        }
        val card = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val acceptNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(100, 750, 450, 850))
        }
        val etaNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(100, 250, 300, 320))
        }
        val priceNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(700, 250, 950, 320))
        }

        val parentMap = mapOf(
            acceptNode to card,
            etaNode to card,
            priceNode to card,
            card to root
        )

        val container = ProductShellAccessibilityService.findOrderContainer(
            acceptNode = acceptNode,
            etaNode = etaNode,
            priceNode = priceNode,
            priceRequired = true,
            getParent = { parentMap[it] }
        )

        assertNotNull(container)
        assertEquals(card, container)
    }

    @Test
    fun `8 candidate from unrelated structure or empty bounds is not correlated`() {
        val card = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val acceptNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(100, 750, 450, 850))
        }
        val otherContainer = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(0, 1200, 1080, 1500))
        }
        val unrelatedEtaNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(100, 1250, 300, 1320))
        }

        val parentMap = mapOf(
            acceptNode to card,
            unrelatedEtaNode to otherContainer
        )

        val container = ProductShellAccessibilityService.findOrderContainer(
            acceptNode = acceptNode,
            etaNode = unrelatedEtaNode,
            priceNode = null,
            priceRequired = false,
            getParent = { parentMap[it] }
        )

        assertNull(container)
    }

    @Test
    fun `9 Reject inside same order container correlates successfully`() {
        val card = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val rejectNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(500, 750, 950, 850))
        }
        val parentMap = mapOf(rejectNode to card)

        assertTrue(ProductShellAccessibilityService.isDescendantOf(rejectNode, card, getParent = { parentMap[it] }))
    }

    @Test
    fun `10 Reject outside current order container does not correlate`() {
        val card = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }

        val outsideCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(0, 0, 1080, 150))
        }
        val outsideRejectNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(800, 20, 1000, 100))
        }
        val parentMap = mapOf(outsideRejectNode to outsideCard)

        assertFalse(ProductShellAccessibilityService.isDescendantOf(outsideRejectNode, card, getParent = { parentMap[it] }))
    }

    // -------------------------------------------------------------------------
    // 11-15: Blocked Location Matching and Normalization Tests
    // -------------------------------------------------------------------------

    @Test
    fun `11 blocked text INSIDE current order container returns blocked=true`() {
        val texts = listOf("Pickup: 7th Circle", "Destination: Queen Alia Airport Terminal 1")
        val blocked = setOf("Airport")
        assertTrue(ProductShellAccessibilityService.isLocationBlocked(texts, blocked))
    }

    @Test
    fun `12 same blocked text OUTSIDE current order container returns blocked=false`() {
        // Only texts belonging to the container are passed to isLocationBlocked
        val containerTexts = listOf("Pickup: 7th Circle", "Destination: Abdoun")
        val blocked = setOf("Airport")
        assertFalse(ProductShellAccessibilityService.isLocationBlocked(containerTexts, blocked))
    }

    @Test
    fun `13 blockedLocations empty returns blocked=false`() {
        val texts = listOf("Pickup: 7th Circle", "Destination: Airport")
        assertFalse(ProductShellAccessibilityService.isLocationBlocked(texts, emptySet()))
        assertFalse(ProductShellAccessibilityService.isLocationBlocked(texts, setOf("", "   ")))
    }

    @Test
    fun `14 English case-insensitive blocked-location match`() {
        val texts = listOf("Amman City Center - Abdali Mall")
        assertTrue(ProductShellAccessibilityService.isLocationBlocked(texts, setOf("abdali mall")))
        assertTrue(ProductShellAccessibilityService.isLocationBlocked(texts, setOf("AMMAN")))
        assertFalse(ProductShellAccessibilityService.isLocationBlocked(texts, setOf("Airport")))
    }

    @Test
    fun `15 Arabic normalization match for tatweel diacritics and Alef variants`() {
        // Arabic tatweel and diacritics
        assertEquals("مطار", ProductShellAccessibilityService.normalizeLocationText("مـطـار"))
        assertEquals("مطار", ProductShellAccessibilityService.normalizeLocationText("مَطَارُ"))
        // Alef variants
        assertEquals("احمد", ProductShellAccessibilityService.normalizeLocationText("أحمد"))
        assertEquals("اربد", ProductShellAccessibilityService.normalizeLocationText("إربد"))
        assertEquals("ال", ProductShellAccessibilityService.normalizeLocationText("آل"))

        // Matching with variations
        val texts = listOf("مَطَارُ المَلِكَةِ عَليَاء")
        assertTrue(ProductShellAccessibilityService.isLocationBlocked(texts, setOf("مـطـار")))
        assertTrue(ProductShellAccessibilityService.isLocationBlocked(texts, setOf("عليا")))
    }

    @Test
    fun `16 package safety and bounds verification`() {
        val foreignNode = AccessibilityNodeInfo.obtain().apply {
            packageName = "com.unrelated.app"
            setBoundsInScreen(Rect(0, 0, 100, 100))
        }
        val emptyBoundsNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(0, 0, 0, 0))
        }

        assertNull(ProductShellAccessibilityService.findOrderContainer(foreignNode, foreignNode, null, false))
        assertNull(ProductShellAccessibilityService.findOrderContainer(emptyBoundsNode, emptyBoundsNode, null, false))
    }

    // -------------------------------------------------------------------------
    // Early Exit Logic Tests (Step 10.2 & Step 10.3)
    // -------------------------------------------------------------------------

    @Test
    fun `1 non-matching + Reject ON - unrelated Reject before real order Reject does not stop and finds real Reject`() {
        // Hierarchy:
        // root
        // ├── outsideCard
        // │   └── unrelatedReject ("Reject Button")
        // └── orderCard (orderContainer)
        //     ├── acceptNode ("Accept Offer")
        //     ├── etaNode ("5 min")
        //     └── realRejectNode ("Reject Button")

        val root = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(0, 0, 1080, 1920))
        }
        val outsideCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(0, 0, 1080, 150))
        }
        val unrelatedReject = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Reject Button"
            setBoundsInScreen(Rect(800, 20, 1000, 100))
        }
        val orderCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val acceptNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Accept Offer"
            setBoundsInScreen(Rect(100, 750, 450, 850))
        }
        val etaNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "5 min"
            setBoundsInScreen(Rect(100, 250, 300, 320))
        }
        val realRejectNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Reject Button"
            setBoundsInScreen(Rect(500, 750, 950, 850))
        }

        val parentMap = mapOf(
            orderCard to root,
            outsideCard to root,
            unrelatedReject to outsideCard,
            acceptNode to orderCard,
            etaNode to orderCard,
            realRejectNode to orderCard
        )

        // Step A: unrelated Reject is encountered first before core order nodes
        var rejectCandidate: AccessibilityNodeInfo? = unrelatedReject

        // Step B: accept and eta nodes are encountered -> coreReady is true
        val orderContainer = ProductShellAccessibilityService.findOrderContainer(
            acceptNode = acceptNode,
            etaNode = etaNode,
            priceNode = null,
            priceRequired = false,
            getParent = { parentMap[it] }
        )
        assertNotNull(orderContainer)
        assertEquals(orderCard, orderContainer)

        // Step C: validate candidate against container
        var validated = ProductShellAccessibilityService.validateRejectCandidate(
            rejectCandidate = rejectCandidate,
            orderContainer = orderContainer,
            getParent = { parentMap[it] }
        )
        // Must be null because unrelatedReject is not a descendant of orderCard
        assertNull(validated)
        // Clear unrelated candidate so scan continues
        rejectCandidate = null

        val exitAtUnrelated = ProductShellAccessibilityService.shouldEarlyExit(
            coreReady = true,
            hasBlockedLocations = false,
            coreConditionsMatch = false,
            rejectNonMatching = true,
            rejectFound = false
        )
        // Must NOT early exit at unrelated Reject
        assertFalse(exitAtUnrelated)

        // Step D: later in the BFS, real same-order Reject is encountered
        rejectCandidate = realRejectNode
        validated = ProductShellAccessibilityService.validateRejectCandidate(
            rejectCandidate = rejectCandidate,
            orderContainer = orderContainer,
            getParent = { parentMap[it] }
        )
        // Must successfully validate realRejectNode
        assertNotNull(validated)
        assertEquals(realRejectNode, validated)

        val exitAtReal = ProductShellAccessibilityService.shouldEarlyExit(
            coreReady = true,
            hasBlockedLocations = false,
            coreConditionsMatch = false,
            rejectNonMatching = true,
            rejectFound = true
        )
        // Early exit is allowed now that the real same-order Reject is found
        assertTrue(exitAtReal)
    }

    @Test
    fun `2 non-matching + Reject ON - only unrelated Reject exists yields rejectAvailable false`() {
        val orderCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val outsideCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(0, 0, 1080, 150))
        }
        val unrelatedReject = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Reject Button"
            setBoundsInScreen(Rect(800, 20, 1000, 100))
        }
        val parentMap = mapOf(unrelatedReject to outsideCard)

        val validated = ProductShellAccessibilityService.validateRejectCandidate(
            rejectCandidate = unrelatedReject,
            orderContainer = orderCard,
            getParent = { parentMap[it] }
        )
        assertNull(validated)
        val rejectAvailable = validated != null
        assertFalse(rejectAvailable)
    }

    @Test
    fun `3 non-matching + Reject ON - valid same-order Reject found allows early exit`() {
        val orderCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val realReject = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Reject Button"
            setBoundsInScreen(Rect(500, 750, 950, 850))
        }
        val parentMap = mapOf(realReject to orderCard)

        val validated = ProductShellAccessibilityService.validateRejectCandidate(
            rejectCandidate = realReject,
            orderContainer = orderCard,
            getParent = { parentMap[it] }
        )
        assertNotNull(validated)

        val exit = ProductShellAccessibilityService.shouldEarlyExit(
            coreReady = true,
            hasBlockedLocations = false,
            coreConditionsMatch = false,
            rejectNonMatching = true,
            rejectFound = validated != null
        )
        assertTrue(exit)
    }

    @Test
    fun `4 matching order with unrelated or missing Reject still stops immediately at core match`() {
        val exitMissing = ProductShellAccessibilityService.shouldEarlyExit(
            coreReady = true,
            hasBlockedLocations = false,
            coreConditionsMatch = true,
            rejectNonMatching = true,
            rejectFound = false
        )
        assertTrue(exitMissing)

        val exitWithUnrelatedIgnored = ProductShellAccessibilityService.shouldEarlyExit(
            coreReady = true,
            hasBlockedLocations = false,
            coreConditionsMatch = true,
            rejectNonMatching = true,
            rejectFound = false
        )
        assertTrue(exitWithUnrelatedIgnored)
    }

    @Test
    fun `5 Reject OFF does not perform extra Reject search`() {
        val exitNonMatching = ProductShellAccessibilityService.shouldEarlyExit(
            coreReady = true,
            hasBlockedLocations = false,
            coreConditionsMatch = false,
            rejectNonMatching = false,
            rejectFound = false
        )
        assertTrue(exitNonMatching)

        val exitMatching = ProductShellAccessibilityService.shouldEarlyExit(
            coreReady = true,
            hasBlockedLocations = false,
            coreConditionsMatch = true,
            rejectNonMatching = false,
            rejectFound = false
        )
        assertTrue(exitMatching)
    }

    @Test
    fun `order with blocked locations configured does not early exit before checking locations`() {
        val exit = ProductShellAccessibilityService.shouldEarlyExit(
            coreReady = true,
            hasBlockedLocations = true,
            coreConditionsMatch = true,
            rejectNonMatching = false,
            rejectFound = false
        )
        assertFalse(exit)
    }

    // -------------------------------------------------------------------------
    // Location Scope and False Positive Tests (Fix 2)
    // -------------------------------------------------------------------------

    @Test
    fun `required false-positive test - unrelated text in root or order container outside location scopes does not block`() {
        // Hierarchy:
        // root
        // ├── unrelatedTextNode: "Airport Road"
        // └── orderCard (orderContainer)
        //     ├── promoNode: "Airport Road" (outside location scopes)
        //     ├── pickupArea (local scope)
        //     │   ├── pickupAnchor ("Pick Up Icon")
        //     │   └── pickupText ("Abdoun")
        //     └── destArea (local scope)
        //         ├── destAnchor ("Destination Icon")
        //         └── destText ("Sweifieh")

        val root = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(0, 0, 1080, 1920))
        }
        val orderCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val promoNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Airport Road"
            setBoundsInScreen(Rect(60, 210, 500, 260))
        }
        val pickupArea = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(60, 300, 1000, 450))
        }
        val pickupAnchor = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Pick Up Icon"
            setBoundsInScreen(Rect(70, 310, 120, 360))
        }
        val pickupTextNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Abdoun"
            setBoundsInScreen(Rect(130, 310, 600, 360))
        }
        val destArea = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(60, 460, 1000, 600))
        }
        val destAnchor = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Destination Icon"
            setBoundsInScreen(Rect(70, 470, 120, 520))
        }
        val destTextNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Sweifieh"
            setBoundsInScreen(Rect(130, 470, 600, 520))
        }

        val parentMap = mapOf(
            orderCard to root,
            promoNode to orderCard,
            pickupArea to orderCard,
            pickupAnchor to pickupArea,
            pickupTextNode to pickupArea,
            destArea to orderCard,
            destAnchor to destArea,
            destTextNode to destArea
        )

        val candidateTextNodes = listOf(promoNode, pickupAnchor, pickupTextNode, destAnchor, destTextNode)

        val pickupScope = ProductShellAccessibilityService.findLocationScope(
            anchor = pickupAnchor,
            orderContainer = orderCard,
            candidateTextNodes = candidateTextNodes,
            getParent = { parentMap[it] }
        )
        val destScope = ProductShellAccessibilityService.findLocationScope(
            anchor = destAnchor,
            orderContainer = orderCard,
            candidateTextNodes = candidateTextNodes,
            getParent = { parentMap[it] }
        )

        assertEquals(pickupArea, pickupScope)
        assertEquals(destArea, destScope)

        val filteredNodes = ProductShellAccessibilityService.filterLocationCandidates(
            candidateTextNodes = candidateTextNodes,
            orderContainer = orderCard,
            pickupScope = pickupScope,
            destinationScope = destScope,
            getParent = { parentMap[it] }
        )

        // Must ONLY contain pickup and destination area children, NOT promoNode
        assertTrue(filteredNodes.contains(pickupTextNode))
        assertTrue(filteredNodes.contains(destTextNode))
        assertFalse(filteredNodes.contains(promoNode))

        val blockedTexts = filteredNodes.map { it.text.toString() }
        val isBlocked = ProductShellAccessibilityService.isLocationBlocked(blockedTexts, setOf("Airport Road"))
        assertFalse(isBlocked)
    }

    @Test
    fun `blocked text inside pickup local scope blocks the order`() {
        val orderCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val pickupArea = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(60, 300, 1000, 450))
        }
        val pickupAnchor = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Pick Up Icon"
            setBoundsInScreen(Rect(70, 310, 120, 360))
        }
        val pickupTextNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Airport Road Terminal 1"
            setBoundsInScreen(Rect(130, 310, 600, 360))
        }

        val parentMap = mapOf(
            pickupArea to orderCard,
            pickupAnchor to pickupArea,
            pickupTextNode to pickupArea
        )
        val candidateTextNodes = listOf(pickupAnchor, pickupTextNode)

        val pickupScope = ProductShellAccessibilityService.findLocationScope(
            anchor = pickupAnchor,
            orderContainer = orderCard,
            candidateTextNodes = candidateTextNodes,
            getParent = { parentMap[it] }
        )

        val filtered = ProductShellAccessibilityService.filterLocationCandidates(
            candidateTextNodes = candidateTextNodes,
            orderContainer = orderCard,
            pickupScope = pickupScope,
            destinationScope = null,
            getParent = { parentMap[it] }
        )

        val texts = filtered.map { it.text.toString() }
        assertTrue(ProductShellAccessibilityService.isLocationBlocked(texts, setOf("Airport Road")))
    }

    @Test
    fun `blocked text inside destination local scope blocks the order`() {
        val orderCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val destArea = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(60, 460, 1000, 600))
        }
        val destAnchor = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Destination Icon"
            setBoundsInScreen(Rect(70, 470, 120, 520))
        }
        val destTextNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Queen Alia Airport"
            setBoundsInScreen(Rect(130, 470, 600, 520))
        }

        val parentMap = mapOf(
            destArea to orderCard,
            destAnchor to destArea,
            destTextNode to destArea
        )
        val candidateTextNodes = listOf(destAnchor, destTextNode)

        val destScope = ProductShellAccessibilityService.findLocationScope(
            anchor = destAnchor,
            orderContainer = orderCard,
            candidateTextNodes = candidateTextNodes,
            getParent = { parentMap[it] }
        )

        val filtered = ProductShellAccessibilityService.filterLocationCandidates(
            candidateTextNodes = candidateTextNodes,
            orderContainer = orderCard,
            pickupScope = null,
            destinationScope = destScope,
            getParent = { parentMap[it] }
        )

        val texts = filtered.map { it.text.toString() }
        assertTrue(ProductShellAccessibilityService.isLocationBlocked(texts, setOf("Airport")))
    }

    @Test
    fun `pickup and destination scopes resolve to same ancestor works correctly`() {
        val orderCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val addressBox = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(60, 300, 1000, 600))
        }
        val pickupAnchor = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Pick Up Icon"
            setBoundsInScreen(Rect(70, 310, 120, 360))
        }
        val destAnchor = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Destination Icon"
            setBoundsInScreen(Rect(70, 470, 120, 520))
        }
        val destTextNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Abdoun Circle"
            setBoundsInScreen(Rect(130, 470, 600, 520))
        }

        val parentMap = mapOf(
            addressBox to orderCard,
            pickupAnchor to addressBox,
            destAnchor to addressBox,
            destTextNode to addressBox
        )
        val candidateTextNodes = listOf(pickupAnchor, destAnchor, destTextNode)

        val pickupScope = ProductShellAccessibilityService.findLocationScope(
            anchor = pickupAnchor,
            orderContainer = orderCard,
            candidateTextNodes = candidateTextNodes,
            getParent = { parentMap[it] }
        )
        val destScope = ProductShellAccessibilityService.findLocationScope(
            anchor = destAnchor,
            orderContainer = orderCard,
            candidateTextNodes = candidateTextNodes,
            getParent = { parentMap[it] }
        )

        assertEquals(addressBox, pickupScope)
        assertEquals(addressBox, destScope)

        val filtered = ProductShellAccessibilityService.filterLocationCandidates(
            candidateTextNodes = candidateTextNodes,
            orderContainer = orderCard,
            pickupScope = pickupScope,
            destinationScope = destScope,
            getParent = { parentMap[it] }
        )
        assertTrue(filtered.contains(destTextNode))
    }

    @Test
    fun `no usable anchors falls back to validated orderContainer`() {
        val orderCard = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            setBoundsInScreen(Rect(50, 200, 1030, 900))
        }
        val legacyTextNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Queen Alia Airport"
            setBoundsInScreen(Rect(100, 300, 600, 350))
        }
        val outsideNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Airport Road"
            setBoundsInScreen(Rect(0, 0, 1080, 150))
        }

        val parentMap = mapOf(
            legacyTextNode to orderCard
        )
        val candidateTextNodes = listOf(legacyTextNode, outsideNode)

        // Neither anchor is available -> both scopes null
        val filtered = ProductShellAccessibilityService.filterLocationCandidates(
            candidateTextNodes = candidateTextNodes,
            orderContainer = orderCard,
            pickupScope = null,
            destinationScope = null,
            getParent = { parentMap[it] }
        )

        // Must include inside orderCard, exclude outside
        assertTrue(filtered.contains(legacyTextNode))
        assertFalse(filtered.contains(outsideNode))

        val texts = filtered.map { it.text.toString() }
        assertTrue(ProductShellAccessibilityService.isLocationBlocked(texts, setOf("Airport")))
    }

    // -------------------------------------------------------------------------
    // Price Parsing Tests (Retained)
    // -------------------------------------------------------------------------

    @Test
    fun `two decimal places price parses to minor units`() {
        assertEquals(250, ProductShellAccessibilityService.parsePriceMinorUnits("2.50"))
    }

    @Test
    fun `one decimal place price parses to minor units`() {
        assertEquals(250, ProductShellAccessibilityService.parsePriceMinorUnits("2.5"))
    }

    @Test
    fun `integer whole amount price parses to minor units`() {
        assertEquals(500, ProductShellAccessibilityService.parsePriceMinorUnits("5"))
    }

    @Test
    fun `Arabic digits price parses correctly`() {
        assertEquals(250, ProductShellAccessibilityService.parsePriceMinorUnits("٢٫٥٠"))
        assertEquals(500, ProductShellAccessibilityService.parsePriceMinorUnits("٥"))
    }

    @Test
    fun `Arabic decimal separator and comma parse correctly`() {
        assertEquals(350, ProductShellAccessibilityService.parsePriceMinorUnits("3٫50"))
        assertEquals(425, ProductShellAccessibilityService.parsePriceMinorUnits("4,25"))
    }

    @Test
    fun `invalid price returns null`() {
        assertNull(ProductShellAccessibilityService.parsePriceMinorUnits("abc"))
        assertNull(ProductShellAccessibilityService.parsePriceMinorUnits(""))
        assertNull(ProductShellAccessibilityService.parsePriceMinorUnits(null))
    }

    @Test
    fun `convertPriceToMinorUnits converts valid floats and rejects corrupted values`() {
        assertEquals(250, ProductShellAccessibilityService.convertPriceToMinorUnits(2.50f))
        assertEquals(375, ProductShellAccessibilityService.convertPriceToMinorUnits(3.75f))
        assertEquals(500, ProductShellAccessibilityService.convertPriceToMinorUnits(5.0f))
        assertEquals(0, ProductShellAccessibilityService.convertPriceToMinorUnits(0.0f))

        assertNull(ProductShellAccessibilityService.convertPriceToMinorUnits(-1.0f))
        assertNull(ProductShellAccessibilityService.convertPriceToMinorUnits(Float.NaN))
        assertNull(ProductShellAccessibilityService.convertPriceToMinorUnits(Float.POSITIVE_INFINITY))
        assertNull(ProductShellAccessibilityService.convertPriceToMinorUnits(Float.NEGATIVE_INFINITY))
    }

    // -------------------------------------------------------------------------
    // ETA Parsing Tests (Retained)
    // -------------------------------------------------------------------------

    @Test
    fun `ETA with min suffix parses correctly`() {
        assertEquals(6, ProductShellAccessibilityService.parseEtaMinutes("6 min"))
    }

    @Test
    fun `ETA with minutes suffix parses correctly`() {
        assertEquals(10, ProductShellAccessibilityService.parseEtaMinutes("10 minutes"))
    }

    @Test
    fun `Arabic digits and Arabic minute suffixes parse correctly`() {
        assertEquals(6, ProductShellAccessibilityService.parseEtaMinutes("٦ دقائق"))
        assertEquals(10, ProductShellAccessibilityService.parseEtaMinutes("١٠ دقيقة"))
        assertEquals(15, ProductShellAccessibilityService.parseEtaMinutes("15 دقيقة"))
    }

    @Test
    fun `invalid ETA returns null`() {
        assertNull(ProductShellAccessibilityService.parseEtaMinutes("no eta"))
        assertNull(ProductShellAccessibilityService.parseEtaMinutes(""))
        assertNull(ProductShellAccessibilityService.parseEtaMinutes(null))
    }

    @Test
    fun `scanJeeny exits BFS early once inline currency fare Accept and ETA match`() {
        val service = ProductShellAccessibilityService()
        val settings = com.example.automation.SettingsSnapshot(
            providerMode = com.example.automation.ProviderMode.JEENY,
            priceCondition = com.example.automation.PriceCondition(
                isEnabled = true,
                comparison = com.example.automation.PriceComparison.GREATER_OR_EQUAL,
                thresholdMinorUnits = 150
            ),
            timeCondition = com.example.automation.TimeCondition(thresholdMinutes = 10),
            blockedLocations = emptySet(),
            rejectNonMatching = true,
            soundOnAccept = false,
            autoOpenMap = false
        )
        val root = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            isEnabled = true
            isVisibleToUser = true
            setBoundsInScreen(Rect(0, 0, 1080, 2200))
        }
        val etaNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "3 min"
            isEnabled = true
            isVisibleToUser = true
            setBoundsInScreen(Rect(100, 900, 400, 960))
        }
        val fareNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "2.50 JOD"
            isEnabled = true
            isVisibleToUser = true
            setBoundsInScreen(Rect(100, 1000, 400, 1080))
        }
        val acceptNode = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "قبول العرض"
            isClickable = true
            isEnabled = true
            isVisibleToUser = true
            setBoundsInScreen(Rect(50, 1900, 1030, 2050))
        }
        var trailingChildVisited = false
        val trailingBranch = AccessibilityNodeInfo.obtain().apply {
            packageName = ProductShellAccessibilityService.JEENY_PACKAGE
            text = "Extra bottom map overlay"
            isEnabled = true
            isVisibleToUser = true
            setBoundsInScreen(Rect(0, 2100, 1080, 2200))
        }

        val parents = mapOf(
            etaNode to root,
            fareNode to root,
            acceptNode to root,
            trailingBranch to root
        )

        val result = service.scanJeeny(
            root = root,
            settings = settings,
            maxNodes = 256,
            getChildren = { node ->
                when (node) {
                    root -> listOf(etaNode, fareNode, acceptNode, trailingBranch)
                    trailingBranch -> {
                        trailingChildVisited = true
                        emptyList()
                    }
                    else -> emptyList()
                }
            },
            getParent = { parents[it] }
        )

        assertNotNull(result)
        assertEquals(250, result!!.order.priceMinorUnits)
        assertEquals(3, result.order.etaMinutes)
        assertFalse("Expected BFS early exit before visiting trailing nodes", trailingChildVisited)
    }
}

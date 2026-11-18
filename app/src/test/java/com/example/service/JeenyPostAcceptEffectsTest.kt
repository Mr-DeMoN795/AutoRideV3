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
import com.example.service.ProductShellAccessibilityService.DirectionsClickResult
import com.example.service.ProductShellAccessibilityService.JeenyActionType
import com.example.service.ProductShellAccessibilityService.PendingJeenyAction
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
class JeenyPostAcceptEffectsTest {

    private fun createValidNode(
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
        soundOnAccept: Boolean = true,
        autoOpenMap: Boolean = false
    ): SettingsSnapshot {
        return SettingsSnapshot(
            providerMode = ProviderMode.ALL_SUPPORTED,
            priceCondition = PriceCondition(isEnabled = false, comparison = PriceComparison.GREATER_OR_EQUAL, thresholdMinorUnits = null),
            timeCondition = TimeCondition(thresholdMinutes = null),
            blockedLocations = emptySet(),
            rejectNonMatching = false,
            soundOnAccept = soundOnAccept,
            autoOpenMap = autoOpenMap
        )
    }

    // -------------------------------------------------------------------------
    // 1-4: Settings combinations
    // -------------------------------------------------------------------------

    @Test
    fun `1 confirmed Accept with Sound ON and Map OFF yields one sound and zero Directions`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = false)

        val scheduledActions = mutableListOf<Pair<Long, Runnable>>()
        service.postAcceptScheduler = { delayMs, runnable ->
            scheduledActions.add(delayMs to runnable)
        }

        var soundPlayed = 0
        SoundHelper.onPlayListener = { soundPlayed++ }

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        // Run scheduled actions
        val directionsNode = createValidNode("Directions")
        for ((_, action) in scheduledActions) {
            action.run()
        }

        assertEquals(1, service.soundPlayCount)
        assertEquals(0, service.directionsClickCount)
    }

    @Test
    fun `2 confirmed Accept with Sound OFF and Map ON yields zero sound and one Directions click`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = true)

        val scheduledActions = mutableListOf<Pair<Long, Runnable>>()
        service.postAcceptScheduler = { delayMs, runnable ->
            scheduledActions.add(delayMs to runnable)
        }

        var soundPlayed = 0
        SoundHelper.onPlayListener = { soundPlayed++ }

        val directionsNode = createValidNode("Directions")
        service.freshDirectionsRootProvider = { directionsNode }
        service.directionsNodeClickPerformer = { true }

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        for ((_, action) in scheduledActions) {
            action.run()
        }

        assertEquals(0, service.soundPlayCount)
        assertEquals(1, service.directionsClickCount)
        assertEquals(DirectionsClickResult.DIRECT_CLICK, service.lastDirectionsClickResult)
    }

    @Test
    fun `3 confirmed Accept with both ON yields one sound and one Directions click`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        val scheduledActions = mutableListOf<Pair<Long, Runnable>>()
        service.postAcceptScheduler = { delayMs, runnable ->
            scheduledActions.add(delayMs to runnable)
        }

        val directionsNode = createValidNode("Directions")
        service.freshDirectionsRootProvider = { directionsNode }
        service.directionsNodeClickPerformer = { true }

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        for ((_, action) in scheduledActions) {
            action.run()
        }

        assertEquals(1, service.soundPlayCount)
        assertEquals(1, service.directionsClickCount)
        assertEquals(DirectionsClickResult.DIRECT_CLICK, service.lastDirectionsClickResult)
    }

    @Test
    fun `4 confirmed Accept with both OFF yields neither sound nor Directions click`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = false)

        val scheduledActions = mutableListOf<Pair<Long, Runnable>>()
        service.postAcceptScheduler = { delayMs, runnable ->
            scheduledActions.add(delayMs to runnable)
        }

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        for ((_, action) in scheduledActions) {
            action.run()
        }

        assertEquals(0, service.soundPlayCount)
        assertEquals(0, service.directionsClickCount)
    }

    // -------------------------------------------------------------------------
    // 5-6: Unconfirmed & Timeout Safety Gates
    // -------------------------------------------------------------------------

    @Test
    fun `5 Accept dispatched but never confirmed triggers neither sound nor Directions`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        val scheduledActions = mutableListOf<Pair<Long, Runnable>>()
        service.postAcceptScheduler = { delayMs, runnable ->
            scheduledActions.add(delayMs to runnable)
        }

        // Action is dispatched
        service.pendingJeenyAction = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )

        // No confirmation occurs
        assertTrue(scheduledActions.isEmpty())
        assertEquals(0, service.soundPlayCount)
        assertEquals(0, service.directionsClickCount)
    }

    @Test
    fun `6 Accept timeout triggers neither sound nor Directions`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        val scheduledActions = mutableListOf<Pair<Long, Runnable>>()
        service.postAcceptScheduler = { delayMs, runnable ->
            scheduledActions.add(delayMs to runnable)
        }

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.pendingJeenyAction = pending

        // Timeout at 4001 ms (> 3000 ms elapsed)
        service.handleAcceptTimeout(pending, 4001L)

        assertTrue(scheduledActions.isEmpty())
        assertEquals(0, service.soundPlayCount)
        assertEquals(0, service.directionsClickCount)
    }

    // -------------------------------------------------------------------------
    // 7-8: Timing model relative to dispatch
    // -------------------------------------------------------------------------

    @Test
    fun `7 confirmation at 400 ms schedules sound at remaining 1600 ms and map at remaining 2600 ms`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        val scheduledDelays = mutableListOf<Long>()
        service.postAcceptScheduler = { delayMs, _ ->
            scheduledDelays.add(delayMs)
        }

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        // Confirmed at 1400 ms (elapsed = 400 ms)
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        assertEquals(2, scheduledDelays.size)
        // Sound target = 2000 ms from dispatch -> 2000 - 400 = 1600 ms remaining
        assertEquals(1600L, scheduledDelays[0])
        // Map target = 3000 ms from dispatch -> 3000 - 400 = 2600 ms remaining
        assertEquals(2600L, scheduledDelays[1])
    }

    @Test
    fun `8 confirmation at 2300 ms makes sound immediately eligible and map at remaining 700 ms`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        val scheduledDelays = mutableListOf<Long>()
        service.postAcceptScheduler = { delayMs, _ ->
            scheduledDelays.add(delayMs)
        }

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        // Confirmed at 3300 ms (elapsed = 2300 ms)
        service.confirmAccept(pending, confirmedAtMs = 3300L)

        assertEquals(2, scheduledDelays.size)
        // Sound target already passed -> maxOf(0, 2000 - 2300) = 0 ms (immediate)
        assertEquals(0L, scheduledDelays[0])
        // Map target -> maxOf(0, 3000 - 2300) = 700 ms remaining
        assertEquals(700L, scheduledDelays[1])
    }

    // -------------------------------------------------------------------------
    // 9-10: Exactly-once and isolation
    // -------------------------------------------------------------------------

    @Test
    fun `9 Directions without confirmed Accept performs no click`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        // Token 999 does not match currentPostAcceptToken (0)
        val result = service.executePostAcceptDirections(token = 999L)
        assertNull(result)
        assertEquals(0, service.directionsClickCount)
    }

    @Test
    fun `10 repeated events after confirmation produce no duplicate sound or Directions click`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        val scheduledActions = mutableListOf<Pair<Long, Runnable>>()
        service.postAcceptScheduler = { delayMs, runnable ->
            scheduledActions.add(delayMs to runnable)
        }

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        val directionsNode = createValidNode("Directions")
        service.freshDirectionsRootProvider = { directionsNode }
        service.directionsNodeClickPerformer = { true }

        // Run actions once
        for ((_, action) in scheduledActions) {
            action.run()
        }
        assertEquals(1, service.soundPlayCount)
        assertEquals(1, service.directionsClickCount)

        // Subsequent invocations on same token must do nothing (exactly-once guard)
        service.executePostAcceptSound(token = service.currentPostAcceptToken)
        service.executePostAcceptDirections(token = service.currentPostAcceptToken)

        assertEquals(1, service.soundPlayCount)
        assertEquals(1, service.directionsClickCount)
    }

    // -------------------------------------------------------------------------
    // 11-15: Directions search and click chain
    // -------------------------------------------------------------------------

    @Test
    fun `11 Arabic عرض الاتجاهات is recognized as valid Directions target`() {
        val service = ProductShellAccessibilityService()
        val arabicNode = createValidNode("عرض الاتجاهات")

        val found = service.searchDirectionsInTree(arabicNode)
        assertNotNull(found)
        assertEquals(arabicNode, found)
    }

    @Test
    fun `12 Auto Opens Map OFF prevents click even if Directions node exists`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = false)

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        val result = service.executePostAcceptDirections(token = service.currentPostAcceptToken)
        assertNull(result)
        assertEquals(0, service.directionsClickCount)
    }

    @Test
    fun `13 direct Directions ACTION_CLICK success skips ancestor and gesture fallback`() {
        val service = ProductShellAccessibilityService()
        val targetNode = createValidNode("Directions")

        var directClicked = false
        var ancestorClicked = false
        var gestureDispatched = false

        val result = service.executeDirectionsClick(
            target = targetNode,
            performNodeClick = { node ->
                if (node == targetNode) {
                    directClicked = true
                    true
                } else {
                    ancestorClicked = true
                    true
                }
            },
            dispatchGestureAction = {
                gestureDispatched = true
                true
            }
        )

        assertEquals(DirectionsClickResult.DIRECT_CLICK, result)
        assertTrue(directClicked)
        assertFalse(ancestorClicked)
        assertFalse(gestureDispatched)
    }

    @Test
    fun `14 direct click fails and clickable ancestor succeeds clicks ancestor once with no gesture`() {
        val service = ProductShellAccessibilityService()
        val ancestorNode = createValidNode("Ancestor Card").apply { isClickable = true }
        val targetNode = createValidNode("Directions")
        val parentMap = mapOf(targetNode to ancestorNode)

        var ancestorClicked = 0
        var gestureDispatched = false

        val result = service.executeDirectionsClick(
            target = targetNode,
            performNodeClick = { node ->
                if (node == targetNode) {
                    false // direct click fails
                } else if (node == ancestorNode) {
                    ancestorClicked++
                    true
                } else {
                    false
                }
            },
            getParent = { parentMap[it] },
            dispatchGestureAction = {
                gestureDispatched = true
                true
            }
        )

        assertEquals(DirectionsClickResult.CLICKABLE_ANCESTOR, result)
        assertEquals(1, ancestorClicked)
        assertFalse(gestureDispatched)
    }

    @Test
    fun `15 direct and ancestor fail yields one validated gesture fallback`() {
        val service = ProductShellAccessibilityService()
        val targetNode = createValidNode("Directions", bounds = Rect(100, 100, 300, 200))

        var gestureDispatched = 0

        val result = service.executeDirectionsClick(
            target = targetNode,
            performNodeClick = { false }, // both direct and ancestor click fail
            dispatchGestureAction = {
                gestureDispatched++
                true
            }
        )

        assertEquals(DirectionsClickResult.GESTURE_DISPATCHED, result)
        assertEquals(1, gestureDispatched)
    }

    // -------------------------------------------------------------------------
    // 16-17: Lifecycle cancellation and zero node retention
    // -------------------------------------------------------------------------

    @Test
    fun `16 service lifecycle reset or destroy invalidates pending post-Accept callbacks`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        var capturedAction: Runnable? = null
        service.postAcceptScheduler = { _, runnable ->
            capturedAction = runnable
        }

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)
        assertNotNull(capturedAction)

        val previousToken = service.currentPostAcceptToken

        // Lifecycle interrupt / reset occurs
        service.onInterrupt()

        // The token has been invalidated
        assertTrue(service.currentPostAcceptToken > previousToken)

        // Late-firing callback executes
        capturedAction?.run()

        // No actions were performed because token was invalidated
        assertEquals(0, service.soundPlayCount)
        assertEquals(0, service.directionsClickCount)
    }

    @Test
    fun `17 no AccessibilityNodeInfo or Rect is stored across the delay`() {
        val service = ProductShellAccessibilityService()
        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        val fields = ProductShellAccessibilityService::class.java.declaredFields
        for (field in fields) {
            if (field.name.startsWith("postAccept") || field.name.startsWith("isPostAccept") || field.name.startsWith("lastScheduled")) {
                assertFalse(
                    "Field ${field.name} must not be AccessibilityNodeInfo",
                    AccessibilityNodeInfo::class.java.isAssignableFrom(field.type)
                )
                assertFalse(
                    "Field ${field.name} must not be Rect",
                    Rect::class.java.isAssignableFrom(field.type)
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // 18-26: Step 13.1 Regression Tests
    // -------------------------------------------------------------------------

    @Test
    fun `18 Map ON with valid fresh Directions node and direct click succeeds increments click count`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = true)

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        val directionsNode = createValidNode("Directions")
        val result = service.executePostAcceptDirections(
            token = service.currentPostAcceptToken,
            getRoot = { directionsNode },
            performNodeClick = { true }
        )

        assertEquals(DirectionsClickResult.DIRECT_CLICK, result)
        assertEquals(1, service.directionsClickCount)
        assertTrue(service.isPostAcceptDirectionsExecuted)
    }

    @Test
    fun `19 Map ON with no Directions node returns FAILED without incrementing click count and marks attempt executed`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = true)

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        val blankRoot = createValidNode("Empty Screen")
        val result = service.executePostAcceptDirections(
            token = service.currentPostAcceptToken,
            getRoot = { blankRoot }
        )

        assertEquals(DirectionsClickResult.FAILED, result)
        assertEquals(0, service.directionsClickCount)
        assertTrue(service.isPostAcceptDirectionsExecuted)
    }

    @Test
    fun `20 direct click fails and clickable ancestor succeeds increments click count to 1`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = true)

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        val ancestorNode = createValidNode("Ancestor Card").apply { isClickable = true }
        val targetNode = createValidNode("Directions")
        val parentMap = mapOf(targetNode to ancestorNode)

        val result = service.executePostAcceptDirections(
            token = service.currentPostAcceptToken,
            getRoot = { targetNode },
            performNodeClick = { node -> node == ancestorNode },
            getParent = { parentMap[it] }
        )

        assertEquals(DirectionsClickResult.CLICKABLE_ANCESTOR, result)
        assertEquals(1, service.directionsClickCount)
    }

    @Test
    fun `21 direct and ancestor fail and gesture succeeds increments click count to 1`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = true)

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        val targetNode = createValidNode("Directions", bounds = Rect(100, 100, 400, 200))

        val result = service.executePostAcceptDirections(
            token = service.currentPostAcceptToken,
            getRoot = { targetNode },
            performNodeClick = { false },
            dispatchGestureAction = { true }
        )

        assertEquals(DirectionsClickResult.GESTURE_DISPATCHED, result)
        assertEquals(1, service.directionsClickCount)
    }

    @Test
    fun `22 entire click chain fails returns FAILED with zero click count`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = true)

        val pending = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pending, confirmedAtMs = 1400L)

        val targetNode = createValidNode("Directions", bounds = Rect(100, 100, 400, 200))

        val result = service.executePostAcceptDirections(
            token = service.currentPostAcceptToken,
            getRoot = { targetNode },
            performNodeClick = { false },
            dispatchGestureAction = { false }
        )

        assertEquals(DirectionsClickResult.FAILED, result)
        assertEquals(0, service.directionsClickCount)
        assertTrue(service.isPostAcceptDirectionsExecuted)
    }

    @Test
    fun `23 Order A confirmed then successful Order B Accept dispatch invalidates old Order A callbacks`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        val orderAScheduled = mutableListOf<Pair<Long, Runnable>>()
        service.postAcceptScheduler = { delay, r -> orderAScheduled.add(delay to r) }

        // Order A is confirmed
        val pendingA = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pendingA, confirmedAtMs = 1400L)
        val tokenA = service.currentPostAcceptToken

        // Order B arrives and is successfully dispatched
        val orderB = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = 500,
            etaMinutes = 8,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = false
        )
        val cardB = createValidNode("Card B")
        val acceptB = createValidNode("Accept Offer")
        val parentMapB = mapOf(acceptB to cardB)

        val dispatchResult = service.executeJeenyAction(
            target = acceptB,
            actionType = JeenyActionType.ACCEPT,
            order = orderB,
            orderContainer = cardB,
            nowMs = 2000L,
            performNodeClick = { true },
            getParent = { parentMapB[it] }
        )

        assertEquals(ProductShellAccessibilityService.ActionDispatchResult.DIRECT_NODE, dispatchResult)
        assertTrue(service.currentPostAcceptToken > tokenA)

        // Manually execute old Order A callbacks
        for ((_, action) in orderAScheduled) {
            action.run()
        }

        // Old callbacks must not have executed!
        assertEquals(0, service.soundPlayCount)
        assertEquals(0, service.directionsClickCount)
    }

    @Test
    fun `24 new successful Accept dispatch creates new PendingJeenyAction with new fingerprint and time after invalidating old callbacks`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        val pendingA = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pendingA, confirmedAtMs = 1400L)
        val tokenA = service.currentPostAcceptToken

        val orderB = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = 600,
            etaMinutes = 10,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = false
        )
        val cardB = createValidNode("Card B")
        val acceptB = createValidNode("Accept Offer")
        val parentMapB = mapOf(acceptB to cardB)

        val dispatchResult = service.executeJeenyAction(
            target = acceptB,
            actionType = JeenyActionType.ACCEPT,
            order = orderB,
            orderContainer = cardB,
            nowMs = 2500L,
            performNodeClick = { true },
            getParent = { parentMapB[it] }
        )

        assertEquals(ProductShellAccessibilityService.ActionDispatchResult.DIRECT_NODE, dispatchResult)
        assertTrue(service.currentPostAcceptToken > tokenA)

        assertNotNull(service.pendingJeenyAction)
        assertEquals("JEENY|600|10", service.pendingJeenyAction?.orderFingerprint)
        assertEquals(2500L, service.pendingJeenyAction?.dispatchedAtMs)
        assertEquals(JeenyActionType.ACCEPT, service.pendingJeenyAction?.actionType)
    }

    @Test
    fun `25 failed Accept dispatch does not invalidate an existing valid post-Accept lifecycle`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        val orderAScheduled = mutableListOf<Pair<Long, Runnable>>()
        service.postAcceptScheduler = { delay, r -> orderAScheduled.add(delay to r) }

        val pendingA = PendingJeenyAction(
            actionType = JeenyActionType.ACCEPT,
            orderFingerprint = "JEENY|350|5",
            dispatchedAtMs = 1000L
        )
        service.confirmAccept(pendingA, confirmedAtMs = 1400L)
        val tokenA = service.currentPostAcceptToken

        // Order B arrives, but Accept dispatch FAILS (e.g. node click and gesture fail)
        val orderB = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = 700,
            etaMinutes = 12,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = false
        )
        val cardB = createValidNode("Card B")
        val acceptB = createValidNode("Accept Offer")
        val parentMapB = mapOf(acceptB to cardB)

        val dispatchResult = service.executeJeenyAction(
            target = acceptB,
            actionType = JeenyActionType.ACCEPT,
            order = orderB,
            orderContainer = cardB,
            nowMs = 2000L,
            performNodeClick = { false }, // click fails
            getParent = { parentMapB[it] },
            dispatchGestureAction = { _, _ -> false } // gesture fails
        )

        assertEquals(ProductShellAccessibilityService.ActionDispatchResult.FAILED, dispatchResult)

        // Token must remain unchanged
        assertEquals(tokenA, service.currentPostAcceptToken)

        // Order A callbacks can still run
        val directionsNode = createValidNode("Directions")
        service.freshDirectionsRootProvider = { directionsNode }
        service.directionsNodeClickPerformer = { true }

        for ((_, action) in orderAScheduled) {
            action.run()
        }

        assertEquals(1, service.soundPlayCount)
        assertEquals(1, service.directionsClickCount)
    }

    @Test
    fun `26 Reject dispatch does not schedule sound or Directions and does not create Accept post-action behavior`() {
        val service = ProductShellAccessibilityService()
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)

        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.postAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        val order = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = 100,
            etaMinutes = 25,
            pickupText = null,
            destinationText = null,
            orderIdentity = null,
            acceptAvailable = true,
            rejectAvailable = true
        )
        val card = createValidNode("Card")
        val rejectNode = createValidNode("Reject")
        val parentMap = mapOf(rejectNode to card)

        val result = service.executeJeenyAction(
            target = rejectNode,
            actionType = JeenyActionType.REJECT,
            order = order,
            orderContainer = card,
            nowMs = 1000L,
            performNodeClick = { true },
            getParent = { parentMap[it] }
        )

        assertEquals(ProductShellAccessibilityService.ActionDispatchResult.DIRECT_NODE, result)
        assertNull(service.pendingJeenyAction)
        assertTrue(scheduled.isEmpty())
        assertEquals(0, service.soundPlayCount)
        assertEquals(0, service.directionsClickCount)
    }
}

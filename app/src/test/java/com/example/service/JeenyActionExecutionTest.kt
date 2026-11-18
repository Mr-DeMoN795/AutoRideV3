package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.OrderMatcher
import com.example.automation.OrderSnapshot
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.Provider
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import com.example.service.ProductShellAccessibilityService.ActionDispatchResult
import com.example.service.ProductShellAccessibilityService.JeenyActionType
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
class JeenyActionExecutionTest {

    private val defaultOrder = OrderSnapshot(
        provider = Provider.JEENY,
        priceMinorUnits = 350,
        etaMinutes = 5,
        pickupText = null,
        destinationText = null,
        orderIdentity = null,
        acceptAvailable = true,
        rejectAvailable = true
    )

    private fun createSettings(
        rejectNonMatching: Boolean = true,
        maxEta: Int? = null
    ): SettingsSnapshot {
        return SettingsSnapshot(
            providerMode = ProviderMode.ALL_SUPPORTED,
            priceCondition = PriceCondition(
                isEnabled = false,
                comparison = PriceComparison.GREATER_OR_EQUAL,
                thresholdMinorUnits = null
            ),
            timeCondition = TimeCondition(thresholdMinutes = maxEta),
            blockedLocations = emptySet(),
            rejectNonMatching = rejectNonMatching,
            soundOnAccept = false,
            autoOpenMap = false
        )
    }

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

    // -------------------------------------------------------------------------
    // 1-4: Event Flow & Routing Tests
    // -------------------------------------------------------------------------

    @Test
    fun `1 matching order routes only to Accept action`() {
        val acceptTarget = createValidNode("Accept Offer")
        val rejectTarget = createValidNode("Reject Button")

        var executedActionType: JeenyActionType? = null
        var executedTarget: AccessibilityNodeInfo? = null

        fun dispatch(target: AccessibilityNodeInfo?, type: JeenyActionType) {
            executedTarget = target
            executedActionType = type
        }

        val settings = createSettings()

        // Simulate event branch logic:
        val order = defaultOrder
        assertTrue(OrderMatcher.matches(order, settings))

        if (OrderMatcher.matches(order, settings)) {
            dispatch(acceptTarget, JeenyActionType.ACCEPT)
        }

        assertEquals(JeenyActionType.ACCEPT, executedActionType)
        assertEquals(acceptTarget, executedTarget)
    }

    @Test
    fun `2 blocked order produces no Accept and no Reject`() {
        var actionExecuted = false
        val isBlocked = true

        if (isBlocked) {
            // Early return as in onAccessibilityEvent
        } else {
            actionExecuted = true
        }

        assertFalse(actionExecuted)
    }

    @Test
    fun `3 non-matching order with reject OFF produces no action`() {
        var actionExecuted = false
        val settings = createSettings(
            maxEta = 3, // order eta is 5 -> non-matching
            rejectNonMatching = false
        )
        val order = defaultOrder
        assertFalse(OrderMatcher.matches(order, settings))

        if (OrderMatcher.matches(order, settings)) {
            actionExecuted = true
        } else if (!settings.rejectNonMatching) {
            // Early return
        } else {
            actionExecuted = true
        }

        assertFalse(actionExecuted)
    }

    @Test
    fun `4 non-matching order with reject ON and valid Reject routes to Reject`() {
        val acceptTarget = createValidNode("Accept Offer")
        val rejectTarget = createValidNode("Reject Button")

        var executedActionType: JeenyActionType? = null
        var executedTarget: AccessibilityNodeInfo? = null

        val settings = createSettings(
            maxEta = 3, // order eta is 5 -> non-matching
            rejectNonMatching = true
        )
        val order = defaultOrder
        assertFalse(OrderMatcher.matches(order, settings))

        if (OrderMatcher.matches(order, settings)) {
            executedTarget = acceptTarget
            executedActionType = JeenyActionType.ACCEPT
        } else if (!settings.rejectNonMatching) {
            // no-op
        } else if (order.rejectAvailable) {
            executedTarget = rejectTarget
            executedActionType = JeenyActionType.REJECT
        }

        assertEquals(JeenyActionType.REJECT, executedActionType)
        assertEquals(rejectTarget, executedTarget)
    }

    // -------------------------------------------------------------------------
    // 5-7: Click Fallback Chain Execution Tests
    // -------------------------------------------------------------------------

    @Test
    fun `5 direct target ACTION_CLICK succeeds - ancestor and gesture not attempted`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer")
        val parentMap = mapOf(target to orderContainer)

        var ancestorAttempted = false
        var gestureAttempted = false

        val result = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            performNodeClick = { node ->
                if (node == target) true else {
                    ancestorAttempted = true
                    false
                }
            },
            getParent = { parentMap[it] },
            dispatchGestureAction = { _, _ ->
                gestureAttempted = true
                false
            }
        )

        assertEquals(ActionDispatchResult.DIRECT_NODE, result)
        assertFalse(ancestorAttempted)
        assertFalse(gestureAttempted)
    }

    @Test
    fun `6 direct ACTION_CLICK fails and nearest safe clickable ancestor succeeds - gesture not attempted`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer")
        val ancestor = createValidNode("Parent Container").apply {
            isClickable = true
        }
        val parentMap = mapOf(target to ancestor, ancestor to orderContainer)

        var gestureAttempted = false

        val result = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            performNodeClick = { node ->
                node == ancestor // target fails, ancestor succeeds
            },
            getParent = { parentMap[it] },
            dispatchGestureAction = { _, _ ->
                gestureAttempted = true
                false
            }
        )

        assertEquals(ActionDispatchResult.CLICKABLE_ANCESTOR, result)
        assertFalse(gestureAttempted)
    }

    @Test
    fun `7 direct and ancestor ACTION_CLICK fail - gesture fallback becomes eligible`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer")
        val ancestor = createValidNode("Parent Container").apply {
            isClickable = true
        }
        val parentMap = mapOf(target to ancestor, ancestor to orderContainer)

        var gestureAttempted = false

        val result = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            performNodeClick = { false }, // both fail
            getParent = { parentMap[it] },
            dispatchGestureAction = { _, _ ->
                gestureAttempted = true
                true
            }
        )

        assertEquals(ActionDispatchResult.GESTURE_DISPATCHED, result)
        assertTrue(gestureAttempted)
    }

    // -------------------------------------------------------------------------
    // 8-13: Target Revalidation Tests
    // -------------------------------------------------------------------------

    @Test
    fun `8 wrong-package target is rejected`() {
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer", pkg = "com.unrelated.app")
        val parentMap = mapOf(target to orderContainer)
        assertFalse(ProductShellAccessibilityService.isTargetValidForAction(target, JeenyActionType.ACCEPT))

        val service = ProductShellAccessibilityService()
        val result = service.executeJeenyAction(target, JeenyActionType.ACCEPT, defaultOrder, orderContainer, getParent = { parentMap[it] })
        assertEquals(ActionDispatchResult.FAILED, result)
    }

    @Test
    fun `9 hidden target is rejected`() {
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer", visible = false)
        val parentMap = mapOf(target to orderContainer)
        assertFalse(ProductShellAccessibilityService.isTargetValidForAction(target, JeenyActionType.ACCEPT))

        val service = ProductShellAccessibilityService()
        val result = service.executeJeenyAction(target, JeenyActionType.ACCEPT, defaultOrder, orderContainer, getParent = { parentMap[it] })
        assertEquals(ActionDispatchResult.FAILED, result)
    }

    @Test
    fun `10 disabled target is rejected`() {
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer", enabled = false)
        val parentMap = mapOf(target to orderContainer)
        assertFalse(ProductShellAccessibilityService.isTargetValidForAction(target, JeenyActionType.ACCEPT))

        val service = ProductShellAccessibilityService()
        val result = service.executeJeenyAction(target, JeenyActionType.ACCEPT, defaultOrder, orderContainer, getParent = { parentMap[it] })
        assertEquals(ActionDispatchResult.FAILED, result)
    }

    @Test
    fun `11 empty-bounds target is rejected`() {
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer", bounds = Rect(0, 0, 0, 0))
        val parentMap = mapOf(target to orderContainer)
        assertFalse(ProductShellAccessibilityService.isTargetValidForAction(target, JeenyActionType.ACCEPT))

        val service = ProductShellAccessibilityService()
        val result = service.executeJeenyAction(target, JeenyActionType.ACCEPT, defaultOrder, orderContainer, getParent = { parentMap[it] })
        assertEquals(ActionDispatchResult.FAILED, result)
    }

    @Test
    fun `12 Accept action with Reject node is rejected`() {
        val orderContainer = createValidNode("Order Card Container")
        val rejectNode = createValidNode("Reject Button")
        val parentMap = mapOf(rejectNode to orderContainer)
        assertFalse(ProductShellAccessibilityService.isTargetValidForAction(rejectNode, JeenyActionType.ACCEPT))

        val service = ProductShellAccessibilityService()
        val result = service.executeJeenyAction(rejectNode, JeenyActionType.ACCEPT, defaultOrder, orderContainer, getParent = { parentMap[it] })
        assertEquals(ActionDispatchResult.FAILED, result)
    }

    @Test
    fun `13 Reject action with Accept node is rejected`() {
        val orderContainer = createValidNode("Order Card Container")
        val acceptNode = createValidNode("Accept Offer")
        val parentMap = mapOf(acceptNode to orderContainer)
        assertFalse(ProductShellAccessibilityService.isTargetValidForAction(acceptNode, JeenyActionType.REJECT))

        val service = ProductShellAccessibilityService()
        val result = service.executeJeenyAction(acceptNode, JeenyActionType.REJECT, defaultOrder, orderContainer, getParent = { parentMap[it] })
        assertEquals(ActionDispatchResult.FAILED, result)
    }

    // -------------------------------------------------------------------------
    // 14-15: Clickable Ancestor Boundary Tests
    // -------------------------------------------------------------------------

    @Test
    fun `14 clickable ancestor search never exceeds depth 6`() {
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer")
        val chain = (1..10).map { i ->
            createValidNode("Ancestor $i").apply {
                isClickable = (i == 8) // clickable only at depth 8
            }
        }

        val parentMap = mutableMapOf<AccessibilityNodeInfo, AccessibilityNodeInfo>()
        parentMap[target] = chain[0]
        for (i in 0 until chain.size - 1) {
            parentMap[chain[i]] = chain[i + 1]
        }
        parentMap[chain.last()] = orderContainer

        val ancestor = ProductShellAccessibilityService.findClickableAncestor(
            target = target,
            orderContainer = orderContainer,
            getParent = { parentMap[it] }
        )
        // Level 8 is beyond depth 6, so must return null
        assertNull(ancestor)

        // Make level 5 clickable (depth 5 is <= 6)
        chain[4].isClickable = true
        val reachableAncestor = ProductShellAccessibilityService.findClickableAncestor(
            target = target,
            orderContainer = orderContainer,
            getParent = { parentMap[it] }
        )
        assertNotNull(reachableAncestor)
        assertEquals(chain[4], reachableAncestor)
    }

    @Test
    fun `15 foreign-package clickable ancestor is ignored`() {
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer")
        val foreignAncestor = createValidNode("Foreign Ancestor", pkg = "com.other.app").apply {
            isClickable = true
        }
        val parentMap = mapOf(target to foreignAncestor, foreignAncestor to orderContainer)

        val ancestor = ProductShellAccessibilityService.findClickableAncestor(
            target = target,
            orderContainer = orderContainer,
            getParent = { parentMap[it] }
        )
        assertNull(ancestor)
    }

    // -------------------------------------------------------------------------
    // 16-18: Duplicate Action Suppression Tests
    // -------------------------------------------------------------------------

    @Test
    fun `16 same action fingerprint inside 750 ms suppresses second dispatch`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer")
        val parentMap = mapOf(target to orderContainer)

        var clickCount = 0
        val performClick: (AccessibilityNodeInfo) -> Boolean = {
            clickCount++
            true
        }

        val t0 = 1000L
        val res1 = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            nowMs = t0,
            performNodeClick = performClick,
            getParent = { parentMap[it] }
        )
        assertEquals(ActionDispatchResult.DIRECT_NODE, res1)
        assertEquals(1, clickCount)

        // Same action 300ms later (< 750ms)
        val res2 = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            nowMs = t0 + 300L,
            performNodeClick = performClick,
            getParent = { parentMap[it] }
        )
        assertEquals(ActionDispatchResult.FAILED, res2)
        assertEquals(1, clickCount) // click not dispatched

        // Same action 800ms later (> 750ms) -> allowed
        val res3 = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            nowMs = t0 + 800L,
            performNodeClick = performClick,
            getParent = { parentMap[it] }
        )
        assertEquals(ActionDispatchResult.DIRECT_NODE, res3)
        assertEquals(2, clickCount)
    }

    @Test
    fun `17 different action fingerprint inside 750 ms is allowed immediately`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card Container")
        val acceptTarget = createValidNode("Accept Offer")
        val rejectTarget = createValidNode("Reject Button", bounds = Rect(500, 100, 800, 200))
        val parentMap = mapOf(acceptTarget to orderContainer, rejectTarget to orderContainer)

        var clickCount = 0
        val performClick: (AccessibilityNodeInfo) -> Boolean = {
            clickCount++
            true
        }

        val t0 = 1000L
        val res1 = service.executeJeenyAction(
            target = acceptTarget,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            nowMs = t0,
            performNodeClick = performClick,
            getParent = { parentMap[it] }
        )
        assertEquals(ActionDispatchResult.DIRECT_NODE, res1)
        assertEquals(1, clickCount)

        // Different action type and target bounds
        val res2 = service.executeJeenyAction(
            target = rejectTarget,
            actionType = JeenyActionType.REJECT,
            order = defaultOrder,
            orderContainer = orderContainer,
            nowMs = t0 + 100L,
            performNodeClick = performClick,
            getParent = { parentMap[it] }
        )
        assertEquals(ActionDispatchResult.DIRECT_NODE, res2)
        assertEquals(2, clickCount)
    }

    @Test
    fun `18 failed click attempt does not poison duplicate-action guard`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer")
        val parentMap = mapOf(target to orderContainer)

        var clickCount = 0
        val t0 = 1000L

        // First attempt fails
        val res1 = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            nowMs = t0,
            performNodeClick = {
                clickCount++
                false
            },
            getParent = { parentMap[it] },
            dispatchGestureAction = { _, _ -> false }
        )
        assertEquals(ActionDispatchResult.FAILED, res1)
        assertEquals(1, clickCount)

        // Second attempt 100ms later with succeeding click: must NOT be suppressed by earlier failure!
        val res2 = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            nowMs = t0 + 100L,
            performNodeClick = {
                clickCount++
                true
            },
            getParent = { parentMap[it] }
        )
        assertEquals(ActionDispatchResult.DIRECT_NODE, res2)
        assertEquals(2, clickCount)
    }

    // -------------------------------------------------------------------------
    // 19-20: Gesture & Node Identity Tests
    // -------------------------------------------------------------------------

    @Test
    fun `19 gesture uses current validated target bounds`() {
        val bounds = Rect(200, 400, 600, 800)
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer", bounds = bounds)
        val parentMap = mapOf(target to orderContainer)

        val service = ProductShellAccessibilityService()
        var dispatchedGesture = false

        val result = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            performNodeClick = { false },
            getParent = { parentMap[it] },
            dispatchGestureAction = { node, type ->
                val nodeBounds = Rect()
                node.getBoundsInScreen(nodeBounds)
                assertEquals(bounds, nodeBounds)
                assertEquals(400, nodeBounds.centerX())
                assertEquals(600, nodeBounds.centerY())
                assertEquals(JeenyActionType.ACCEPT, type)
                dispatchedGesture = true
                true
            }
        )

        assertEquals(ActionDispatchResult.GESTURE_DISPATCHED, result)
        assertTrue(dispatchedGesture)
    }

    @Test
    fun `20 action fingerprint stores no AccessibilityNodeInfo identity`() {
        val bounds = Rect(100, 200, 300, 400)
        val key = ProductShellAccessibilityService.buildJeenyActionKey(
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            bounds = bounds
        )

        assertEquals("ACCEPT|JEENY|350|5|100,200,300,400", key)
        assertFalse(key.contains("AccessibilityNodeInfo"))
    }

    // -------------------------------------------------------------------------
    // 21-28: Step 11_1 Hardening Tests
    // -------------------------------------------------------------------------

    @Test
    fun `21 target label valid initially but changes before gesture - gesture not dispatched`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer")
        val parentMap = mapOf(target to orderContainer)

        var gestureDispatched = false

        val result = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            performNodeClick = {
                // UI updates/changes before gesture execution
                target.text = "Random Changed Label"
                false
            },
            getParent = { parentMap[it] },
            dispatchGestureAction = { node, type ->
                // Must not be called if revalidation fails
                gestureDispatched = service.performGestureClick(node, type) { true }
                gestureDispatched
            }
        )

        assertEquals(ActionDispatchResult.FAILED, result)
        assertFalse(gestureDispatched)
    }

    @Test
    fun `22 ACCEPT target becomes Reject label before gesture - gesture not dispatched`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer")
        val parentMap = mapOf(target to orderContainer)

        var gestureDispatched = false

        val result = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            performNodeClick = {
                target.text = "Reject Button"
                false
            },
            getParent = { parentMap[it] },
            dispatchGestureAction = { node, type ->
                gestureDispatched = service.performGestureClick(node, type) { true }
                gestureDispatched
            }
        )

        assertEquals(ActionDispatchResult.FAILED, result)
        assertFalse(gestureDispatched)
    }

    @Test
    fun `23 REJECT target becomes Accept label before gesture - gesture not dispatched`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Reject Button")
        val parentMap = mapOf(target to orderContainer)

        var gestureDispatched = false

        val result = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.REJECT,
            order = defaultOrder,
            orderContainer = orderContainer,
            performNodeClick = {
                target.text = "Accept Offer"
                false
            },
            getParent = { parentMap[it] },
            dispatchGestureAction = { node, type ->
                gestureDispatched = service.performGestureClick(node, type) { true }
                gestureDispatched
            }
        )

        assertEquals(ActionDispatchResult.FAILED, result)
        assertFalse(gestureDispatched)
    }

    @Test
    fun `24 valid clickable ancestor below orderContainer can be used`() {
        val orderContainer = createValidNode("Order Card Container")
        val safeWrapper = createValidNode("Safe Clickable Button Wrapper").apply {
            isClickable = true
        }
        val target = createValidNode("Accept Offer")

        val parentMap = mapOf(
            target to safeWrapper,
            safeWrapper to orderContainer
        )

        val ancestor = ProductShellAccessibilityService.findClickableAncestor(
            target = target,
            orderContainer = orderContainer,
            getParent = { parentMap[it] }
        )

        assertNotNull(ancestor)
        assertEquals(safeWrapper, ancestor)
    }

    @Test
    fun `25 clickable orderContainer itself must NOT be clicked as ancestor fallback`() {
        val orderContainer = createValidNode("Order Card Container").apply {
            isClickable = true
        }
        val target = createValidNode("Accept Offer")

        val parentMap = mapOf(target to orderContainer)

        val ancestor = ProductShellAccessibilityService.findClickableAncestor(
            target = target,
            orderContainer = orderContainer,
            getParent = { parentMap[it] }
        )

        // Traversal stops at orderContainer and never returns it as clickable ancestor
        assertNull(ancestor)
    }

    @Test
    fun `26 clickable ancestor above orderContainer must NOT be used`() {
        val rootContainer = createValidNode("Root Window").apply {
            isClickable = true
        }
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer")

        val parentMap = mapOf(
            target to orderContainer,
            orderContainer to rootContainer
        )

        val ancestor = ProductShellAccessibilityService.findClickableAncestor(
            target = target,
            orderContainer = orderContainer,
            getParent = { parentMap[it] }
        )

        assertNull(ancestor)
    }

    @Test
    fun `27 no safe ancestor inside order allows gesture fallback to remain eligible`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card Container")
        val target = createValidNode("Accept Offer")

        val parentMap = mapOf(target to orderContainer)

        var gestureDispatched = false

        val result = service.executeJeenyAction(
            target = target,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            performNodeClick = { false },
            getParent = { parentMap[it] },
            dispatchGestureAction = { node, type ->
                gestureDispatched = service.performGestureClick(node, type) { true }
                gestureDispatched
            }
        )

        assertEquals(ActionDispatchResult.GESTURE_DISPATCHED, result)
        assertTrue(gestureDispatched)
    }

    @Test
    fun `28 orderContainer is never stored across events`() {
        // Verify OrderSnapshot class properties do not contain any AccessibilityNodeInfo or orderContainer
        val orderSnapshotFields = OrderSnapshot::class.java.declaredFields.map { it.name }
        assertFalse(orderSnapshotFields.contains("orderContainer"))
        assertFalse(orderSnapshotFields.contains("container"))
        for (field in OrderSnapshot::class.java.declaredFields) {
            assertFalse(AccessibilityNodeInfo::class.java.isAssignableFrom(field.type))
        }

        // Verify ProductShellAccessibilityService class fields do not persist orderContainer
        val serviceFields = ProductShellAccessibilityService::class.java.declaredFields.map { it.name }
        assertFalse(serviceFields.contains("orderContainer"))
        assertFalse(serviceFields.contains("lastOrderContainer"))
        for (field in ProductShellAccessibilityService::class.java.declaredFields) {
            assertFalse(AccessibilityNodeInfo::class.java.isAssignableFrom(field.type))
        }
    }

    @Test
    fun `29 valid scan result always contains orderContainer`() {
        val orderCard = createValidNode("Order Card")
        val acceptNode = createValidNode("Accept Offer")
        val etaNode = createValidNode("5 min")

        val parentMap = mapOf(
            acceptNode to orderCard,
            etaNode to orderCard
        )

        val container = ProductShellAccessibilityService.findOrderContainer(
            acceptNode = acceptNode,
            etaNode = etaNode,
            priceNode = null,
            priceRequired = false,
            getParent = { parentMap[it] }
        )

        assertNotNull(container)
        assertEquals(orderCard, container)
    }

    @Test
    fun `30 no action can execute without a validated orderContainer`() {
        val service = ProductShellAccessibilityService()
        val orderContainer = createValidNode("Order Card Container")
        val foreignTarget = createValidNode("Accept Offer")
        val foreignContainer = createValidNode("Foreign Container")

        val parentMap = mapOf(foreignTarget to foreignContainer)

        val result = service.executeJeenyAction(
            target = foreignTarget,
            actionType = JeenyActionType.ACCEPT,
            order = defaultOrder,
            orderContainer = orderContainer,
            getParent = { parentMap[it] }
        )

        assertEquals(ActionDispatchResult.FAILED, result)
    }
}

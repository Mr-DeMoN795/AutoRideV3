package com.example.service

import android.accessibilityservice.GestureDescription
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import com.example.service.ProductShellAccessibilityService.PendingPetraAccept
import com.example.service.ProductShellAccessibilityService.PetraNavigationResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PetraPostAcceptEffectsTest {

    private lateinit var service: ProductShellAccessibilityService

    @Before
    fun setUp() {
        service = ProductShellAccessibilityService()
        SoundHelper.onPlayListener = null
    }

    @After
    fun tearDown() {
        SoundHelper.onPlayListener = null
    }

    private fun createSettings(
        soundOnAccept: Boolean = true,
        autoOpenMap: Boolean = false
    ): SettingsSnapshot {
        return SettingsSnapshot(
            providerMode = ProviderMode.ALL_SUPPORTED,
            priceCondition = PriceCondition(
                isEnabled = false,
                comparison = PriceComparison.GREATER_OR_EQUAL,
                thresholdMinorUnits = null
            ),
            timeCondition = TimeCondition(thresholdMinutes = null),
            blockedLocations = emptySet(),
            rejectNonMatching = false,
            soundOnAccept = soundOnAccept,
            autoOpenMap = autoOpenMap
        )
    }

    private fun createNode(
        id: String? = null,
        text: String? = null,
        desc: String? = null,
        pkg: String = ProductShellAccessibilityService.PETRA_PACKAGE,
        enabled: Boolean = true,
        visible: Boolean = true,
        clickable: Boolean = false,
        bounds: Rect = Rect(100, 100, 400, 200)
    ): AccessibilityNodeInfo {
        return AccessibilityNodeInfo.obtain().apply {
            packageName = pkg
            id?.let { viewIdResourceName = it }
            text?.let { this.text = it }
            desc?.let { contentDescription = it }
            isEnabled = enabled
            isVisibleToUser = visible
            isClickable = clickable
            setBoundsInScreen(bounds)
        }
    }

    // =========================================================================
    // STEP 15.2A: Timing & State Foundation
    // =========================================================================

    @Test
    fun `1 no confirmation yields no Petra post-Accept scheduling`() {
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        // Accept dispatched but not confirmed
        service.pendingPetraAccept = PendingPetraAccept("PETRA|350|5", 1000L)

        assertTrue("No effects should be scheduled before confirmation", scheduled.isEmpty())
        assertNull(service.lastScheduledPetraSoundDelayMs)
        assertNull(service.lastScheduledPetraNavigationDelayMs)
        assertEquals(0, service.petraSoundPlayCount)
        assertEquals(0, service.petraNavigationClickCount)
    }

    @Test
    fun `2 confirmation at T0+500 yields sound remaining 1500ms and navigation remaining 2500ms`() {
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        service.confirmPetraAccept(pending, confirmedAtMs = 1500L)

        assertEquals("Should schedule sound and navigation", 2, scheduled.size)
        assertEquals(1500L, scheduled[0].first) // 2000 - 500 = 1500ms
        assertEquals(2500L, scheduled[1].first) // 3000 - 500 = 2500ms
        assertEquals(1500L, service.lastScheduledPetraSoundDelayMs)
        assertEquals(2500L, service.lastScheduledPetraNavigationDelayMs)
    }

    @Test
    fun `3 confirmation after sound deadline yields sound delay 0`() {
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        // Confirmed at 3200ms (elapsed 2200ms > sound deadline 2000ms)
        service.confirmPetraAccept(pending, confirmedAtMs = 3200L)

        assertEquals(2, scheduled.size)
        assertEquals(0L, scheduled[0].first) // Sound delay max(0, 2000 - 2200) = 0ms
        assertEquals(800L, scheduled[1].first) // Navigation delay max(0, 3000 - 2200) = 800ms
        assertEquals(0L, service.lastScheduledPetraSoundDelayMs)
        assertEquals(800L, service.lastScheduledPetraNavigationDelayMs)
    }

    @Test
    fun `4 confirmation after navigation deadline yields navigation delay 0`() {
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        // Confirmed at 4500ms (elapsed 3500ms > navigation deadline 3000ms)
        service.confirmPetraAccept(pending, confirmedAtMs = 4500L)

        assertEquals(2, scheduled.size)
        assertEquals(0L, scheduled[0].first) // Sound delay 0ms
        assertEquals(0L, scheduled[1].first) // Navigation delay 0ms
        assertEquals(0L, service.lastScheduledPetraSoundDelayMs)
        assertEquals(0L, service.lastScheduledPetraNavigationDelayMs)
    }

    @Test
    fun `5 repeated confirmation cannot schedule twice`() {
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        service.pendingPetraAccept = pending

        val root = createNode()
        val cancelCard = createNode(id = ProductShellAccessibilityService.ID_PETRA_CANCEL_TRIP_CARD)
        val children = mapOf(root to listOf(cancelCard))

        // Event 1 confirms
        service.handlePetraPendingAccept(
            event = null,
            settings = service.currentSettings,
            nowMs = 1500L,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() }
        )
        assertEquals(2, scheduled.size)
        assertEquals(1, service.petraAcceptConfirmationCount)

        // Event 2 (no longer pending)
        service.handlePetraPendingAccept(
            event = null,
            settings = service.currentSettings,
            nowMs = 1600L,
            getRoot = { root },
            getChildren = { children[it] ?: emptyList() }
        )
        assertEquals("Should not schedule second batch of callbacks", 2, scheduled.size)
        assertEquals(1, service.petraAcceptConfirmationCount)
    }

    @Test
    fun `6 reset and interrupt and destroy invalidate pending Petra effects`() {
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = true)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        var soundCount = 0
        SoundHelper.onPlayListener = { soundCount++ }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        service.confirmPetraAccept(pending, confirmedAtMs = 1500L)
        assertEquals(2, scheduled.size)

        // Reset service
        service.clearAllTransientState()

        // Running stale actions must be no-ops
        for ((_, action) in scheduled) {
            action.run()
        }

        assertEquals("No sound should play after clearAllTransientState", 0, soundCount)
        assertEquals(0, service.petraSoundPlayCount)
        assertEquals(0, service.petraNavigationClickCount)
    }

    // =========================================================================
    // STEP 15.2B: Sound on Acceptance
    // =========================================================================

    @Test
    fun `7 confirmed Petra Accept and Sound ON yields one sound`() {
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = false)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        var soundPlayed = 0
        SoundHelper.onPlayListener = { soundPlayed++ }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        service.confirmPetraAccept(pending, confirmedAtMs = 1200L)

        // Run scheduled actions
        for ((_, action) in scheduled) {
            action.run()
        }

        assertEquals(1, soundPlayed)
        assertEquals(1, service.petraSoundPlayCount)
    }

    @Test
    fun `8 confirmed Petra Accept and Sound OFF yields zero sounds`() {
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = false)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        var soundPlayed = 0
        SoundHelper.onPlayListener = { soundPlayed++ }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        service.confirmPetraAccept(pending, confirmedAtMs = 1200L)

        for ((_, action) in scheduled) {
            action.run()
        }

        assertEquals(0, soundPlayed)
        assertEquals(0, service.petraSoundPlayCount)
    }

    @Test
    fun `9 no confirmation yields zero sounds`() {
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = false)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        var soundPlayed = 0
        SoundHelper.onPlayListener = { soundPlayed++ }

        service.pendingPetraAccept = PendingPetraAccept("PETRA|350|5", 1000L)

        for ((_, action) in scheduled) {
            action.run()
        }

        assertEquals(0, soundPlayed)
        assertEquals(0, service.petraSoundPlayCount)
    }

    @Test
    fun `10 repeated confirmation events yields still one sound`() {
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = false)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        var soundPlayed = 0
        SoundHelper.onPlayListener = { soundPlayed++ }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        service.confirmPetraAccept(pending, confirmedAtMs = 1200L)

        for ((_, action) in scheduled) {
            action.run()
        }
        // Run again if invoked repeatedly
        for ((_, action) in scheduled) {
            action.run()
        }

        assertEquals(1, soundPlayed)
        assertEquals(1, service.petraSoundPlayCount)
    }

    @Test
    fun `11 confirmation after sound deadline yields immediate single playback`() {
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = false)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        var soundPlayed = 0
        SoundHelper.onPlayListener = { soundPlayed++ }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        service.confirmPetraAccept(pending, confirmedAtMs = 3500L) // 2500ms elapsed > 2000ms

        assertEquals(0L, scheduled[0].first)
        scheduled[0].second.run()

        assertEquals(1, soundPlayed)
        assertEquals(1, service.petraSoundPlayCount)
    }

    @Test
    fun `12 service reset before scheduled time yields no stale sound`() {
        service.currentSettings = createSettings(soundOnAccept = true, autoOpenMap = false)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        var soundPlayed = 0
        SoundHelper.onPlayListener = { soundPlayed++ }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        service.confirmPetraAccept(pending, confirmedAtMs = 1200L)

        // Reset before scheduled execution
        service.cancelPetraPostAcceptCallbacks()

        for ((_, action) in scheduled) {
            action.run()
        }

        assertEquals(0, soundPlayed)
        assertEquals(0, service.petraSoundPlayCount)
    }

    // =========================================================================
    // STEP 15.2C: Auto Opens Map
    // =========================================================================

    @Test
    fun `13 confirmed Accept and Auto Map ON and direct click succeeds yields exactly one navigation`() {
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = true)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        val navNode = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            clickable = true
        )
        service.freshPetraNavigationRootProvider = { navNode }
        var navClicked = 0
        service.petraNavigationNodeClickPerformer = {
            navClicked++
            true
        }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        service.confirmPetraAccept(pending, confirmedAtMs = 1200L)

        for ((_, action) in scheduled) {
            action.run()
        }

        assertEquals(1, navClicked)
        assertEquals(1, service.petraNavigationClickCount)
        assertEquals(PetraNavigationResult.SUCCESS_DIRECT, service.lastPetraNavigationResult)
    }

    @Test
    fun `14 Auto Map OFF yields none`() {
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = false)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        val navNode = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            clickable = true
        )
        service.freshPetraNavigationRootProvider = { navNode }
        var navClicked = 0
        service.petraNavigationNodeClickPerformer = {
            navClicked++
            true
        }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        service.confirmPetraAccept(pending, confirmedAtMs = 1200L)

        for ((_, action) in scheduled) {
            action.run()
        }

        assertEquals(0, navClicked)
        assertEquals(0, service.petraNavigationClickCount)
        assertNull(service.lastPetraNavigationResult)
    }

    @Test
    fun `15 no confirmation yields no navigation`() {
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = true)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        service.pendingPetraAccept = PendingPetraAccept("PETRA|350|5", 1000L)

        for ((_, action) in scheduled) {
            action.run()
        }

        assertEquals(0, service.petraNavigationClickCount)
    }

    @Test
    fun `16 direct click fails and clickable ancestor succeeds yields navigation success`() {
        val parent = createNode(clickable = true)
        val navNode = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            clickable = false
        )

        val result = service.executePetraNavigationClick(
            target = navNode,
            performNodeClick = { node -> node == parent },
            getParent = { if (it == navNode) parent else null },
            dispatchGestureAction = { false }
        )

        assertEquals(PetraNavigationResult.SUCCESS_ANCESTOR, result)
        assertEquals(1, service.petraNavigationClickCount)
    }

    @Test
    fun `17 direct and ancestor fail and fresh-bounds gesture succeeds`() {
        val navNode = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            bounds = Rect(50, 50, 200, 150)
        )

        var gestureDispatched = false
        val result = service.executePetraNavigationClick(
            target = navNode,
            performNodeClick = { false },
            getParent = { null },
            dispatchGestureAction = {
                gestureDispatched = true
                true
            }
        )

        assertEquals(PetraNavigationResult.SUCCESS_GESTURE, result)
        assertTrue(gestureDispatched)
        assertEquals(1, service.petraNavigationClickCount)
    }

    @Test
    fun `18 hidden navigation node rejected`() {
        val hiddenNode = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            visible = false,
            enabled = true
        )
        assertFalse(service.isPetraNavigationNode(hiddenNode))
    }

    @Test
    fun `19 disabled navigation node rejected`() {
        val disabledNode = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            visible = true,
            enabled = false
        )
        assertFalse(service.isPetraNavigationNode(disabledNode))
    }

    @Test
    fun `20 wrong-package node rejected`() {
        val wrongPkgNode = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            pkg = "com.other.app"
        )
        assertFalse(service.isPetraNavigationNode(wrongPkgNode))
    }

    @Test
    fun `21 empty bounds prevent gesture`() {
        val navNode = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            bounds = Rect(0, 0, 0, 0)
        )

        var gestureAttempted = false
        val result = service.executePetraNavigationClick(
            target = navNode,
            performNodeClick = { false },
            getParent = { null },
            dispatchGestureAction = {
                gestureAttempted = true
                true
            }
        )

        assertEquals(PetraNavigationResult.FAILED, result)
        assertFalse("Gesture should not be attempted for empty bounds", gestureAttempted)
        assertEquals(0, service.petraNavigationClickCount)
    }

    @Test
    fun `22 gesture exception yields no crash and no success count`() {
        val navNode = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            bounds = Rect(50, 50, 200, 150)
        )

        val result = service.executePetraNavigationClick(
            target = navNode,
            performNodeClick = { false },
            getParent = { null },
            dispatchGestureAction = {
                throw RuntimeException("Gesture subsystem unavailable")
            }
        )

        assertEquals(PetraNavigationResult.FAILED, result)
        assertEquals(0, service.petraNavigationClickCount)
    }

    @Test
    fun `23 repeated events cannot navigate twice`() {
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = true)
        val navNode = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            clickable = true
        )
        service.freshPetraNavigationRootProvider = { navNode }
        var navClicks = 0
        service.petraNavigationNodeClickPerformer = {
            navClicks++
            true
        }

        service.currentPetraPostAcceptToken = 1L
        service.isPetraPostAcceptNavigationExecuted = false

        // Execution 1
        val result1 = service.executePetraPostAcceptNavigation(token = 1L)
        assertEquals(PetraNavigationResult.SUCCESS_DIRECT, result1)
        assertEquals(1, navClicks)
        assertEquals(1, service.petraNavigationClickCount)

        // Execution 2 with same token
        val result2 = service.executePetraPostAcceptNavigation(token = 1L)
        assertNull("Should not navigate second time with same token", result2)
        assertEquals(1, navClicks)
        assertEquals(1, service.petraNavigationClickCount)
    }

    @Test
    fun `24 Arabic and English known target identification remains valid if text fallback exists`() {
        val englishNode = createNode(
            id = null,
            text = "Navigate With google"
        )
        assertTrue(service.isPetraNavigationNode(englishNode))

        val arabicNode = createNode(
            id = null,
            text = "التنقل بإستخدام جوجل"
        )
        assertTrue(service.isPetraNavigationNode(arabicNode))

        val unknownNode = createNode(
            id = null,
            text = "Something else"
        )
        assertFalse(service.isPetraNavigationNode(unknownNode))
    }

    @Test
    fun `25 reset before scheduled navigation yields no stale click`() {
        service.currentSettings = createSettings(soundOnAccept = false, autoOpenMap = true)
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        service.petraPostAcceptScheduler = { delay, r -> scheduled.add(delay to r) }

        val navNode = createNode(
            id = ProductShellAccessibilityService.ID_PETRA_NAVIGATE_WITH_GOOGLE_BUTTON,
            clickable = true
        )
        service.freshPetraNavigationRootProvider = { navNode }
        var navClicks = 0
        service.petraNavigationNodeClickPerformer = {
            navClicks++
            true
        }

        val pending = PendingPetraAccept("PETRA|350|5", dispatchedAtMs = 1000L)
        service.confirmPetraAccept(pending, confirmedAtMs = 1200L)

        // Reset before execution
        service.cancelPetraPostAcceptCallbacks()

        for ((_, action) in scheduled) {
            action.run()
        }

        assertEquals(0, navClicks)
        assertEquals(0, service.petraNavigationClickCount)
    }
}

package com.example.service

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import androidx.test.core.app.ApplicationProvider
import com.example.automation.PriceComparison
import com.example.automation.ProviderMode
import com.example.location.BlockedLocationPrefs
import com.example.overlay.OverlayController
import com.example.settings.RejectSettings
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UiRuntimeWiringTest {
    private lateinit var context: Context
    private lateinit var service: ProductShellAccessibilityService
    private val prefs get() = context.getSharedPreferences("taxi_clicker_prefs", 0)
    private var keepAliveStarts = 0
    private var keepAliveStops = 0

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        prefs.edit().clear().commit()
        ProductShellAccessibilityService.isOverlayActiveFlow.value = false
        ProductShellAccessibilityService::class.java.getDeclaredField("isServiceRunning").apply { isAccessible = true }.setBoolean(null, false)
        service = Robolectric.buildService(ProductShellAccessibilityService::class.java).create().get()
        keepAliveStarts = 0
        keepAliveStops = 0
        KeepAliveService.isKeepAliveRunning = false
        service.keepAliveStarter = {
            keepAliveStarts++
            KeepAliveService.isKeepAliveRunning = true
        }
        service.keepAliveStopper = {
            keepAliveStops++
            KeepAliveService.isKeepAliveRunning = false
        }
        service.onServiceConnected()
    }

    @After fun cleanup() { service.onDestroy() }
    private fun idle() { shadowOf(Looper.getMainLooper()).idle() }
    private fun command(action: String) {
        service.onStartCommand(Intent().setAction(action), 0, 1); idle()
    }
    private fun overlay(): OverlayController {
        val f = service.javaClass.getDeclaredField("overlayController"); f.isAccessible = true
        return f.get(service) as OverlayController
    }
    private fun start() {
        ShadowSettings.setCanDrawOverlays(true)
        command(ProductShellAccessibilityService.ACTION_START_OVERLAY)
    }

    @Test fun `start without overlay permission cannot publish active state`() {
        ShadowSettings.setCanDrawOverlays(false)
        command(ProductShellAccessibilityService.ACTION_START_OVERLAY)
        assertFalse(ProductShellAccessibilityService.isOverlayActiveFlow.value)
        assertFalse(overlay().isBubbleAttached())
        assertEquals(0, keepAliveStarts)
    }
    @Test fun `start without connected accessibility service cannot publish active state`() {
        ProductShellAccessibilityService::class.java.getDeclaredField("isServiceRunning").apply { isAccessible = true }.setBoolean(null, false)
        start()
        assertFalse(ProductShellAccessibilityService.isOverlayActiveFlow.value)
        assertEquals(0, keepAliveStarts)
    }
    @Test fun `start publishes only the attached bubble state`() {
        start()
        assertTrue(overlay().isBubbleAttached())
        assertTrue(ProductShellAccessibilityService.isOverlayActiveFlow.value)
        assertEquals(1, keepAliveStarts)
        assertTrue(KeepAliveService.isKeepAliveRunning)
    }
    @Test fun `stop removes bubble and retains accessibility connection and settings`() {
        prefs.edit().putInt("time_condition", 7).commit()
        start(); command(ProductShellAccessibilityService.ACTION_STOP_OVERLAY)
        assertFalse(overlay().isBubbleAttached())
        assertFalse(ProductShellAccessibilityService.isOverlayActiveFlow.value)
        assertFalse(KeepAliveService.isKeepAliveRunning)
        assertEquals(1, keepAliveStops)
        assertTrue(ProductShellAccessibilityService.isServiceRunning)
        assertEquals(7, prefs.getInt("time_condition", 0))
    }
    @Test fun `bubble X executes the same session stop as the main STOP action`() {
        start()
        val f = OverlayController::class.java.getDeclaredField("bubbleView"); f.isAccessible = true
        val view = f.get(overlay()) as ViewGroup
        assertTrue(view.getChildAt(view.childCount - 1).performClick()); idle()
        assertFalse(ProductShellAccessibilityService.isOverlayActiveFlow.value)
        assertFalse(overlay().isBubbleAttached())
        assertFalse(KeepAliveService.isKeepAliveRunning)
        assertEquals(1, keepAliveStops)
        start(); command(ProductShellAccessibilityService.ACTION_STOP_OVERLAY)
        assertFalse(ProductShellAccessibilityService.isOverlayActiveFlow.value)
    }
    @Test fun `repeated starts never leave duplicate attached bubbles`() {
        start(); val old = overlay()
        val f = OverlayController::class.java.getDeclaredField("bubbleView"); f.isAccessible = true
        val first = f.get(old) as android.view.View
        start()
        assertSame(first, f.get(old))
        assertTrue(first.isAttachedToWindow)
        assertTrue(overlay().isBubbleAttached())
    }
    @Test fun `RUN STOP RUN STOP restarts and fully stops runtime without stale state`() {
        repeat(2) {
            start()
            assertTrue(ProductShellAccessibilityService.isOverlayActiveFlow.value)
            assertTrue(KeepAliveService.isKeepAliveRunning)
            assertTrue(overlay().isBubbleAttached())

            command(ProductShellAccessibilityService.ACTION_STOP_OVERLAY)
            assertFalse(ProductShellAccessibilityService.isOverlayActiveFlow.value)
            assertFalse(KeepAliveService.isKeepAliveRunning)
            assertFalse(overlay().isBubbleAttached())
        }
        assertEquals(2, keepAliveStarts)
        assertEquals(2, keepAliveStops)
        assertTrue(ProductShellAccessibilityService.isServiceRunning)
    }
    @Test fun `stop clears pending actions and duplicate keys`() {
        service.activeBlockedOrderFingerprint = "old-jeeny"
        service.lastPetraActionKey = "old-petra"
        service.pendingJeenyAction = ProductShellAccessibilityService.PendingJeenyAction(
            ProductShellAccessibilityService.JeenyActionType.ACCEPT,
            "old-jeeny",
            1L
        )
        service.pendingPetraAccept = ProductShellAccessibilityService.PendingPetraAccept("old", 1L)
        command(ProductShellAccessibilityService.ACTION_STOP_OVERLAY)
        assertNull(service.activeBlockedOrderFingerprint); assertNull(service.lastPetraActionKey)
        assertNull(service.pendingJeenyAction)
        assertNull(service.pendingPetraAccept)
    }
    @Test fun `stop invalidates scheduled Jeeny and Petra sound and navigation work`() {
        prefs.edit().putBoolean("sound_on_accept", true).commit()
        PostAcceptNavigationPrefs.write(context, true)
        idle()
        val scheduled = mutableListOf<Runnable>()
        service.postAcceptScheduler = { _, action -> scheduled += action }
        service.petraPostAcceptScheduler = { _, action -> scheduled += action }
        ProductShellAccessibilityService.isOverlayActiveFlow.value = true

        service.onJeenyAcceptConfirmed("jeeny", confirmedAtMs = 1_000L)
        service.onPetraAcceptConfirmed("petra", confirmedAtMs = 1_000L, dispatchedAtMs = 1_000L)
        assertEquals(4, scheduled.size)

        command(ProductShellAccessibilityService.ACTION_STOP_OVERLAY)
        scheduled.forEach(Runnable::run)

        assertEquals(0, service.soundPlayCount)
        assertEquals(0, service.directionsClickCount)
        assertEquals(0, service.petraSoundPlayCount)
        assertEquals(0, service.petraNavigationClickCount)
        assertFalse(ProductShellAccessibilityService.isOverlayActiveFlow.value)
    }
    @Test fun `stopped taxi events do not enter the acquisition path`() {
        command(ProductShellAccessibilityService.ACTION_STOP_OVERLAY)
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        event.packageName = TaxiTestIdentity.JEENY_TEST
        service.onAccessibilityEvent(event)
        assertNull(service.activeBlockedOrderFingerprint)
        assertFalse(ProductShellAccessibilityService.isOverlayActive)
    }
    @Test fun `Jeeny selection persists and propagates to running service`() {
        TaxiAppPrefs.write(context, TaxiApp.JEENY); idle()
        assertEquals(TaxiApp.JEENY, TaxiAppPrefs.read(context))
        assertEquals(ProviderMode.JEENY, service.currentSettings.providerMode)
    }
    @Test fun `Petra selection persists and propagates to running service`() {
        TaxiAppPrefs.write(context, TaxiApp.PETRA_RIDE); idle()
        assertEquals(TaxiApp.PETRA_RIDE, TaxiAppPrefs.read(context))
        assertEquals(ProviderMode.PETRA, service.currentSettings.providerMode)
    }
    @Test fun `Both selection persists and propagates to running service`() {
        TaxiAppPrefs.write(context, TaxiApp.ALL_SUPPORTED); idle()
        assertEquals(TaxiApp.ALL_SUPPORTED, TaxiAppPrefs.read(context))
        assertEquals(ProviderMode.ALL_SUPPORTED, service.currentSettings.providerMode)
    }
    @Test fun `sound changes propagate without service restart`() {
        prefs.edit().putBoolean("sound_on_accept", false).commit(); idle()
        assertFalse(service.currentSettings.soundOnAccept)
        prefs.edit().putBoolean("sound_on_accept", true).commit(); idle()
        assertTrue(service.currentSettings.soundOnAccept)
    }
    @Test fun `reject changes propagate without service restart`() {
        RejectSettings.setEnabled(context, true); idle()
        assertTrue(service.currentSettings.rejectNonMatching)
        RejectSettings.setEnabled(context, false); idle()
        assertFalse(service.currentSettings.rejectNonMatching)
    }
    @Test fun `map changes propagate without service restart`() {
        PostAcceptNavigationPrefs.write(context, true); idle()
        assertTrue(service.currentSettings.autoOpenMap)
        PostAcceptNavigationPrefs.write(context, false); idle()
        assertFalse(service.currentSettings.autoOpenMap)
    }
    @Test fun `price and comparison reach the integer matcher settings`() {
        prefs.edit().putFloat("price_condition", 3.25f).putBoolean("is_price_set", true)
            .putBoolean("is_price_enabled", true).putBoolean("is_price_greater", false).commit(); idle()
        assertEquals(325, service.currentSettings.priceCondition.thresholdMinorUnits)
        assertEquals(PriceComparison.LESS_OR_EQUAL, service.currentSettings.priceCondition.comparison)
        prefs.edit().putBoolean("is_price_enabled", false).commit(); idle()
        assertFalse(service.currentSettings.priceCondition.isEnabled)
    }
    @Test fun `ETA persists and propagates while service is connected`() {
        prefs.edit().putInt("time_condition", 8).putBoolean("is_time_set", true).commit(); idle()
        assertEquals(8, service.currentSettings.timeCondition.thresholdMinutes)
        prefs.edit().putBoolean("is_time_set", false).commit(); idle()
        assertNull(service.currentSettings.timeCondition.thresholdMinutes)
    }
    @Test fun `blocked locations add and deletion reach runtime and restore from storage`() {
        BlockedLocationPrefs.save(context, setOf("Airport", "المطار")); idle()
        assertEquals(setOf("Airport", "المطار"), service.currentSettings.blockedLocations)
        BlockedLocationPrefs.save(context, BlockedLocationPrefs.load(context) - "Airport"); idle()
        assertEquals(setOf("المطار"), BlockedLocationPrefs.load(context))
        assertEquals(setOf("المطار"), service.currentSettings.blockedLocations)
    }
    @Test fun `persistent settings restore after a service recreation without restoring active state`() {
        TaxiAppPrefs.write(context, TaxiApp.PETRA_RIDE)
        prefs.edit().putBoolean("sound_on_accept", false).putString("app_lang", "ar")
            .putInt("time_condition", 5).putBoolean("is_time_set", true).commit()
        service.onDestroy()
        service = Robolectric.buildService(ProductShellAccessibilityService::class.java).create().get()
        service.keepAliveStopper = {}
        assertEquals(ProviderMode.PETRA, service.currentSettings.providerMode)
        assertFalse(service.currentSettings.soundOnAccept)
        assertEquals(5, service.currentSettings.timeCondition.thresholdMinutes)
        assertEquals("ar", prefs.getString("app_lang", null))
        assertFalse(ProductShellAccessibilityService.isOverlayActiveFlow.value)
    }
}

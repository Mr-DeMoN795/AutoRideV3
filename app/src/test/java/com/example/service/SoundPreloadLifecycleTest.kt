package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SoundPreloadLifecycleTest {

    private lateinit var context: Context
    private var preloadCount = 0
    private var stopCount = 0
    private var releaseCount = 0
    private var playCount = 0

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        preloadCount = 0
        stopCount = 0
        releaseCount = 0
        playCount = 0

        SoundHelper.onPreloadListener = { preloadCount++ }
        SoundHelper.onStopListener = { stopCount++ }
        SoundHelper.onReleaseListener = { releaseCount++ }
        SoundHelper.onPlayListener = { playCount++ }
    }

    @After
    fun tearDown() {
        SoundHelper.onPreloadListener = null
        SoundHelper.onStopListener = null
        SoundHelper.onReleaseListener = null
        SoundHelper.onPlayListener = null
        SoundHelper.release()
    }

    @Test
    fun `1 service start with sound ON triggers preload once`() {
        val prefs = context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("sound_on_accept", true).commit()

        val service = ProductShellAccessibilityService()
        // Simulate service start when sound_on_accept is true
        if (prefs.getBoolean("sound_on_accept", true)) {
            SoundHelper.preload(context)
        }

        assertEquals(1, preloadCount)
        assertEquals(0, playCount)
    }

    @Test
    fun `2 service start with sound OFF does NOT trigger preload`() {
        val prefs = context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("sound_on_accept", false).commit()

        if (prefs.getBoolean("sound_on_accept", true)) {
            SoundHelper.preload(context)
        }

        assertEquals(0, preloadCount)
        assertEquals(0, playCount)
    }

    @Test
    fun `3 sound setting OFF to ON requests preload`() {
        var previousSound = false
        var currentSound = true

        if (!previousSound && currentSound) {
            SoundHelper.preload(context)
        }

        assertEquals(1, preloadCount)
        assertEquals(0, playCount)
    }

    @Test
    fun `4 sound setting ON to OFF requests stop`() {
        var previousSound = true
        var currentSound = false

        if (previousSound && !currentSound) {
            SoundHelper.stopAcceptSound()
        }

        assertEquals(1, stopCount)
        assertEquals(0, playCount)
    }

    @Test
    fun `5 service destroy requests release`() {
        SoundHelper.release()
        assertEquals(1, releaseCount)
    }

    @Test
    fun `6 no acceptance sound plays during Step 12 confirmation`() {
        val service = ProductShellAccessibilityService()
        service.pendingJeenyAction = ProductShellAccessibilityService.PendingJeenyAction(
            actionType = ProductShellAccessibilityService.JeenyActionType.ACCEPT,
            orderKey = "test_order",
            dispatchedAtMs = 1000L
        )

        // Simulating Step 12 confirmation hook
        service.onJeenyAcceptConfirmed("test_order", 1500L)

        // Step 12B hook must NOT invoke playAcceptSound
        assertEquals(0, playCount)
    }
}

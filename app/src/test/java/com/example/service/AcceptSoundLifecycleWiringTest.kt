package com.example.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class AcceptSoundLifecycleWiringTest {
    private val service =
        File("src/main/java/com/example/service/AutoClickerService.kt").readText()
    private val confirmation =
        File("src/main/java/com/example/service/AcceptConfirmationCoordinator.kt").readText()

    @Test
    fun `accept sound is scheduled only after confirmation`() {
        val gate = confirmation.indexOf("if (confirmation.confirmed)")
        assertTrue(gate >= 0)
        assertTrue(confirmation.indexOf("acceptSoundScheduler.schedule(") > gate)
        assertTrue(confirmation.indexOf("getBoolean(\"sound_on_accept\", true)") > gate)
    }

    @Test
    fun `scheduler still requires confirmed enabled sound and 2000 ms delay`() {
        val scheduler =
            File("src/main/java/com/example/service/AcceptSoundScheduler.kt").readText()
        assertTrue(scheduler.contains("const val ACCEPT_SOUND_DELAY_MS = 2_000L"))
        assertTrue(scheduler.contains("delay(ACCEPT_SOUND_DELAY_MS)"))
        assertTrue(scheduler.contains(
            "!confirmedAccept || !soundEnabled || eventId in seenEventIds"
        ))
    }

    @Test
    fun `live settings updates do not restart scanner and explicit stop cancels pending sound`() {
        assertFalse(service.contains("ACTION_RELOAD_CONFIG"))
        val observer = File("src/main/java/com/example/service/AutomationSettingsObserver.kt").readText()
        assertTrue(observer.contains("onSnapshotChanged(ScanConfigSnapshot.load(context))"))
        assertTrue(service.contains("onSnapshotChanged = { scanConfig = it }"))
        assertFalse(observer.contains("stopClicker("))

        val stop = service.substringAfter("private fun stopClicker(")
        assertTrue(stop.contains("cancelPendingSounds: Boolean = true"))
        assertTrue(stop.contains("acceptSoundScheduler.cancelAll()"))
    }

    @Test
    fun `cancelAll resets seen event ids`() = runTest {
        var plays = 0
        val scheduler = AcceptSoundScheduler(this) { plays++ }
        assertTrue(scheduler.schedule("ride-a", true, true))
        scheduler.cancelAll()
        assertEquals(0, plays)
        assertTrue(scheduler.schedule("ride-a", true, true))
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(1, plays)
    }

    @Test
    fun `sound dedupe history stays bounded across long sessions`() = runTest {
        val scheduler = AcceptSoundScheduler(this) { }
        repeat(80) { index ->
            assertTrue(scheduler.schedule("long-session-$index", true, true))
        }
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals(0, scheduler.pendingCount)
        assertTrue(scheduler.seenCount <= 64)
    }

    @Test
    fun `accept sound is preloaded and does not allocate MediaPlayer per order`() {
        val sound = File("src/main/java/com/example/service/SoundHelper.kt").readText()
        assertTrue(sound.contains("SoundPool.Builder()"))
        assertTrue(sound.contains("fun preload(context: Context)"))
        assertFalse(sound.contains("import android.media.MediaPlayer"))
        assertFalse(sound.contains("MediaPlayer.create"))
        assertTrue(service.contains("SoundHelper.preload(applicationContext)"))
        assertTrue(service.contains("SoundHelper.release()"))
    }

    @Test
    fun `confirmation and sound delays stay independent`() {
        assertFalse(confirmation.contains("ACCEPT_SOUND_DELAY_MS"))
        assertTrue(service.contains("private const val ACCEPT_CONFIRMATION_WINDOW_MS = 1_500L"))
        assertTrue(service.contains("confirmationWindowMs = ACCEPT_CONFIRMATION_WINDOW_MS"))
    }
}

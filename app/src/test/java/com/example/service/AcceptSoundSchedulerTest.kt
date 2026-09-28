package com.example.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AcceptSoundSchedulerTest {

    @Test
    fun `successful accept schedules once and becomes eligible at exactly two seconds`() = runTest {
        var plays = 0
        val scheduler = AcceptSoundScheduler(this) { plays++ }

        assertTrue(scheduler.schedule("ride-a", confirmedAccept = true, soundEnabled = true))
        runCurrent()
        assertEquals(0, plays)
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(0, plays)
        advanceTimeBy(999L)
        runCurrent()
        assertEquals(0, plays)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, plays)
        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals(1, plays)
    }

    @Test
    fun `reject failed hold-blocked and disabled-sound outcomes never schedule`() = runTest {
        var plays = 0
        val scheduler = AcceptSoundScheduler(this) { plays++ }

        assertFalse(scheduler.schedule("reject", confirmedAccept = false, soundEnabled = true))
        assertFalse(scheduler.schedule("failed", confirmedAccept = false, soundEnabled = true))
        assertFalse(scheduler.schedule("hold-blocked", confirmedAccept = false, soundEnabled = true))
        assertFalse(scheduler.schedule("disabled", confirmedAccept = true, soundEnabled = false))
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(0, plays)
    }

    @Test
    fun `duplicate callback for one accept event schedules one sound maximum`() = runTest {
        var plays = 0
        val scheduler = AcceptSoundScheduler(this) { plays++ }

        assertTrue(scheduler.schedule("ride-a", true, true))
        assertFalse(scheduler.schedule("ride-a", true, true))
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(1, plays)
    }

    @Test
    fun `two genuine accepts each retain their own delayed sound`() = runTest {
        var plays = 0
        val scheduler = AcceptSoundScheduler(this) { plays++ }

        assertTrue(scheduler.schedule("ride-a", true, true))
        advanceTimeBy(1_000L) // COMPLETE changes hold state only; scheduler is intentionally untouched.
        assertTrue(scheduler.schedule("ride-b", true, true))
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1, plays)
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2, plays)
    }

    @Test
    fun `complete before two seconds leaves confirmed accept eligible`() = runTest {
        var plays = 0
        val scheduler = AcceptSoundScheduler(this) { plays++ }

        scheduler.schedule("ride-a", true, true)
        advanceTimeBy(1_000L) // Simulated COMPLETE: no scheduler cancellation.
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1, plays)
    }

    @Test
    fun `service shutdown cancels every pending sound without leaks`() = runTest {
        var plays = 0
        val scheduler = AcceptSoundScheduler(this) { plays++ }

        scheduler.schedule("ride-a", true, true)
        scheduler.schedule("ride-b", true, true)
        scheduler.cancelAll()
        advanceTimeBy(20_000L)
        runCurrent()
        assertEquals(0, plays)
        assertEquals(0, scheduler.pendingCount)
    }

    @Test
    fun `event scanner and fallback report of same accepted order schedule once`() = runTest {
        var plays = 0
        val scheduler = AcceptSoundScheduler(this) { plays++ }

        assertTrue(scheduler.schedule("accepted-order-a", true, true))
        assertFalse(scheduler.schedule("accepted-order-a", true, true))
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals(1, plays)
    }

    @Test
    fun `Jeeny Petra and Petra TEST successful accepts each schedule one sound`() = runTest {
        var plays = 0
        val scheduler = AcceptSoundScheduler(this) { plays++ }

        assertTrue(scheduler.schedule("jeeny-order-a", true, true))
        assertTrue(scheduler.schedule("petra-order-b", true, true))
        assertTrue(scheduler.schedule("petra-test-order-c", true, true))
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals(3, plays)
    }

    @Test
    fun `cross-app HOLD blocked order schedules no second sound`() = runTest {
        var plays = 0
        val scheduler = AcceptSoundScheduler(this) { plays++ }

        assertTrue(scheduler.schedule("petra-winner", true, true))
        assertFalse(scheduler.schedule("jeeny-hold-blocked", false, true))
        advanceTimeBy(2_000L)
        runCurrent()

        assertEquals(1, plays)
    }
}

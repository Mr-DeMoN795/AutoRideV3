package com.example.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PostAcceptNavigationSchedulerTest {

    private fun request(
        accepted: Boolean = true,
        sourcePackage: String = "me.com.easytaxista",
        eventId: String = "order-1",
        selectedMode: TaxiApp = TaxiApp.JEENY,
        isDebug: Boolean = false
    ): PostAcceptNavigationRequest? = PostAcceptNavigationRequest.confirmed(
        accepted = accepted,
        sourcePackage = sourcePackage,
        acceptedEventId = eventId,
        selectedMode = selectedMode,
        actionContextVersion = 7L,
        isDebug = isDebug
    )

    @Test
    fun `confirmed Jeeny and Petra accepts create provider-specific requests`() {
        val jeeny = request()
        val petra = request(
            sourcePackage = TaxiAppPolicy.PETRA_RIDE_PACKAGE,
            selectedMode = TaxiApp.PETRA_RIDE
        )

        assertEquals(TaxiApp.JEENY, jeeny?.provider)
        assertEquals("me.com.easytaxista", jeeny?.sourcePackage)
        assertEquals(TaxiApp.PETRA_RIDE, petra?.provider)
        assertEquals(TaxiAppPolicy.PETRA_RIDE_PACKAGE, petra?.sourcePackage)
    }

    @Test
    fun `unconfirmed accept and unsupported package do not create requests`() {
        assertNull(request(accepted = false))
        assertNull(request(sourcePackage = "com.google.android.apps.maps"))
        assertNull(request(sourcePackage = "arbitrary.external.app"))
        assertNull(request(sourcePackage = TaxiAppPolicy.PETRA_RIDE_PACKAGE, selectedMode = TaxiApp.JEENY))
    }

    @Test
    fun `all supported request retains the actual accepted provider`() {
        assertEquals(TaxiApp.JEENY, request(selectedMode = TaxiApp.ALL_SUPPORTED)?.provider)
        assertEquals(
            TaxiApp.PETRA_RIDE,
            request(
                sourcePackage = TaxiAppPolicy.PETRA_RIDE_PACKAGE,
                selectedMode = TaxiApp.ALL_SUPPORTED
            )?.provider
        )
    }

    @Test
    fun `debug test packages remain debug only`() {
        assertNull(request(sourcePackage = TaxiAppPolicy.TEST_TAXI_PACKAGE, isDebug = false))
        assertEquals(
            TaxiApp.JEENY,
            request(sourcePackage = TaxiAppPolicy.TEST_TAXI_PACKAGE, isDebug = true)?.provider
        )
        assertNull(request(sourcePackage = TaxiAppPolicy.PETRA_TEST_PACKAGE, isDebug = false))
        assertEquals(
            TaxiApp.PETRA_RIDE,
            request(
                sourcePackage = TaxiAppPolicy.PETRA_TEST_PACKAGE,
                selectedMode = TaxiApp.PETRA_RIDE,
                isDebug = true
            )?.provider
        )
    }

    @Test
    fun `confirmed accept cannot attempt navigation at any required checkpoint before one second`() = runTest {
        val attempts = mutableListOf<PostAcceptNavigationRequest>()
        val scheduler = PostAcceptNavigationScheduler(this) {
            attempts += it
            PostAcceptNavigationAttemptResult.PENDING
        }

        assertTrue(scheduler.schedule(requireNotNull(request())))
        var previousCheckpoint = 0L
        for (checkpoint in listOf(0L, 100L, 500L, 750L, 900L, 999L)) {
            advanceTimeBy(checkpoint - previousCheckpoint)
            runCurrent()
            assertEquals("navigation attempted at ${checkpoint}ms", 0, attempts.size)
            previousCheckpoint = checkpoint
        }

        advanceTimeBy(POST_ACCEPT_NAV_DELAY_MS - previousCheckpoint)
        runCurrent()
        assertEquals(1, attempts.size)
        assertEquals(POST_ACCEPT_NAV_DELAY_MS, testScheduler.currentTime)
        assertTrue(scheduler.hasPending)
    }

    @Test
    fun `target already present clicks at one second`() = runTest {
        val clickTimes = mutableListOf<Long>()
        val completions = mutableListOf<PostAcceptNavigationCompletion>()
        val scheduler = PostAcceptNavigationScheduler(
            scope = this,
            onComplete = { _, result -> completions += result }
        ) {
            clickTimes += testScheduler.currentTime
            PostAcceptNavigationAttemptResult.CLICKED
        }
        assertTrue(scheduler.schedule(requireNotNull(request())))
        runCurrent()
        assertTrue(clickTimes.isEmpty())
        advanceTimeBy(POST_ACCEPT_NAV_DELAY_MS)
        runCurrent()
        assertEquals(listOf(POST_ACCEPT_NAV_DELAY_MS), clickTimes)
        assertEquals(listOf(PostAcceptNavigationCompletion.CLICKED), completions)
        assertFalse(scheduler.hasPending)
    }

    @Test
    fun `provider event before one second cannot bypass the delay`() = runTest {
        var available = false
        val attemptTimes = mutableListOf<Long>()
        val scheduler = PostAcceptNavigationScheduler(this) {
            attemptTimes += testScheduler.currentTime
            if (available) PostAcceptNavigationAttemptResult.CLICKED else PostAcceptNavigationAttemptResult.PENDING
        }
        scheduler.schedule(requireNotNull(request()))
        runCurrent()
        available = true
        advanceTimeBy(100L)
        assertFalse(scheduler.retryPending("me.com.easytaxista"))
        advanceTimeBy(POST_ACCEPT_NAV_DELAY_MS - 100L)
        runCurrent()
        assertEquals(listOf(POST_ACCEPT_NAV_DELAY_MS), attemptTimes)
        assertFalse(scheduler.hasPending)
    }

    @Test
    fun `provider events click after the delay when target appears`() = runTest {
        for (appearanceMs in listOf(2_500L, 3_500L)) {
            val startedAt = testScheduler.currentTime
            var available = false
            val clicks = mutableListOf<Long>()
            val scheduler = PostAcceptNavigationScheduler(this, timeoutMs = 5_000L) {
                if (available) {
                    clicks += testScheduler.currentTime - startedAt
                    PostAcceptNavigationAttemptResult.CLICKED
                } else PostAcceptNavigationAttemptResult.PENDING
            }
            scheduler.schedule(requireNotNull(request(eventId = "order-$appearanceMs")))
            advanceTimeBy(POST_ACCEPT_NAV_DELAY_MS)
            runCurrent()
            available = true
            advanceTimeBy(appearanceMs - POST_ACCEPT_NAV_DELAY_MS)
            assertTrue(scheduler.retryPending("me.com.easytaxista"))
            runCurrent()
            assertEquals(listOf(appearanceMs), clicks)
        }
    }

    @Test
    fun `duplicate request is ignored while pending and after completion`() = runTest {
        var attempts = 0
        var result = PostAcceptNavigationAttemptResult.PENDING
        val scheduler = PostAcceptNavigationScheduler(this) { attempts++; result }
        val request = requireNotNull(request())

        assertTrue(scheduler.schedule(request))
        assertFalse(scheduler.schedule(request))
        advanceTimeBy(POST_ACCEPT_NAV_DELAY_MS)
        runCurrent()
        result = PostAcceptNavigationAttemptResult.CLICKED
        assertTrue(scheduler.retryPending(request.sourcePackage))
        runCurrent()
        assertEquals(2, attempts)
        assertFalse(scheduler.schedule(request))
    }

    @Test
    fun `duplicate provider events during delay create no extra attempt or timer`() = runTest {
        var attempts = 0
        val scheduler = PostAcceptNavigationScheduler(this) {
            attempts++
            PostAcceptNavigationAttemptResult.PENDING
        }
        val request = requireNotNull(request())

        assertTrue(scheduler.schedule(request))
        repeat(5) {
            advanceTimeBy(150L)
            assertFalse(scheduler.retryPending(request.sourcePackage))
            runCurrent()
        }
        assertEquals(0, attempts)

        advanceTimeBy(POST_ACCEPT_NAV_DELAY_MS - testScheduler.currentTime)
        runCurrent()
        assertEquals(1, attempts)
        assertTrue(scheduler.hasPending)
    }

    @Test
    fun `explicit cancellation before one second prevents the navigation attempt`() = runTest {
        var attempts = 0
        val scheduler = PostAcceptNavigationScheduler(this) {
            attempts++
            PostAcceptNavigationAttemptResult.PENDING
        }

        assertTrue(scheduler.schedule(requireNotNull(request())))
        advanceTimeBy(500L)
        runCurrent()
        scheduler.cancelPending()
        advanceTimeBy(POST_ACCEPT_NAV_TIMEOUT_MS - 500L)
        runCurrent()

        assertEquals(0, attempts)
        assertFalse(scheduler.hasPending)
    }

    @Test
    fun `one confirmed action attempts navigation at most once`() = runTest {
        val actions = mutableListOf<String>()
        var available = false
        val scheduler = PostAcceptNavigationScheduler(this) {
            if (available) {
                actions += it.actionId
                PostAcceptNavigationAttemptResult.CLICKED
            } else PostAcceptNavigationAttemptResult.PENDING
        }
        val request = requireNotNull(request())

        scheduler.schedule(request)
        advanceTimeBy(POST_ACCEPT_NAV_DELAY_MS)
        runCurrent()
        available = true
        repeat(3) { scheduler.retryPending(request.sourcePackage); runCurrent() }
        advanceTimeBy(POST_ACCEPT_NAV_TIMEOUT_MS * 2)
        runCurrent()

        assertEquals(listOf(request.actionId), actions)
    }

    @Test
    fun `wrong package event cannot trigger a retry`() = runTest {
        var attempts = 0
        val scheduler = PostAcceptNavigationScheduler(this) {
            attempts++
            PostAcceptNavigationAttemptResult.PENDING
        }
        scheduler.schedule(requireNotNull(request()))
        advanceTimeBy(POST_ACCEPT_NAV_DELAY_MS)
        runCurrent()
        assertFalse(scheduler.retryPending("com.google.android.apps.maps"))
        runCurrent()
        assertEquals(1, attempts)
    }

    @Test
    fun `deadline completes a pending lifecycle without an arbitrary click`() = runTest {
        var attempts = 0
        val completions = mutableListOf<PostAcceptNavigationCompletion>()
        val scheduler = PostAcceptNavigationScheduler(
            scope = this,
            timeoutMs = POST_ACCEPT_NAV_TIMEOUT_MS,
            onComplete = { _, result -> completions += result }
        ) {
            attempts++
            PostAcceptNavigationAttemptResult.PENDING
        }
        scheduler.schedule(requireNotNull(request()))
        runCurrent()
        advanceTimeBy(POST_ACCEPT_NAV_TIMEOUT_MS)
        runCurrent()
        assertEquals(1, attempts)
        assertEquals(listOf(PostAcceptNavigationCompletion.TIMED_OUT), completions)
        assertFalse(scheduler.hasPending)
    }

    @Test
    fun `deadline cancels an in flight attempt so it cannot click later`() = runTest {
        val release = CompletableDeferred<Unit>()
        var lateClicks = 0
        val scheduler = PostAcceptNavigationScheduler(this, timeoutMs = 5_000L) {
            release.await()
            lateClicks++
            PostAcceptNavigationAttemptResult.CLICKED
        }
        scheduler.schedule(requireNotNull(request()))
        advanceTimeBy(5_000L)
        runCurrent()
        release.complete(Unit)
        runCurrent()
        assertEquals(0, lateClicks)
        assertFalse(scheduler.hasPending)
    }
}

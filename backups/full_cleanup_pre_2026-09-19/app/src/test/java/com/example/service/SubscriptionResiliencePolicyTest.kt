package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM tests for [SubscriptionResiliencePolicy] — the running-session
 * entitlement resolver introduced for temporary-offline reliability.
 *
 * Contract (product requirement "CASE B"):
 *   - A session that already started with a verified ACTIVE subscription must
 *     survive temporary internet loss (listener error, cache-only snapshot,
 *     pending writes, DNS/server blips, Wi-Fi drop). It must NOT be stopped
 *     merely because Firestore is momentarily unreachable.
 *   - Transient signals are UNVERIFIED/LOADING. Authoritative signals are
 *     ACTIVE, EXPIRED and INACTIVE (server read succeeded and answered).
 *   - The last-known authoritative expiry is authoritative against the anchored
 *     clock: reaching it while offline stops protected automation.
 *   - No last-authoritative proof => fail closed (UNVERIFIED) => stop.
 *
 * Cold start is NOT covered here; it remains server-verified in
 * DeviceManager.performStartupVerification (see StartupStateResolutionTest).
 */
class SubscriptionResiliencePolicyTest {

    private val now = 1_800_000_000_000L
    private val future = now + 31L * 24 * 60 * 60 * 1000
    private val past = now - 1L

    private fun active(expiryMs: Long = future) =
        SubscriptionState.active(expiryMs, SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT)

    private fun lastAuthoritativeUnverified() = SubscriptionState.unverified()

    // ──────────────────────────────────────────────────────────────────────
    // Requirement 4 — running + verified ACTIVE + network loss => no stop
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `running verified active stays running when internet disappears`() {
        val current = SubscriptionState.unverified() // transient, network lost
        val last = active(future)                    // last authoritative ACTIVE
        val resolved = SubscriptionResiliencePolicy.resolveForRunningSession(current, last, now)
        assertEquals(SubscriptionStatus.ACTIVE, resolved.status)
        assertTrue(SubscriptionResiliencePolicy.canKeepRunning(current, last, now))
    }

    // ──────────────────────────────────────────────────────────────────────
    // Requirement 5 — running + verified ACTIVE + Firestore listener error
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `firestore listener error keeps runtime active when prior verdict was active`() {
        val current = SubscriptionState.unverified() // snapshot error
        val last = active(future)
        assertTrue(SubscriptionResiliencePolicy.canKeepRunning(current, last, now))
        assertEquals(SubscriptionStatus.ACTIVE,
            SubscriptionResiliencePolicy.resolveForRunningSession(current, last, now).status)
    }

    // ──────────────────────────────────────────────────────────────────────
    // Requirement 6 — running + verified ACTIVE + cache-only snapshot
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `cache only snapshot keeps runtime active when prior verdict was active`() {
        val current = SubscriptionState.unverified() // metadata.isFromCache == true
        val last = active(future)
        assertTrue(SubscriptionResiliencePolicy.canKeepRunning(current, last, now))
    }

    // ──────────────────────────────────────────────────────────────────────
    // Requirement 7 — running + verified ACTIVE + pending-writes snapshot
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `pending writes snapshot keeps runtime active when prior verdict was active`() {
        val current = SubscriptionState.unverified() // metadata.hasPendingWrites == true
        val last = active(future)
        assertTrue(SubscriptionResiliencePolicy.canKeepRunning(current, last, now))
    }

    // ──────────────────────────────────────────────────────────────────────
    // Requirements 8/9/10 — no stop means desiredRunning, bubble and the
    // foreground service are untouched (no ACTION_STOP_OVERLAY is sent).
    // The policy's "keep running" answer is the decision feeding that wiring.
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `no stop signal for any transient state while last authoritative is active`() {
        for (transient in listOf(SubscriptionState.unverified(), SubscriptionState.loading())) {
            val keep = SubscriptionResiliencePolicy.canKeepRunning(transient, active(future), now)
            assertTrue("transient=${transient.status} must not stop the session", keep)
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    // Requirement 11 — known subscription expiry reached while offline stops
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `known expiry reached while offline stops protected automation`() {
        val current = SubscriptionState.unverified() // still offline
        val last = active(past)                      // known expiry already passed
        val resolved = SubscriptionResiliencePolicy.resolveForRunningSession(current, last, now)
        assertEquals(SubscriptionStatus.EXPIRED, resolved.status)
        assertFalse(SubscriptionResiliencePolicy.canKeepRunning(current, last, now))
    }

    @Test
    fun `offline session stops the moment anchored clock crosses known expiry`() {
        val expiry = now + 60_000L
        val last = active(expiry)
        // Just before the deadline: still running.
        val before = SubscriptionResiliencePolicy.resolveForRunningSession(
            SubscriptionState.unverified(), last, expiry - 1L)
        assertEquals(SubscriptionStatus.ACTIVE, before.status)
        // At/after the deadline: stopped, with no further network needed.
        val atDeadline = SubscriptionResiliencePolicy.resolveForRunningSession(
            SubscriptionState.unverified(), last, expiry)
        assertEquals(SubscriptionStatus.EXPIRED, atDeadline.status)
        val after = SubscriptionResiliencePolicy.resolveForRunningSession(
            SubscriptionState.unverified(), last, expiry + 1_000L)
        assertEquals(SubscriptionStatus.EXPIRED, after.status)
    }

    // ──────────────────────────────────────────────────────────────────────
    // Requirement 12 — authoritative EXPIRED after reconnect stops
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `authoritative expired after reconnect stops`() {
        val current = SubscriptionState.expired(past, SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT)
        val last = active(future)
        assertEquals(SubscriptionStatus.EXPIRED,
            SubscriptionResiliencePolicy.resolveForRunningSession(current, last, now).status)
        assertFalse(SubscriptionResiliencePolicy.canKeepRunning(current, last, now))
    }

    // ──────────────────────────────────────────────────────────────────────
    // Requirement 13 — authoritative INACTIVE after reconnect stops
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `authoritative inactive after reconnect stops`() {
        val current = SubscriptionState.inactive()
        val last = active(future)
        assertEquals(SubscriptionStatus.INACTIVE,
            SubscriptionResiliencePolicy.resolveForRunningSession(current, last, now).status)
        assertFalse(SubscriptionResiliencePolicy.canKeepRunning(current, last, now))
    }

    @Test
    fun `inactive persisted as last authoritative also stops a transient session`() {
        val current = SubscriptionState.unverified()
        val last = SubscriptionState.inactive()
        assertFalse(SubscriptionResiliencePolicy.canKeepRunning(current, last, now))
    }

    // ──────────────────────────────────────────────────────────────────────
    // Requirement 14 — authoritative ACTIVE after reconnect continues
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `authoritative active after reconnect continues`() {
        val current = active(future)
        assertTrue(SubscriptionResiliencePolicy.canKeepRunning(current, current, now))
    }

    @Test
    fun `authoritative active anchor overrides stale unverified from cache`() {
        val current = active(future)
        val last = SubscriptionState.expired(past, SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT)
        // Server says ACTIVE (renewal) -> newer truth wins over older stale verdict.
        assertTrue(SubscriptionResiliencePolicy.canKeepRunning(current, last, now))
    }

    // ──────────────────────────────────────────────────────────────────────
    // Online silent expiry: listener sees no server change, but the anchored
    // clock passes the last known authoritative expiry -> must stop.
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `stale authoritative active past its known deadline stops`() {
        val staleActive = active(past)
        assertFalse(SubscriptionResiliencePolicy.canKeepRunning(staleActive, staleActive, now))
        assertEquals(SubscriptionStatus.EXPIRED,
            SubscriptionResiliencePolicy.resolveForRunningSession(staleActive, staleActive, now).status)
    }

    @Test
    fun `stale authoritative active still running before its deadline`() {
        val stillActive = active(future)
        assertTrue(SubscriptionResiliencePolicy.canKeepRunning(stillActive, stillActive, now))
    }

    // ──────────────────────────────────────────────────────────────────────
    // Fail closed — never weakens the gate for unverified runs
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `transient signal with no last authoritative proof fails closed`() {
        val current = SubscriptionState.unverified()
        val noAnchor = SubscriptionState.unverified()
        assertFalse(SubscriptionResiliencePolicy.canKeepRunning(current, noAnchor, now))
        assertEquals(SubscriptionStatus.UNVERIFIED,
            SubscriptionResiliencePolicy.resolveForRunningSession(current, noAnchor, now).status)
    }

    @Test
    fun `loading with no last authoritative proof fails closed`() {
        val current = SubscriptionState.loading()
        val noAnchor = SubscriptionState.unverified()
        assertFalse(SubscriptionResiliencePolicy.canKeepRunning(current, noAnchor, now))
    }

    @Test
    fun `expired last authoritative keeps failing closed even if transient now`() {
        val last = SubscriptionState.expired(past, SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT)
        assertFalse(SubscriptionResiliencePolicy.canKeepRunning(
            SubscriptionState.unverified(), last, now))
        assertFalse(SubscriptionResiliencePolicy.canKeepRunning(
            SubscriptionState.loading(), last, now))
    }

    // ──────────────────────────────────────────────────────────────────────
    // The resolver must never be used as a COLD-START entrance. Cold start is
    // gated by DeviceManager.performStartupVerification (server-only) which is
    // untouched; this is proven by StartupStateResolutionTest and the wiring
    // contract tests. Here we only pin that a cold/open decision cannot derive
    // ACTIVE from zero authoritative input through this policy.
    // ──────────────────────────────────────────────────────────────────────

    @Test
    fun `cold start cannot derive active from resolve for running session`() {
        // A brand-new process has no last-authoritative ACTIVE on record.
        val current = SubscriptionState.unverified()
        val noAnchor = SubscriptionState.unverified()
        val resolved = SubscriptionResiliencePolicy.resolveForRunningSession(current, noAnchor, now)
        assertTrue(resolved.status != SubscriptionStatus.ACTIVE)
    }
}
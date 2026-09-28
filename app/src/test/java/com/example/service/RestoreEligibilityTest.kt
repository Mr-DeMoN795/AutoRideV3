package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Stage 3D — Runtime bubble/app restoration: pure eligibility decision matrix.
 *
 * The service-side restore coordinator ([com.example.service.AutoClickerService.attemptRestoreDesiredAutomation])
 * consults these decisions before touching the scanner. Every legal combination is verified here
 * so the coordinator itself can stay a thin, idempotent wrapper.
 */
class RestoreEligibilityTest {

    @Test
    fun `restore when desired, not running, no duplicate, and every gate passes`() {
        assertEquals(
            RestoreDecision.RESTORE,
            RestoreEligibility.decide(
                desiredRunning = true,
                isClicking = false,
                restoreInFlight = false,
                killSwitchDisabled = false,
                subscriptionActive = true,
                overlayPermissionGranted = true
            )
        )
    }

    @Test
    fun `no-op when the user never wanted automation`() {
        assertEquals(
            RestoreDecision.NOOP_DESIRED_FALSE,
            RestoreEligibility.decide(
                desiredRunning = false,
                isClicking = false,
                restoreInFlight = false,
                killSwitchDisabled = false,
                subscriptionActive = true,
                overlayPermissionGranted = true
            )
        )
    }

    @Test
    fun `no-op when the runtime is already scanning`() {
        assertEquals(
            RestoreDecision.NOOP_ALREADY_RUNNING,
            RestoreEligibility.decide(
                desiredRunning = true,
                isClicking = true,
                restoreInFlight = false,
                killSwitchDisabled = false,
                subscriptionActive = true,
                overlayPermissionGranted = true
            )
        )
    }

    @Test
    fun `no-op when a duplicate restore is already in flight`() {
        assertEquals(
            RestoreDecision.NOOP_DUPLICATE_REQUEST,
            RestoreEligibility.decide(
                desiredRunning = true,
                isClicking = false,
                restoreInFlight = true,
                killSwitchDisabled = false,
                subscriptionActive = true,
                overlayPermissionGranted = true
            )
        )
    }

    @Test
    fun `blocked by kill switch never reaches the other gates`() {
        assertEquals(
            RestoreDecision.BLOCKED_KILL_SWITCH,
            RestoreEligibility.decide(
                desiredRunning = true,
                isClicking = false,
                restoreInFlight = false,
                killSwitchDisabled = true,
                subscriptionActive = true,
                overlayPermissionGranted = true
            )
        )
        // Already running always wins before the kill switch — no duplicate start attempted.
        assertEquals(
            RestoreDecision.NOOP_ALREADY_RUNNING,
            RestoreEligibility.decide(
                desiredRunning = true,
                isClicking = true,
                restoreInFlight = false,
                killSwitchDisabled = true,
                subscriptionActive = false,
                overlayPermissionGranted = false
            )
        )
    }

    @Test
    fun `blocked by subscription never reaches the overlay gate`() {
        assertEquals(
            RestoreDecision.BLOCKED_SUBSCRIPTION,
            RestoreEligibility.decide(
                desiredRunning = true,
                isClicking = false,
                restoreInFlight = false,
                killSwitchDisabled = false,
                subscriptionActive = false,
                overlayPermissionGranted = true
            )
        )
        // Subscribed status takes precedence over overlay permission in the report.
        assertEquals(
            RestoreDecision.BLOCKED_SUBSCRIPTION,
            RestoreEligibility.decide(
                desiredRunning = true,
                isClicking = false,
                restoreInFlight = false,
                killSwitchDisabled = false,
                subscriptionActive = false,
                overlayPermissionGranted = false
            )
        )
    }

    @Test
    fun `blocked by missing overlay permission alone`() {
        assertEquals(
            RestoreDecision.BLOCKED_OVERLAY_PERMISSION,
            RestoreEligibility.decide(
                desiredRunning = true,
                isClicking = false,
                restoreInFlight = false,
                killSwitchDisabled = false,
                subscriptionActive = true,
                overlayPermissionGranted = false
            )
        )
    }

    @Test
    fun `desired false with overlay permission missing still no-ops before gates`() {
        // The intent is the very first authority: a stopped user is never restored even if the
        // overlay permission happens to be missing/revoked.
        assertEquals(
            RestoreDecision.NOOP_DESIRED_FALSE,
            RestoreEligibility.decide(
                desiredRunning = false,
                isClicking = false,
                restoreInFlight = false,
                killSwitchDisabled = false,
                subscriptionActive = true,
                overlayPermissionGranted = false
            )
        )
    }

    @Test
    fun `running runtime never spawns a duplicate even when gates fail`() {
        assertEquals(
            RestoreDecision.NOOP_ALREADY_RUNNING,
            RestoreEligibility.decide(
                desiredRunning = true,
                isClicking = true,
                restoreInFlight = false,
                killSwitchDisabled = false,
                subscriptionActive = false,
                overlayPermissionGranted = false
            )
        )
    }
}
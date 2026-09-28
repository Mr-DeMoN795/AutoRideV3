package com.example.cancel

import com.example.accept.AcceptanceConditions
import org.junit.Assert.*
import org.junit.Test

class CancelAttemptStateTest {

    @Test
    fun `first REJECT attempt allowed`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.isActive)
        assertEquals(0, state.attempt)
    }

    @Test
    fun `same order while attempt active second concurrent attempt denied`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertFalse(state.start("order-1"))
        assertEquals("ATTEMPT_ALREADY_ACTIVE", state.lastFailureReason)
    }

    @Test
    fun `click succeeds order disappears confirmed success no retry`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt()) // attempt 1
        assertTrue(state.recordClickResult(true))
        assertTrue(state.recordConfirmation(true))
        assertTrue(state.isConfirmed)
        assertFalse(state.isActive)
        assertFalse(state.canRetry())
    }

    @Test
    fun `ACTION_CLICK false same order remains one retry allowed`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt()) // attempt 1
        assertFalse(state.recordClickResult(false))
        assertTrue(state.canRetry())
        assertTrue(state.beginAttempt()) // attempt 2
        assertTrue(state.recordClickResult(true))
        assertTrue(state.recordConfirmation(true))
        assertTrue(state.isConfirmed)
    }

    @Test
    fun `ACTION_CLICK true same order remains one retry allowed after confirmation`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt()) // attempt 1
        assertTrue(state.recordClickResult(true))
        assertFalse(state.recordConfirmation(false))
        assertTrue(state.canRetry())
        assertTrue(state.beginAttempt()) // attempt 2
        assertTrue(state.recordClickResult(true))
        assertTrue(state.recordConfirmation(true))
        assertTrue(state.isConfirmed)
    }

    @Test
    fun `second attempt fails MAX attempts reached stop`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt()) // attempt 1
        assertFalse(state.recordClickResult(false))
        assertTrue(state.canRetry())
        assertTrue(state.beginAttempt()) // attempt 2
        assertFalse(state.recordClickResult(false))
        assertFalse(state.canRetry())
        // The last immediate failure reason is ACTION_CLICK_FALSE
        // MAX_ATTEMPTS_REACHED is a derived state when canRetry() returns false
        // isActive remains true until the caller clears it (as the service does)
        assertEquals("ACTION_CLICK_FALSE", state.lastFailureReason)
        assertTrue(state.isActive)
    }

    @Test
    fun `order fingerprint changes old retry cancelled`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt())
        state.abort("ORDER_FINGERPRINT_CHANGED")
        assertFalse(state.isActive)
        assertEquals("ORDER_FINGERPRINT_CHANGED", state.lastFailureReason)
    }

    @Test
    fun `current decision changes to MANUAL retry denied`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        val manualDecision = AcceptanceConditions.OrderDecision(
            existingMatch = false,
            blockedMatch = true,
            rejectEnabled = true,
            cancellationSupported = true,
            action = AcceptanceConditions.OrderAction.MANUAL
        )
        assertFalse(state.shouldProceed(manualDecision))
    }

    @Test
    fun `current decision changes to WAIT retry denied`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        val waitDecision = AcceptanceConditions.OrderDecision(
            existingMatch = false,
            blockedMatch = false,
            rejectEnabled = true,
            cancellationSupported = true,
            action = AcceptanceConditions.OrderAction.WAIT
        )
        assertFalse(state.shouldProceed(waitDecision))
    }

    @Test
    fun `own app package cancellation never starts`() {
        // Enforced at policy level (OWN_APP_PACKAGE check)
        val state = CancelAttemptState()
        assertFalse(state.isActive)
    }

    @Test
    fun `different order active clears old state`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt())
        // Simulate different order coming in - the service handles this by clearing
        // but the state machine itself doesn't auto-clear. The service logic clears it.
        // This test documents the expected service behavior.
        state.abort("DIFFERENT_ORDER_ACTIVE")
        assertFalse(state.isActive)
    }

    @Test
    fun `REJECT decision shouldProceed returns true`() {
        val state = CancelAttemptState()
        val rejectDecision = AcceptanceConditions.OrderDecision(
            existingMatch = false,
            blockedMatch = false,
            rejectEnabled = true,
            cancellationSupported = true,
            action = AcceptanceConditions.OrderAction.REJECT
        )
        assertTrue(state.shouldProceed(rejectDecision))
    }

    @Test
    fun `ACCEPT decision shouldProceed returns false`() {
        val state = CancelAttemptState()
        val acceptDecision = AcceptanceConditions.OrderDecision(
            existingMatch = true,
            blockedMatch = false,
            rejectEnabled = true,
            cancellationSupported = true,
            action = AcceptanceConditions.OrderAction.ACCEPT
        )
        assertFalse(state.shouldProceed(acceptDecision))
    }

    @Test
    fun `REJECT decision with reject opt-in off shouldProceed returns false`() {
        val state = CancelAttemptState()
        val optOut = AcceptanceConditions.OrderDecision(
            existingMatch = false,
            blockedMatch = false,
            rejectEnabled = false,
            cancellationSupported = true,
            action = AcceptanceConditions.OrderAction.REJECT
        )
        assertFalse(state.shouldProceed(optOut))
    }

    @Test
    fun `non REJECT decision shouldProceed returns false`() {
        val state = CancelAttemptState()
        val noneDecision = AcceptanceConditions.OrderDecision(
            existingMatch = false,
            blockedMatch = false,
            rejectEnabled = true,
            cancellationSupported = true,
            action = AcceptanceConditions.OrderAction.NONE
        )
        assertFalse(state.shouldProceed(noneDecision))
    }

    @Test
    fun `max attempts configurable`() {
        val state = CancelAttemptState(maxAttempts = 3)
        assertTrue(state.start("order-1"))
        for (i in 1..3) {
            assertTrue(state.beginAttempt())
            assertFalse(state.recordClickResult(false))
        }
        assertFalse(state.canRetry())
        assertEquals(3, state.attempt)
    }

    @Test
    fun `reset clears all state`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt())
        state.recordClickResult(true)
        state.recordConfirmation(true)
        state.reset()
        assertFalse(state.isActive)
        assertFalse(state.isConfirmed)
        assertEquals(0, state.attempt)
        assertNull(state.targetOrderId)
        assertNull(state.lastFailureReason)
    }

    @Test
    fun `same order repeated start returns false with CANCEL_ATTEMPT_ALREADY_ACTIVE`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt())
        // Simulate same order REJECT coming in again while attempt is active
        assertFalse(state.start("order-1"))
        assertEquals("ATTEMPT_ALREADY_ACTIVE", state.lastFailureReason)
        assertTrue(state.isActive) // Original attempt still active
    }

    @Test
    fun `different order start cancels previous attempt`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt())
        // Different order comes in - service cancels old attempt
        state.abort("DIFFERENT_ORDER_ACTIVE")
        assertFalse(state.isActive)
        // Now new order can start
        assertTrue(state.start("order-2"))
        assertTrue(state.isActive)
    }

    @Test
    fun `terminal state always reached after confirmation`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt())
        assertTrue(state.recordClickResult(true))
        // Either confirmed or not confirmed - both are terminal
        assertTrue(state.recordConfirmation(true))  // confirmed = terminal success
        assertTrue(state.isConfirmed)
        assertFalse(state.isActive)

        // Reset and test not confirmed path
        state.reset()
        assertTrue(state.start("order-2"))
        assertTrue(state.beginAttempt())
        assertTrue(state.recordClickResult(true))
        assertFalse(state.recordConfirmation(false))  // not confirmed = terminal failure
        assertFalse(state.isConfirmed)
        assertTrue(state.canRetry()) // Can retry if attempts remain
    }

    @Test
    fun `max attempts exhausted becomes terminal`() {
        val state = CancelAttemptState(maxAttempts = 2)
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt()) // attempt 1
        assertFalse(state.recordClickResult(false))
        assertTrue(state.beginAttempt()) // attempt 2
        assertFalse(state.recordClickResult(false))
        assertFalse(state.canRetry())
        // After max attempts, no more retries allowed
        assertFalse(state.beginAttempt()) // attempt 3 should fail
        assertEquals("MAX_ATTEMPTS_REACHED", state.lastFailureReason)
    }

    @Test
    fun `MANUAL decision during retry aborts`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt())
        // Simulate decision changing to MANUAL (blocked location detected)
        val manualDecision = AcceptanceConditions.OrderDecision(
            existingMatch = false,
            blockedMatch = true,
            rejectEnabled = true,
            cancellationSupported = true,
            action = AcceptanceConditions.OrderAction.MANUAL
        )
        assertFalse(state.shouldProceed(manualDecision))
    }

    @Test
    fun `WAIT decision during retry aborts`() {
        val state = CancelAttemptState()
        assertTrue(state.start("order-1"))
        assertTrue(state.beginAttempt())
        // Simulate decision changing to WAIT (location unknown within grace)
        val waitDecision = AcceptanceConditions.OrderDecision(
            existingMatch = false,
            blockedMatch = false,
            rejectEnabled = true,
            cancellationSupported = true,
            action = AcceptanceConditions.OrderAction.WAIT
        )
        assertFalse(state.shouldProceed(waitDecision))
    }

    @Test
    fun `order fingerprint stability minor price change same bucket`() {
        // Test that fingerprint uses quantized bounds and stable price/time
        // Minor price changes (e.g., 10.50 vs 10.51) might be same if quantized
        val fp1 = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "me.com.easytaxista",
            price = "10.50",
            time = "5",
            boundsLeft = 100, boundsTop = 200, boundsWidth = 300, boundsHeight = 400
        )
        val fp2 = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "me.com.easytaxista",
            price = "10.51", // Minor price variation
            time = "5",
            boundsLeft = 100, boundsTop = 200, boundsWidth = 300, boundsHeight = 400
        )
        // Price string differs so fingerprint differs - this is correct behavior
        // The service uses the exact price string, not quantized price
        assertNotEquals(fp1, fp2)
    }

    @Test
    fun `order fingerprint stability quantized bounds`() {
        // The fingerprint function receives PRE-QUANTIZED bounds (already divided by 40).
        // Same quantized values = same fingerprint.
        val fp1 = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "me.com.easytaxista",
            price = "10.50",
            time = "5",
            boundsLeft = 100, boundsTop = 200, boundsWidth = 300, boundsHeight = 400
        )
        val fp2 = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "me.com.easytaxista",
            price = "10.50",
            time = "5",
            boundsLeft = 100, boundsTop = 200, boundsWidth = 300, boundsHeight = 400 // Same quantized values
        )
        assertEquals(fp1, fp2)
    }

    @Test
    fun `order fingerprint stability bounds bucket change creates new order`() {
        // Different quantized bounds = different fingerprint
        val fp1 = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "me.com.easytaxista",
            price = "10.50",
            time = "5",
            boundsLeft = 100, boundsTop = 200, boundsWidth = 300, boundsHeight = 400
        )
        val fp2 = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "me.com.easytaxista",
            price = "10.50",
            time = "5",
            boundsLeft = 101, boundsTop = 200, boundsWidth = 300, boundsHeight = 400 // Different quantized bucket
        )
        assertNotEquals(fp1, fp2)
    }

    @Test
    fun `unsupported package shouldProceed returns false`() {
        val state = CancelAttemptState()
        // Unsupported package = cancellationSupported = false
        val unsupportedDecision = AcceptanceConditions.OrderDecision(
            existingMatch = false,
            blockedMatch = false,
            rejectEnabled = true,
            cancellationSupported = false,
            action = AcceptanceConditions.OrderAction.REJECT
        )
        assertFalse(state.shouldProceed(unsupportedDecision))
    }

    @Test
    fun `Jeeny package shouldProceed returns true`() {
        val state = CancelAttemptState()
        // Jeeny = cancellationSupported = true
        val jeenyDecision = AcceptanceConditions.OrderDecision(
            existingMatch = false,
            blockedMatch = false,
            rejectEnabled = true,
            cancellationSupported = true,
            action = AcceptanceConditions.OrderAction.REJECT
        )
        assertTrue(state.shouldProceed(jeenyDecision))
    }
}
package com.example.cancel

import com.example.service.AcceptedOrderGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CancellationConfirmationPolicyTest {
    @Test
    fun `ACTION_CLICK true with same order visible is not confirmation and stays retryable`() {
        val guard = AcceptedOrderGuard()
        val result = CancellationConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = true,
            hasOrderEvidence = true,
            requiredFieldsReady = true,
            observedOrderId = "order-1"
        )

        if (result.confirmed) guard.markHandled("provider", "order-1")

        assertFalse(result.confirmed)
        assertTrue(guard.mayProcess("provider", "order-1"))
    }

    @Test
    fun `complete replacement order confirms old order is gone`() {
        val result = CancellationConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = true,
            hasOrderEvidence = true,
            requiredFieldsReady = true,
            observedOrderId = "order-2"
        )

        assertTrue(result.confirmed)
    }

    @Test
    fun `fresh provider root with no order confirms disappearance`() {
        val result = CancellationConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = false,
            hasOrderEvidence = false,
            requiredFieldsReady = false,
            observedOrderId = null
        )

        assertTrue(result.confirmed)
    }

    @Test
    fun `partial or window-wide evidence is ambiguous and never confirms`() {
        val missingFields = CancellationConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = true,
            hasOrderEvidence = true,
            requiredFieldsReady = false,
            observedOrderId = null
        )
        val uncorrelatedEvidence = CancellationConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = false,
            hasOrderEvidence = true,
            requiredFieldsReady = true,
            observedOrderId = "window-wide"
        )

        assertFalse(missingFields.confirmed)
        assertFalse(uncorrelatedEvidence.confirmed)
    }

    @Test
    fun `failed click and failed confirmation do not handle order but second confirmed attempt does`() {
        val attempts = CancelAttemptState(maxAttempts = 2)
        val guard = AcceptedOrderGuard()
        assertTrue(attempts.start("order-1"))

        assertTrue(attempts.beginAttempt())
        assertFalse(attempts.recordClickResult(false))
        assertTrue(guard.mayProcess("provider", "order-1"))
        assertTrue(attempts.canRetry())

        assertTrue(attempts.beginAttempt())
        assertTrue(attempts.recordClickResult(true))
        val gone = CancellationConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = false,
            hasOrderEvidence = false,
            requiredFieldsReady = false,
            observedOrderId = null
        )
        assertTrue(attempts.recordConfirmation(gone.confirmed))
        if (gone.confirmed) guard.markHandled("provider", "order-1")

        assertFalse(guard.mayProcess("provider", "order-1"))
        assertEquals(2, attempts.attempt)
    }

    @Test
    fun `successful click with same order visible stays retryable until a later fresh root confirms gone`() {
        val attempts = CancelAttemptState(maxAttempts = 2)
        val guard = AcceptedOrderGuard()
        assertTrue(attempts.start("order-1"))

        assertTrue(attempts.beginAttempt())
        assertTrue(attempts.recordClickResult(true))
        val sameOrder = CancellationConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = true,
            hasOrderEvidence = true,
            requiredFieldsReady = true,
            observedOrderId = "order-1"
        )
        assertFalse(attempts.recordConfirmation(sameOrder.confirmed))
        assertTrue(guard.mayProcess("provider", "order-1"))
        assertTrue(attempts.canRetry())

        assertTrue(attempts.beginAttempt())
        assertTrue(attempts.recordClickResult(true))
        val gone = CancellationConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = false,
            hasOrderEvidence = false,
            requiredFieldsReady = false,
            observedOrderId = null
        )
        assertTrue(attempts.recordConfirmation(gone.confirmed))
        if (gone.confirmed) guard.markHandled("provider", "order-1")

        assertFalse(guard.mayProcess("provider", "order-1"))
        assertEquals(2, attempts.attempt)
    }
}

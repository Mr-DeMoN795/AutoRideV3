package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure contract for [AcceptanceConfirmationPolicy] — the accept-side mirror of
 * [com.example.cancel.CancellationConfirmationPolicy]. Decides whether a post-click fresh
 * provider-root observation proves the previously-clicked accept really took effect.
 *
 * The mismatch under test: finishAcceptAction currently treats "click successfully dispatched"
 * as ACCEPT_CONFIRMED and immediately marks the order handled + plays the sound, even when the
 * very same order remains visible (so the next scan is suppressed and no sound is actually earned).
 */
class AcceptanceConfirmationPolicyTest {
    @Test
    fun `same order still visible after accept click is not confirmation and stays retryable`() {
        val guard = AcceptedOrderGuard()
        val result = AcceptanceConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = true,
            hasOrderEvidence = true,
            requiredFieldsReady = true,
            observedOrderId = "order-1"
        )

        if (result.confirmed) guard.markAccepted("provider", "order-1")

        assertFalse(result.confirmed)
        assertTrue(guard.mayProcess("provider", "order-1"))
    }

    @Test
    fun `complete replacement order after the click confirms the old order is gone`() {
        val result = AcceptanceConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = true,
            hasOrderEvidence = true,
            requiredFieldsReady = true,
            observedOrderId = "order-2"
        )

        assertTrue(result.confirmed)
    }

    @Test
    fun `provider screen with no order confirms the accept took`() {
        val result = AcceptanceConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = false,
            hasOrderEvidence = false,
            requiredFieldsReady = false,
            observedOrderId = null
        )

        assertTrue(result.confirmed)
    }

    @Test
    fun `partial or uncorrelated post-click evidence is ambiguous and never confirms`() {
        val missingFields = AcceptanceConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = true,
            hasOrderEvidence = true,
            requiredFieldsReady = false,
            observedOrderId = null
        )
        val uncorrelatedEvidence = AcceptanceConfirmationPolicy.classify(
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
    fun `only a gate-confirmed accept marks the order handled`() {
        val guard = AcceptedOrderGuard()
        val stillVisible = AcceptanceConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = true,
            hasOrderEvidence = true,
            requiredFieldsReady = true,
            observedOrderId = "order-1"
        )
        if (stillVisible.confirmed) guard.markAccepted("me.com.easytaxista", "order-1")
        assertTrue(guard.mayProcess("me.com.easytaxista", "order-1"))

        val gone = AcceptanceConfirmationPolicy.classify(
            expectedOrderId = "order-1",
            hasActionTarget = false,
            hasOrderEvidence = false,
            requiredFieldsReady = false,
            observedOrderId = null
        )
        if (gone.confirmed) guard.markAccepted("me.com.easytaxista", "order-1")
        assertFalse(guard.mayProcess("me.com.easytaxista", "order-1"))
    }
}
package com.example.service

/**
 * Pure interpretation of a fresh provider-root observation after an accept click.
 *
 * Mirrors [com.example.cancel.CancellationConfirmationPolicy] semantics: a successful click is a
 * real accept ONLY when the order is gone (CONFIRMED_GONE) or has been replaced by a different
 * order (CONFIRMED_REPLACED). The same offer still visible (SAME_ORDER_VISIBLE) or any partial /
 * uncorrelated evidence (AMBIGUOUS) must never be treated as confirmed, never mark the order
 * handled, and never play the acceptance sound.
 */
object AcceptanceConfirmationPolicy {
    enum class Result(val confirmed: Boolean) {
        CONFIRMED_GONE(true),
        CONFIRMED_REPLACED(true),
        SAME_ORDER_VISIBLE(false),
        AMBIGUOUS(false)
    }

    fun classify(
        expectedOrderId: String,
        hasActionTarget: Boolean,
        hasOrderEvidence: Boolean,
        requiredFieldsReady: Boolean,
        observedOrderId: String?
    ): Result = when {
        !hasActionTarget && !hasOrderEvidence -> Result.CONFIRMED_GONE
        !hasActionTarget || !hasOrderEvidence || !requiredFieldsReady || observedOrderId == null ->
            Result.AMBIGUOUS
        observedOrderId == expectedOrderId -> Result.SAME_ORDER_VISIBLE
        else -> Result.CONFIRMED_REPLACED
    }
}
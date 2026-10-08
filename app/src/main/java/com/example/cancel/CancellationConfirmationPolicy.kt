package com.example.cancel

/** Pure interpretation of a fresh provider-root observation after a reject click. */
object CancellationConfirmationPolicy {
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

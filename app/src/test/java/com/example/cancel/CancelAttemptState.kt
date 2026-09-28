package com.example.cancel

import com.example.accept.AcceptanceConditions

// Pure, testable state machine for a single cancellation attempt.
// Contains no Android dependencies — only plain Kotlin types and the OrderDecision from
// AcceptanceConditions. This allows exhaustive unit testing of the retry/confirmation logic
// without any AccessibilityService or node handling.
class CancelAttemptState(
    private val maxAttempts: Int = 2,
    private val retryDelayMs: Long = 250L,
    private val confirmationWindowMs: Long = 300L
) {

    // Current attempt number (1-based). 0 = not started.
    var attempt = 0
        private set

    // The order fingerprint this attempt is targeting.
    var targetOrderId: String? = null
        private set

    // Whether an attempt is currently active.
    var isActive: Boolean = false
        private set

    // Whether the attempt succeeded (order confirmed gone).
    var isConfirmed: Boolean = false
        private set

    // Last failure reason for diagnostics.
    var lastFailureReason: String? = null
        private set

    // Start a new cancellation attempt for the given order.
    // Returns true if attempt was started, false if another attempt is already active for a different order.
    fun start(orderId: String): Boolean {
        if (isActive && targetOrderId != orderId) {
            lastFailureReason = "CONCURRENT_ATTEMPT_DIFFERENT_ORDER"
            return false
        }
        if (isActive && targetOrderId == orderId) {
            lastFailureReason = "ATTEMPT_ALREADY_ACTIVE"
            return false
        }
        targetOrderId = orderId
        attempt = 0
        isActive = true
        isConfirmed = false
        lastFailureReason = null
        return true
    }

    // Record that an attempt is beginning (called before each try).
    // Returns false if max attempts reached.
    fun beginAttempt(): Boolean {
        if (!isActive) {
            lastFailureReason = "NOT_ACTIVE"
            return false
        }
        attempt++
        if (attempt > maxAttempts) {
            lastFailureReason = "MAX_ATTEMPTS_REACHED"
            isActive = false
            return false
        }
        return true
    }

    // Record the result of a click action.
    // clicked: whether ACTION_CLICK returned true.
    // Returns true if we should proceed to confirmation, false if we should retry/abort.
    fun recordClickResult(clicked: Boolean): Boolean {
        if (!clicked) {
            lastFailureReason = "ACTION_CLICK_FALSE"
            return false
        }
        lastFailureReason = null
        return true
    }

    // Record the result of the confirmation check.
    // confirmed: whether the target order is confirmed gone.
    // Returns true if attempt succeeded, false if we should retry/abort.
    fun recordConfirmation(confirmed: Boolean): Boolean {
        if (confirmed) {
            isConfirmed = true
            isActive = false
            lastFailureReason = null
            return true
        } else {
            lastFailureReason = "ORDER_NOT_CONFIRMED"
            return false
        }
    }

    // Check if a retry is allowed (attempts remaining and still active).
    fun canRetry(): Boolean = isActive && attempt < maxAttempts

    // Abort the attempt (e.g., order fingerprint changed, decision changed to MANUAL/WAIT).
    fun abort(reason: String) {
        isActive = false
        lastFailureReason = reason
    }

    // Reset state completely.
    fun reset() {
        attempt = 0
        targetOrderId = null
        isActive = false
        isConfirmed = false
        lastFailureReason = null
    }

    // Pure decision: given the current OrderDecision, should we proceed with cancellation?
    // This is the EXECUTION gate for a REJECT business decision: strict user opt-in (rejectEnabled)
    // AND cancellation support for the provider. The business decision itself is always REJECT for a
    // non-matching order; this models whether the scanner is allowed to act on it. It also keeps the
    // MANUAL/WAIT location-safety protection intact.
    fun shouldProceed(decision: AcceptanceConditions.OrderDecision): Boolean {
        if (!decision.rejectEnabled) return false
        if (!decision.cancellationSupported) return false
        return when (decision.action) {
            AcceptanceConditions.OrderAction.REJECT -> true
            AcceptanceConditions.OrderAction.MANUAL,
            AcceptanceConditions.OrderAction.WAIT -> false
            else -> false
        }
    }

    companion object {
        // Default constants matching the service implementation.
        const val DEFAULT_MAX_ATTEMPTS = 2
        const val DEFAULT_RETRY_DELAY_MS = 250L
        const val DEFAULT_CONFIRMATION_WINDOW_MS = 300L
    }
}
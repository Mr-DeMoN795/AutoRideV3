package com.example.bubble

// State model for the floating bubble watchdog. It tracks the service's INTENT (is a bubble
// expected right now?) against the last observed attachment state, and decides whether the bubble
// needs to be re-created. It is event/state-driven — it never runs its own loop; the owner
// (AutoClickerService) feeds it observations from a low-frequency watchdog coroutine.
//
// The watchdog can NEVER repair an intentionally removed bubble: once suppressFor(reason) is called
// (automation stopped, logout, remote kill switch, subscription expiry, permission revoked, user
// closed the overlay), `isExpected` stays false and no MISSING observation can ever produce a
// RECREATE decision. A later expectBubble() (user runs the app again) clears the suppression.
class BubbleStateMonitor(
    private val maxMissingObservations: Int = 2
) {

    enum class HideReason {
        NONE,
        MANUAL,
        LOGOUT,
        KILL_SWITCH,
        SUBSCRIPTION_EXPIRED,
        PERMISSION_REVOKED,
        SERVICE_STOPPED
    }

    enum class WatchdogDecision { NO_ACTION, RECREATE }

    enum class ExpectedOverlay { NONE, NORMAL, HOLD }

    private var expected = false
    private var hideReason = HideReason.NONE
    private var missingObservations = 0

    var expectedOverlay: ExpectedOverlay = ExpectedOverlay.NONE
        private set

    val isExpected: Boolean get() = expected
    val currentHideReason: HideReason get() = hideReason

    // The service intends the bubble to be visible (overlay started). Clears any prior suppression
    // and resets the consecutive-missing counter.
    fun expectBubble() {
        expected = true
        expectedOverlay = ExpectedOverlay.NORMAL
        hideReason = HideReason.NONE
        missingObservations = 0
    }

    fun expectHold() {
        expected = true
        expectedOverlay = ExpectedOverlay.HOLD
        hideReason = HideReason.NONE
        missingObservations = 0
    }

    // The bubble was intentionally removed; it must never be re-created by the watchdog.
    fun suppressFor(reason: HideReason) {
        expected = false
        expectedOverlay = ExpectedOverlay.NONE
        hideReason = reason
        missingObservations = 0
    }

    // Feeds the actual attachment state observed by the low-frequency watchdog. Returns RECREATE
    // only when a bubble is still expected AND it has been observed missing for the configured
    // number of consecutive watchdog cycles (small grace absorbs a transient incomplete frame).
    fun reportObserved(attached: Boolean): WatchdogDecision {
        if (!expected) return WatchdogDecision.NO_ACTION
        if (attached) {
            missingObservations = 0
            return WatchdogDecision.NO_ACTION
        }
        missingObservations += 1
        if (missingObservations >= maxMissingObservations) {
            missingObservations = 0
            return WatchdogDecision.RECREATE
        }
        return WatchdogDecision.NO_ACTION
    }

    fun reportBubbleObserved(attached: Boolean): WatchdogDecision =
        if (expectedOverlay == ExpectedOverlay.NORMAL) reportObserved(attached)
        else WatchdogDecision.NO_ACTION

    fun reportHoldObserved(attached: Boolean): WatchdogDecision =
        if (expectedOverlay == ExpectedOverlay.HOLD) reportObserved(attached)
        else WatchdogDecision.NO_ACTION
}

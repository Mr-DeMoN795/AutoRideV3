package com.example.service

/**
 * Pure decision helper for Stage 3D automation restoration.
 *
 * Decides whether the service should attempt to restore the floating bubble + scanner after a
 * service/process recreation, given the persisted USER INTENT (`desiredRunning`) and the current
 * service-side eligibility gates. Kept free of Android dependencies so it is unit-testable without
 * Robolectric, and used as the single source of truth by AutoClickerService's
 * `attemptRestoreDesiredAutomation()` coordinator.
 *
 * Rules (defined in docs/audits/STAGE3D_RUNTIME_BUBBLE_AUDIT.md sections 23-24):
 *  - no auto-restore unless the user explicitly wanted automation running (desiredRunning == true)
 *  - no auto-restore while the scanner is already running (isClicking == true)
 *  - no duplicate concurrent restore attempts (restoreInFlight)
 *  - restore is blocked when the kill switch is active, the subscription is not verified active,
 *    or the overlay permission (Settings.canDrawOverlays) is missing — the scanner must stay stopped
 */
enum class RestoreDecision {
    RESTORE,
    NOOP_DESIRED_FALSE,
    NOOP_ALREADY_RUNNING,
    NOOP_DUPLICATE_REQUEST,
    BLOCKED_KILL_SWITCH,
    BLOCKED_SUBSCRIPTION,
    BLOCKED_OVERLAY_PERMISSION
}

object RestoreEligibility {

    /**
     * Returns the restore decision for the given inputs.
     *
     * @param desiredRunning          persisted user RUN intent (AutomationRunStatePrefs)
     * @param isClicking              runtime scanner state (false == automation is not running)
     * @param restoreInFlight         true while a previous restore attempt is still active
     * @param killSwitchDisabled      true when the app is remotely/locally disabled
     * @param subscriptionActive      true only when subscription status is ACTIVE
     * @param overlayPermissionGranted true when Settings.canDrawOverlays(context) is true
     */
    fun decide(
        desiredRunning: Boolean,
        isClicking: Boolean,
        restoreInFlight: Boolean,
        killSwitchDisabled: Boolean,
        subscriptionActive: Boolean,
        overlayPermissionGranted: Boolean
    ): RestoreDecision = when {
        !desiredRunning -> RestoreDecision.NOOP_DESIRED_FALSE
        isClicking -> RestoreDecision.NOOP_ALREADY_RUNNING
        restoreInFlight -> RestoreDecision.NOOP_DUPLICATE_REQUEST
        killSwitchDisabled -> RestoreDecision.BLOCKED_KILL_SWITCH
        !subscriptionActive -> RestoreDecision.BLOCKED_SUBSCRIPTION
        !overlayPermissionGranted -> RestoreDecision.BLOCKED_OVERLAY_PERMISSION
        else -> RestoreDecision.RESTORE
    }
}

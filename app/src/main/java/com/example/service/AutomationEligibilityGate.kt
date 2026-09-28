package com.example.service

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import com.example.RemoteKillSwitch

/**
 * Outer entitlement/permission gate for the Accessibility service shell.
 *
 * The rebuilt scanner engine never imports Firebase, account, subscription, or kill-switch code.
 * Those checks are resolved here before automation starts/restores, leaving the order hot path
 * dependent only on the immutable ScanConfigSnapshot supplied by the service.
 */
object AutomationEligibilityGate {

    fun canStartFromVerifiedRuntime(
        context: Context,
        prefs: SharedPreferences
    ): Boolean =
        !RemoteKillSwitch.isAppDisabled(context) &&
            SubscriptionUiPolicy.canUseProtectedAutomation(
                SubscriptionRuntimeState.current(
                    FirebaseManager.currentFirestoreUid(),
                    DeviceManager.getEffectiveNow(prefs)
                )
            )

    fun canEnterRunningState(
        context: Context,
        prefs: SharedPreferences
    ): Boolean =
        AutomationRunStatePrefs.isDesiredRunning(context) &&
            !RemoteKillSwitch.isAppDisabled(context) &&
            SubscriptionUiPolicy.canUseProtectedAutomation(
                SubscriptionStateStore.load(
                    prefs,
                    FirebaseManager.currentFirestoreUid(),
                    DeviceManager.getEffectiveNow(prefs)
                )
            ) &&
            Settings.canDrawOverlays(context)

    fun restoreDecision(
        context: Context,
        prefs: SharedPreferences,
        desiredRunning: Boolean,
        isClicking: Boolean,
        restoreInFlight: Boolean
    ): RestoreDecision =
        RestoreEligibility.decide(
            desiredRunning = desiredRunning,
            isClicking = isClicking,
            restoreInFlight = restoreInFlight,
            killSwitchDisabled = RemoteKillSwitch.isAppDisabled(context),
            subscriptionActive = SubscriptionUiPolicy.canUseProtectedAutomation(
                SubscriptionStateStore.load(
                    prefs,
                    FirebaseManager.currentFirestoreUid(),
                    DeviceManager.getEffectiveNow(prefs)
                )
            ),
            overlayPermissionGranted = Settings.canDrawOverlays(context)
        )
}

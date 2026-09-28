package com.example.service

import android.content.Context
import android.os.SystemClock
import com.example.BuildConfig
import com.example.util.Diagnostics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class AcceptConfirmationCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
    private val rootResolver: AccessibilityRootResolver,
    private val taxiActionSafety: TaxiActionSafety,
    private val acceptedOrderGuard: AcceptedOrderGuard,
    private val acceptLatencyTracker: AcceptLatencyTracker,
    private val acceptSoundScheduler: AcceptSoundScheduler,
    private val postAcceptNavigationScheduler: PostAcceptNavigationScheduler,
    private val navigationLatencyTracker: NavigationLatencyTracker,
    private val scanConfig: () -> ScanConfigSnapshot,
    private val automationActive: () -> Boolean,
    private val actionContextVersion: () -> Long,
    private val enterActiveOrderPause: (TaxiApp) -> Unit,
    private val confirmationWindowMs: Long,
    private val observationIntervalMs: Long,
    private val stableRequired: Int,
    private val maxAttempts: Int
) {
    private var confirmationFingerprint: String? = null
    private var confirmationAttempts = 0
    private var soundEventCounter = 0L

    fun finish(
        clicked: Boolean,
        sourcePackage: String,
        acceptedEventId: String,
        fallbackPrice: String? = null,
        fallbackTime: String? = null,
        traceHandle: OrderDiagnosticBridge.OrderTraceHandle? = null
    ) {
        val selectedMode = TaxiAppPrefs.read(context)
        val activeTrace = traceHandle ?: OrderDiagnosticBridge.beginOrder(
            providerToken = "JEENY_OR_PETRA",
            actionToken = "ACCEPT",
            fingerprintFlags = setOfNotNull("clicked".takeIf { clicked })
        )

        if (!clicked || !taxiActionSafety.isBusy) {
            OrderDiagnosticBridge.stage(
                activeTrace,
                OrderDiagnosticBridge.STAGE_ACTION_CLICK,
                OrderDiagnosticBridge.StageResult.FAIL,
                setOfNotNull(
                    "NOT_DISPATCHED".takeIf { !clicked },
                    "NO_ACTION_LOCK".takeIf { !taxiActionSafety.isBusy }
                )
            )
            taxiActionSafety.finishAccept(clicked, sourcePackage, selectedMode)
            OrderDiagnosticBridge.finish(
                activeTrace,
                OrderDiagnosticBridge.OrderFinal.ACCEPT_UNCONFIRMED
            )
            return
        }

        OrderDiagnosticBridge.stage(
            activeTrace,
            OrderDiagnosticBridge.STAGE_ACTION_CLICK,
            OrderDiagnosticBridge.StageResult.OK,
            setOfNotNull("clicked".takeIf { clicked })
        )
        val expectedContextVersion = actionContextVersion()

        scope.launch(Dispatchers.Main) {
            try {
                val deadlineNanos =
                    SystemClock.elapsedRealtimeNanos() + confirmationWindowMs * 1_000_000L
                var lastObservation = "SAME_ORDER_VISIBLE"
                var stableConfirmations = 0

                while (true) {
                    if (!automationActive() || actionContextVersion() != expectedContextVersion) {
                        stageUnconfirmed(activeTrace, "CONTEXT_STALE", false)
                        Diagnostics.logPostAcceptNav(
                            "ACCEPT_UNCONFIRMED provider_package=$sourcePackage result=CONTEXT_STALE"
                        )
                        return@launch
                    }

                    val confirmRoot = rootResolver.findPackageRoot(sourcePackage)
                    if (confirmRoot == null) {
                        lastObservation = "NO_ROOT"
                        stableConfirmations = 0
                    } else {
                        val confirmation = try {
                            AcceptConfirmationClassifier.classify(
                                confirmRoot,
                                sourcePackage,
                                acceptedEventId,
                                fallbackPrice,
                                fallbackTime,
                                scanConfig()
                            )
                        } catch (cancellation: CancellationException) {
                            throw cancellation
                        } catch (_: Exception) {
                            OrderDiagnosticBridge.finish(
                                activeTrace,
                                OrderDiagnosticBridge.OrderFinal.EXCEPTION
                            )
                            Diagnostics.logPostAcceptNav(
                                "ACCEPT_CONFIRM_ERROR provider_package=$sourcePackage"
                            )
                            return@launch
                        }

                        if (confirmation.confirmed) {
                            if (confirmation == AcceptanceConfirmationPolicy.Result.CONFIRMED_GONE &&
                                stableConfirmations < stableRequired - 1
                            ) {
                                lastObservation = "CONFIRMED_GONE"
                                stableConfirmations++
                            } else {
                                stableConfirmations = 0
                                try {
                                    resetAttempts()
                                    OrderDiagnosticBridge.stage(
                                        activeTrace,
                                        OrderDiagnosticBridge.STAGE_CONFIRMATION,
                                        OrderDiagnosticBridge.StageResult.OK
                                    )
                                    OrderDiagnosticBridge.finish(
                                        activeTrace,
                                        OrderDiagnosticBridge.OrderFinal.ACCEPT_CONFIRMED
                                    )
                                    Diagnostics.logPostAcceptNav(
                                        "ACCEPT_CONFIRMED provider_package=$sourcePackage"
                                    )
                                    if (TaxiAppPolicy.sourceTaxiForPackage(sourcePackage) == TaxiApp.JEENY) {
                                        acceptLatencyTracker.completeAccepted(acceptedEventId)?.let {
                                            Diagnostics.logAcceptLatency(it.toLogLine())
                                        }
                                    }
                                    acceptedOrderGuard.markAccepted(sourcePackage, acceptedEventId)
                                    soundEventCounter += 1L
                                    acceptSoundScheduler.schedule(
                                        eventId = "accept-$soundEventCounter",
                                        confirmedAccept = true,
                                        soundEnabled = context.getSharedPreferences(
                                            ScanConfigSnapshot.PREFS_NAME,
                                            Context.MODE_PRIVATE
                                        ).getBoolean("sound_on_accept", true)
                                    )

                                    when (
                                        PostAcceptNavigationPolicy.route(
                                            acceptConfirmed = true,
                                            navigationEnabled = PostAcceptNavigationPrefs.isEnabled(context),
                                            selectedMode = selectedMode
                                        )
                                    ) {
                                        PostAcceptNavigationRoute.SKIP -> {
                                            Diagnostics.logPostAcceptNav(
                                                "NAVIGATION_SKIPPED reason=SETTING_DISABLED mode=$selectedMode"
                                            )
                                            return@launch
                                        }
                                        PostAcceptNavigationRoute.SKIP_AND_PAUSE -> {
                                            Diagnostics.logPostAcceptNav(
                                                "NAVIGATION_SKIPPED reason=SETTING_DISABLED mode=$selectedMode"
                                            )
                                            TaxiAppPolicy.sourceTaxiForPackage(sourcePackage)?.let {
                                                enterActiveOrderPause(it)
                                                Diagnostics.logPostAcceptNav(
                                                    "ALL_SUPPORTED_PAUSE_ENTERED provider=$it navigation=DISABLED"
                                                )
                                            }
                                            return@launch
                                        }
                                        PostAcceptNavigationRoute.SCHEDULE -> Unit
                                    }

                                    val request = PostAcceptNavigationRequest.confirmed(
                                        accepted = true,
                                        sourcePackage = sourcePackage,
                                        acceptedEventId = acceptedEventId,
                                        selectedMode = selectedMode,
                                        actionContextVersion = actionContextVersion(),
                                        isDebug = BuildConfig.DEBUG
                                    )
                                    if (request == null) {
                                        Diagnostics.logPostAcceptNav(
                                            "REQUEST_REJECTED provider_package=$sourcePackage"
                                        )
                                        if (selectedMode == TaxiApp.ALL_SUPPORTED) {
                                            TaxiAppPolicy.sourceTaxiForPackage(sourcePackage)
                                                ?.let(enterActiveOrderPause)
                                        }
                                    } else {
                                        if (request.provider == TaxiApp.JEENY) {
                                            navigationLatencyTracker.arm(
                                                request.actionId,
                                                SystemClock.elapsedRealtimeNanos()
                                            )
                                        }
                                        if (postAcceptNavigationScheduler.schedule(request)) {
                                            Diagnostics.logPostAcceptNav(
                                                "ARMED_WITH_DELAY provider=${request.provider} " +
                                                    "package=${request.sourcePackage} delay_ms=$POST_ACCEPT_NAV_DELAY_MS"
                                            )
                                            Diagnostics.logPostAcceptNav(
                                                "DEADLINE_STARTED provider=${request.provider} " +
                                                    "timeout_ms=$POST_ACCEPT_NAV_TIMEOUT_MS"
                                            )
                                        } else {
                                            navigationLatencyTracker.clear(request.actionId)
                                            Diagnostics.logPostAcceptNav(
                                                "DUPLICATE_IGNORED provider=${request.provider}"
                                            )
                                            if (selectedMode == TaxiApp.ALL_SUPPORTED) {
                                                enterActiveOrderPause(request.provider)
                                            }
                                        }
                                    }
                                    return@launch
                                } catch (cancellation: CancellationException) {
                                    throw cancellation
                                } catch (_: Exception) {
                                    OrderDiagnosticBridge.finish(
                                        activeTrace,
                                        OrderDiagnosticBridge.OrderFinal.EXCEPTION
                                    )
                                    Diagnostics.logPostAcceptNav(
                                        "ACCEPT_CONFIRM_SIDE_EFFECT_ERROR provider_package=$sourcePackage"
                                    )
                                    return@launch
                                }
                            }
                        } else {
                            stableConfirmations = 0
                            lastObservation = when (confirmation) {
                                AcceptanceConfirmationPolicy.Result.CONFIRMED_GONE -> lastObservation
                                AcceptanceConfirmationPolicy.Result.CONFIRMED_REPLACED -> lastObservation
                                AcceptanceConfirmationPolicy.Result.SAME_ORDER_VISIBLE -> "SAME_ORDER_VISIBLE"
                                AcceptanceConfirmationPolicy.Result.AMBIGUOUS -> "AMBIGUOUS"
                            }
                        }
                    }

                    if (SystemClock.elapsedRealtimeNanos() >= deadlineNanos && stableConfirmations == 0) {
                        break
                    }
                    delay(if (stableConfirmations > 0) 50L else observationIntervalMs)
                }

                val exhausted = recordAttempt(acceptedEventId)
                stageUnconfirmed(activeTrace, lastObservation, exhausted)
                Diagnostics.logPostAcceptNav(
                    "ACCEPT_UNCONFIRMED provider_package=$sourcePackage result=$lastObservation" +
                        if (exhausted) " attempts=$maxAttempts" else ""
                )
                if (exhausted) {
                    Diagnostics.logPostAcceptNav(
                        "ACCEPT_ATTEMPTS_EXHAUSTED provider_package=$sourcePackage attempts=$maxAttempts"
                    )
                }
            } finally {
                taxiActionSafety.finishAccept(clicked, sourcePackage, selectedMode)
            }
        }
    }

    @Synchronized
    fun resetAttempts() {
        confirmationFingerprint = null
        confirmationAttempts = 0
    }

    @Synchronized
    private fun recordAttempt(acceptedEventId: String): Boolean {
        if (confirmationFingerprint == acceptedEventId) {
            confirmationAttempts++
        } else {
            confirmationFingerprint = acceptedEventId
            confirmationAttempts = 1
        }
        return confirmationAttempts >= maxAttempts
    }

    private fun stageUnconfirmed(
        trace: OrderDiagnosticBridge.OrderTraceHandle,
        observation: String,
        attemptLimit: Boolean
    ) {
        OrderDiagnosticBridge.stage(
            trace,
            OrderDiagnosticBridge.STAGE_CONFIRMATION,
            if (attemptLimit) {
                OrderDiagnosticBridge.StageResult.ATTEMPT_LIMIT
            } else {
                OrderDiagnosticBridge.StageResult.NOT_CONFIRMED
            },
            setOfNotNull(observation, "ATTEMPT_LIMIT".takeIf { attemptLimit })
        )
        OrderDiagnosticBridge.finish(
            trace,
            OrderDiagnosticBridge.OrderFinal.ACCEPT_UNCONFIRMED
        )
    }
}

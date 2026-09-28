package com.example.service

import android.content.Context
import com.example.util.Diagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/**
 * Owns the entire post-Accept navigation lifecycle outside the AccessibilityService shell.
 *
 * The service only forwards provider events and explicit cancellation reasons. This controller
 * owns target acquisition, scheduling, lifecycle completion, ALL_SUPPORTED pause handoff and
 * navigation-latency cleanup.
 */
class PostAcceptFlowController(
    context: Context,
    scope: CoroutineScope,
    rootResolver: AccessibilityRootResolver,
    private val navigationLatencyTracker: NavigationLatencyTracker,
    private val automationActive: () -> Boolean,
    private val actionContextVersion: () -> Long,
    private val selectedMode: () -> TaxiApp,
    private val enterActiveOrderPause: (TaxiApp) -> Unit,
    gestureClick: (Int, Int, Long, (Boolean) -> Unit) -> Boolean
) {
    private val executor = PostAcceptNavigationExecutor(
        context = context,
        rootResolver = rootResolver,
        navigationLatencyTracker = navigationLatencyTracker,
        automationActive = automationActive,
        actionContextVersion = actionContextVersion,
        gestureClick = gestureClick
    )

    val scheduler = PostAcceptNavigationScheduler(
        scope = scope,
        onComplete = ::finishLifecycle,
        onAttempt = executor::attempt
    )

    fun onProviderEvent(packageName: String?): Boolean {
        if (!scheduler.hasPending || scheduler.pendingSourcePackage != packageName) return false
        scheduler.retryPending(packageName)
        return true
    }

    fun cancelPending(reason: String): PostAcceptNavigationRequest? {
        if (!scheduler.hasPending) return null

        val cancelled = scheduler.cancelPending()
        navigationLatencyTracker.clear()
        Diagnostics.logPostAcceptNav("PENDING_CANCELLED reason=$reason")

        if (cancelled?.selectedMode == TaxiApp.ALL_SUPPORTED &&
            automationActive() &&
            reason != "EXPLICIT_USER_STOP" &&
            reason != "CLICKER_STOPPED" &&
            reason != "SERVICE_DESTROYED"
        ) {
            enterActiveOrderPause(cancelled.provider)
            Diagnostics.logPostAcceptNav(
                "ALL_SUPPORTED_PAUSE_ENTERED provider=${cancelled.provider} navigation=$reason"
            )
        }
        return cancelled
    }

    private suspend fun finishLifecycle(
        request: PostAcceptNavigationRequest,
        completion: PostAcceptNavigationCompletion
    ) {
        Diagnostics.logPostAcceptNav(
            "LIFECYCLE_COMPLETE provider=${request.provider} result=$completion"
        )
        navigationLatencyTracker.clear(request.actionId)

        if (coroutineContext.isActive &&
            automationActive() &&
            selectedMode() == request.selectedMode &&
            request.selectedMode == TaxiApp.ALL_SUPPORTED
        ) {
            enterActiveOrderPause(request.provider)
            Diagnostics.logPostAcceptNav(
                "ALL_SUPPORTED_PAUSE_ENTERED provider=${request.provider}"
            )
        }
    }
}

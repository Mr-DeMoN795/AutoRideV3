package com.example.service

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.example.util.Diagnostics
import kotlinx.coroutines.CancellationException

const val POST_ACCEPT_NAV_GESTURE_DURATION_MS = 5L

class PostAcceptNavigationExecutor(
    private val context: Context,
    private val rootResolver: AccessibilityRootResolver,
    private val navigationLatencyTracker: NavigationLatencyTracker,
    private val automationActive: () -> Boolean,
    private val actionContextVersion: () -> Long,
    private val gestureClick: (
        Int,
        Int,
        Long,
        (Boolean) -> Unit
    ) -> Boolean
) {
    suspend fun attempt(
        request: PostAcceptNavigationRequest
    ): PostAcceptNavigationAttemptResult {
        Diagnostics.logPostAcceptNav("ACQUISITION_ATTEMPT provider=${request.provider}")
        try {
            if (!contextCurrent(request)) {
                Diagnostics.logPostAcceptNav(
                    "ATTEMPT_CANCELLED provider=${request.provider} reason=STALE_CONTEXT"
                )
                return PostAcceptNavigationAttemptResult.CANCELLED
            }

            val freshRoot = rootResolver.findPackageRoot(request.sourcePackage)
            if (freshRoot == null) {
                Diagnostics.logPostAcceptNav(
                    "TARGET_NOT_FOUND provider=${request.provider} reason=ROOT"
                )
                return PostAcceptNavigationAttemptResult.PENDING
            }

            Diagnostics.logPostAcceptNav(
                "FRESH_ROOT provider=${request.provider} package_match=true"
            )
            val target = PostAcceptNavigationTargetFinder.find(
                freshRoot,
                request.sourcePackage,
                request.provider
            )
            if (target == null) {
                Diagnostics.logPostAcceptNav(
                    "TARGET_NOT_FOUND provider=${request.provider} reason=LABEL"
                )
                return PostAcceptNavigationAttemptResult.PENDING
            }
            Diagnostics.logPostAcceptNav(
                "TARGET_FOUND provider=${request.provider} label=${target.matchedLabel}"
            )
            if (request.provider == TaxiApp.JEENY) {
                navigationLatencyTracker.markTargetFound(
                    request.actionId,
                    SystemClock.elapsedRealtimeNanos()
                )
            }

            val nativeTarget = target.clickNode
            val bounds = Rect()
            val nativeEligible =
                nativeTarget.refresh() &&
                    nativeTarget.packageName?.toString() == request.sourcePackage &&
                    nativeTarget.isEnabled &&
                    nativeTarget.isVisibleToUser &&
                    nativeTarget.isClickable &&
                    run {
                        nativeTarget.getBoundsInScreen(bounds)
                        !bounds.isEmpty
                    } &&
                    contextCurrent(request)

            Diagnostics.logPostAcceptNav(
                "CLICK_REQUESTED provider=${request.provider} method=ACTION_CLICK"
            )
            val nativeClicked = if (nativeEligible) {
                if (request.provider == TaxiApp.JEENY) {
                    navigationLatencyTracker.markClickRequested(
                        request.actionId,
                        SystemClock.elapsedRealtimeNanos()
                    )
                }
                nativeTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK).also {
                    if (request.provider == TaxiApp.JEENY) {
                        navigationLatencyTracker.markClickReturned(
                            request.actionId,
                            SystemClock.elapsedRealtimeNanos()
                        )
                    }
                }
            } else {
                false
            }

            Diagnostics.logPostAcceptNav(
                "ACTION_CLICK provider=${request.provider} result=" +
                    if (nativeClicked) "SUCCESS" else "FAILED"
            )
            if (nativeClicked) {
                navigationLatencyTracker.complete(request.actionId)?.let {
                    Diagnostics.logNavigationLatency(it.toLogLine())
                }
                return PostAcceptNavigationAttemptResult.CLICKED
            }
            if (!contextCurrent(request)) {
                return PostAcceptNavigationAttemptResult.CANCELLED
            }

            val fallbackRoot = rootResolver.findPackageRoot(request.sourcePackage)
                ?: return PostAcceptNavigationAttemptResult.PENDING
            val fallbackTarget = PostAcceptNavigationTargetFinder.find(
                fallbackRoot,
                request.sourcePackage,
                request.provider
            )?.clickNode
            if (fallbackTarget == null ||
                !fallbackTarget.refresh() ||
                fallbackTarget.packageName?.toString() != request.sourcePackage ||
                !fallbackTarget.isEnabled ||
                !fallbackTarget.isVisibleToUser ||
                !fallbackTarget.isClickable ||
                !contextCurrent(request)
            ) {
                Diagnostics.logPostAcceptNav(
                    "GESTURE_SKIPPED provider=${request.provider} reason=REVALIDATION"
                )
                return PostAcceptNavigationAttemptResult.PENDING
            }

            val fallbackBounds = Rect()
            fallbackTarget.getBoundsInScreen(fallbackBounds)
            if (fallbackBounds.isEmpty) {
                Diagnostics.logPostAcceptNav(
                    "GESTURE_SKIPPED provider=${request.provider} reason=BOUNDS"
                )
                return PostAcceptNavigationAttemptResult.PENDING
            }

            val dispatched = gestureClick(
                fallbackBounds.centerX(),
                fallbackBounds.centerY(),
                POST_ACCEPT_NAV_GESTURE_DURATION_MS
            ) { completed ->
                Diagnostics.logPostAcceptNav(
                    "GESTURE_RESULT provider=${request.provider} result=" +
                        if (completed) "SUCCESS" else "FAILED"
                )
            }
            Diagnostics.logPostAcceptNav(
                "GESTURE_DISPATCH provider=${request.provider} result=" +
                    if (dispatched) "REQUESTED" else "FAILED"
            )
            return if (dispatched) {
                PostAcceptNavigationAttemptResult.CLICKED
            } else {
                PostAcceptNavigationAttemptResult.PENDING
            }
        } catch (cancelled: CancellationException) {
            Diagnostics.logPostAcceptNav(
                "ATTEMPT_CANCELLED provider=${request.provider} reason=COROUTINE"
            )
            throw cancelled
        } catch (error: Exception) {
            Diagnostics.logPostAcceptNav(
                "ATTEMPT_FAILED provider=${request.provider} type=${error.javaClass.simpleName}"
            )
            return PostAcceptNavigationAttemptResult.PENDING
        }
    }

    private fun contextCurrent(request: PostAcceptNavigationRequest): Boolean =
        automationActive() &&
            actionContextVersion() == request.actionContextVersion &&
            TaxiAppPrefs.read(context) == request.selectedMode &&
            rootResolver.isPackageActive(request.sourcePackage)
}

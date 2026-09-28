package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val POST_ACCEPT_NAV_DELAY_MS = 1_000L
// This remains a bounded acquisition deadline after acceptance.
const val POST_ACCEPT_NAV_TIMEOUT_MS = 5_000L

data class PostAcceptNavigationRequest(
    val actionId: String,
    val sourcePackage: String,
    val provider: TaxiApp,
    val selectedMode: TaxiApp,
    val actionContextVersion: Long
) {
    companion object {
        fun confirmed(
            accepted: Boolean,
            sourcePackage: String,
            acceptedEventId: String,
            selectedMode: TaxiApp,
            actionContextVersion: Long,
            isDebug: Boolean
        ): PostAcceptNavigationRequest? {
            if (!accepted || acceptedEventId.isBlank()) return null
            val provider = TaxiAppPolicy.sourceTaxiForPackage(sourcePackage) ?: return null
            if (!TaxiAppPolicy.isAutomationReadyForPackage(provider, sourcePackage, isDebug)) return null
            if (!TaxiAppPolicy.isAutomationReadyForPackage(selectedMode, sourcePackage, isDebug)) return null
            return PostAcceptNavigationRequest(
                actionId = "$sourcePackage|$acceptedEventId",
                sourcePackage = sourcePackage,
                provider = provider,
                selectedMode = selectedMode,
                actionContextVersion = actionContextVersion
            )
        }
    }
}

enum class PostAcceptNavigationAttemptResult { CLICKED, PENDING, CANCELLED }
enum class PostAcceptNavigationCompletion { CLICKED, TIMED_OUT, CANCELLED }
enum class PostAcceptNavigationRoute { SCHEDULE, SKIP, SKIP_AND_PAUSE }

object PostAcceptNavigationPolicy {
    fun route(
        acceptConfirmed: Boolean,
        navigationEnabled: Boolean,
        selectedMode: TaxiApp
    ): PostAcceptNavigationRoute = when {
        !acceptConfirmed -> PostAcceptNavigationRoute.SKIP
        navigationEnabled -> PostAcceptNavigationRoute.SCHEDULE
        selectedMode == TaxiApp.ALL_SUPPORTED -> PostAcceptNavigationRoute.SKIP_AND_PAUSE
        else -> PostAcceptNavigationRoute.SKIP
    }
}

/**
 * Owns one event-driven post-Accept acquisition lifecycle. The first attempt starts one second
 * after acceptance; subsequent attempts are explicitly triggered by provider accessibility events.
 * A timeout bounds how long the lifecycle may remain pending.
 */
class PostAcceptNavigationScheduler(
    private val scope: CoroutineScope,
    private val delayMs: Long = POST_ACCEPT_NAV_DELAY_MS,
    private val timeoutMs: Long = POST_ACCEPT_NAV_TIMEOUT_MS,
    private val onComplete: suspend (PostAcceptNavigationRequest, PostAcceptNavigationCompletion) -> Unit = { _, _ -> },
    private val onAttempt: suspend (PostAcceptNavigationRequest) -> PostAcceptNavigationAttemptResult
) {
    private var delayJob: Job? = null
    private var timeoutJob: Job? = null
    private var attemptJob: Job? = null
    private var pendingActionId: String? = null
    private var delayElapsed = false
    private val completedActionIds = LinkedHashSet<String>()

    internal val hasPending: Boolean
        get() = pendingRequest != null

    internal val pendingSourcePackage: String?
        get() = pendingRequest?.sourcePackage

    private var pendingRequest: PostAcceptNavigationRequest? = null

    fun schedule(request: PostAcceptNavigationRequest): Boolean {
        if (request.actionId == pendingActionId || request.actionId in completedActionIds) return false
        cancelPending()
        pendingActionId = request.actionId
        pendingRequest = request
        delayElapsed = false
        timeoutJob = scope.launch {
            delay(timeoutMs)
            if (pendingActionId == request.actionId) {
                complete(
                    request,
                    PostAcceptNavigationCompletion.TIMED_OUT,
                    cancelTimeout = false,
                    cancelAttempt = true
                )
            }
        }
        delayJob = scope.launch {
            delay(delayMs)
            if (pendingActionId == request.actionId) {
                delayElapsed = true
                delayJob = null
                launchAttempt(request)
            }
        }
        return true
    }

    /** Re-checks only for an event from the accepted provider; no node from the event is retained. */
    fun retryPending(eventPackage: String?): Boolean {
        val request = pendingRequest ?: return false
        if (!delayElapsed || eventPackage != request.sourcePackage || attemptJob?.isActive == true) {
            return false
        }
        launchAttempt(request)
        return true
    }

    private fun launchAttempt(request: PostAcceptNavigationRequest) {
        var launched: Job? = null
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (pendingActionId != request.actionId) return@launch
                when (onAttempt(request)) {
                    PostAcceptNavigationAttemptResult.CLICKED ->
                        complete(request, PostAcceptNavigationCompletion.CLICKED)
                    PostAcceptNavigationAttemptResult.CANCELLED ->
                        complete(request, PostAcceptNavigationCompletion.CANCELLED)
                    PostAcceptNavigationAttemptResult.PENDING -> Unit
                }
            } finally {
                if (attemptJob === launched) attemptJob = null
            }
        }
        launched = job
        attemptJob = job.takeIf { it.isActive }
    }

    private suspend fun complete(
        request: PostAcceptNavigationRequest,
        result: PostAcceptNavigationCompletion,
        cancelTimeout: Boolean = true,
        cancelAttempt: Boolean = false
    ) {
        if (pendingActionId != request.actionId) return
        if (cancelTimeout) timeoutJob?.cancel()
        if (cancelAttempt) attemptJob?.cancel()
        delayJob?.cancel()
        delayJob = null
        timeoutJob = null
        attemptJob = null
        pendingActionId = null
        pendingRequest = null
        delayElapsed = false
        completedActionIds += request.actionId
        while (completedActionIds.size > 64) completedActionIds.remove(completedActionIds.first())
        onComplete(request, result)
    }

    fun cancelPending(): PostAcceptNavigationRequest? {
        val cancelledRequest = pendingRequest
        delayJob?.cancel()
        timeoutJob?.cancel()
        attemptJob?.cancel()
        delayJob = null
        timeoutJob = null
        attemptJob = null
        pendingActionId = null
        pendingRequest = null
        delayElapsed = false
        return cancelledRequest
    }
}

data class PostAcceptNavigationTarget(
    val labelNode: AccessibilityNodeInfo,
    val clickNode: AccessibilityNodeInfo,
    val matchedLabel: String
)

/** Finds only the provider's exact post-accept navigation control in a freshly acquired root. */
object PostAcceptNavigationTargetFinder {
    private const val MAX_VISITED_NODES = 512
    private const val MAX_ANCESTOR_STEPS = 16
    private const val JEENY_LABEL = "عرض الاتجاهات"
    private const val PETRA_LABEL = "Navigation"

    fun find(
        root: AccessibilityNodeInfo,
        expectedPackage: String,
        provider: TaxiApp
    ): PostAcceptNavigationTarget? {
        val expectedLabel = when (provider) {
            TaxiApp.JEENY -> JEENY_LABEL
            TaxiApp.PETRA_RIDE -> PETRA_LABEL
            TaxiApp.ALL_SUPPORTED -> return null
        }
        if (root.packageName?.toString() != expectedPackage) return null
        if (TaxiAppPolicy.sourceTaxiForPackage(expectedPackage) != provider) return null

        val pending = java.util.ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var visited = 0
        while (pending.isNotEmpty() && visited++ < MAX_VISITED_NODES) {
            val node = pending.removeFirst()
            if (node.packageName?.toString() == expectedPackage && node.isEnabled &&
                node.isVisibleToUser && hasBounds(node)
            ) {
                val text = node.text?.toString()?.trim()
                val description = node.contentDescription?.toString()?.trim()
                if (text == expectedLabel || description == expectedLabel) {
                    val clickNode = resolveClickableAncestor(node, expectedPackage)
                    if (clickNode != null) {
                        return PostAcceptNavigationTarget(node, clickNode, expectedLabel)
                    }
                }
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(pending::addLast)
            }
        }
        return null
    }

    private fun resolveClickableAncestor(
        labelNode: AccessibilityNodeInfo,
        expectedPackage: String
    ): AccessibilityNodeInfo? {
        var node: AccessibilityNodeInfo? = labelNode
        var steps = 0
        while (node != null && steps++ < MAX_ANCESTOR_STEPS) {
            if (node.packageName?.toString() != expectedPackage || !node.isEnabled ||
                !node.isVisibleToUser || !hasBounds(node)
            ) return null
            if (node.isClickable) return node
            node = node.parent
        }
        return null
    }

    private fun hasBounds(node: AccessibilityNodeInfo): Boolean {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return !bounds.isEmpty
    }
}

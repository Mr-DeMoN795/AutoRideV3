package com.example.service

/**
 * Single in-process action lock for Accept/Reject.
 *
 * The legacy RideHold state is gone. This class now does exactly one job: serialize taxi actions and
 * re-check that the selected provider/package is still allowed at the final click boundary.
 */
class TaxiActionSafety {
    data class AcceptCompletionResult(
        val accepted: Boolean,
        val persistentHoldActivated: Boolean = false
    )

    @Volatile
    var isBusy: Boolean = false
        private set

    var attemptToken: Long = 0
        private set

    private var acquiredPackage: String? = null
    private var acquiredMode: TaxiApp? = null

    @Synchronized
    fun isCurrentAttempt(token: Long): Boolean = isBusy && token == attemptToken

    @Synchronized
    fun tryAcquire(
        automationActive: Boolean,
        selected: TaxiApp,
        packageName: String?,
        isDebug: Boolean
    ): Boolean {
        if (isBusy || !mayPerform(automationActive, selected, packageName, isDebug)) return false
        isBusy = true
        attemptToken++
        acquiredPackage = packageName
        acquiredMode = selected
        return true
    }

    @Synchronized
    fun mayPerformWhileAcquired(
        automationActive: Boolean,
        selected: TaxiApp,
        packageName: String?,
        isDebug: Boolean
    ): Boolean =
        isBusy &&
            acquiredPackage == packageName &&
            acquiredMode == selected &&
            mayPerform(automationActive, selected, packageName, isDebug)

    @Synchronized
    fun mayPerformNow(
        automationActive: Boolean,
        selected: TaxiApp,
        packageName: String?,
        isDebug: Boolean
    ): Boolean = mayPerform(automationActive, selected, packageName, isDebug)

    @Synchronized
    fun finishAccept(
        success: Boolean,
        @Suppress("UNUSED_PARAMETER") sourcePackage: String?,
        @Suppress("UNUSED_PARAMETER") selectedTaxi: TaxiApp
    ): AcceptCompletionResult {
        val accepted = success && isBusy
        clearLock()
        return AcceptCompletionResult(accepted = accepted)
    }

    @Synchronized
    fun finishNonAccept() {
        clearLock()
    }

    @Synchronized
    fun forceRelease() {
        clearLock()
    }

    private fun clearLock() {
        isBusy = false
        acquiredPackage = null
        acquiredMode = null
    }

    private fun mayPerform(
        automationActive: Boolean,
        selected: TaxiApp,
        packageName: String?,
        isDebug: Boolean
    ): Boolean =
        automationActive &&
            TaxiAppPolicy.mayReachScanner(selected, packageName, isDebug)
}

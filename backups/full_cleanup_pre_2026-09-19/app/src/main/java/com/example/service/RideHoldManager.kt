package com.example.service

import android.content.Context

data class RideHoldState(
    val isOnHold: Boolean = false,
    val sourceTaxi: TaxiApp? = null,
    val sourcePackage: String? = null,
    val acceptedAt: Long? = null
)

interface RideHoldStore {
    fun load(): RideHoldState
    fun save(state: RideHoldState)
    fun clear()
}

class SharedPreferencesRideHoldStore(context: Context) : RideHoldStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): RideHoldState {
        if (!prefs.getBoolean(KEY_ACTIVE, false)) return RideHoldState()
        val source = prefs.getString(KEY_SOURCE, null)?.let { stored ->
            TaxiApp.entries.firstOrNull { it.name == stored && it != TaxiApp.ALL_SUPPORTED }
        }
        val acceptedAt = prefs.getLong(KEY_STARTED_AT, 0L).takeIf { it > 0L }
        return RideHoldState(
            isOnHold = true,
            sourceTaxi = source,
            sourcePackage = prefs.getString(KEY_SOURCE_PACKAGE, null),
            acceptedAt = acceptedAt
        )
    }

    override fun save(state: RideHoldState) {
        prefs.edit()
            .putBoolean(KEY_ACTIVE, state.isOnHold)
            .putString(KEY_SOURCE, state.sourceTaxi?.name)
            .putString(KEY_SOURCE_PACKAGE, state.sourcePackage)
            .putLong(KEY_STARTED_AT, state.acceptedAt ?: 0L)
            .commit()
    }

    override fun clear() {
        prefs.edit()
            .remove(KEY_ACTIVE)
            .remove(KEY_SOURCE)
            .remove(KEY_SOURCE_PACKAGE)
            .remove(KEY_STARTED_AT)
            .commit()
    }

    companion object {
        private const val PREFS_NAME = "taxi_clicker_prefs"
        const val KEY_ACTIVE = "ride_hold_active"
        const val KEY_SOURCE = "ride_hold_source"
        const val KEY_SOURCE_PACKAGE = "ride_hold_source_package"
        const val KEY_STARTED_AT = "ride_hold_started_at"
    }
}

class RideHoldManager(
    private val store: RideHoldStore,
    private val clock: () -> Long = System::currentTimeMillis
) {
    @Volatile
    var state: RideHoldState = store.load()
        private set

    val isOnHold: Boolean get() = state.isOnHold

    // Retain an ALL_SUPPORTED ride across selection changes until COMPLETE, but never let
    // that persisted state silently disable an exclusive single-app mode.
    fun blocksActions(selected: TaxiApp): Boolean = selected == TaxiApp.ALL_SUPPORTED && isOnHold

    @Synchronized
    fun onAcceptResult(success: Boolean, sourcePackage: String?): Boolean {
        if (!success || state.isOnHold) return false
        state = RideHoldState(
            isOnHold = true,
            sourceTaxi = TaxiAppPolicy.sourceTaxiForPackage(sourcePackage),
            sourcePackage = sourcePackage,
            acceptedAt = clock()
        )
        store.save(state)
        return true
    }

    fun onNonAcceptActionResult(@Suppress("UNUSED_PARAMETER") success: Boolean) = Unit
    fun onNoMatchingOrder() = Unit

    @Synchronized
    fun completeRide() {
        state = RideHoldState()
        store.clear()
    }
}

class TaxiActionSafety(private val rideHoldManager: RideHoldManager) {
    data class AcceptCompletionResult(
        val accepted: Boolean,
        val persistentHoldActivated: Boolean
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
    ): Boolean = isBusy && acquiredPackage == packageName && acquiredMode == selected &&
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
        sourcePackage: String?,
        selectedTaxi: TaxiApp
    ): AcceptCompletionResult {
        var accepted = false
        var holdActivated = false
        try {
            accepted = success && isBusy
            // Stage 3F: RideHold permanently disconnected — accept must never activate hold.
            // if (accepted && selectedTaxi == TaxiApp.ALL_SUPPORTED) {
            //     holdActivated = rideHoldManager.onAcceptResult(true, sourcePackage)
            // }
        } finally {
            isBusy = false
        }
        return AcceptCompletionResult(accepted, holdActivated)
    }

    @Synchronized
    fun finishNonAccept() {
        isBusy = false
    }

    @Synchronized
    fun forceRelease() {
        isBusy = false
    }

    private fun mayPerform(
        automationActive: Boolean,
        selected: TaxiApp,
        packageName: String?,
        isDebug: Boolean
    ): Boolean = automationActive &&
        !rideHoldManager.blocksActions(selected) &&
        TaxiAppPolicy.mayReachScanner(selected, packageName, isDebug)
}

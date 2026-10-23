package com.example.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AcceptedTaxiProvider {
    JEENY,
    PETRA
}

data class AllSupportedWaitingState(
    val isWaiting: Boolean = false,
    val acceptedProvider: AcceptedTaxiProvider? = null,
    val acceptedOrderFingerprint: String? = null
)

object AllSupportedWaitingController {
    private val mutableState = MutableStateFlow(AllSupportedWaitingState())
    val state: StateFlow<AllSupportedWaitingState> = mutableState.asStateFlow()
    val current: AllSupportedWaitingState get() = mutableState.value

    @Synchronized
    fun enter(provider: AcceptedTaxiProvider, orderFingerprint: String): Boolean {
        if (mutableState.value.isWaiting) return false
        mutableState.value = AllSupportedWaitingState(
            isWaiting = true,
            acceptedProvider = provider,
            acceptedOrderFingerprint = orderFingerprint
        )
        return true
    }

    @Synchronized
    fun clear() {
        mutableState.value = AllSupportedWaitingState()
    }

    @Synchronized
    fun reset() {
        clear()
    }
}

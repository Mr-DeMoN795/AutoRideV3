package com.example.rebuild.automation

/**
 * Small, Firebase/UI-free contract used by the rebuilt order engine.
 *
 * Android Accessibility nodes stay inside provider adapters. The decision engine receives only the
 * primitive facts it needs, keeping the critical path deterministic and easy to unit test.
 */
enum class RebuildLocationState {
    BLOCKED,
    CLEAR,
    UNKNOWN
}

enum class RebuildOrderAction {
    ACCEPT,
    REJECT,
    MANUAL,
    WAIT
}

data class RebuildOrderFacts(
    val price: Float?,
    val etaSeconds: Int?,
    val locationState: RebuildLocationState,
    val orderAgeMs: Long
)

data class RebuildScannerConfig(
    val priceEnabled: Boolean,
    val priceGreaterOrEqual: Boolean,
    val priceThreshold: Float,
    val maxEtaSeconds: Int,
    val rejectEnabled: Boolean,
    val cancellationSupported: Boolean,
    val locationResolutionGraceMs: Long = 1_200L
)

data class RebuildDecision(
    val action: RebuildOrderAction,
    val conditionsMatch: Boolean,
    val fieldsReady: Boolean
)

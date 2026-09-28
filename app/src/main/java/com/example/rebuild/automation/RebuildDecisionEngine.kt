package com.example.rebuild.automation

/**
 * Pure decision stage for the rebuilt scanner.
 *
 * This intentionally has no Android, Firebase, Compose, Room, coroutine, or network dependency.
 * Provider scanners only collect facts; this object decides ACCEPT/REJECT/MANUAL/WAIT.
 */
object RebuildDecisionEngine {

    fun decide(
        config: RebuildScannerConfig,
        facts: RebuildOrderFacts
    ): RebuildDecision {
        val priceReady = !config.priceEnabled || facts.price != null
        val etaReady = facts.etaSeconds != null
        val fieldsReady = priceReady && etaReady

        if (facts.locationState == RebuildLocationState.BLOCKED) {
            return RebuildDecision(
                action = RebuildOrderAction.MANUAL,
                conditionsMatch = false,
                fieldsReady = fieldsReady
            )
        }

        if (facts.locationState == RebuildLocationState.UNKNOWN &&
            facts.orderAgeMs < config.locationResolutionGraceMs
        ) {
            return RebuildDecision(
                action = RebuildOrderAction.WAIT,
                conditionsMatch = false,
                fieldsReady = fieldsReady
            )
        }

        if (!fieldsReady) {
            return RebuildDecision(
                action = RebuildOrderAction.WAIT,
                conditionsMatch = false,
                fieldsReady = false
            )
        }

        val priceMatches = if (!config.priceEnabled) {
            true
        } else {
            val price = facts.price ?: return RebuildDecision(
                RebuildOrderAction.WAIT,
                conditionsMatch = false,
                fieldsReady = false
            )
            if (config.priceGreaterOrEqual) {
                price >= config.priceThreshold
            } else {
                price <= config.priceThreshold
            }
        }

        val etaMatches = (facts.etaSeconds ?: Int.MAX_VALUE) <= config.maxEtaSeconds
        val conditionsMatch = priceMatches && etaMatches

        val action = if (conditionsMatch) {
            RebuildOrderAction.ACCEPT
        } else {
            // Business decision remains REJECT. The execution layer checks rejectEnabled and
            // cancellationSupported before it is allowed to click a provider's cancel control.
            RebuildOrderAction.REJECT
        }

        return RebuildDecision(
            action = action,
            conditionsMatch = conditionsMatch,
            fieldsReady = true
        )
    }

    fun mayExecuteReject(config: RebuildScannerConfig, decision: RebuildDecision): Boolean =
        decision.action == RebuildOrderAction.REJECT &&
            config.rejectEnabled &&
            config.cancellationSupported
}

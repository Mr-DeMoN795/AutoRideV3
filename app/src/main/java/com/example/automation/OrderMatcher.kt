package com.example.automation

object OrderMatcher {

    fun canEvaluate(
        order: OrderSnapshot,
        settings: SettingsSnapshot
    ): Boolean {
        val priceCondition = settings.priceCondition
        if (priceCondition.isEnabled && priceCondition.thresholdMinorUnits != null) {
            if (order.priceMinorUnits == null) {
                return false
            }
        }

        val timeCondition = settings.timeCondition
        if (timeCondition.thresholdMinutes != null) {
            if (order.etaMinutes == null) {
                return false
            }
        }

        var hasActiveBlockedLocation = false
        for (location in settings.blockedLocations) {
            if (location.isNotBlank()) {
                hasActiveBlockedLocation = true
                break
            }
        }

        if (hasActiveBlockedLocation) {
            if (order.pickupText == null || order.destinationText == null) {
                return false
            }
        }

        return true
    }

    fun isBlocked(
        order: OrderSnapshot,
        settings: SettingsSnapshot
    ): Boolean {
        for (blocked in settings.blockedLocations) {
            val trimmedBlocked = blocked.trim()
            if (trimmedBlocked.isNotEmpty()) {
                val pickup = order.pickupText
                if (pickup != null && pickup.contains(trimmedBlocked, ignoreCase = true)) {
                    return true
                }
                val destination = order.destinationText
                if (destination != null && destination.contains(trimmedBlocked, ignoreCase = true)) {
                    return true
                }
            }
        }

        return false
    }

    fun matches(
        order: OrderSnapshot,
        settings: SettingsSnapshot
    ): Boolean {
        val priceCondition = settings.priceCondition
        if (priceCondition.isEnabled && priceCondition.thresholdMinorUnits != null) {
            val orderPrice = order.priceMinorUnits ?: return false
            val threshold = priceCondition.thresholdMinorUnits
            val priceMatches = when (priceCondition.comparison) {
                PriceComparison.LESS_OR_EQUAL -> orderPrice <= threshold
                PriceComparison.GREATER_OR_EQUAL -> orderPrice >= threshold
            }
            if (!priceMatches) {
                return false
            }
        }

        val timeCondition = settings.timeCondition
        if (timeCondition.thresholdMinutes != null) {
            val orderEta = order.etaMinutes ?: return false
            if (orderEta > timeCondition.thresholdMinutes) {
                return false
            }
        }

        return true
    }
}

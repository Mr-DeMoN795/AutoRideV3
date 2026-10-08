package com.example.accept

import android.content.SharedPreferences
import com.example.service.ScanConfigSnapshot

object AcceptanceConditions {

    fun matches(
        prefs: SharedPreferences,
        detectedPrice: Float?,
        detectedTime: Int?,
        detectedTimeSeconds: Int? = null
    ): Boolean {
        val isPriceEnabled = prefs.getBoolean("is_price_enabled", true)
        val isPriceGreater = prefs.getBoolean("is_price_greater", true)
        val priceCondition = prefs.getFloat("price_condition", 2.50f)

        val priceMatches = if (!isPriceEnabled) {
            true
        } else if (detectedPrice != null) {
            if (isPriceGreater) {
                detectedPrice >= priceCondition
            } else {
                detectedPrice <= priceCondition
            }
        } else {
            false
        }

        if (!priceMatches) return false

        val timeCondition = prefs.getInt("time_condition", 0)
        return if (detectedTimeSeconds != null) {
            val limitSeconds = timeCondition * 60
            detectedTimeSeconds <= limitSeconds
        } else {
            detectedTime != null && detectedTime <= timeCondition
        }
    }

    fun matches(
        snapshot: ScanConfigSnapshot,
        detectedPrice: Float?,
        detectedTime: Int?,
        detectedTimeSeconds: Int? = null
    ): Boolean {
        val isPriceEnabled = snapshot.isPriceEnabled
        val isPriceGreater = snapshot.isPriceGreater
        val priceCondition = snapshot.priceCondition

        val priceMatches = if (!isPriceEnabled) {
            true
        } else if (detectedPrice != null) {
            if (isPriceGreater) {
                detectedPrice >= priceCondition
            } else {
                detectedPrice <= priceCondition
            }
        } else {
            false
        }

        if (!priceMatches) return false

        val timeCondition = snapshot.timeCondition
        return if (detectedTimeSeconds != null) {
            val limitSeconds = timeCondition * 60
            detectedTimeSeconds <= limitSeconds
        } else {
            detectedTime != null && detectedTime <= timeCondition
        }
    }

    enum class OrderAction { ACCEPT, REJECT, NONE, MANUAL, WAIT }

    enum class LocationCheckResult {
        BLOCKED,
        CLEAR,
        UNKNOWN
    }

    data class OrderDecision(
        val existingMatch: Boolean,
        val blockedMatch: Boolean,
        val rejectEnabled: Boolean,
        val cancellationSupported: Boolean,
        val action: OrderAction,
        val locationCheck: LocationCheckResult? = null,
        val orderAgeMs: Long? = null,
        val graceExpired: Boolean? = null
    )

    fun decideOrder(
        existingMatch: Boolean,
        blockedMatch: Boolean,
        rejectEnabled: Boolean,
        cancellationSupported: Boolean
    ): OrderDecision {
        val action = when {
            blockedMatch -> OrderAction.MANUAL
            existingMatch -> OrderAction.ACCEPT
            else -> OrderAction.REJECT
        }

        return OrderDecision(
            existingMatch = existingMatch,
            blockedMatch = blockedMatch,
            rejectEnabled = rejectEnabled,
            cancellationSupported = cancellationSupported,
            action = action
        )
    }

    fun formatOrderDecision(d: OrderDecision): String {
        return buildString {
            append("ORDER_DECISION:")
            append(" existingMatch=").append(d.existingMatch)
            append(" blockedMatch=").append(d.blockedMatch)
            append(" rejectEnabled=").append(d.rejectEnabled)
            append(" cancellationSupported=").append(d.cancellationSupported)
            append(" action=").append(d.action.name)
        }
    }

    fun decideOrderWithLocation(
        existingMatch: Boolean,
        locationCheck: LocationCheckResult,
        orderAgeMs: Long,
        locationResolutionGraceMs: Long,
        rejectEnabled: Boolean,
        cancellationSupported: Boolean
    ): OrderDecision {
        val graceExpired = locationCheck == LocationCheckResult.UNKNOWN && orderAgeMs >= locationResolutionGraceMs
        val action: OrderAction = when {
            locationCheck == LocationCheckResult.BLOCKED -> OrderAction.MANUAL
            locationCheck == LocationCheckResult.UNKNOWN && !graceExpired -> OrderAction.WAIT
            existingMatch -> OrderAction.ACCEPT
            else -> OrderAction.REJECT
        }

        return OrderDecision(
            existingMatch = existingMatch,
            blockedMatch = locationCheck == LocationCheckResult.BLOCKED,
            rejectEnabled = rejectEnabled,
            cancellationSupported = cancellationSupported,
            action = action,
            locationCheck = locationCheck,
            orderAgeMs = orderAgeMs,
            graceExpired = graceExpired
        )
    }

    fun formatLocationDecision(d: OrderDecision): String {
        return buildString {
            append("LOCATION_DECISION:")
            append(" locationState=").append(d.locationCheck?.name ?: "?")
            append(" orderAgeMs=").append(d.orderAgeMs ?: -1L)
            append(" graceExpired=").append(d.graceExpired)
            append(" existingConditionsMatch=").append(d.existingMatch)
            append(" rejectEnabled=").append(d.rejectEnabled)
            append(" finalAction=").append(d.action.name)
        }
    }

    fun orderIdentityFingerprint(
        pkg: String?,
        price: String?,
        time: String?,
        boundsLeft: Int,
        boundsTop: Int,
        boundsWidth: Int,
        boundsHeight: Int
    ): String =
        "$pkg|${price ?: "-"}|${time ?: "-"}|$boundsLeft,$boundsTop,$boundsWidth,$boundsHeight"

    fun blockedOrderFingerprint(
        pkg: String?,
        matched: String?,
        price: String?,
        time: String?,
        boundsLeft: Int,
        boundsTop: Int,
        boundsWidth: Int,
        boundsHeight: Int
    ): String =
        "$pkg|$matched|${price ?: "-"}|${time ?: "-"}|$boundsLeft,$boundsTop,$boundsWidth,$boundsHeight"
}

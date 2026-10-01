package com.example.service

internal enum class OfferSignal {
    ACCEPT,
    REJECT,
    PRICE,
    ETA,
    PICKUP,
    DESTINATION,
    ORDER_CONTAINER,
    UNKNOWN
}

/** Interprets fields only after the caller has enforced the taxi package/provider gate. */
internal object OfferSignalResolver {
    private val acceptIds = setOf(
        "accept_button", "btn_accept", "accept_btn", "button_accept",
        "accept_offer", "accept_ride", "accept_order"
    )
    private val rejectIds = setOf(
        "reject_button", "btn_reject", "reject_btn", "button_reject",
        "reject_offer", "reject_ride", "decline_button", "btn_decline"
    )
    private val priceIds = setOf(
        "price", "fare", "estimated_price", "estimated_fare", "trip_price",
        "order_price", "estimated_trip_price"
    )
    private val etaIds = setOf(
        "eta", "estimated_time", "pickup_time", "time_to_pickup",
        "estimated_time_to_pick_up", "arrival_time"
    )
    private val pickupIds = setOf(
        "pickup", "pick_up", "pickup_location", "pick_up_location",
        "pickup_address", "from_location", "origin"
    )
    private val destinationIds = setOf(
        "destination", "destination_location", "dropoff", "drop_off",
        "dropoff_location", "drop_off_location", "to_location"
    )
    private val containerIds = setOf(
        "accept_reject_layout", "order_container", "offer_container", "ride_offer_container"
    )

    private val acceptLabels = setOf("accept", "accept offer", "accept ride", "accept order", "قبول", "قبول العرض")
    private val rejectLabels = setOf("reject", "reject offer", "decline", "رفض")
    private val priceLabels = setOf("estimated fare", "fare", "price", "trip price", "السعر", "الأجرة")
    private val pickupLabels = setOf(
        "pickup", "pick up", "pickup location", "pick up location", "pickup address",
        "from location", "origin"
    )
    private val destinationLabels = setOf(
        "destination", "destination location", "dropoff", "drop off", "dropoff location",
        "drop off location", "to location"
    )

    fun resolve(
        resourceId: String?,
        text: String?,
        contentDescription: String?
    ): OfferSignal {
        when (resourceSuffix(resourceId)) {
            in acceptIds -> return OfferSignal.ACCEPT
            in rejectIds -> return OfferSignal.REJECT
            in priceIds -> return OfferSignal.PRICE
            in etaIds -> return OfferSignal.ETA
            in pickupIds -> return OfferSignal.PICKUP
            in destinationIds -> return OfferSignal.DESTINATION
            in containerIds -> return OfferSignal.ORDER_CONTAINER
        }

        for (raw in listOf(text, contentDescription)) {
            val label = normalizeLabel(raw) ?: continue
            when {
                label in acceptLabels -> return OfferSignal.ACCEPT
                label in rejectLabels -> return OfferSignal.REJECT
                label in priceLabels -> return OfferSignal.PRICE
                label in pickupLabels -> return OfferSignal.PICKUP
                label in destinationLabels -> return OfferSignal.DESTINATION
                isEtaValue(label) -> return OfferSignal.ETA
            }
        }
        return OfferSignal.UNKNOWN
    }

    fun resourceSuffix(resourceId: String?): String? {
        val rawSuffix = resourceId?.substringAfterLast('/')?.trim()?.lowercase()
        if (rawSuffix.isNullOrEmpty()) return null
        return rawSuffix.replace(Regex("[_-]+"), "_").trim('_')
    }

    private fun normalizeLabel(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return raw.trim().lowercase().replace(Regex("\\s+"), " ")
    }

    private fun isEtaValue(raw: String): Boolean {
        val hasMinuteUnit = Regex("(^|\\s)(min|mins|minute|minutes)(\\s|$)").containsMatchIn(raw) ||
            raw.contains("دقيقة") || raw.contains("دقائق")
        return hasMinuteUnit && ProductShellAccessibilityService.parseEtaMinutes(raw) != null
    }
}

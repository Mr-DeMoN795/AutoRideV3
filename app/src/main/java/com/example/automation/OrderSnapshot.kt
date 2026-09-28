package com.example.automation

enum class Provider {
    JEENY,
    PETRA
}

data class OrderSnapshot(
    val provider: Provider,
    val priceMinorUnits: Int?,
    val etaMinutes: Int?,
    val pickupText: String?,
    val destinationText: String?,
    val orderIdentity: String?,
    val acceptAvailable: Boolean,
    val rejectAvailable: Boolean
) {
    init {
        require(priceMinorUnits == null || priceMinorUnits >= 0) {
            "Order price cannot be negative"
        }
        require(etaMinutes == null || etaMinutes >= 0) {
            "Order ETA cannot be negative"
        }
    }
}

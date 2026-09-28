package com.example.service

/** Product-level taxi selection persisted by the settings UI. */
enum class TaxiApp {
    JEENY,
    PETRA_RIDE,
    ALL_SUPPORTED
}

object TaxiAppPolicy {
    fun resolve(stored: String?): TaxiApp = when (stored) {
        TaxiApp.PETRA_RIDE.name -> TaxiApp.PETRA_RIDE
        TaxiApp.ALL_SUPPORTED.name -> TaxiApp.ALL_SUPPORTED
        else -> TaxiApp.JEENY
    }
}

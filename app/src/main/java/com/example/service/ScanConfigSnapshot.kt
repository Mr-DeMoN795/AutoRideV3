package com.example.service

data class ScanConfigSnapshot(
    val selectedMode: TaxiApp = TaxiApp.PETRA_RIDE,
    val rejectEnabled: Boolean = false,
    val blockedLocations: Set<String> = emptySet(),
    val isPriceEnabled: Boolean = true,
    val isPriceGreater: Boolean = true,
    val priceCondition: Float = 2.5f,
    val isTimeEnabled: Boolean = true,
    val isTimeGreater: Boolean = false,
    val timeCondition: Int = 10
)

package com.example.automation

enum class ProviderMode {
    JEENY,
    PETRA,
    ALL_SUPPORTED
}

class SettingsSnapshot(
    val providerMode: ProviderMode,
    val priceCondition: PriceCondition,
    val timeCondition: TimeCondition,
    blockedLocations: Set<String>,
    val rejectNonMatching: Boolean,
    val soundOnAccept: Boolean,
    val autoOpenMap: Boolean
) {
    val blockedLocations: Set<String> = blockedLocations.toSet()
}

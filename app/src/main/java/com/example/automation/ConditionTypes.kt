package com.example.automation

enum class PriceComparison {
    LESS_OR_EQUAL,
    GREATER_OR_EQUAL
}

enum class TimeComparison {
    LESS_OR_EQUAL
}

data class PriceCondition(
    val isEnabled: Boolean,
    val comparison: PriceComparison,
    val thresholdMinorUnits: Int?
) {
    init {
        require(thresholdMinorUnits == null || thresholdMinorUnits >= 0) {
            "Price threshold cannot be negative"
        }
    }
}

data class TimeCondition(
    val comparison: TimeComparison,
    val thresholdMinutes: Int?
) {
    init {
        require(thresholdMinutes == null || thresholdMinutes >= 0) {
            "ETA threshold cannot be negative"
        }
    }
}

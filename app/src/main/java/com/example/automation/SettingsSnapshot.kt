package com.example.automation

import java.util.Collections
import java.util.LinkedHashSet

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
    val blockedLocations: Set<String> = Collections.unmodifiableSet(LinkedHashSet(blockedLocations))

    operator fun component1(): ProviderMode = providerMode
    operator fun component2(): PriceCondition = priceCondition
    operator fun component3(): TimeCondition = timeCondition
    operator fun component4(): Set<String> = blockedLocations
    operator fun component5(): Boolean = rejectNonMatching
    operator fun component6(): Boolean = soundOnAccept
    operator fun component7(): Boolean = autoOpenMap

    fun copy(
        providerMode: ProviderMode = this.providerMode,
        priceCondition: PriceCondition = this.priceCondition,
        timeCondition: TimeCondition = this.timeCondition,
        blockedLocations: Set<String> = this.blockedLocations,
        rejectNonMatching: Boolean = this.rejectNonMatching,
        soundOnAccept: Boolean = this.soundOnAccept,
        autoOpenMap: Boolean = this.autoOpenMap
    ): SettingsSnapshot = SettingsSnapshot(
        providerMode = providerMode,
        priceCondition = priceCondition,
        timeCondition = timeCondition,
        blockedLocations = blockedLocations,
        rejectNonMatching = rejectNonMatching,
        soundOnAccept = soundOnAccept,
        autoOpenMap = autoOpenMap
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as SettingsSnapshot

        if (providerMode != other.providerMode) return false
        if (priceCondition != other.priceCondition) return false
        if (timeCondition != other.timeCondition) return false
        if (blockedLocations != other.blockedLocations) return false
        if (rejectNonMatching != other.rejectNonMatching) return false
        if (soundOnAccept != other.soundOnAccept) return false
        if (autoOpenMap != other.autoOpenMap) return false

        return true
    }

    override fun hashCode(): Int {
        var result = providerMode.hashCode()
        result = 31 * result + priceCondition.hashCode()
        result = 31 * result + timeCondition.hashCode()
        result = 31 * result + blockedLocations.hashCode()
        result = 31 * result + rejectNonMatching.hashCode()
        result = 31 * result + soundOnAccept.hashCode()
        result = 31 * result + autoOpenMap.hashCode()
        return result
    }

    override fun toString(): String {
        return "SettingsSnapshot(providerMode=$providerMode, priceCondition=$priceCondition, timeCondition=$timeCondition, blockedLocations=$blockedLocations, rejectNonMatching=$rejectNonMatching, soundOnAccept=$soundOnAccept, autoOpenMap=$autoOpenMap)"
    }
}

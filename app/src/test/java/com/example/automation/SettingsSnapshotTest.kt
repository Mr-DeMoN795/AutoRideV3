package com.example.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSnapshotTest {

    private fun samplePriceCondition(
        isEnabled: Boolean = true,
        comparison: PriceComparison = PriceComparison.GREATER_OR_EQUAL,
        thresholdMinorUnits: Int? = 300
    ) = PriceCondition(
        isEnabled = isEnabled,
        comparison = comparison,
        thresholdMinorUnits = thresholdMinorUnits
    )

    private fun sampleTimeCondition(
        comparison: TimeComparison = TimeComparison.LESS_OR_EQUAL,
        thresholdMinutes: Int? = 10
    ) = TimeCondition(
        comparison = comparison,
        thresholdMinutes = thresholdMinutes
    )

    @Test
    fun providerModeJeenyPreserved() {
        val snapshot = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = setOf("Amman"),
            rejectNonMatching = false,
            soundOnAccept = true,
            autoOpenMap = false
        )
        assertEquals(ProviderMode.JEENY, snapshot.providerMode)
    }

    @Test
    fun providerModePetraPreserved() {
        val snapshot = SettingsSnapshot(
            providerMode = ProviderMode.PETRA,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = setOf("Irbid"),
            rejectNonMatching = true,
            soundOnAccept = false,
            autoOpenMap = true
        )
        assertEquals(ProviderMode.PETRA, snapshot.providerMode)
    }

    @Test
    fun providerModeAllSupportedPreserved() {
        val snapshot = SettingsSnapshot(
            providerMode = ProviderMode.ALL_SUPPORTED,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = setOf("Aqaba"),
            rejectNonMatching = true,
            soundOnAccept = true,
            autoOpenMap = true
        )
        assertEquals(ProviderMode.ALL_SUPPORTED, snapshot.providerMode)
    }

    @Test
    fun priceConditionPreserved() {
        val priceCondition = PriceCondition(
            isEnabled = true,
            comparison = PriceComparison.LESS_OR_EQUAL,
            thresholdMinorUnits = 500
        )
        val snapshot = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = priceCondition,
            timeCondition = sampleTimeCondition(),
            blockedLocations = emptySet(),
            rejectNonMatching = false,
            soundOnAccept = false,
            autoOpenMap = false
        )
        assertEquals(priceCondition, snapshot.priceCondition)
        assertTrue(snapshot.priceCondition.isEnabled)
        assertEquals(PriceComparison.LESS_OR_EQUAL, snapshot.priceCondition.comparison)
        assertEquals(500, snapshot.priceCondition.thresholdMinorUnits)
    }

    @Test
    fun timeConditionPreserved() {
        val timeCondition = TimeCondition(
            comparison = TimeComparison.LESS_OR_EQUAL,
            thresholdMinutes = 8
        )
        val snapshot = SettingsSnapshot(
            providerMode = ProviderMode.PETRA,
            priceCondition = samplePriceCondition(),
            timeCondition = timeCondition,
            blockedLocations = emptySet(),
            rejectNonMatching = false,
            soundOnAccept = false,
            autoOpenMap = false
        )
        assertEquals(timeCondition, snapshot.timeCondition)
        assertEquals(TimeComparison.LESS_OR_EQUAL, snapshot.timeCondition.comparison)
        assertEquals(8, snapshot.timeCondition.thresholdMinutes)
    }

    @Test
    fun rejectNonMatchingPreserved() {
        val withReject = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = emptySet(),
            rejectNonMatching = true,
            soundOnAccept = true,
            autoOpenMap = false
        )
        val withoutReject = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = emptySet(),
            rejectNonMatching = false,
            soundOnAccept = true,
            autoOpenMap = false
        )
        assertTrue(withReject.rejectNonMatching)
        assertFalse(withoutReject.rejectNonMatching)
    }

    @Test
    fun soundOnAcceptPreserved() {
        val withSound = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = emptySet(),
            rejectNonMatching = false,
            soundOnAccept = true,
            autoOpenMap = false
        )
        val withoutSound = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = emptySet(),
            rejectNonMatching = false,
            soundOnAccept = false,
            autoOpenMap = false
        )
        assertTrue(withSound.soundOnAccept)
        assertFalse(withoutSound.soundOnAccept)
    }

    @Test
    fun autoOpenMapPreserved() {
        val withAutoOpen = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = emptySet(),
            rejectNonMatching = false,
            soundOnAccept = true,
            autoOpenMap = true
        )
        val withoutAutoOpen = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = emptySet(),
            rejectNonMatching = false,
            soundOnAccept = true,
            autoOpenMap = false
        )
        assertTrue(withAutoOpen.autoOpenMap)
        assertFalse(withoutAutoOpen.autoOpenMap)
    }

    @Test
    fun blockedLocationsPreserved() {
        val locations = setOf("Amman", "Zarqa", "Salt")
        val snapshot = SettingsSnapshot(
            providerMode = ProviderMode.ALL_SUPPORTED,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = locations,
            rejectNonMatching = false,
            soundOnAccept = true,
            autoOpenMap = false
        )
        assertEquals(locations, snapshot.blockedLocations)
        assertEquals(3, snapshot.blockedLocations.size)
        assertTrue(snapshot.blockedLocations.contains("Amman"))
        assertTrue(snapshot.blockedLocations.contains("Zarqa"))
        assertTrue(snapshot.blockedLocations.contains("Salt"))
    }

    @Test
    fun emptyBlockedLocationsIsValid() {
        val snapshot = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = emptySet(),
            rejectNonMatching = false,
            soundOnAccept = false,
            autoOpenMap = false
        )
        assertTrue(snapshot.blockedLocations.isEmpty())
        assertEquals(0, snapshot.blockedLocations.size)
    }

    @Test
    fun mutationOfCallerOriginalMutableSetDoesNotModifySnapshot() {
        val original = mutableSetOf("Amman")
        val snapshot = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = samplePriceCondition(),
            timeCondition = sampleTimeCondition(),
            blockedLocations = original,
            rejectNonMatching = false,
            soundOnAccept = true,
            autoOpenMap = false
        )

        original += "Zarqa"
        original.add("Irbid")

        assertEquals(setOf("Amman"), snapshot.blockedLocations)
        assertFalse(snapshot.blockedLocations.contains("Zarqa"))
        assertFalse(snapshot.blockedLocations.contains("Irbid"))
        assertEquals(1, snapshot.blockedLocations.size)
    }

    @Test
    fun valueEqualitySemantics() {
        val s1 = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = samplePriceCondition(isEnabled = true, thresholdMinorUnits = 250),
            timeCondition = sampleTimeCondition(thresholdMinutes = 15),
            blockedLocations = setOf("Amman", "Zarqa"),
            rejectNonMatching = true,
            soundOnAccept = true,
            autoOpenMap = false
        )
        val s2 = SettingsSnapshot(
            providerMode = ProviderMode.JEENY,
            priceCondition = samplePriceCondition(isEnabled = true, thresholdMinorUnits = 250),
            timeCondition = sampleTimeCondition(thresholdMinutes = 15),
            blockedLocations = setOf("Amman", "Zarqa"),
            rejectNonMatching = true,
            soundOnAccept = true,
            autoOpenMap = false
        )
        val differentMode = s1.copy(providerMode = ProviderMode.PETRA)
        val differentBlocked = s1.copy(blockedLocations = setOf("Amman"))

        assertEquals(s1, s2)
        assertEquals(s1.hashCode(), s2.hashCode())
        assertNotEquals(s1, differentMode)
        assertNotEquals(s1, differentBlocked)
    }
}

package com.example.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ConditionTypesTest {

    @Test
    fun `less-or-equal price condition can be represented`() {
        val condition = PriceCondition(
            isEnabled = true,
            comparison = PriceComparison.LESS_OR_EQUAL,
            thresholdMinorUnits = 250
        )

        assertEquals(PriceComparison.LESS_OR_EQUAL, condition.comparison)
        assertEquals(250, condition.thresholdMinorUnits)
    }

    @Test
    fun `greater-or-equal price condition can be represented`() {
        val condition = PriceCondition(
            isEnabled = true,
            comparison = PriceComparison.GREATER_OR_EQUAL,
            thresholdMinorUnits = 500
        )

        assertEquals(PriceComparison.GREATER_OR_EQUAL, condition.comparison)
        assertEquals(500, condition.thresholdMinorUnits)
    }

    @Test
    fun `disabled price condition can be represented`() {
        val condition = PriceCondition(
            isEnabled = false,
            comparison = PriceComparison.LESS_OR_EQUAL,
            thresholdMinorUnits = 250
        )

        assertFalse(condition.isEnabled)
    }

    @Test
    fun `unconfigured price threshold can be represented`() {
        val condition = PriceCondition(
            isEnabled = true,
            comparison = PriceComparison.LESS_OR_EQUAL,
            thresholdMinorUnits = null
        )

        assertNull(condition.thresholdMinorUnits)
    }

    @Test
    fun `less-or-equal ETA condition can be represented`() {
        val condition = TimeCondition(
            comparison = TimeComparison.LESS_OR_EQUAL,
            thresholdMinutes = 15
        )

        assertEquals(TimeComparison.LESS_OR_EQUAL, condition.comparison)
        assertEquals(15, condition.thresholdMinutes)
    }

    @Test
    fun `unconfigured ETA threshold can be represented`() {
        val condition = TimeCondition(
            comparison = TimeComparison.LESS_OR_EQUAL,
            thresholdMinutes = null
        )

        assertNull(condition.thresholdMinutes)
    }

    @Test
    fun `negative price threshold is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            PriceCondition(
                isEnabled = true,
                comparison = PriceComparison.LESS_OR_EQUAL,
                thresholdMinorUnits = -1
            )
        }
    }

    @Test
    fun `negative ETA threshold is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            TimeCondition(
                comparison = TimeComparison.LESS_OR_EQUAL,
                thresholdMinutes = -1
            )
        }
    }

    @Test
    fun `condition models use value equality`() {
        val firstPrice = PriceCondition(
            isEnabled = true,
            comparison = PriceComparison.GREATER_OR_EQUAL,
            thresholdMinorUnits = 725
        )
        val secondPrice = PriceCondition(
            isEnabled = true,
            comparison = PriceComparison.GREATER_OR_EQUAL,
            thresholdMinorUnits = 725
        )
        val firstTime = TimeCondition(
            comparison = TimeComparison.LESS_OR_EQUAL,
            thresholdMinutes = 12
        )
        val secondTime = TimeCondition(
            comparison = TimeComparison.LESS_OR_EQUAL,
            thresholdMinutes = 12
        )

        assertEquals(firstPrice, secondPrice)
        assertEquals(firstPrice.hashCode(), secondPrice.hashCode())
        assertEquals(firstTime, secondTime)
        assertEquals(firstTime.hashCode(), secondTime.hashCode())
    }
}

package com.example.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderSnapshotTest {

    @Test
    fun `JEENY snapshot can be represented`() {
        val snapshot = snapshot(provider = Provider.JEENY)

        assertEquals(Provider.JEENY, snapshot.provider)
    }

    @Test
    fun `PETRA snapshot can be represented`() {
        val snapshot = snapshot(provider = Provider.PETRA)

        assertEquals(Provider.PETRA, snapshot.provider)
    }

    @Test
    fun `complete order facts can be represented`() {
        val snapshot = OrderSnapshot(
            provider = Provider.JEENY,
            priceMinorUnits = 250,
            etaMinutes = 8,
            pickupText = "Pickup",
            destinationText = "Destination",
            orderIdentity = "order-1",
            acceptAvailable = true,
            rejectAvailable = true
        )

        assertEquals(250, snapshot.priceMinorUnits)
        assertEquals(8, snapshot.etaMinutes)
        assertEquals("Pickup", snapshot.pickupText)
        assertEquals("Destination", snapshot.destinationText)
        assertEquals("order-1", snapshot.orderIdentity)
    }

    @Test
    fun `partial snapshot can omit price`() {
        val snapshot = snapshot(priceMinorUnits = null)

        assertNull(snapshot.priceMinorUnits)
    }

    @Test
    fun `partial snapshot can omit ETA`() {
        val snapshot = snapshot(etaMinutes = null)

        assertNull(snapshot.etaMinutes)
    }

    @Test
    fun `pickup and destination can be absent`() {
        val snapshot = snapshot(
            pickupText = null,
            destinationText = null
        )

        assertNull(snapshot.pickupText)
        assertNull(snapshot.destinationText)
    }

    @Test
    fun `order identity can be absent`() {
        val snapshot = snapshot(orderIdentity = null)

        assertNull(snapshot.orderIdentity)
    }

    @Test
    fun `Accept and Reject availability values are preserved`() {
        val acceptOnly = snapshot(
            acceptAvailable = true,
            rejectAvailable = false
        )
        val rejectOnly = snapshot(
            acceptAvailable = false,
            rejectAvailable = true
        )

        assertTrue(acceptOnly.acceptAvailable)
        assertFalse(acceptOnly.rejectAvailable)
        assertFalse(rejectOnly.acceptAvailable)
        assertTrue(rejectOnly.rejectAvailable)
    }

    @Test
    fun `negative price is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            snapshot(priceMinorUnits = -1)
        }
    }

    @Test
    fun `negative ETA is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            snapshot(etaMinutes = -1)
        }
    }

    @Test
    fun `snapshots use value equality`() {
        val first = snapshot()
        val second = snapshot()

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
    }

    private fun snapshot(
        provider: Provider = Provider.JEENY,
        priceMinorUnits: Int? = 500,
        etaMinutes: Int? = 10,
        pickupText: String? = "Pickup",
        destinationText: String? = "Destination",
        orderIdentity: String? = "order-1",
        acceptAvailable: Boolean = true,
        rejectAvailable: Boolean = true
    ) = OrderSnapshot(
        provider = provider,
        priceMinorUnits = priceMinorUnits,
        etaMinutes = etaMinutes,
        pickupText = pickupText,
        destinationText = destinationText,
        orderIdentity = orderIdentity,
        acceptAvailable = acceptAvailable,
        rejectAvailable = rejectAvailable
    )
}

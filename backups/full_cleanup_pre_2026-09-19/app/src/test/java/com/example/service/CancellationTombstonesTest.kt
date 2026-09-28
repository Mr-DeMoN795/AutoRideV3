package com.example.service

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class CancellationTombstonesTest {
    @Before
    fun setUp() {
        CancellationTombstones.clear()
    }

    // Test 20: cancelled order blocked at same price/ETA
    @Test
    fun `same order blocked at same price and ETA`() {
        CancellationTombstones.record("jeeny", 25.0f, 10, 0, 0, 100, 50)
        assertTrue(CancellationTombstones.isCancelledOrder("jeeny", 25.0f, 10, 0, 0, 100, 50))
    }

    // Test 21: new legitimate order allowed (different region)
    @Test
    fun `new order in different screen region is allowed`() {
        CancellationTombstones.record("jeeny", 25.0f, 10, 0, 0, 100, 50)
        assertFalse(CancellationTombstones.isCancelledOrder("jeeny", 30.0f, 12, 200, 300, 100, 50))
    }

    // Test 22: price change within tolerance blocked
    @Test
    fun `price within tolerance of 2 units still blocked`() {
        CancellationTombstones.record("jeeny", 25.0f, 10, 0, 0, 100, 50)
        assertTrue(CancellationTombstones.isCancelledOrder("jeeny", 26.5f, 10, 0, 0, 100, 50))
    }

    // Test 23: ETA change within tolerance blocked
    @Test
    fun `ETA within tolerance of 5 minutes still blocked`() {
        CancellationTombstones.record("jeeny", 25.0f, 10, 0, 0, 100, 50)
        assertTrue(CancellationTombstones.isCancelledOrder("jeeny", 25.0f, 14, 0, 0, 100, 50))
    }

    // Test 24: bounded — max 4 per package
    @Test
    fun `tombstones capped at 4 per package, oldest evicted`() {
        val prices = listOf(10.0f, 30.0f, 50.0f, 70.0f, 90.0f)
        val times = listOf(10, 20, 30, 40, 50)
        for (i in prices.indices) {
            CancellationTombstones.record("jeeny", prices[i], times[i], 0, 0, 100, 50)
        }
        assertEquals(4, CancellationTombstones.tombstones.filter { it.pkg == "jeeny" }.size)
        assertFalse(
            "oldest evicted entry must not match",
            CancellationTombstones.isCancelledOrder("jeeny", 10.0f, 10, 0, 0, 100, 50)
        )
        assertTrue(
            "newest entry must still match",
            CancellationTombstones.isCancelledOrder("jeeny", 90.0f, 50, 0, 0, 100, 50)
        )
    }

    // Test 25: bounded — different packages are independent
    @Test
    fun `tombstone cap is per package`() {
        for (i in 1..3) {
            CancellationTombstones.record("jeeny", i.toFloat(), i, 0, 0, 100, 50)
        }
        for (i in 1..3) {
            CancellationTombstones.record("petra", i.toFloat(), i, 0, 0, 100, 50)
        }
        assertEquals(3, CancellationTombstones.tombstones.filter { it.pkg == "jeeny" }.size)
        assertEquals(3, CancellationTombstones.tombstones.filter { it.pkg == "petra" }.size)
    }

    // Test 27: clearPackage removes only that package
    @Test
    fun `clearPackage removes only that package entries`() {
        CancellationTombstones.record("jeeny", 25.0f, 10, 0, 0, 100, 50)
        CancellationTombstones.record("petra", 30.0f, 15, 0, 0, 100, 50)
        CancellationTombstones.clearPackage("jeeny")
        assertFalse(CancellationTombstones.tombstones.any { it.pkg == "jeeny" })
        assertTrue(CancellationTombstones.tombstones.any { it.pkg == "petra" })
    }

    // Extra: price/ETA outside tolerance allowed
    @Test
    fun `price outside tolerance of 2 units is allowed`() {
        CancellationTombstones.record("jeeny", 25.0f, 10, 0, 0, 100, 50)
        assertFalse(CancellationTombstones.isCancelledOrder("jeeny", 28.0f, 10, 0, 0, 100, 50))
    }

    @Test
    fun `ETA outside tolerance of 5 minutes is allowed`() {
        CancellationTombstones.record("jeeny", 25.0f, 10, 0, 0, 100, 50)
        assertFalse(CancellationTombstones.isCancelledOrder("jeeny", 25.0f, 20, 0, 0, 100, 50))
    }

    // Extra: clear removes everything
    @Test
    fun `clear removes all tombstones`() {
        CancellationTombstones.record("jeeny", 25.0f, 10, 0, 0, 100, 50)
        CancellationTombstones.record("petra", 30.0f, 15, 10, 10, 80, 40)
        CancellationTombstones.clear()
        assertEquals(0, CancellationTombstones.tombstones.size)
    }
}

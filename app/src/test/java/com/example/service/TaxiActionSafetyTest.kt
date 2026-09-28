package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaxiActionSafetyTest {

    @Test
    fun `Jeeny acquisition locks until accept finishes`() {
        val safety = TaxiActionSafety()
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, TaxiApp.JEENY.canonicalPackage, false))
        assertFalse(safety.tryAcquire(true, TaxiApp.JEENY, TaxiApp.JEENY.canonicalPackage, false))
        assertTrue(safety.finishAccept(true, TaxiApp.JEENY.canonicalPackage, TaxiApp.JEENY).accepted)
        assertFalse(safety.isBusy)
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, TaxiApp.JEENY.canonicalPackage, false))
    }

    @Test
    fun `failed accept releases the action lock`() {
        val safety = TaxiActionSafety()
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, TaxiApp.JEENY.canonicalPackage, false))
        assertFalse(safety.finishAccept(false, TaxiApp.JEENY.canonicalPackage, TaxiApp.JEENY).accepted)
        assertFalse(safety.isBusy)
    }

    @Test
    fun `reject completion releases the action lock`() {
        val safety = TaxiActionSafety()
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, TaxiApp.JEENY.canonicalPackage, false))
        safety.finishNonAccept()
        assertFalse(safety.isBusy)
    }

    @Test
    fun `selection mismatch is blocked at the final action boundary`() {
        val safety = TaxiActionSafety()
        assertFalse(
            safety.tryAcquire(
                true,
                TaxiApp.PETRA_RIDE,
                TaxiApp.JEENY.canonicalPackage,
                false
            )
        )
    }

    @Test
    fun `ALL_SUPPORTED allows both production providers but remains serialized`() {
        val safety = TaxiActionSafety()
        assertTrue(
            safety.tryAcquire(
                true,
                TaxiApp.ALL_SUPPORTED,
                TaxiApp.JEENY.canonicalPackage,
                false
            )
        )
        assertFalse(
            safety.tryAcquire(
                true,
                TaxiApp.ALL_SUPPORTED,
                TaxiAppPolicy.PETRA_RIDE_PACKAGE,
                false
            )
        )
        safety.finishNonAccept()
        assertTrue(
            safety.tryAcquire(
                true,
                TaxiApp.ALL_SUPPORTED,
                TaxiAppPolicy.PETRA_RIDE_PACKAGE,
                false
            )
        )
    }

    @Test
    fun `automation off blocks acquisition`() {
        val safety = TaxiActionSafety()
        assertFalse(
            safety.tryAcquire(
                false,
                TaxiApp.JEENY,
                TaxiApp.JEENY.canonicalPackage,
                false
            )
        )
    }

    @Test
    fun `force release clears a stuck action`() {
        val safety = TaxiActionSafety()
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, TaxiApp.JEENY.canonicalPackage, false))
        safety.forceRelease()
        assertFalse(safety.isBusy)
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, TaxiApp.JEENY.canonicalPackage, false))
    }

    @Test
    fun `accept completion never creates a legacy persistent hold`() {
        val safety = TaxiActionSafety()
        assertTrue(safety.tryAcquire(true, TaxiApp.JEENY, TaxiApp.JEENY.canonicalPackage, false))
        val result = safety.finishAccept(true, TaxiApp.JEENY.canonicalPackage, TaxiApp.ALL_SUPPORTED)
        assertTrue(result.accepted)
        assertFalse(result.persistentHoldActivated)
    }
}

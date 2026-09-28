package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Test

class TaxiAppPolicyTest {

    @Test
    fun `missing or unknown product preference defaults to Jeeny`() {
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve(null))
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve(""))
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve("unknown"))
    }

    @Test
    fun `stored product selections resolve exactly`() {
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve(TaxiApp.JEENY.name))
        assertEquals(TaxiApp.PETRA_RIDE, TaxiAppPolicy.resolve(TaxiApp.PETRA_RIDE.name))
        assertEquals(TaxiApp.ALL_SUPPORTED, TaxiAppPolicy.resolve(TaxiApp.ALL_SUPPORTED.name))
    }
}

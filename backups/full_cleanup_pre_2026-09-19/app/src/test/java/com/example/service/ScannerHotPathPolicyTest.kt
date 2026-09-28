package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScannerHotPathPolicyTest {
    private val jeeny = TaxiApp.JEENY.canonicalPackage
    private val petra = TaxiAppPolicy.PETRA_RIDE_PACKAGE

    @Test
    fun `complete Jeeny and Petra events start with their source immediately`() {
        assertEquals(
            EventScanRoute.SCAN_SOURCE,
            EventScanPolicy.route(TaxiApp.JEENY, jeeny, jeeny, true, true, false)
        )
        assertEquals(
            EventScanRoute.SCAN_SOURCE,
            EventScanPolicy.route(TaxiApp.PETRA_RIDE, petra, petra, true, true, false)
        )
    }

    @Test
    fun `insufficient source promotes immediately and complete source never retries`() {
        assertEquals(EventScanFollowUp.NONE, EventScanPolicy.afterSource(ScanResultState.COMPLETE))
        assertEquals(EventScanFollowUp.FRESH_ROOT_NOW, EventScanPolicy.afterSource(ScanResultState.INCOMPLETE))
        assertEquals(EventScanFollowUp.FRESH_ROOT_NOW, EventScanPolicy.afterSource(ScanResultState.NO_ORDER))
        assertEquals(
            "a throttle-suppressed scan must not re-birth itself as an unthrottled full-root scan",
            EventScanFollowUp.NONE,
            EventScanPolicy.afterSource(ScanResultState.SUPPRESSED)
        )
    }

    @Test
    fun `incomplete retry uses event or two millisecond fallback without a burst`() {
        assertTrue(IncompleteRetryPolicy.USES_EVENT_OR_FALLBACK)
        assertEquals(2L, IncompleteRetryPolicy.FALLBACK_DELAY_MS)
        assertTrue(IncompleteRetryPolicy.BURST_DELAYS_MS.isEmpty())
    }

    @Test
    fun `unsupported own and wrong selection packages perform no scan`() {
        for (pkg in listOf("com.whatsapp", "com.android.settings", "com.android.systemui", "com.aistudio.autoclicker.arclick")) {
            assertEquals(EventScanRoute.IGNORE, EventScanPolicy.route(TaxiApp.ALL_SUPPORTED, pkg, pkg, true, true, false))
        }
        assertEquals(EventScanRoute.IGNORE, EventScanPolicy.route(TaxiApp.JEENY, petra, petra, true, true, false))
        assertEquals(EventScanRoute.IGNORE, EventScanPolicy.route(TaxiApp.PETRA_RIDE, jeeny, jeeny, true, true, false))
    }

    @Test
    fun `all supported routes only the package that emitted the event`() {
        assertEquals(EventScanRoute.SCAN_SOURCE, EventScanPolicy.route(TaxiApp.ALL_SUPPORTED, jeeny, jeeny, true, true, false))
        assertEquals(EventScanRoute.SCAN_SOURCE, EventScanPolicy.route(TaxiApp.ALL_SUPPORTED, petra, petra, true, true, false))
        assertEquals(ScannerKind.JEENY, EventScanPolicy.scannerFor(jeeny))
        assertEquals(ScannerKind.PETRA, EventScanPolicy.scannerFor(petra))
    }

    @Test
    fun `debug packages remain debug only and source must be usable`() {
        for (pkg in listOf(TaxiAppPolicy.TEST_TAXI_PACKAGE, TaxiAppPolicy.PETRA_TEST_PACKAGE)) {
            assertEquals(EventScanRoute.IGNORE, EventScanPolicy.route(TaxiApp.ALL_SUPPORTED, pkg, pkg, true, true, false))
            assertEquals(EventScanRoute.SCAN_SOURCE, EventScanPolicy.route(TaxiApp.ALL_SUPPORTED, pkg, pkg, true, true, true))
        }
        assertEquals(EventScanRoute.SCAN_ROOT_NOW, EventScanPolicy.route(TaxiApp.JEENY, jeeny, "other", true, true, false))
        assertEquals(EventScanRoute.SCAN_ROOT_NOW, EventScanPolicy.route(TaxiApp.JEENY, jeeny, jeeny, false, true, false))
        assertEquals(EventScanRoute.SCAN_ROOT_NOW, EventScanPolicy.route(TaxiApp.JEENY, jeeny, jeeny, true, false, false))
    }

    @Test
    fun `coalescer starts first request and bounds same package event storms to one pending`() {
        val gate = ScanRequestCoalescer()
        assertTrue(gate.request(jeeny))
        repeat(100) { assertFalse(gate.request(jeeny)) }
        assertEquals(jeeny, gate.finishAndNext())
        assertNull(gate.finishAndNext())
    }

    @Test
    fun `noise rejected by routing never mutates active target coalescing`() {
        val gate = ScanRequestCoalescer()
        assertTrue(gate.request(jeeny))
        assertEquals(EventScanRoute.IGNORE, EventScanPolicy.route(TaxiApp.JEENY, "noise", "noise", true, true, false))
        assertNull(gate.finishAndNext())
    }

    @Test
    fun `fresh verification requires running selected target package and same order`() {
        assertTrue(PreClickVerificationPolicy.allows(true, TaxiApp.JEENY, jeeny, jeeny, false, true))
        assertFalse(PreClickVerificationPolicy.allows(false, TaxiApp.JEENY, jeeny, jeeny, false, true))
        assertFalse(PreClickVerificationPolicy.allows(true, TaxiApp.JEENY, jeeny, petra, false, true))
        assertFalse(PreClickVerificationPolicy.allows(true, TaxiApp.PETRA_RIDE, jeeny, jeeny, false, true))
        assertFalse(PreClickVerificationPolicy.allows(true, TaxiApp.JEENY, jeeny, jeeny, true, true))
        assertFalse(PreClickVerificationPolicy.allows(true, TaxiApp.JEENY, jeeny, jeeny, false, false))
    }
}

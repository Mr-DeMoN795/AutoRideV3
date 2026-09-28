package com.example.service

import com.example.cancel.CancelPackagePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Pure unit tests for the single-selected-taxi-app policy. No Android dependencies — the full
// required matrix from the chooser spec and the Petra test-app package matrix are covered here.
class TaxiAppPolicyTest {

    private fun allows(selected: TaxiApp, pkg: String?): Boolean =
        TaxiAppPolicy.allowsPackage(pkg, TaxiAppPolicy.allowedPackagesFor(selected))

    // The combined funnel the service applies before OrderScanner: the package must be allowed for
    // the selection/build environment AND automation must be ready for that exact package.
    // isDebug mirrors BuildConfig.DEBUG (true for debug/test builds, false for release).
    private fun scanReady(selected: TaxiApp, pkg: String?, isDebug: Boolean): Boolean =
        TaxiAppPolicy.mayReachScanner(selected, pkg, isDebug)

    // Verified Petra Ride Captain package. Package names are case-sensitive — this exact string
    // must be used, never a lowercased or guessed variant.
    private val PETRA_RIDE_PACKAGE = "com.PetraRide_Captain"

    // --- Required chooser matrix -------------------------------------------

    @Test
    fun `Selected JEENY plus Jeeny package ALLOW`() {
        assertTrue(allows(TaxiApp.JEENY, CancelPackagePolicy.JEENY_PACKAGE))
        assertEquals(CancelPackagePolicy.JEENY_PACKAGE, "me.com.easytaxista")
    }

    @Test
    fun `Verified Petra package constant is exact`() {
        assertEquals(PETRA_RIDE_PACKAGE, TaxiApp.PETRA_RIDE.canonicalPackage)
        assertEquals(PETRA_RIDE_PACKAGE, TaxiAppPolicy.PETRA_RIDE_PACKAGE)
    }

    @Test
    fun `Petra test package constant is exact and distinct from the real package`() {
        assertEquals("com.aistudio.petraride.kapzmv", TaxiAppPolicy.PETRA_TEST_PACKAGE)
        assertNotEquals(TaxiAppPolicy.PETRA_TEST_PACKAGE, TaxiAppPolicy.PETRA_RIDE_PACKAGE)
        assertNotEquals(TaxiAppPolicy.PETRA_TEST_PACKAGE, TaxiAppPolicy.TEST_TAXI_PACKAGE)
    }

    @Test
    fun `Selected JEENY plus Petra package DENY`() {
        assertFalse(allows(TaxiApp.JEENY, PETRA_RIDE_PACKAGE))
    }

    @Test
    fun `Selected PETRA plus Petra package ALLOW at package policy level`() {
        assertTrue(allows(TaxiApp.PETRA_RIDE, PETRA_RIDE_PACKAGE))
    }

    @Test
    fun `Selected PETRA plus Jeeny package DENY`() {
        assertFalse(allows(TaxiApp.PETRA_RIDE, CancelPackagePolicy.JEENY_PACKAGE))
    }

    @Test
    fun `Selected JEENY plus random app DENY`() {
        assertFalse(allows(TaxiApp.JEENY, "com.random.someapp"))
    }

    @Test
    fun `Selected PETRA plus random app DENY`() {
        assertFalse(allows(TaxiApp.PETRA_RIDE, "com.random.someapp"))
    }

    // --- Default / migration behavior ---------------------------------------

    @Test
    fun `No saved preference resolves to JEENY`() {
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve(null))
    }

    @Test
    fun `Empty stored preference resolves to JEENY`() {
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve(""))
    }

    @Test
    fun `Corrupted or unknown stored preference resolves to JEENY`() {
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve("garbage"))
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve("undefined"))
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve("preferences"))
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve("petra_ride"))
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve("PERA_RIDE"))
        assertEquals(TaxiApp.JEENY, TaxiAppPolicy.resolve("  JEENY  "))
    }

    @Test
    fun `Exact PETRA_RIDE stored value resolves to PETRA_RIDE`() {
        assertEquals(TaxiApp.PETRA_RIDE, TaxiAppPolicy.resolve(TaxiApp.PETRA_RIDE.name))
    }

    @Test
    fun `Exact ALL_SUPPORTED stored value resolves to ALL_SUPPORTED`() {
        assertEquals(TaxiApp.ALL_SUPPORTED, TaxiAppPolicy.resolve(TaxiApp.ALL_SUPPORTED.name))
    }

    @Test
    fun `ALL_SUPPORTED admits both production packages and denies unsupported packages`() {
        assertTrue(scanReady(TaxiApp.ALL_SUPPORTED, CancelPackagePolicy.JEENY_PACKAGE, false))
        assertTrue(scanReady(TaxiApp.ALL_SUPPORTED, PETRA_RIDE_PACKAGE, false))
        assertFalse(scanReady(TaxiApp.ALL_SUPPORTED, "com.random.someapp", false))
    }

    @Test
    fun `ALL_SUPPORTED admits Petra TEST and MockTaxi only in debug`() {
        assertTrue(scanReady(TaxiApp.ALL_SUPPORTED, TaxiAppPolicy.PETRA_TEST_PACKAGE, true))
        assertTrue(scanReady(TaxiApp.ALL_SUPPORTED, TaxiAppPolicy.TEST_TAXI_PACKAGE, true))
        assertFalse(scanReady(TaxiApp.ALL_SUPPORTED, TaxiAppPolicy.PETRA_TEST_PACKAGE, false))
        assertFalse(scanReady(TaxiApp.ALL_SUPPORTED, TaxiAppPolicy.TEST_TAXI_PACKAGE, false))
    }

    // --- Own package / null safety -------------------------------------------

    @Test
    fun `Own Auto Ride package always DENY regardless of selection`() {
        assertFalse(allows(TaxiApp.JEENY, CancelPackagePolicy.OWN_APP_PACKAGE))
        assertFalse(allows(TaxiApp.PETRA_RIDE, CancelPackagePolicy.OWN_APP_PACKAGE))
        assertFalse(scanReady(TaxiApp.JEENY, CancelPackagePolicy.OWN_APP_PACKAGE, true))
        assertFalse(scanReady(TaxiApp.PETRA_RIDE, CancelPackagePolicy.OWN_APP_PACKAGE, true))
        assertFalse(scanReady(TaxiApp.PETRA_RIDE, CancelPackagePolicy.OWN_APP_PACKAGE, false))
    }

    @Test
    fun `Null package always DENY`() {
        assertFalse(allows(TaxiApp.JEENY, null))
        assertFalse(allows(TaxiApp.PETRA_RIDE, null))
        assertFalse(scanReady(TaxiApp.JEENY, null, true))
        assertFalse(scanReady(TaxiApp.PETRA_RIDE, null, true))
    }

    // --- Single-selection invariant ------------------------------------------

    @Test
    fun `Allowed set never contains more than one package`() {
        assertTrue(TaxiAppPolicy.allowedPackagesFor(TaxiApp.JEENY).size <= 1)
        assertTrue(TaxiAppPolicy.allowedPackagesFor(TaxiApp.PETRA_RIDE).size <= 1)
    }

    @Test
    fun `Jeeny and Petra packages are distinct`() {
        assertNotEquals(
            TaxiApp.JEENY.canonicalPackage,
            TaxiApp.PETRA_RIDE.canonicalPackage
        )
    }

    // --- Petra test-app matrix (scan funnel) ---------------------------------

    @Test
    fun `DEBUG JEENY Jeeny scans`() {
        assertTrue(scanReady(TaxiApp.JEENY, CancelPackagePolicy.JEENY_PACKAGE, true))
    }

    @Test
    fun `RELEASE JEENY Jeeny scans`() {
        assertTrue(scanReady(TaxiApp.JEENY, CancelPackagePolicy.JEENY_PACKAGE, false))
    }

    @Test
    fun `DEBUG JEENY Petra real does not scan`() {
        assertFalse(scanReady(TaxiApp.JEENY, PETRA_RIDE_PACKAGE, true))
    }

    @Test
    fun `DEBUG JEENY Petra test does not scan`() {
        assertFalse(scanReady(TaxiApp.JEENY, "com.aistudio.petraride.kapzmv", true))
    }

    @Test
    fun `DEBUG JEENY MockTaxi scans - debug test app preserved`() {
        assertTrue(scanReady(TaxiApp.JEENY, "com.example.mocktaxi", true))
    }

    @Test
    fun `RELEASE JEENY MockTaxi does not scan`() {
        assertFalse(scanReady(TaxiApp.JEENY, "com.example.mocktaxi", false))
    }

    @Test
    fun `DEBUG PETRA Jeeny does not scan`() {
        assertFalse(scanReady(TaxiApp.PETRA_RIDE, CancelPackagePolicy.JEENY_PACKAGE, true))
    }

    @Test
    fun `DEBUG PETRA real Petra package scans`() {
        assertTrue(TaxiAppPolicy.isTargetAllowed(TaxiApp.PETRA_RIDE, PETRA_RIDE_PACKAGE, true))
        assertTrue(
            TaxiAppPolicy.isAutomationReadyForPackage(TaxiApp.PETRA_RIDE, PETRA_RIDE_PACKAGE, true)
        )
        assertTrue(scanReady(TaxiApp.PETRA_RIDE, PETRA_RIDE_PACKAGE, true))
    }

    @Test
    fun `RELEASE PETRA real Petra package scans`() {
        assertTrue(TaxiAppPolicy.isTargetAllowed(TaxiApp.PETRA_RIDE, PETRA_RIDE_PACKAGE, false))
        assertTrue(
            TaxiAppPolicy.isAutomationReadyForPackage(TaxiApp.PETRA_RIDE, PETRA_RIDE_PACKAGE, false)
        )
        assertTrue(scanReady(TaxiApp.PETRA_RIDE, PETRA_RIDE_PACKAGE, false))
    }

    @Test
    fun `DEBUG PETRA Petra test package scans`() {
        assertTrue(scanReady(TaxiApp.PETRA_RIDE, "com.aistudio.petraride.kapzmv", true))
    }

    @Test
    fun `RELEASE PETRA Petra test package does not scan`() {
        assertFalse(
            TaxiAppPolicy.isTargetAllowed(TaxiApp.PETRA_RIDE, "com.aistudio.petraride.kapzmv", false)
        )
        assertFalse(scanReady(TaxiApp.PETRA_RIDE, "com.aistudio.petraride.kapzmv", false))
    }

    @Test
    fun `DEBUG PETRA MockTaxi allowed at package level but never scans`() {
        // MockTaxi keeps its debug package allowance under any selection, but its automation track
        // belongs to JEENY only — under PETRA selection it stays blocked before OrderScanner.
        assertTrue(TaxiAppPolicy.isTargetAllowed(TaxiApp.PETRA_RIDE, "com.example.mocktaxi", true))
        assertFalse(scanReady(TaxiApp.PETRA_RIDE, "com.example.mocktaxi", true))
    }

    @Test
    fun `DEBUG PETRA random app does not scan`() {
        assertFalse(scanReady(TaxiApp.PETRA_RIDE, "com.random.someapp", true))
    }

    @Test
    fun `RELEASE PETRA random app does not scan`() {
        assertFalse(scanReady(TaxiApp.PETRA_RIDE, "com.random.someapp", false))
    }

    // --- Petra test package isolation (never widens other selections) ----------

    @Test
    fun `Petra REAL and Petra TEST both scan only under PETRA selection`() {
        assertTrue(
            "Real Captain package reaches the scanner under PETRA selection in both environments",
            scanReady(TaxiApp.PETRA_RIDE, PETRA_RIDE_PACKAGE, true) &&
                scanReady(TaxiApp.PETRA_RIDE, PETRA_RIDE_PACKAGE, false)
        )
        assertTrue(
            "Petra test package IS scan-ready exactly in DEBUG + PETRA selection",
            scanReady(TaxiApp.PETRA_RIDE, "com.aistudio.petraride.kapzmv", true)
        )
        assertFalse(
            "Petra test package must not scan in release or under another selection",
            scanReady(TaxiApp.PETRA_RIDE, "com.aistudio.petraride.kapzmv", false) ||
                scanReady(TaxiApp.JEENY, "com.aistudio.petraride.kapzmv", true)
        )
        assertFalse(
            "Jeeny selection must never reach any Petra package",
            scanReady(TaxiApp.JEENY, PETRA_RIDE_PACKAGE, true) ||
                scanReady(TaxiApp.JEENY, PETRA_RIDE_PACKAGE, false)
        )
        assertFalse(
            "MockTaxi stays on the JEENY automation track, never PETRA",
            scanReady(TaxiApp.PETRA_RIDE, "com.example.mocktaxi", true) ||
                scanReady(TaxiApp.PETRA_RIDE, "com.example.mocktaxi", false)
        )
    }

    // --- Automation readiness ------------------------------------------

    @Test
    fun `Jeeny and Petra Ride are both automation ready`() {
        assertTrue(TaxiAppPolicy.isAutomationReady(TaxiApp.JEENY))
        assertTrue(TaxiAppPolicy.isAutomationReady(TaxiApp.PETRA_RIDE))
    }
}

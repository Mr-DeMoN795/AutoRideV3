package com.example.service

import com.example.cancel.CancelPackagePolicy

// Taxi app selection model for Auto Ride's order scanning.
//
// JEENY and PETRA_RIDE keep their exclusive package gates. ALL_SUPPORTED admits both known
// production packages through the same scanner/event architecture; unsupported packages are
// ignored BEFORE parsing.
//
// Petra Ride automation is implemented: the real Captain package (com.PetraRide_Captain) is
// scan-ready in every environment, and the dedicated Petra Ride TEST simulator
// (com.aistudio.petraride.kapzmv) is additionally admitted in DEBUG builds only. Package isolation
// stays strict — only the selected taxi app may ever reach its scanner.
enum class TaxiApp(val canonicalPackage: String) {
    JEENY(CancelPackagePolicy.JEENY_PACKAGE),

    PETRA_RIDE(TaxiAppPolicy.PETRA_RIDE_PACKAGE),

    ALL_SUPPORTED("")
}

object TaxiAppPolicy {

    // Petra Ride Captain package, verified from the installed app. Package name is case-sensitive
    // and must match exactly. Petra Ride automation is enabled for this real package (see
    // isAutomationReadyForPackage).
    const val PETRA_RIDE_PACKAGE = "com.PetraRide_Captain"

    // Petra Ride TEST simulator package ("kapzmv" build variant). DEBUG builds only: lets the test
    // app be scanned/parsed/clicked alongside the real Captain package. RELEASE never allows it,
    // and it never affects the real Petra Ride admission decision.
    const val PETRA_TEST_PACKAGE = "com.aistudio.petraride.kapzmv"

    // Shared test taxi app used for local order simulation ("Auto Ride Tester"). DEBUG builds only,
    // and its automation track belongs to JEENY — under PETRA selection it stays blocked before the
    // scanner.
    const val TEST_TAXI_PACKAGE = "com.example.mocktaxi"

    // Resolves the persisted preference string to the active taxi selection mode.
    // null / unknown / corrupted values always fall back to JEENY, which preserves the current
    // behavior of every existing installation without requiring any migration write.
    fun resolve(stored: String?): TaxiApp = when (stored) {
        TaxiApp.PETRA_RIDE.name -> TaxiApp.PETRA_RIDE
        TaxiApp.ALL_SUPPORTED.name -> TaxiApp.ALL_SUPPORTED
        else -> TaxiApp.JEENY
    }

    // Production package set allowed by the selected mode.
    fun allowedPackagesFor(selected: TaxiApp): Set<String> = when (selected) {
        TaxiApp.JEENY -> setOf(CancelPackagePolicy.JEENY_PACKAGE)
        TaxiApp.PETRA_RIDE -> setOf(PETRA_RIDE_PACKAGE)
        TaxiApp.ALL_SUPPORTED -> setOf(CancelPackagePolicy.JEENY_PACKAGE, PETRA_RIDE_PACKAGE)
    }

    // Whether a single package is allowed under the given allowed set. Non-null and present in the
    // allowed set only — never our own Auto Ride package (defense in depth, in addition to the
    // service's own self-package checks on every scan path).
    fun allowsPackage(pkg: String?, allowed: Set<String>): Boolean =
        pkg != null && pkg in allowed && pkg != CancelPackagePolicy.OWN_APP_PACKAGE

    // True once a taxi app's scanning pipeline is implemented. Petra Ride automation is implemented,
    // so both selections report ready. The service applies the per-package variant
    // (isAutomationReadyForPackage) so a test simulator never enables the real Petra Ride package
    // outside the intended environment.
    fun isAutomationReady(selected: TaxiApp): Boolean =
        selected == TaxiApp.JEENY || selected == TaxiApp.PETRA_RIDE || selected == TaxiApp.ALL_SUPPORTED

    // Package gate for the current selection + build environment: admits the selected app's
    // canonical (production) package, or — in DEBUG builds only — one of the selection's debug test
    // packages. Never our own Auto Ride package.
    fun isTargetAllowed(selected: TaxiApp, pkg: String?, isDebug: Boolean): Boolean {
        if (pkg == null || pkg == CancelPackagePolicy.OWN_APP_PACKAGE) return false
        if (pkg in allowedPackagesFor(selected)) return true
        return isDebug && pkg in debugTestPackagesFor(selected)
    }

    // Per-package, per-environment automation readiness. The real Petra Ride package is ready in
    // every environment; the Petra Ride TEST simulator is ready only in DEBUG builds. MockTaxi is
    // ready only while JEENY is selected (its automation track belongs to Jeeny).
    fun isAutomationReadyForPackage(selected: TaxiApp, pkg: String?, isDebug: Boolean): Boolean =
        when (selected) {
            TaxiApp.JEENY ->
                pkg == CancelPackagePolicy.JEENY_PACKAGE || (isDebug && pkg == TEST_TAXI_PACKAGE)
            TaxiApp.PETRA_RIDE ->
                pkg == PETRA_RIDE_PACKAGE || (isDebug && pkg == PETRA_TEST_PACKAGE)
            TaxiApp.ALL_SUPPORTED ->
                pkg == CancelPackagePolicy.JEENY_PACKAGE ||
                    pkg == PETRA_RIDE_PACKAGE ||
                    (isDebug && (pkg == PETRA_TEST_PACKAGE || pkg == TEST_TAXI_PACKAGE))
        }

    // The single funnel applied by BOTH the accessibility-event scanner and the fallback periodic
    // scanner before OrderScanner runs: the package must be allowed for the selection/environment
    // AND its automation pipeline must be ready for that exact package. This conjunction keeps a
    // test/simulator package from ever widening access to the real production taxi app.
    fun mayReachScanner(selected: TaxiApp, pkg: String?, isDebug: Boolean): Boolean =
        isTargetAllowed(selected, pkg, isDebug) &&
            isAutomationReadyForPackage(selected, pkg, isDebug)

    // Debug-only packages that may still be scanned for a given selection. MockTaxi stays available
    // under any selection at the package level (existing debug behavior); the Petra Ride test
    // simulator is additionally available under PETRA_RIDE.
    private fun debugTestPackagesFor(selected: TaxiApp): Set<String> =
        when (selected) {
            TaxiApp.JEENY -> setOf(TEST_TAXI_PACKAGE)
            TaxiApp.PETRA_RIDE -> setOf(TEST_TAXI_PACKAGE, PETRA_TEST_PACKAGE)
            TaxiApp.ALL_SUPPORTED -> setOf(TEST_TAXI_PACKAGE, PETRA_TEST_PACKAGE)
        }

    fun sourceTaxiForPackage(pkg: String?): TaxiApp? = when (pkg) {
        CancelPackagePolicy.JEENY_PACKAGE, TEST_TAXI_PACKAGE -> TaxiApp.JEENY
        PETRA_RIDE_PACKAGE, PETRA_TEST_PACKAGE -> TaxiApp.PETRA_RIDE
        else -> null
    }
}

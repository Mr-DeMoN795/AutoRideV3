package com.example.service

import com.example.cancel.CancelPackagePolicy

enum class TaxiApp(val canonicalPackage: String) {
    JEENY(CancelPackagePolicy.JEENY_PACKAGE),
    PETRA_RIDE(TaxiAppPolicy.PETRA_RIDE_PACKAGE),
    ALL_SUPPORTED("")
}

object TaxiAppPolicy {
    const val PETRA_RIDE_PACKAGE = "com.PetraRide_Captain"
    const val PETRA_TEST_PACKAGE = "com.aistudio.petraride.kapzmv"
    const val TEST_TAXI_PACKAGE = "com.example.mocktaxi"

    fun resolve(stored: String?): TaxiApp = when (stored) {
        TaxiApp.PETRA_RIDE.name -> TaxiApp.PETRA_RIDE
        TaxiApp.ALL_SUPPORTED.name -> TaxiApp.ALL_SUPPORTED
        else -> TaxiApp.JEENY
    }

    fun allowedPackagesFor(selected: TaxiApp): Set<String> = when (selected) {
        TaxiApp.JEENY -> setOf(CancelPackagePolicy.JEENY_PACKAGE)
        TaxiApp.PETRA_RIDE -> setOf(PETRA_RIDE_PACKAGE)
        TaxiApp.ALL_SUPPORTED -> setOf(CancelPackagePolicy.JEENY_PACKAGE, PETRA_RIDE_PACKAGE)
    }

    fun allowsPackage(pkg: String?, allowed: Set<String>): Boolean =
        pkg != null && pkg in allowed && pkg != CancelPackagePolicy.OWN_APP_PACKAGE

    fun isAutomationReady(selected: TaxiApp): Boolean =
        selected == TaxiApp.JEENY || selected == TaxiApp.PETRA_RIDE || selected == TaxiApp.ALL_SUPPORTED

    fun isTargetAllowed(selected: TaxiApp, pkg: String?, isDebug: Boolean): Boolean {
        if (pkg == null || pkg == CancelPackagePolicy.OWN_APP_PACKAGE) return false
        if (pkg in allowedPackagesFor(selected)) return true
        return isDebug && pkg in debugTestPackagesFor(selected)
    }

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

    fun mayReachScanner(selected: TaxiApp, pkg: String?, isDebug: Boolean): Boolean =
        isTargetAllowed(selected, pkg, isDebug) &&
            isAutomationReadyForPackage(selected, pkg, isDebug)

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

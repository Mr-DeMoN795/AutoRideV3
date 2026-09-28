package com.example.service

import android.content.Context
import com.example.BuildConfig

// The package gate used by the accessibility-event scanner and the fallback periodic scanner's
// pre-checks (the authoritative automation funnel before OrderScanner lives in
// TaxiAppPolicy.mayReachScanner, applied inside scanAndAcceptOrder).
//
// The decision logic — including the debug-only admission of the MockTaxi test app and the Petra
// Ride test simulator — is centralized in TaxiAppPolicy (a pure, unit-tested object); this object
// only adapts it to the Android context + BuildConfig.DEBUG.
object SupportedTaxiPackages {

    // Test taxi app used for local order simulation ("Auto Ride Tester"). Debug builds only.
    const val TEST_TAXI_PACKAGE = TaxiAppPolicy.TEST_TAXI_PACKAGE

    // True when the given package passes the package gate for the current selection. Our own Auto
    // Ride package is always rejected (also enforced separately in the service).
    fun isAllowed(context: Context, pkg: String?): Boolean =
        TaxiAppPolicy.isTargetAllowed(TaxiAppPrefs.read(context), pkg, BuildConfig.DEBUG)
}
package com.example.service

import com.example.cancel.CancelPackagePolicy

// The exclusive allowlist of taxi apps Auto Ride scans for orders. Every other package is
// deliberately ignored BEFORE the expensive OrderScanner traversal runs. Add confirmed package
// names here (never duplicate the raw string elsewhere).
object SupportedTaxiPackages {

    // Test taxi app used for local order simulation ("Auto Ride Tester").
    const val TEST_TAXI_PACKAGE = "com.example.mocktaxi"

    val packages: Set<String> = setOf(
        CancelPackagePolicy.JEENY_PACKAGE,
        TEST_TAXI_PACKAGE
    )
}
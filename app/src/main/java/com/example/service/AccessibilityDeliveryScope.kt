package com.example.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import com.example.BuildConfig
import com.example.cancel.CancelPackagePolicy

/** Owns Android-level Accessibility event scoping for the rebuilt runtime. */
object AccessibilityDeliveryScope {
    fun apply(service: AccessibilityService, selected: TaxiApp, isDebug: Boolean = BuildConfig.DEBUG) {
        val info = service.serviceInfo ?: return
        info.eventTypes =
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        info.notificationTimeout = 0L
        info.packageNames = packagesFor(selected, isDebug)
        service.serviceInfo = info
    }

    internal fun packagesFor(selected: TaxiApp, isDebug: Boolean): Array<String> = when (selected) {
        TaxiApp.JEENY -> if (isDebug) {
            arrayOf(CancelPackagePolicy.JEENY_PACKAGE, TaxiAppPolicy.TEST_TAXI_PACKAGE)
        } else {
            arrayOf(CancelPackagePolicy.JEENY_PACKAGE)
        }
        TaxiApp.PETRA_RIDE -> if (isDebug) {
            arrayOf(TaxiAppPolicy.PETRA_RIDE_PACKAGE, TaxiAppPolicy.PETRA_TEST_PACKAGE)
        } else {
            arrayOf(TaxiAppPolicy.PETRA_RIDE_PACKAGE)
        }
        TaxiApp.ALL_SUPPORTED -> if (isDebug) {
            arrayOf(
                CancelPackagePolicy.JEENY_PACKAGE,
                TaxiAppPolicy.PETRA_RIDE_PACKAGE,
                TaxiAppPolicy.TEST_TAXI_PACKAGE,
                TaxiAppPolicy.PETRA_TEST_PACKAGE
            )
        } else {
            arrayOf(CancelPackagePolicy.JEENY_PACKAGE, TaxiAppPolicy.PETRA_RIDE_PACKAGE)
        }
    }
}

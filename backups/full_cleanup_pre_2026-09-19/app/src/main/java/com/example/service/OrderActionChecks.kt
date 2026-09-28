package com.example.service

import android.content.SharedPreferences

/** Evidence required before interpreting a false rule match as a Reject decision. */
object OrderActionChecks {
    fun fieldsReady(priceRequired: Boolean, timeRequired: Boolean, price: Number?, time: Number?): Boolean =
        (price != null || time != null) && (!priceRequired || price != null) && (!timeRequired || time != null)

    fun fieldsReady(prefs: SharedPreferences, price: Number?, time: Number?): Boolean = fieldsReady(
        true, prefs.getBoolean("is_time_enabled", true), price, time
    )

    // Snapshot-based overload used by the hot funnels (Stage 3): no SharedPreferences reads per
    // scan. Identical requirement logic — proven equivalent by ScanConfigSnapshotTest.
    // Price is always required (Price Condition is always enabled); time is only required when the
    // ETA condition is enabled.
    fun fieldsReady(snapshot: ScanConfigSnapshot, price: Number?, time: Number?): Boolean =
        fieldsReady(true, snapshot.isTimeEnabled, price, time)

    fun sameOrder(expectedMode: TaxiApp, currentMode: TaxiApp, expectedPackage: String,
                  currentPackage: String?, expectedId: String, currentId: String): Boolean =
        expectedMode == currentMode && expectedPackage == currentPackage && expectedId == currentId
}

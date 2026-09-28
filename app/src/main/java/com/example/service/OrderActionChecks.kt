package com.example.service

import android.content.SharedPreferences

/** Evidence required before interpreting a false rule match as a Reject decision. */
object OrderActionChecks {
    fun fieldsReady(priceRequired: Boolean, price: Number?, time: Number?): Boolean =
        (!priceRequired || price != null) && time != null

    fun fieldsReady(prefs: SharedPreferences, price: Number?, time: Number?): Boolean = fieldsReady(
        prefs.getBoolean("is_price_enabled", true),
        price,
        time
    )

    // Snapshot-based overload used by the hot funnels (Stage 3): no SharedPreferences reads per
    // scan. Identical requirement logic — proven equivalent by ScanConfigSnapshotTest.
    // Price is conditional; ETA is always required by the pre-redesign acceptance model.
    fun fieldsReady(snapshot: ScanConfigSnapshot, price: Number?, time: Number?): Boolean =
        fieldsReady(snapshot.isPriceEnabled, price, time)

    fun sameOrder(expectedMode: TaxiApp, currentMode: TaxiApp, expectedPackage: String,
                  currentPackage: String?, expectedId: String, currentId: String): Boolean =
        expectedMode == currentMode && expectedPackage == currentPackage && expectedId == currentId
}

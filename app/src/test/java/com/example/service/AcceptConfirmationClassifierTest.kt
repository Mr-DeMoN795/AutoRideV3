package com.example.service

import android.view.accessibility.AccessibilityNodeInfo
import com.example.cancel.CancelPackagePolicy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AcceptConfirmationClassifierTest {
    @Test
    fun `missing root is ambiguous`() {
        assertEquals(
            AcceptanceConfirmationPolicy.Result.AMBIGUOUS,
            AcceptConfirmationClassifier.classify(
                null, CancelPackagePolicy.JEENY_PACKAGE, "order-1",
                null, null, ScanConfigSnapshot.DEFAULTS
            )
        )
    }

    @Test
    fun `provider scan returning no snapshot cannot confirm accept`() {
        val root = AccessibilityNodeInfo.obtain().apply {
            packageName = CancelPackagePolicy.JEENY_PACKAGE
        }
        val petraOnly = ScanConfigSnapshot(
            selectedMode = TaxiApp.PETRA_RIDE,
            rejectEnabled = false,
            blockedLocations = emptySet(),
            isPriceEnabled = true,
            isPriceGreater = true,
            priceCondition = 2.50f,
            isTimeEnabled = true,
            isTimeGreater = false,
            timeCondition = 0
        )
        assertEquals(
            AcceptanceConfirmationPolicy.Result.AMBIGUOUS,
            AcceptConfirmationClassifier.classify(
                root, CancelPackagePolicy.JEENY_PACKAGE, "order-1",
                null, null, petraOnly
            )
        )
    }
}

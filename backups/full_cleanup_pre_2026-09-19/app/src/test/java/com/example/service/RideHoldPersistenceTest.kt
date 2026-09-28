package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RideHoldPersistenceTest {
    private lateinit var context: Context

    @Before
    fun clearPreferences() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `hold survives manager recreation and complete removes persisted keys`() {
        val first = RideHoldManager(SharedPreferencesRideHoldStore(context)) { 55L }
        first.onAcceptResult(true, TaxiAppPolicy.PETRA_TEST_PACKAGE)

        val recreated = RideHoldManager(SharedPreferencesRideHoldStore(context))
        assertTrue(recreated.isOnHold)
        assertEquals(TaxiApp.PETRA_RIDE, recreated.state.sourceTaxi)
        assertEquals(55L, recreated.state.acceptedAt)
        assertFalse(
            TaxiActionSafety(recreated).tryAcquire(
                true, TaxiApp.ALL_SUPPORTED, "me.com.easytaxista", true
            )
        )

        recreated.completeRide()
        assertFalse(RideHoldManager(SharedPreferencesRideHoldStore(context)).isOnHold)
    }
}

package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RideHoldPresentationTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test fun `ALL_SUPPORTED HOLD dashboard EN shows English popup`() {
        assertTrue(RideHoldPresentation.shouldShow(TaxiApp.ALL_SUPPORTED))
        assertEquals("Auto Ride is on hold", RideHoldPresentation.resolve(context, "en", TaxiApp.JEENY).title)
    }

    @Test fun `ALL_SUPPORTED HOLD dashboard AR shows Arabic popup`() {
        assertTrue(RideHoldPresentation.shouldShow(TaxiApp.ALL_SUPPORTED))
        assertEquals("أوتو رايد في وضع الانتظار", RideHoldPresentation.resolve(context, "ar", TaxiApp.JEENY).title)
    }

    @Test fun `English popup COMPLETE label is English`() {
        assertEquals("COMPLETE", RideHoldPresentation.resolve(context, "en", TaxiApp.JEENY).complete)
    }

    @Test fun `Arabic popup COMPLETE label is Arabic`() {
        assertEquals("إكمال", RideHoldPresentation.resolve(context, "ar", TaxiApp.JEENY).complete)
    }

    @Test fun `English source Jeeny is localized`() {
        assertEquals("Jeeny", RideHoldPresentation.resolve(context, "en", TaxiApp.JEENY).sourceTaxi)
    }

    @Test fun `Arabic source Jeeny is localized`() {
        assertEquals("جيني", RideHoldPresentation.resolve(context, "ar", TaxiApp.JEENY).sourceTaxi)
    }

    @Test fun `English source Petra is localized`() {
        assertEquals("Petra Ride", RideHoldPresentation.resolve(context, "en", TaxiApp.PETRA_RIDE).sourceTaxi)
    }

    @Test fun `Arabic source Petra is localized`() {
        assertEquals("بترا رايد", RideHoldPresentation.resolve(context, "ar", TaxiApp.PETRA_RIDE).sourceTaxi)
    }

    @Test fun `JEENY-only EN has no HOLD popup`() {
        assertFalse(RideHoldPresentation.shouldShow(TaxiApp.JEENY))
    }

    @Test fun `JEENY-only AR has no HOLD popup`() {
        assertFalse(RideHoldPresentation.shouldShow(TaxiApp.JEENY))
    }

    @Test fun `PETRA_RIDE-only EN has no HOLD popup`() {
        assertFalse(RideHoldPresentation.shouldShow(TaxiApp.PETRA_RIDE))
    }

    @Test fun `PETRA_RIDE-only AR has no HOLD popup`() {
        assertFalse(RideHoldPresentation.shouldShow(TaxiApp.PETRA_RIDE))
    }

    @Test fun `recreating after dashboard AR to EN uses English resources`() {
        assertEquals("أوتو رايد في وضع الانتظار", RideHoldPresentation.resolve(context, "ar", TaxiApp.JEENY).title)
        assertEquals("Auto Ride is on hold", RideHoldPresentation.resolve(context, "en", TaxiApp.JEENY).title)
    }

    @Test fun `recreating after dashboard EN to AR uses Arabic resources`() {
        assertEquals("Auto Ride is on hold", RideHoldPresentation.resolve(context, "en", TaxiApp.JEENY).title)
        assertEquals("أوتو رايد في وضع الانتظار", RideHoldPresentation.resolve(context, "ar", TaxiApp.JEENY).title)
    }
}

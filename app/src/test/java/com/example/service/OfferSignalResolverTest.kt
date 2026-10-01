package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class OfferSignalResolverTest {
    private fun id(suffix: String) = "com.example.mocktaxi:id/$suffix"
    private fun resolveId(suffix: String) = OfferSignalResolver.resolve(id(suffix), null, null)
    private fun resolveText(text: String) = OfferSignalResolver.resolve(null, text, null)

    @Test fun `accept aliases use exact semantic tokens and labels`() {
        assertEquals(OfferSignal.ACCEPT, resolveId("accept_button"))
        assertEquals(OfferSignal.ACCEPT, resolveId("btn-accept"))
        assertEquals(OfferSignal.ACCEPT, resolveText("Accept offer"))
        assertEquals(OfferSignal.ACCEPT, resolveText("قبول"))
    }

    @Test fun `reject aliases exclude cancel`() {
        assertEquals(OfferSignal.REJECT, resolveId("reject_button"))
        assertEquals(OfferSignal.REJECT, resolveId("btn_decline"))
        assertEquals(OfferSignal.REJECT, resolveText("Reject"))
        assertEquals(OfferSignal.REJECT, resolveText("رفض"))
        assertEquals(OfferSignal.UNKNOWN, resolveText("Cancel"))
    }

    @Test fun `price aliases use the production price parser`() {
        assertEquals(OfferSignal.PRICE, resolveId("estimated_trip_price"))
        assertEquals(OfferSignal.PRICE, resolveId("fare"))
        assertEquals(OfferSignal.PRICE, resolveId("estimated_fare"))
        assertNotNull(ProductShellAccessibilityService.parsePriceMinorUnits("12.50 JOD"))
    }

    @Test fun `same-node currency-backed amounts are price signals`() {
        for (raw in listOf(
            "1.95 JOD", "JOD 1.95",
            "1.95 JD", "JD 1.95",
            "1.95 د.أ", "د.أ 1.95",
            "1.95 د.ا", "د.ا 1.95",
            "1.95 دينار", "دينار 1.95",
            "1.95 دينار أردني", "دينار أردني 1.95",
            "1.95 Jordanian Dinar", "Jordanian Dinar 1.95",
            "١٫٩٥ د.أ", "د.أ ١٫٩٥",
            "١,٩٥ JOD", "JOD ١,٩٥"
        )) {
            assertEquals("Expected PRICE for $raw", OfferSignal.PRICE, resolveText(raw))
            assertEquals("Expected 195 minor units for $raw", 195, ProductShellAccessibilityService.parsePriceMinorUnits(raw))
        }
    }

    @Test fun `currency labels are exact and token safe`() {
        for (currency in listOf("JOD", "JD", "د.أ", "د.ا", "دينار", "دينار أردني", "Jordanian Dinar")) {
            assertEquals(OfferSignal.CURRENCY, resolveText(currency))
        }
        assertEquals(OfferSignal.UNKNOWN, resolveText("JODAN STREET"))
        assertEquals(OfferSignal.UNKNOWN, resolveText("JODAN STREET 1.95"))
        assertEquals(OfferSignal.UNKNOWN, resolveText("MYJDAPP 1.95"))
    }

    @Test fun `prose numbers ETA distance and arbitrary numbers are not flexible prices`() {
        for (raw in listOf(
            "Building 12", "Street 20", "Gate 5", "Apartment 7", "Order 123",
            "Phone 0791234567", "1.8 km", "1.8 كم", "يبعد 1.8 كم"
        )) {
            assertEquals(OfferSignal.UNKNOWN, resolveText(raw))
            assertEquals(false, OfferSignalResolver.isStandaloneAmount(raw))
        }
        assertEquals(OfferSignal.ETA, resolveText("5 minutes"))
        assertEquals(OfferSignal.ETA, resolveText("يبعد 6 دقائق"))
        assertEquals(6, ProductShellAccessibilityService.parseEtaMinutes("يبعد 6 دقائق"))
        assertEquals(false, OfferSignalResolver.isStandaloneAmount("5 minutes"))
        assertEquals(OfferSignal.UNKNOWN, resolveText("12.50"))
        assertEquals(true, OfferSignalResolver.isStandaloneAmount("12.50"))
    }

    @Test fun `eta aliases and minute values use the production eta parser`() {
        assertEquals(OfferSignal.ETA, resolveId("estimated_time_to_pick_up"))
        assertEquals(OfferSignal.ETA, resolveText("5 min"))
        assertEquals(OfferSignal.ETA, resolveText("5 دقيقة"))
        assertEquals(5, ProductShellAccessibilityService.parseEtaMinutes("5 minutes"))
    }

    @Test fun `pickup and destination aliases are explicit`() {
        for (suffix in listOf("pickup", "pick_up_location", "pickup_address", "from_location", "origin")) {
            assertEquals(OfferSignal.PICKUP, resolveId(suffix))
        }
        assertEquals(OfferSignal.PICKUP, resolveText("Pick up location"))
        for (suffix in listOf("destination", "dropoff", "drop_off_location", "to_location")) {
            assertEquals(OfferSignal.DESTINATION, resolveId(suffix))
        }
        assertEquals(OfferSignal.DESTINATION, resolveText("Drop off location"))
    }

    @Test fun `random strings and buttons remain unknown`() {
        assertEquals(OfferSignal.UNKNOWN, resolveId("account_settings"))
        assertEquals(OfferSignal.UNKNOWN, resolveId("continue_button"))
        assertEquals(OfferSignal.UNKNOWN, resolveText("OK"))
        assertEquals(OfferSignal.UNKNOWN, resolveText("Yes"))
        assertEquals(OfferSignal.UNKNOWN, resolveText("Confirm"))
        assertEquals(OfferSignal.UNKNOWN, resolveText("unacceptable"))
    }
}

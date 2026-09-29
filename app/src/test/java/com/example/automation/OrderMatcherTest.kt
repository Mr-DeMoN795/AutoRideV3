package com.example.automation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderMatcherTest {

    private fun buildOrder(
        provider: Provider = Provider.JEENY,
        priceMinorUnits: Int? = 350,
        etaMinutes: Int? = 8,
        pickupText: String? = "7th Circle, Amman",
        destinationText: String? = "Abdoun, Amman",
        orderIdentity: String? = "order_123",
        acceptAvailable: Boolean = true,
        rejectAvailable: Boolean = true
    ): OrderSnapshot {
        return OrderSnapshot(
            provider = provider,
            priceMinorUnits = priceMinorUnits,
            etaMinutes = etaMinutes,
            pickupText = pickupText,
            destinationText = destinationText,
            orderIdentity = orderIdentity,
            acceptAvailable = acceptAvailable,
            rejectAvailable = rejectAvailable
        )
    }

    private fun buildSettings(
        providerMode: ProviderMode = ProviderMode.ALL_SUPPORTED,
        priceEnabled: Boolean = true,
        priceComparison: PriceComparison = PriceComparison.LESS_OR_EQUAL,
        priceThresholdMinorUnits: Int? = 500,
        timeThresholdMinutes: Int? = 15,
        blockedLocations: Set<String> = emptySet(),
        rejectNonMatching: Boolean = false,
        soundOnAccept: Boolean = true,
        autoOpenMap: Boolean = false
    ): SettingsSnapshot {
        return SettingsSnapshot(
            providerMode = providerMode,
            priceCondition = PriceCondition(
                isEnabled = priceEnabled,
                comparison = priceComparison,
                thresholdMinorUnits = priceThresholdMinorUnits
            ),
            timeCondition = TimeCondition(
                thresholdMinutes = timeThresholdMinutes
            ),
            blockedLocations = blockedLocations,
            rejectNonMatching = rejectNonMatching,
            soundOnAccept = soundOnAccept,
            autoOpenMap = autoOpenMap
        )
    }

    // -------------------------------------------------------------------------
    // canEvaluate() tests
    // -------------------------------------------------------------------------

    @Test
    fun `1 disabled price does not require order price`() {
        val settings = buildSettings(priceEnabled = false, priceThresholdMinorUnits = 500)
        val order = buildOrder(priceMinorUnits = null)
        assertTrue(OrderMatcher.canEvaluate(order, settings))
    }

    @Test
    fun `2 null price threshold does not require price`() {
        val settings = buildSettings(priceEnabled = true, priceThresholdMinorUnits = null)
        val order = buildOrder(priceMinorUnits = null)
        assertTrue(OrderMatcher.canEvaluate(order, settings))
    }

    @Test
    fun `3 configured price with null order price returns false`() {
        val settings = buildSettings(priceEnabled = true, priceThresholdMinorUnits = 400)
        val order = buildOrder(priceMinorUnits = null)
        assertFalse(OrderMatcher.canEvaluate(order, settings))
    }

    @Test
    fun `4 configured price with available price returns true when other required fields exist`() {
        val settings = buildSettings(priceEnabled = true, priceThresholdMinorUnits = 400)
        val order = buildOrder(priceMinorUnits = 350)
        assertTrue(OrderMatcher.canEvaluate(order, settings))
    }

    @Test
    fun `5 null ETA threshold does not require ETA`() {
        val settings = buildSettings(timeThresholdMinutes = null)
        val order = buildOrder(etaMinutes = null)
        assertTrue(OrderMatcher.canEvaluate(order, settings))
    }

    @Test
    fun `6 configured ETA with null order ETA returns false`() {
        val settings = buildSettings(timeThresholdMinutes = 10)
        val order = buildOrder(etaMinutes = null)
        assertFalse(OrderMatcher.canEvaluate(order, settings))
    }

    @Test
    fun `7 configured ETA with available ETA returns true`() {
        val settings = buildSettings(timeThresholdMinutes = 10)
        val order = buildOrder(etaMinutes = 7)
        assertTrue(OrderMatcher.canEvaluate(order, settings))
    }

    @Test
    fun `8 empty blockedLocations does not require pickup or destination`() {
        val settings = buildSettings(blockedLocations = emptySet())
        val order = buildOrder(pickupText = null, destinationText = null)
        assertTrue(OrderMatcher.canEvaluate(order, settings))
    }

    @Test
    fun `9 blank blocked-location entries do not require locations`() {
        val settings = buildSettings(blockedLocations = setOf("   ", ""))
        val order = buildOrder(pickupText = null, destinationText = null)
        assertTrue(OrderMatcher.canEvaluate(order, settings))
    }

    @Test
    fun `10 active blocked location does not fail canEvaluate when pickup is null`() {
        val settings = buildSettings(blockedLocations = setOf("Airport"))
        val order = buildOrder(pickupText = null, destinationText = "Abdoun")
        assertTrue(OrderMatcher.canEvaluate(order, settings))
    }

    @Test
    fun `11 active blocked location does not fail canEvaluate when destination is null`() {
        val settings = buildSettings(blockedLocations = setOf("Airport"))
        val order = buildOrder(pickupText = "7th Circle", destinationText = null)
        assertTrue(OrderMatcher.canEvaluate(order, settings))
    }

    @Test
    fun `12 active blocked locations with both locations available returns true`() {
        val settings = buildSettings(blockedLocations = setOf("Airport"))
        val order = buildOrder(pickupText = "7th Circle", destinationText = "Abdoun")
        assertTrue(OrderMatcher.canEvaluate(order, settings))
    }

    // -------------------------------------------------------------------------
    // isBlocked() tests
    // -------------------------------------------------------------------------

    @Test
    fun `isBlocked returns true when pickup contains blocked location`() {
        val settings = buildSettings(blockedLocations = setOf("Airport"))
        val order = buildOrder(
            pickupText = "Queen Alia Airport Terminal 1",
            destinationText = "7th Circle"
        )
        assertTrue(OrderMatcher.isBlocked(order, settings))
    }

    @Test
    fun `isBlocked returns true when destination contains blocked location`() {
        val settings = buildSettings(blockedLocations = setOf("Zarqa"))
        val order = buildOrder(
            pickupText = "Amman Downtown",
            destinationText = "New Zarqa Market"
        )
        assertTrue(OrderMatcher.isBlocked(order, settings))
    }

    @Test
    fun `isBlocked matching is case-insensitive`() {
        val settings = buildSettings(blockedLocations = setOf("airport"))
        val order = buildOrder(
            pickupText = "7th Circle",
            destinationText = "QUEEN ALIA AIRPORT"
        )
        assertTrue(OrderMatcher.isBlocked(order, settings))
    }

    @Test
    fun `isBlocked trims surrounding whitespace from saved blocked location`() {
        val settings = buildSettings(blockedLocations = setOf("  Salt  "))
        val order = buildOrder(
            pickupText = "Amman",
            destinationText = "Al Salt Center"
        )
        assertTrue(OrderMatcher.isBlocked(order, settings))
    }

    @Test
    fun `isBlocked ignores blank blocked entries`() {
        val settings = buildSettings(blockedLocations = setOf("   ", ""))
        val order = buildOrder(
            pickupText = "Amman",
            destinationText = "Irbid"
        )
        assertFalse(OrderMatcher.isBlocked(order, settings))
    }

    @Test
    fun `isBlocked returns false when locations are unrelated`() {
        val settings = buildSettings(blockedLocations = setOf("Airport", "Zarqa"))
        val order = buildOrder(
            pickupText = "Mecca Mall, Amman",
            destinationText = "Abdoun, Amman"
        )
        assertFalse(OrderMatcher.isBlocked(order, settings))
    }

    @Test
    fun `isBlocked returns false when blockedLocations is empty`() {
        val settings = buildSettings(blockedLocations = emptySet())
        val order = buildOrder(
            pickupText = "Airport",
            destinationText = "Zarqa"
        )
        assertFalse(OrderMatcher.isBlocked(order, settings))
    }

    // -------------------------------------------------------------------------
    // matches() tests (checks ONLY price + ETA)
    // -------------------------------------------------------------------------

    @Test
    fun `blocked location does not affect matches`() {
        val settings = buildSettings(
            priceEnabled = true,
            priceComparison = PriceComparison.LESS_OR_EQUAL,
            priceThresholdMinorUnits = 500,
            timeThresholdMinutes = 15,
            blockedLocations = setOf("Airport")
        )
        val order = buildOrder(
            priceMinorUnits = 400,
            etaMinutes = 10,
            pickupText = "Airport",
            destinationText = "7th Circle"
        )
        // matches() evaluates only price and ETA; isBlocked() handles locations
        assertTrue(OrderMatcher.matches(order, settings))
    }

    @Test
    fun `disabled price condition passes in matches`() {
        val settings = buildSettings(
            priceEnabled = false,
            priceComparison = PriceComparison.LESS_OR_EQUAL,
            priceThresholdMinorUnits = 200
        )
        val order = buildOrder(priceMinorUnits = 900)
        assertTrue(OrderMatcher.matches(order, settings))
    }

    @Test
    fun `price LESS_OR_EQUAL passing value returns true in matches`() {
        val settings = buildSettings(
            priceComparison = PriceComparison.LESS_OR_EQUAL,
            priceThresholdMinorUnits = 500
        )
        val orderEqual = buildOrder(priceMinorUnits = 500)
        val orderBelow = buildOrder(priceMinorUnits = 450)
        assertTrue(OrderMatcher.matches(orderEqual, settings))
        assertTrue(OrderMatcher.matches(orderBelow, settings))
    }

    @Test
    fun `price LESS_OR_EQUAL failing value returns false in matches`() {
        val settings = buildSettings(
            priceComparison = PriceComparison.LESS_OR_EQUAL,
            priceThresholdMinorUnits = 500
        )
        val orderAbove = buildOrder(priceMinorUnits = 501)
        assertFalse(OrderMatcher.matches(orderAbove, settings))
    }

    @Test
    fun `price GREATER_OR_EQUAL passing value returns true in matches`() {
        val settings = buildSettings(
            priceComparison = PriceComparison.GREATER_OR_EQUAL,
            priceThresholdMinorUnits = 300
        )
        val orderEqual = buildOrder(priceMinorUnits = 300)
        val orderAbove = buildOrder(priceMinorUnits = 450)
        assertTrue(OrderMatcher.matches(orderEqual, settings))
        assertTrue(OrderMatcher.matches(orderAbove, settings))
    }

    @Test
    fun `price GREATER_OR_EQUAL failing value returns false in matches`() {
        val settings = buildSettings(
            priceComparison = PriceComparison.GREATER_OR_EQUAL,
            priceThresholdMinorUnits = 300
        )
        val orderBelow = buildOrder(priceMinorUnits = 299)
        assertFalse(OrderMatcher.matches(orderBelow, settings))
    }

    @Test
    fun `ETA equal threshold returns true in matches`() {
        val settings = buildSettings(timeThresholdMinutes = 10)
        val order = buildOrder(etaMinutes = 10)
        assertTrue(OrderMatcher.matches(order, settings))
    }

    @Test
    fun `ETA below threshold returns true in matches`() {
        val settings = buildSettings(timeThresholdMinutes = 10)
        val order = buildOrder(etaMinutes = 7)
        assertTrue(OrderMatcher.matches(order, settings))
    }

    @Test
    fun `ETA above threshold returns false in matches`() {
        val settings = buildSettings(timeThresholdMinutes = 10)
        val order = buildOrder(etaMinutes = 11)
        assertFalse(OrderMatcher.matches(order, settings))
    }

    @Test
    fun `all configured price and ETA conditions passing returns true`() {
        val settings = buildSettings(
            priceEnabled = true,
            priceComparison = PriceComparison.LESS_OR_EQUAL,
            priceThresholdMinorUnits = 500,
            timeThresholdMinutes = 15
        )
        val order = buildOrder(
            priceMinorUnits = 400,
            etaMinutes = 10
        )
        assertTrue(OrderMatcher.matches(order, settings))
    }

    @Test
    fun `changing rejectNonMatching does not change matcher result`() {
        val order = buildOrder(priceMinorUnits = 400, etaMinutes = 10)
        val settingsWithReject = buildSettings(
            priceThresholdMinorUnits = 500,
            rejectNonMatching = true
        )
        val settingsWithoutReject = buildSettings(
            priceThresholdMinorUnits = 500,
            rejectNonMatching = false
        )

        assertTrue(OrderMatcher.matches(order, settingsWithReject))
        assertTrue(OrderMatcher.matches(order, settingsWithoutReject))
    }

    @Test
    fun `changing soundOnAccept does not change matcher result`() {
        val order = buildOrder(priceMinorUnits = 400, etaMinutes = 10)
        val settingsSoundOn = buildSettings(
            priceThresholdMinorUnits = 500,
            soundOnAccept = true
        )
        val settingsSoundOff = buildSettings(
            priceThresholdMinorUnits = 500,
            soundOnAccept = false
        )

        assertTrue(OrderMatcher.matches(order, settingsSoundOn))
        assertTrue(OrderMatcher.matches(order, settingsSoundOff))
    }

    @Test
    fun `changing autoOpenMap does not change matcher result`() {
        val order = buildOrder(priceMinorUnits = 400, etaMinutes = 10)
        val settingsMapOn = buildSettings(
            priceThresholdMinorUnits = 500,
            autoOpenMap = true
        )
        val settingsMapOff = buildSettings(
            priceThresholdMinorUnits = 500,
            autoOpenMap = false
        )

        assertTrue(OrderMatcher.matches(order, settingsMapOn))
        assertTrue(OrderMatcher.matches(order, settingsMapOff))
    }
}

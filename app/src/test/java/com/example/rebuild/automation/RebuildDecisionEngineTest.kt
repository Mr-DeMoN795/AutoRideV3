package com.example.rebuild.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RebuildDecisionEngineTest {

    private val config = RebuildScannerConfig(
        priceEnabled = true,
        priceGreaterOrEqual = true,
        priceThreshold = 5f,
        maxEtaSeconds = 10 * 60,
        rejectEnabled = true,
        cancellationSupported = true
    )

    @Test
    fun `matching order accepts`() {
        val result = RebuildDecisionEngine.decide(
            config,
            RebuildOrderFacts(
                price = 7f,
                etaSeconds = 8 * 60,
                locationState = RebuildLocationState.CLEAR,
                orderAgeMs = 100
            )
        )

        assertEquals(RebuildOrderAction.ACCEPT, result.action)
        assertTrue(result.conditionsMatch)
        assertTrue(result.fieldsReady)
    }

    @Test
    fun `non matching order is reject decision`() {
        val result = RebuildDecisionEngine.decide(
            config,
            RebuildOrderFacts(
                price = 3f,
                etaSeconds = 8 * 60,
                locationState = RebuildLocationState.CLEAR,
                orderAgeMs = 100
            )
        )

        assertEquals(RebuildOrderAction.REJECT, result.action)
        assertTrue(RebuildDecisionEngine.mayExecuteReject(config, result))
    }

    @Test
    fun `reject click stays disabled when user opt in is off`() {
        val disabled = config.copy(rejectEnabled = false)
        val result = RebuildDecisionEngine.decide(
            disabled,
            RebuildOrderFacts(
                price = 3f,
                etaSeconds = 8 * 60,
                locationState = RebuildLocationState.CLEAR,
                orderAgeMs = 100
            )
        )

        assertEquals(RebuildOrderAction.REJECT, result.action)
        assertFalse(RebuildDecisionEngine.mayExecuteReject(disabled, result))
    }

    @Test
    fun `blocked location is always manual`() {
        val result = RebuildDecisionEngine.decide(
            config,
            RebuildOrderFacts(
                price = 10f,
                etaSeconds = 3 * 60,
                locationState = RebuildLocationState.BLOCKED,
                orderAgeMs = 100
            )
        )

        assertEquals(RebuildOrderAction.MANUAL, result.action)
    }

    @Test
    fun `unknown location waits during grace`() {
        val result = RebuildDecisionEngine.decide(
            config,
            RebuildOrderFacts(
                price = 10f,
                etaSeconds = 3 * 60,
                locationState = RebuildLocationState.UNKNOWN,
                orderAgeMs = 500
            )
        )

        assertEquals(RebuildOrderAction.WAIT, result.action)
    }

    @Test
    fun `missing required field waits instead of rejecting`() {
        val result = RebuildDecisionEngine.decide(
            config,
            RebuildOrderFacts(
                price = 10f,
                etaSeconds = null,
                locationState = RebuildLocationState.CLEAR,
                orderAgeMs = 2_000
            )
        )

        assertEquals(RebuildOrderAction.WAIT, result.action)
        assertFalse(result.fieldsReady)
    }
}

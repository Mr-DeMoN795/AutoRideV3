package com.example.accept

import com.example.accept.AcceptanceConditions.LocationCheckResult
import com.example.accept.AcceptanceConditions.OrderAction
import com.example.rebuild.automation.RebuildDecisionEngine
import com.example.rebuild.automation.RebuildDecision
import com.example.rebuild.automation.RebuildOrderAction
import com.example.rebuild.automation.RebuildScannerConfig
import com.example.service.OrderActionChecks
import com.example.service.ScanConfigSnapshot
import com.example.service.TaxiApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Two-Decision Order Model contract tests.
//
// EVERY detected order resolves to a business decision of ACCEPT or REJECT. NO_ACTION (NONE) is no
// longer produced for a detected order. Price is optional (OFF -> ignored entirely, only ETA
// decides; ON -> comparator AND ETA must both pass). ETA is always required and Less-or-Equal.
// The reject opt-in and cancellation support only gate the EXECUTION of a REJECT, never the
// business decision itself (execution wiring is covered by the service-level tests).
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TwoDecisionOrderModelTest {

    @Test
    fun `mayExecuteReject requires BOTH reject opt-in AND cancellation support`() {
        val config = RebuildScannerConfig(
            priceEnabled = true,
            priceGreaterOrEqual = true,
            priceThreshold = 5f,
            maxEtaSeconds = 600,
            rejectEnabled = true,
            cancellationSupported = true
        )
        val decision = RebuildDecision(
            action = RebuildOrderAction.REJECT,
            conditionsMatch = false,
            fieldsReady = true
        )
        assertTrue(RebuildDecisionEngine.mayExecuteReject(config, decision))
        assertFalse(RebuildDecisionEngine.mayExecuteReject(config.copy(rejectEnabled = false), decision))
        assertFalse(RebuildDecisionEngine.mayExecuteReject(config.copy(cancellationSupported = false), decision))
        assertFalse(
            RebuildDecisionEngine.mayExecuteReject(
                config.copy(rejectEnabled = false, cancellationSupported = false), decision
            )
        )
    }

    private fun snapshot(
        priceEnabled: Boolean,
        priceGreater: Boolean = true,
        priceCondition: Float = 6f,
        rejectEnabled: Boolean = false
    ) = ScanConfigSnapshot(
        selectedMode = TaxiApp.JEENY,
        rejectEnabled = rejectEnabled,
        blockedLocations = emptySet(),
        isPriceEnabled = priceEnabled,
        isPriceGreater = priceGreater,
        priceCondition = priceCondition,
        isTimeEnabled = true,
        isTimeGreater = false,
        timeCondition = 7
    )

    private fun decide(cfg: ScanConfigSnapshot, price: Float?, time: Int?): OrderAction =
        AcceptanceConditions.decideOrder(
            existingMatch = AcceptanceConditions.matches(cfg, price, time),
            blockedMatch = false,
            rejectEnabled = cfg.rejectEnabled,
            cancellationSupported = true
        ).action

    // ---- PRICE OFF: the fare is never checked; ETA alone decides. ----

    @Test
    fun `price OFF fare present eta 4 ACCEPT`() {
        assertEquals(OrderAction.ACCEPT, decide(snapshot(priceEnabled = false), 5f, 4))
    }

    @Test
    fun `price OFF fare present eta 9 REJECT`() {
        assertEquals(OrderAction.REJECT, decide(snapshot(priceEnabled = false), 5f, 9))
    }

    @Test
    fun `price OFF fare missing eta 4 ACCEPT`() {
        assertEquals(OrderAction.ACCEPT, decide(snapshot(priceEnabled = false), null, 4))
    }

    @Test
    fun `price OFF fare missing eta 9 REJECT`() {
        assertEquals(OrderAction.REJECT, decide(snapshot(priceEnabled = false), null, 9))
    }

    @Test
    fun `price OFF ETA missing REJECT`() {
        val cfg = snapshot(priceEnabled = false)
        assertFalse(OrderActionChecks.fieldsReady(cfg, 5f, null))
        assertEquals(OrderAction.REJECT, decide(cfg, 5f, null))
        assertEquals(OrderAction.REJECT, decide(cfg, null, null))
    }

    // ---- PRICE ON: comparator (<= or >=) AND ETA (<= configuredMinutes) must both pass. ----

    @Test
    fun `price ON greater accepting fare eta 4 ACCEPT`() {
        val cfg = snapshot(priceEnabled = true, priceGreater = true, priceCondition = 6f)
        assertEquals(OrderAction.ACCEPT, decide(cfg, 7f, 4))
    }

    @Test
    fun `price ON greater failing fare eta 4 REJECT`() {
        val cfg = snapshot(priceEnabled = true, priceGreater = true, priceCondition = 6f)
        assertEquals(OrderAction.REJECT, decide(cfg, 5f, 4))
    }

    @Test
    fun `price ON less or equal accepting fare eta 4 ACCEPT`() {
        val cfg = snapshot(priceEnabled = true, priceGreater = false, priceCondition = 5f)
        assertEquals(OrderAction.ACCEPT, decide(cfg, 4f, 4))
    }

    @Test
    fun `price ON less or equal failing fare eta 4 REJECT`() {
        val cfg = snapshot(priceEnabled = true, priceGreater = false, priceCondition = 5f)
        assertEquals(OrderAction.REJECT, decide(cfg, 6f, 4))
    }

    @Test
    fun `price ON passes but ETA fails REJECT`() {
        val cfg = snapshot(priceEnabled = true, priceGreater = true, priceCondition = 6f)
        assertEquals(OrderAction.REJECT, decide(cfg, 7f, 9))
    }

    @Test
    fun `price ON required fare missing REJECT`() {
        val cfg = snapshot(priceEnabled = true, priceGreater = true, priceCondition = 6f)
        assertFalse(OrderActionChecks.fieldsReady(cfg, null, 4))
        assertEquals(OrderAction.REJECT, decide(cfg, null, 4))
    }

    @Test
    fun `price ON ETA missing despite passing fare REJECT`() {
        val cfg = snapshot(priceEnabled = true, priceGreater = true, priceCondition = 6f)
        assertFalse(OrderActionChecks.fieldsReady(cfg, 7f, null))
        assertEquals(OrderAction.REJECT, decide(cfg, 7f, null))
    }

    // ---- SAFETY ----

    // No complete detected order may ever resolve to NONE, regardless of opt-in/support flags.
    @Test
    fun `no business NONE for any complete detected order`() {
        val off = snapshot(priceEnabled = false)
        assertEquals(OrderAction.REJECT, decide(off, 5f, 9))
        assertNotEquals(OrderAction.NONE, decide(off, 5f, 9))

        val on = snapshot(priceEnabled = true, priceGreater = true, priceCondition = 6f, rejectEnabled = true)
        assertEquals(OrderAction.REJECT, decide(on, 5f, 4))
        assertNotEquals(OrderAction.NONE, decide(on, 5f, 4))
        assertEquals(OrderAction.ACCEPT, decide(on, 7f, 4))
        assertNotEquals(OrderAction.NONE, decide(on, 7f, 4))
    }

    // A matching order is always ACCEPT even when the reject opt-in is ON (never cancelled).
    @Test
    fun `matching order ACCEPT even when reject on`() {
        val cfg = snapshot(priceEnabled = true, priceGreater = true, priceCondition = 6f, rejectEnabled = true)
        assertEquals(OrderAction.ACCEPT, decide(cfg, 7f, 4))
    }

    // Location safety states are never collapsed into ACCEPT/REJECT.
    @Test
    fun `MANUAL and WAIT location safety states are preserved`() {
        val manual = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = false, locationCheck = LocationCheckResult.BLOCKED, orderAgeMs = 0L,
            locationResolutionGraceMs = 1_200L, rejectEnabled = true, cancellationSupported = true
        )
        assertEquals(OrderAction.MANUAL, manual.action)

        val wait = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = true, locationCheck = LocationCheckResult.UNKNOWN, orderAgeMs = 0L,
            locationResolutionGraceMs = 1_200L, rejectEnabled = true, cancellationSupported = true
        )
        assertEquals(OrderAction.WAIT, wait.action)
    }
}
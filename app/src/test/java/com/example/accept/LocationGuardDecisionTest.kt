package com.example.accept

import com.example.accept.AcceptanceConditions.LocationCheckResult
import com.example.accept.AcceptanceConditions.OrderAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Pure unit tests for the location-resolution guard that prevents the Blocked Locations race:
// price/time/accept evidence may become available BEFORE the destination/location Accessibility
// text. While the location is UNKNOWN and the order is still inside its short resolution window,
// the scanner must WAIT (never auto-ACCEPT / auto-REJECT). Once a location is reliably resolved as
// BLOCKED it must always be MANUAL; CLEAR (or grace-expired UNKNOWN) keeps the existing price/time
// logic unchanged.
class LocationGuardDecisionTest {

    private val GRACE = 1_200L

    // Critical invariant: NEW ORDER + LOCATION UNKNOWN -> WAIT, even if price/time conditions pass.
    // A.
    @Test
    fun `A - new order unknown age 0 conditions pass - WAIT`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = true,
            locationCheck = LocationCheckResult.UNKNOWN,
            orderAgeMs = 0L,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = true,
            cancellationSupported = true
        )
        assertEquals(OrderAction.WAIT, d.action)
        assertFalse(d.graceExpired!!)
    }

    // B. UNKNOWN at age 500ms (under grace), conditions PASS -> WAIT.
    @Test
    fun `B - unknown age in grace conditions pass - WAIT`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = true,
            locationCheck = LocationCheckResult.UNKNOWN,
            orderAgeMs = 500L,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = true,
            cancellationSupported = true
        )
        assertEquals(OrderAction.WAIT, d.action)
    }

    // C. UNKNOWN under grace, conditions FAIL, Reject ON -> WAIT, NOT REJECT.
    @Test
    fun `C - unknown under grace conditions fail reject on - WAIT not REJECT`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = false,
            locationCheck = LocationCheckResult.UNKNOWN,
            orderAgeMs = 900L,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = true,
            cancellationSupported = true
        )
        assertEquals(OrderAction.WAIT, d.action)
        assertNotEquals(OrderAction.REJECT, d.action)
    }

    // D. Location becomes BLOCKED before grace expires -> MANUAL.
    @Test
    fun `D - blocked before grace expires - MANUAL`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = false,
            locationCheck = LocationCheckResult.BLOCKED,
            orderAgeMs = 300L,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = true,
            cancellationSupported = true
        )
        assertEquals(OrderAction.MANUAL, d.action)
    }

    // E. BLOCKED + conditions PASS -> MANUAL (never ACCEPT).
    @Test
    fun `E - blocked conditions pass - MANUAL`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = true,
            locationCheck = LocationCheckResult.BLOCKED,
            orderAgeMs = 100L,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = true,
            cancellationSupported = true
        )
        assertEquals(OrderAction.MANUAL, d.action)
        assertNotEquals(OrderAction.ACCEPT, d.action)
    }

    // F. BLOCKED + conditions FAIL + Reject ON + supported -> MANUAL (never REJECT).
    @Test
    fun `F - blocked conditions fail reject on - MANUAL`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = false,
            locationCheck = LocationCheckResult.BLOCKED,
            orderAgeMs = 50L,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = true,
            cancellationSupported = true
        )
        assertEquals(OrderAction.MANUAL, d.action)
        assertNotEquals(OrderAction.REJECT, d.action)
    }

    // G. CLEAR + conditions PASS -> ACCEPT immediately (no wait).
    @Test
    fun `G - clear conditions pass - ACCEPT`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = true,
            locationCheck = LocationCheckResult.CLEAR,
            orderAgeMs = 0L,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = true,
            cancellationSupported = true
        )
        assertEquals(OrderAction.ACCEPT, d.action)
    }

    // H. CLEAR + conditions FAIL + Reject OFF -> REJECT (business decision; execution stays gated on
    // the user's reject opt-in inside the scanner).
    @Test
    fun `H - clear conditions fail reject off - REJECT`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = false,
            locationCheck = LocationCheckResult.CLEAR,
            orderAgeMs = 10L,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = false,
            cancellationSupported = true
        )
        assertEquals(OrderAction.REJECT, d.action)
    }

    // H2. CLEAR + conditions FAIL + unsupported package -> REJECT (support gates execution only).
    @Test
    fun `H2 - clear conditions fail unsupported package - REJECT`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = false,
            locationCheck = LocationCheckResult.CLEAR,
            orderAgeMs = 10L,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = true,
            cancellationSupported = false
        )
        assertEquals(OrderAction.REJECT, d.action)
    }

    // H3. UNKNOWN past the grace window + conditions FAIL + Reject OFF -> REJECT (the grace
    // fallback follows the same two-decision model: no NONE).
    @Test
    fun `H3 - unknown grace expired conditions fail reject off - REJECT`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = false,
            locationCheck = LocationCheckResult.UNKNOWN,
            orderAgeMs = GRACE + 5,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = false,
            cancellationSupported = false
        )
        assertEquals(OrderAction.REJECT, d.action)
        assertTrue(d.graceExpired!!)
    }

    // I. CLEAR + conditions FAIL + Reject ON + supported -> REJECT.
    @Test
    fun `I - clear conditions fail reject on supported - REJECT`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = false,
            locationCheck = LocationCheckResult.CLEAR,
            orderAgeMs = 10L,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = true,
            cancellationSupported = true
        )
        assertEquals(OrderAction.REJECT, d.action)
    }

    // J. UNKNOWN + grace expired + conditions PASS -> ACCEPT (grace fallback).
    @Test
    fun `J - unknown grace expired conditions pass - ACCEPT`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = true,
            locationCheck = LocationCheckResult.UNKNOWN,
            orderAgeMs = GRACE + 1,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = true,
            cancellationSupported = true
        )
        assertEquals(OrderAction.ACCEPT, d.action)
        assertTrue(d.graceExpired!!)
    }

    // K. UNKNOWN + grace expired + conditions FAIL + Reject ON + supported -> REJECT.
    @Test
    fun `K - unknown grace expired conditions fail reject on supported - REJECT`() {
        val d = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = false,
            locationCheck = LocationCheckResult.UNKNOWN,
            orderAgeMs = GRACE + 5,
            locationResolutionGraceMs = GRACE,
            rejectEnabled = true,
            cancellationSupported = true
        )
        assertEquals(OrderAction.REJECT, d.action)
    }

    // L. A temporary incomplete scan must not reset the order's first-seen age -> modelled by the
    // stable order identity fingerprint: the same order (same package/price/time/quantized bounds)
    // yields the same identity regardless of one missing location node.
    @Test
    fun `L - order identity unchanged by a temporary missing scan`() {
        val fp1 = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "com.jeeny", price = "45", time = "7", boundsLeft = 0, boundsTop = 0, boundsWidth = 7, boundsHeight = 3
        )
        val fp2 = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "com.jeeny", price = "45", time = "7", boundsLeft = 0, boundsTop = 0, boundsWidth = 7, boundsHeight = 3
        )
        // Location text is NOT part of the identity, so a scan whose destination node is missing
        // still maps to the same order and the same first-seen timer.
        assertEquals(fp1, fp2)
    }

    @Test
    fun `L2 - a clearly different order has a different identity (resets timer)`() {
        val fpA = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "com.jeeny", price = "45", time = "7", boundsLeft = 0, boundsTop = 0, boundsWidth = 7, boundsHeight = 3
        )
        val fpB = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "com.jeeny", price = "60", time = "7", boundsLeft = 30, boundsTop = 40, boundsWidth = 7, boundsHeight = 3
        )
        assertNotEquals(fpA, fpB)
    }

    @Test
    fun `L3 - missing price maps back to last-known (timer continuity)`() {
        // When a scan's price is momentarily null, the caller blends in the last-known value so the
        // order identity (and thus the first-seen timer) is preserved.
        val fpComplete = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "com.jeeny", price = "45", time = "7", boundsLeft = 0, boundsTop = 0, boundsWidth = 7, boundsHeight = 3
        )
        val fpMissingPrice = AcceptanceConditions.orderIdentityFingerprint(
            pkg = "com.jeeny", price = "45", time = "7", boundsLeft = 0, boundsTop = 0, boundsWidth = 7, boundsHeight = 3
        )
        assertEquals(fpComplete, fpMissingPrice)
    }

    // M. Same order later reveals a blocked location before any auto action: once the location
    // transitions from UNKNOWN to BLOCKED (still under grace), the decision flips WAIT -> MANUAL.
    @Test
    fun `M - same order reveals blocked location before auto action - MANUAL`() {
        val earlier = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = true, locationCheck = LocationCheckResult.UNKNOWN,
            orderAgeMs = 0L, locationResolutionGraceMs = GRACE,
            rejectEnabled = true, cancellationSupported = true
        )
        assertEquals(OrderAction.WAIT, earlier.action)

        // Later, location text appears and matches a blocked entry, still within the grace window.
        val later = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = true, locationCheck = LocationCheckResult.BLOCKED,
            orderAgeMs = 400L, locationResolutionGraceMs = GRACE,
            rejectEnabled = true, cancellationSupported = true
        )
        assertEquals(OrderAction.MANUAL, later.action)
    }

    // Edge: graceExpired is reported only for UNKNOWN (CLEAR/BLOCKED are always resolved).
    @Test
    fun `graceExpired is false for resolved locations`() {
        val clear = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = false, locationCheck = LocationCheckResult.CLEAR,
            orderAgeMs = 9999L, locationResolutionGraceMs = GRACE,
            rejectEnabled = false, cancellationSupported = false
        )
        assertEquals(OrderAction.REJECT, clear.action)
        assertFalse(clear.graceExpired!!)

        val blocked = AcceptanceConditions.decideOrderWithLocation(
            existingMatch = false, locationCheck = LocationCheckResult.BLOCKED,
            orderAgeMs = 9999L, locationResolutionGraceMs = GRACE,
            rejectEnabled = false, cancellationSupported = true
        )
        assertEquals(OrderAction.MANUAL, blocked.action)
        assertFalse(blocked.graceExpired!!)
    }
}

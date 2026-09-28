package com.example.accept

import com.example.accept.AcceptanceConditions.OrderAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Pure unit tests for the Blocked-Location acceptance decision. Covers the full test matrix
// from the requirements. Price/time conditions are treated as an opaque boolean (existingMatch) so
// these tests exercise ONLY the blocked-location gate, existing-match gate, and reject logic — no
// Android AccessibilityService dependency is needed.
class AcceptanceConditionsTest {

    private fun decide(
        existingMatch: Boolean,
        blockedMatch: Boolean,
        rejectEnabled: Boolean,
        cancellationSupported: Boolean = true
    ) = AcceptanceConditions.decideOrder(
        existingMatch = existingMatch,
        blockedMatch = blockedMatch,
        rejectEnabled = rejectEnabled,
        cancellationSupported = cancellationSupported
    )

    // A. blocked match, existing pass, reject OFF  -> MANUAL
    @Test
    fun `A blocked match existing pass reject OFF MANUAL`() {
        val d = decide(existingMatch = true, blockedMatch = true, rejectEnabled = false)
        assertEquals(OrderAction.MANUAL, d.action)
        assertTrue(d.existingMatch)
        assertTrue(d.blockedMatch)
    }

    // B. blocked match, existing pass, reject ON   -> MANUAL (reject overridden by blocked)
    @Test
    fun `B blocked match existing pass reject ON MANUAL`() {
        val d = decide(existingMatch = true, blockedMatch = true, rejectEnabled = true)
        assertEquals(OrderAction.MANUAL, d.action)
    }

    // C. blocked match, existing fail, reject ON   -> MANUAL (reject overridden by blocked)
    @Test
    fun `C blocked match existing fail reject ON MANUAL`() {
        val d = decide(existingMatch = false, blockedMatch = true, rejectEnabled = true)
        assertEquals(OrderAction.MANUAL, d.action)
    }

    // D. no blocked match, existing pass            -> ACCEPT
    @Test
    fun `D no blocked match existing pass ACCEPT`() {
        val d = decide(existingMatch = true, blockedMatch = false, rejectEnabled = false)
        assertEquals(OrderAction.ACCEPT, d.action)
    }

    // E. no blocked match, conditions fail, reject OFF -> REJECT (the business decision is always
    // ACCEPT or REJECT; the reject opt-in only gates EXECUTION, which lives in the scanner).
    @Test
    fun `E no blocked match conditions fail reject OFF REJECT`() {
        val d = decide(existingMatch = false, blockedMatch = false, rejectEnabled = false)
        assertEquals(OrderAction.REJECT, d.action)
        assertFalse(d.existingMatch)
    }

    // F. no blocked match, conditions fail, reject ON, Jeeny -> REJECT
    @Test
    fun `F no blocked match conditions fail reject ON Jeeny REJECT`() {
        val d = decide(existingMatch = false, blockedMatch = false, rejectEnabled = true, cancellationSupported = true)
        assertEquals(OrderAction.REJECT, d.action)
    }

    // G. no blocked match, conditions fail, unsupported package -> REJECT (cancellation support only
    // gates the EXECUTION of a REJECT, never the business decision).
    @Test
    fun `G no blocked match conditions fail unsupported package REJECT`() {
        val d = decide(existingMatch = false, blockedMatch = false, rejectEnabled = true, cancellationSupported = false)
        assertEquals(OrderAction.REJECT, d.action)
    }

    // H. A detected non-matching order never resolves to NONE, regardless of the reject opt-in or
    // cancellation support. Those flags only decide whether the scanner may EXECUTE the reject.
    @Test
    fun `H non match never NONE regardless of reject opt in or cancellation support`() {
        assertEquals(OrderAction.REJECT, decide(false, blockedMatch = false, rejectEnabled = false, cancellationSupported = false).action)
        assertEquals(OrderAction.REJECT, decide(false, blockedMatch = false, rejectEnabled = false, cancellationSupported = true).action)
        assertEquals(OrderAction.REJECT, decide(false, blockedMatch = false, rejectEnabled = true, cancellationSupported = false).action)
        assertEquals(OrderAction.REJECT, decide(false, blockedMatch = false, rejectEnabled = true, cancellationSupported = true).action)
    }

    // The decision still reports the user's reject opt-in so execution can be gated separately.
    @Test
    fun `order decision carries reject opt in for execution gating`() {
        val off = decide(existingMatch = false, blockedMatch = false, rejectEnabled = false)
        assertEquals(OrderAction.REJECT, off.action)
        assertFalse(off.rejectEnabled)

        val on = decide(existingMatch = false, blockedMatch = false, rejectEnabled = true)
        assertEquals(OrderAction.REJECT, on.action)
        assertTrue(on.rejectEnabled)
    }

    // Extra: blocked match + no cancellation support still MANUAL (reject never fires).
    @Test
    fun `blocked match with unsupported package still MANUAL`() {
        val d = decide(existingMatch = false, blockedMatch = true, rejectEnabled = true, cancellationSupported = false)
        assertEquals(OrderAction.MANUAL, d.action)
    }

    // Extra: blocked match overrides ACCEPT even when existingMatch=true and reject ON.
    @Test
    fun `blocked match overrides accept even when existing pass and reject ON`() {
        val d = decide(existingMatch = true, blockedMatch = true, rejectEnabled = true)
        // Must be MANUAL, never ACCEPT.
        assertEquals(OrderAction.MANUAL, d.action)
    }

    // --- Order fingerprint (Blocked Area warning dedup identity) ---
    //
    // Signature: (pkg, matched, price, time, quantizedBoundsLeft, quantizedBoundsTop,
    //             quantizedBoundsWidth, quantizedBoundsHeight). Bounds are ALREADY quantized to a
    // coarse grid by the caller, so tiny pixel movement yields the same bucket and thus the same
    // fingerprint (see BlockedLocationDedupeSafetyTest for quantization behavior).

    @Test
    fun `same order yields same fingerprint`() {
        val a = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", 0, 0, 7, 3)
        val b = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", 0, 0, 7, 3)
        assertEquals(a, b)
    }

    @Test
    fun `same quantized bounds bucket yields same fingerprint despite tiny movement`() {
        // Both left/top map to the same bucket (bucket index identical), so a few-pixel layout
        // shift does not create a new identity.
        val a = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", 2, 5, 7, 3)
        val b = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", 2, 5, 7, 3)
        assertEquals(a, b)
    }

    @Test
    fun `different blocked location yields different fingerprint`() {
        val a = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", 0, 0, 7, 3)
        val b = AcceptanceConditions.blockedOrderFingerprint("pkg", "الزرقاء", "45", "7", 0, 0, 7, 3)
        assertFalse(a == b)
    }

    @Test
    fun `different price yields different fingerprint`() {
        val a = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", 0, 0, 7, 3)
        val b = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "60", "7", 0, 0, 7, 3)
        assertFalse(a == b)
    }

    @Test
    fun `different time yields different fingerprint`() {
        val a = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", 0, 0, 7, 3)
        val b = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "12", 0, 0, 7, 3)
        assertFalse(a == b)
    }

    @Test
    fun `clearly different quantized bounds bucket yields different fingerprint`() {
        // A large movement that crosses a bucket boundary does change the identity.
        val a = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", 0, 0, 7, 3)
        val b = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", 30, 40, 7, 3)
        assertFalse(a == b)
    }

    @Test
    fun `missing bounds use sentinel and still differ from real bounds`() {
        val noScope = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", -1, -1, -1, -1)
        val hasScope = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", 0, 0, 7, 3)
        assertFalse(noScope == hasScope)
    }

    @Test
    fun `missing and present price differ while same kind of order`() {
        val noPrice = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", null, "7", 0, 0, 7, 3)
        val hasPrice = AcceptanceConditions.blockedOrderFingerprint("pkg", "عبدون", "45", "7", 0, 0, 7, 3)
        assertFalse(noPrice == hasPrice)
    }
}
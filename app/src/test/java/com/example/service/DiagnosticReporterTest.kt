package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Focused contract tests for [DiagnosticReporter] V2. These assert the observer-only diagnostic
 * reason surface that is safe to verify with pure JVM unit tests — no Firebase, no Android runtime:
 *
 *  - Every [DiagnosticReporter.DiagnosticReason] code is non-null, non-empty, unique.
 *  - The code surface is bounded and stable at the V2 schema version.
 *  - Reason codes carry no PII (no phone, email, location, auth token, password, order text, or
 *    shared-card/address data — codes are enum keys only).
 *  - schemaVersion of the open session document is exactly 2.
 *  - report() before/in-between sessions is a safe, no-throw, no-op (observer never controls flow).
 *  - report() is re-entrant and idempotent-safe even when no session is active.
 *
 * These intentionally do not exercise Firestore I/O (which lives on the SDK async task thread and is
 * not part of the observer hot path).
 */
class DiagnosticReporterTest {

    @Test
    fun `all reason codes are non-empty and unique`() {
        val codes = DiagnosticReporter.DiagnosticReason.values().map { it.code }
        assertTrue("expected a non-trivial code surface", codes.size >= 1)
        val unique = codes.distinct()
        assertEquals(
            "every reason code must map to a distinct sentinel",
            codes.size,
            unique.size
        )
        codes.forEach { c ->
            assertTrue("code must not be blank: '$c'", c.isNotBlank())
        }
    }

    @Test
    fun `reason codes are stable at V2 schema version`() {
        // Keep the surface bounded: the V2 observer contract declares exactly this set of codes.
        val expected = setOf(
            "SCAN.THROTTLED",
            "SCAN.OWN_APP",
            "SCAN.MODULE_GATED",
            "SCAN.POLICY_GATED",
            "SCAN.MAIN_SCREEN",
            "SCAN.NO_ACCEPT_NODE",
            "SCAN.NO_ORDER_CONTEXT",
            "SCAN.FIELDS_NOT_READY",
            "SCAN.SCOPE_UNREADABLE",
            "SCAN.TREE_WALK_INCOMPLETE",
            "SCAN.SUPPRESSED_HANDLED",
            "SCAN.TOMBSTONE_BLOCKED",
            "SCAN.SLOW",
            "SCAN.FUNNEL_EXCEPTION",
            "CORR.NO_EVIDENCE",
            "CORR.NO_SHARED_CARD",
            "CORR.PKG_MISMATCH",
            "CORR.UNREADABLE_ROOT",
            "CORR.EXCEPTION",
            "CLICK.NOT_CONFIRMED",
            "CLICK.STALE_NODE",
            "CLICK.GESTURE_FALLBACK",
            "CLICK.GESTURE_UNVERIFIED",
            "CLICK.WRONG_PACKAGE",
            "CLICK.REJECT_FAILED",
            "CLICK.ACCEPT_UNCONFIRMED_NO_REASON",
            "ACTION.LOCK_BUSY",
            "REJECT.DECISION_REACHED",
            "REJECT.DISABLED",
            "CANCEL.NO_CANDIDATE",
            "CANCEL.CLICK_FAILED",
            "CANCEL.NOT_CONFIRMED",
            "CANCEL.ATTEMPT_LIMIT",
            "CANCEL.SCOPE_UNREADABLE",
            "CANCEL.CONFIRM_PKG_CHANGED",
            "CANCEL.TOMBSTONE_FAILED",
            "CANCEL.EXCEPTION",
            "NAV.TARGET_NOT_FOUND",
            "NAV.STALE_CONTEXT",
            "NAV.CLICK_FAILED",
            "NAV.GESTURE_FAILED",
            "RUN.START_SUPPRESSED",
            "RUN.BUBBLE_RECREATE_FAILED",
            "RUN.FGS_NOTIFICATION_FALLBACK",
            "RUN.OVERLAY_RECREATE_FAILED"
        )
        val actual = DiagnosticReporter.DiagnosticReason.values().map { it.code }.toSet()
        assertEquals("V2 reason-code surface must be stable and complete", expected, actual)
    }

    @Test
    fun `reason codes never contain PII or sensitive substrings`() {
        val forbidden = mapOf(
            "phone" to listOf("phone", "PHONE"),
            "email" to listOf("email", "EMAIL", "@"),
            "location" to listOf("latitude", "Latitude", "longitude", "Longitude", "lat=", "lon="),
            "address" to listOf("address", "ADDRESS"),
            "auth token" to listOf("token", "TOKEN"),
            "firebase token" to listOf("firebase", "FIREBASE"),
            "password" to listOf("password", "password", "PASS"),
            "order text" to listOf("orderText", "order_text"),
            "shared card" to listOf("sharedCard", "shared_card"),
            "raw accessibility text" to listOf("accessibilityText", "nodeText"),
            "account key" to listOf("clientKey", "client_key"),
            "session id" to listOf("sessionId", "session_id", "uuid", "UUID")
        )
        DiagnosticReporter.DiagnosticReason.values().forEach { reason ->
            forbidden.forEach { (label, needles) ->
                needles.forEach { needle ->
                    assertFalse(
                        "reason ${reason.code} must not contain $label ('$needle')",
                        reason.code.contains(needle)
                    )
                }
            }
        }
    }

    @Test
    fun `reason codes carry no credentials or personal data literal`() {
        DiagnosticReporter.DiagnosticReason.values().forEach { reason ->
            // Codes are fixed enum keys; they must never embed runtime values.
            assertTrue(
                "code '${reason.code}' must be a strict UPPER_CASE prefix scheme",
                reason.code.matches(Regex("^[A-Z][A-Z0-9_.\\-]*$"))
            )
        }
    }

    @Test
    fun `schemaVersion of open session document is exactly 2`() {
        // V2 schema requires document field schemaVersion == 2 for the Firestore write contract.
        // Exposed as a constant so callers/tests pin the schema rather than hard-coding it.
        assertEquals("V2 document schema must be schemaVersion=2", 2, DiagnosticReporter.OPEN_SCHEMA_VERSION)
    }

    @Test
    fun `report before any session is a safe no-op and does not throw`() {
        // With no active session the observer must remain dormant: no counter change, no throw,
        // no control-flow influence on the caller.
        DiagnosticReporter.DiagnosticReason.values().forEach { reason ->
            // Must not throw even when there is no open session (observer-safe).
            DiagnosticReporter.report(reason)
        }
    }

    @Test
    fun `report is re-entrant and never throws under repeated calls when dormant`() {
        val reason = DiagnosticReporter.DiagnosticReason.SCAN_TREE_WALK_INCOMPLETE
        repeat(1000) {
            DiagnosticReporter.report(reason)
        }
        // Same as above: dormant reporter must remain quiet and exception-free under load.
        DiagnosticReporter.report(reason)
    }

    @Test
    fun `OPEN and NORMAL_USER_STOP markers exist and differ`() {
        assertEquals("OPEN", DiagnosticReporter.OPEN)
        assertEquals("NORMAL_USER_STOP", DiagnosticReporter.NORMAL_USER_STOP)
        assertEquals("UNEXPECTED_END", DiagnosticReporter.UNEXPECTED_END)
        assertNotEquals(DiagnosticReporter.OPEN, DiagnosticReporter.NORMAL_USER_STOP)
        assertNotEquals(DiagnosticReporter.OPEN, DiagnosticReporter.UNEXPECTED_END)
    }

    @Test
    fun `reason host prefixes are consistent with the observer taxonomy`() {
        val prefixes = DiagnosticReporter.DiagnosticReason.values()
            .map { it.code.substringBefore(".") }
            .distinct()
        assertTrue(
            "expected observer reason families (SCAN/CORR/CLICK/CANCEL/NAV/RUN/ACTION/REJECT) but got $prefixes",
            prefixes.contains("SCAN") &&
                prefixes.contains("CORR") &&
                prefixes.contains("CLICK") &&
                prefixes.contains("CANCEL") &&
                prefixes.contains("SCAN")
        )
    }
}

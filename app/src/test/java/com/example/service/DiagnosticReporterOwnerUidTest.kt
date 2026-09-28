package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.account.PublicAccountId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Focused contract tests for the [DiagnosticReporter] V2 ownership field (ownerUid).
 *
 * These intentionally use the real production field builders ([DiagnosticReporter.buildOpenDocument],
 * [DiagnosticReporter.buildCloseDocument], [DiagnosticReporter.buildUnexpectedEndUpdate]) and the real
 * ownership authority ([DiagnosticReporter.currentOwnerUid]) rather than any fake/simulated UID:
 *
 *  - The OPEN session document carries exactly one ownership field, `ownerUid`.
 *  - `ownerUid` is sourced from the authenticated Firebase UID (FirebaseManager.firebaseAuth).
 *  - `ownerUid` is never the clientKey, never the public "#TC-" account id, and never a phone/email.
 *  - CLOSE (merge) and RECONCILE (update) never rewrite `ownerUid`.
 *  - With no authenticated user, session creation fails closed: no crash, no pause, no popup,
 *    and no session/prefs record is created.
 *  - schemaVersion stays 2 and the collection stays `diagnosticSessions`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiagnosticReporterOwnerUidTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `OPEN document contains exactly one ownership field ownerUid`() {
        val doc = DiagnosticReporter.buildOpenDocument(
            id = "session-1",
            ownerUid = "firebase-uid-abc123",
            clientKey = "client-key-xyz",
            appVersionCode = 3,
            appVersionName = "1.7",
            sdkInt = 35
        )
        assertTrue("OPEN document must contain ownerUid", doc.containsKey(DiagnosticReporter.FIELD_OWNER_UID))
        assertEquals("firebase-uid-abc123", doc[DiagnosticReporter.FIELD_OWNER_UID])
        // Exactly one ownership field: no owner/ownerId/userId duplicates.
        val ownershipKeys = doc.keys.filter { it.contains("owner", ignoreCase = true) }
        assertEquals("exactly one ownership-related field expected, was $ownershipKeys", 1, ownershipKeys.size)
    }

    @Test
    fun `OPEN ownerUid equals the authenticated Firebase uid passed by the authority`() {
        val authorityUid = "Kz8fT9mQpXyVwNuAbCd1234"
        val doc = DiagnosticReporter.buildOpenDocument(
            id = "session-2",
            ownerUid = authorityUid,
            clientKey = "client-key-000",
            appVersionCode = 3,
            appVersionName = "1.7",
            sdkInt = 35
        )
        // The field is written verbatim from the authority value; it is never transformed.
        assertEquals(authorityUid, doc[DiagnosticReporter.FIELD_OWNER_UID])
    }

    @Test
    fun `OPEN ownerUid is not the clientKey`() {
        val doc = DiagnosticReporter.buildOpenDocument(
            id = "session-3",
            ownerUid = "firebase-uid-abc123",
            clientKey = "client-key-xyz",
            appVersionCode = 3,
            appVersionName = "1.7",
            sdkInt = 35
        )
        assertNotEquals(doc[DiagnosticReporter.FIELD_OWNER_UID], doc["clientKey"])
    }

    @Test
    fun `OPEN ownerUid is not the public TC account id`() {
        val uid = "firebase-uid-abc123"
        val pub = PublicAccountId.fromFirebaseUid(uid)
        assertTrue("public account id must be non-null for a valid uid", pub != null)
        assertTrue("public account id must be prefixed with #TC-", pub!!.startsWith("#TC-"))
        val doc = DiagnosticReporter.buildOpenDocument(
            id = "session-4",
            ownerUid = uid,
            clientKey = "client-key-xyz",
            appVersionCode = 3,
            appVersionName = "1.7",
            sdkInt = 35
        )
        assertNotEquals("ownerUid must not equal the displayable account id", pub, doc[DiagnosticReporter.FIELD_OWNER_UID])
        assertFalse("ownerUid must not look like a displayable account id", doc[DiagnosticReporter.FIELD_OWNER_UID].toString().startsWith("#TC-"))
    }

    @Test
    fun `OPEN ownerUid is not a phone number or email`() {
        val doc = DiagnosticReporter.buildOpenDocument(
            id = "session-5",
            ownerUid = "firebase-uid-abc123",
            clientKey = "client-key-xyz",
            appVersionCode = 3,
            appVersionName = "1.7",
            sdkInt = 35
        )
        val ownerUid = doc[DiagnosticReporter.FIELD_OWNER_UID].toString()
        assertFalse("ownerUid must not contain an email '@'", ownerUid.contains("@"))
        assertFalse("ownerUid must not be digits-only (phone-like)", ownerUid.all { it.isDigit() })
        assertFalse(
            "ownerUid must not be a Jordanian/Saudi phone literal",
            ownerUid.startsWith("+962") || ownerUid.startsWith("+966") || ownerUid.startsWith("962") || ownerUid.startsWith("966")
        )
    }

    @Test
    fun `CLOSE document includes no ownerUid so merge preserves the OPEN owner`() {
        val closeDoc = DiagnosticReporter.buildCloseDocument(
            endKind = DiagnosticReporter.NORMAL_USER_STOP,
            startedAtMs = 1000L,
            endedAtMs = 3000L,
            counterCodes = mapOf("SCAN.THROTTLED" to 1)
        )
        assertFalse("CLOSE must never write the ownership field", closeDoc.containsKey(DiagnosticReporter.FIELD_OWNER_UID))
        // CLOSE must only ever merge the fields it owns.
        val closeKeys = closeDoc.keys
        assertTrue("endKind should be written at CLOSE", closeKeys.contains("endKind"))
        assertTrue("endedAtMs should be written at CLOSE", closeKeys.contains("endedAtMs"))
        assertTrue("codes should be written at CLOSE", closeKeys.contains("codes"))
    }

    @Test
    fun `RECONCILE update documents no ownerUid so it never rewrites the owner`() {
        val reconcile = DiagnosticReporter.buildUnexpectedEndUpdate(endedAtMs = 5000L)
        assertFalse("RECONCILE must never rewrite the ownership field", reconcile.containsKey(DiagnosticReporter.FIELD_OWNER_UID))
        assertTrue("reconcile must set endKind", reconcile.containsKey("endKind"))
        assertTrue("reconcile must set endedAtMs", reconcile.containsKey("endedAtMs"))
        assertEquals("reconcile must mark the run UNEXPECTED_END", DiagnosticReporter.UNEXPECTED_END, reconcile["endKind"])
    }

    @Test
    fun `CLOSE marks automationRunning false`() {
        val close = DiagnosticReporter.buildCloseDocument(
            endKind = DiagnosticReporter.NORMAL_USER_STOP,
            startedAtMs = 1_000L,
            endedAtMs = 3_000L,
            counterCodes = emptyMap()
        )
        assertEquals(false, close["automationRunning"])
    }

    @Test
    fun `UNEXPECTED END marks runtime stopped and keeps stop count zero`() {
        val reconcile = DiagnosticReporter.buildUnexpectedEndUpdate(
            endedAtMs = 5_000L,
            startedAtMs = 1_000L
        )
        assertEquals(false, reconcile["automationRunning"])
        assertEquals(4_000L, reconcile["durationMs"])
        val automation = reconcile["automation"] as Map<*, *>
        assertEquals(1, automation["runs"])
        assertEquals(0, automation["stops"])
    }

    @Test
    fun `no authenticated user fails closed without session creation or throw`() {
        // No Firebase Auth user exists in the Robolectric sandbox, so the authority returns null.
        assertNull("no authenticated user in sandbox -> owner uid must be null", DiagnosticReporter.currentOwnerUid())
        val context = context()
        // Must not throw, must not block the scanner, must not open a session.
        DiagnosticReporter.startAutomationRun(context)
        val prefs = context.getSharedPreferences("diag_session_prefs", Context.MODE_PRIVATE)
        assertNull("no auth -> no open session id may be persisted", prefs.getString("open_session_id", null))
        // Must remain dormant: report() stays a safe no-op.
        DiagnosticReporter.report(DiagnosticReporter.DiagnosticReason.SCAN_THROTTLED)
    }

    @Test
    fun `report is a purely in-memory no-op with zero session writes while dormant`() {
        DiagnosticReporter.DiagnosticReason.values().forEach { DiagnosticReporter.report(it) }
        // No exception, no session record created by report() itself.
        val context = context()
        val prefs = context.getSharedPreferences("diag_session_prefs", Context.MODE_PRIVATE)
        assertNull("report() must not create a session", prefs.getString("open_session_id", null))
    }

    @Test
    fun `OPEN schemaVersion stays exactly 2 and collection stays diagnosticSessions`() {
        assertEquals("schemaVersion must remain 2", 2, DiagnosticReporter.OPEN_SCHEMA_VERSION)
        assertEquals("diagnosticSessions", DiagnosticReporter.COLLECTION_DIAGNOSTIC_SESSIONS)
        val doc = DiagnosticReporter.buildOpenDocument(
            id = "session-6",
            ownerUid = "firebase-uid-abc123",
            clientKey = "client-key-xyz",
            appVersionCode = 3,
            appVersionName = "1.7",
            sdkInt = 35
        )
        assertEquals(2, doc["schemaVersion"])
    }
}
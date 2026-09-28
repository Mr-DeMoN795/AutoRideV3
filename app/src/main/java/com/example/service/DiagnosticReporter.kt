package com.example.service

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import com.example.BuildConfig
import com.example.util.Diagnostics
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicIntegerArray

/**
 * Session-based DiagnosticReporter. Records one lightweight Firestore document per automation run
 * ("session"). A session opens when automation actually starts (startClicker), closes only on the
 * explicit user STOP path (stopForExplicitUserStop) as NORMAL_USER_STOP, and is upgraded to
 * UNEXPECTED_END on the next process start when a stale OPEN record is found (crash, force-stop,
 * OOM/ANR kill, reboot). This reporter is the app's lightweight field-run observer; no crash SDK is
 * required by the rebuilt app.
 *
 * Observability only: report(reason) is the sole hook into the pipeline and is simply an O(1)
 * atomic counter increment while a session is active — no branch, allocation, I/O, or locking
 * influence on the scanner/click/cancel/correlation paths. All Firestore I/O happens on the SDK's
 * async task thread, off any hot loop. Never throws, never blocks, no personal data (clientKey is
 * a random per-install id; reason codes are enum keys only).
 */
object DiagnosticReporter {

    private const val TAG = "DiagnosticReporter"
    private const val PREFS_NAME = "diag_session_prefs"
    private const val KEY_CLIENT_KEY = "client_key"
    private const val KEY_OPEN_SESSION_ID = "open_session_id"
    private const val KEY_OPEN_STARTED_AT = "open_started_at_ms"
    private const val KEY_DAY = "day_yyyyMMdd"
    private const val KEY_SESSIONS_TODAY = "sessions_today"

    private const val DEFAULT_MAX_SESSIONS_PER_DAY = 40

    const val OPEN = "OPEN"
    const val NORMAL_USER_STOP = "NORMAL_USER_STOP"
    const val UNEXPECTED_END = "UNEXPECTED_END"
    const val OPEN_SCHEMA_VERSION = 2
    const val COLLECTION_DIAGNOSTIC_SESSIONS = "diagnosticSessions"
    const val FIELD_OWNER_UID = "ownerUid"

    // Remote on/off flag and budget (app_config/diagnostics), cached at process start, default ON.
    @Volatile private var enabled = true
    @Volatile private var maxSessionsPerDay = DEFAULT_MAX_SESSIONS_PER_DAY
    @Volatile private var configRequested = false

    // In-memory session state: process-lifetime, survives service recreation within a process.
    private var activeSessionId: String? = null
    private var activeSessionStartedAtMs = 0L

    // Aggregate per-run reason codes, incremented by report() only while a session is active.
    private val counters = AtomicIntegerArray(DiagnosticReason.values().size)

    /**
     * Called once per process start from MyApplication.onCreate. Reconciles a stale OPEN session
     * left by a previous process as UNEXPECTED_END and refreshes the remote on/off flag.
     */
    fun onProcessStart(context: Context) {
        try {
            clientKey(context)
            reconcileUnexpectedEnd(context)
            loadConfig(context)
        } catch (t: Throwable) {
            Log.w(TAG, "onProcessStart failed: ${t.message}")
        }
    }

    /**
     * Opens the session for a new automation run. Idempotent: a process keeps at most one active
     * session, so service recreation or config reloads never split a user run.
     */
    fun startAutomationRun(context: Context) {
        try {
            if (activeSessionId != null) return
            if (!enabled) {
                Diagnostics.logRunStateDiag("DIAG_SESSION skipped=disabled")
                return
            }
            val ownerUid = currentOwnerUid()
            if (ownerUid.isNullOrBlank()) {
                Diagnostics.logRunStateDiag("DIAG_SESSION skipped=no_auth_uid")
                return
            }
            if (!incrementDailyBudget(context)) {
                Diagnostics.logRunStateDiag("DIAG_SESSION skipped=budget_exceeded")
                return
            }
            val id = UUID.randomUUID().toString()
            activeSessionId = id
            activeSessionStartedAtMs = System.currentTimeMillis()
            persistOpenSessionRecord(context, id, activeSessionStartedAtMs)
            firestore(context)?.collection(COLLECTION_DIAGNOSTIC_SESSIONS)
                ?.document(id)
                ?.set(openDocument(context, id, ownerUid))
                ?.addOnFailureListener { e ->
                    Log.w(TAG, "open session write failed: ${e.message}")
                }
        } catch (t: Throwable) {
            Log.w(TAG, "startAutomationRun failed: ${t.message}")
        }
    }

    /**
     * Closes the active session. Called only on the explicit user STOP path. Any session not closed
     * here stays OPEN in prefs and is reconciled as UNEXPECTED_END on the next process start.
     *
     * Ordering is deliberate: the payload is built and the CLOSE request is issued BEFORE the local
     * session state is cleared. A payload/serialization failure therefore cannot orphan a session
     * (`activeSessionId` + the persisted record survive and reconcileUnexpectedEnd handles it on the
     * next process start), and duplicate STOP invocations remain no-ops once the state is cleared.
     */
    fun endAutomationRun(context: Context, endKind: String = NORMAL_USER_STOP) {
        try {
            val id = activeSessionId ?: return
            val startedAtMs = activeSessionStartedAtMs
            Log.d(TAG, "DIAG_CLOSE start")
            Log.d(TAG, "DIAG_CLOSE session_present=true")
            val endedAtMs = System.currentTimeMillis()
            val doc = buildCloseDocument(
                endKind = endKind,
                startedAtMs = startedAtMs,
                endedAtMs = endedAtMs,
                counterCodes = snapshotAndResetCounters()
            )
            Log.d(TAG, "DIAG_CLOSE payload_built")
            val target = firestore(context)
                ?.collection(COLLECTION_DIAGNOSTIC_SESSIONS)
                ?.document(id)
            if (target == null) {
                Log.w(TAG, "DIAG_CLOSE firestore_unavailable")
                return
            }
            Log.d(TAG, "DIAG_CLOSE firestore_update_started")
            target.set(doc, SetOptions.merge())
                ?.addOnSuccessListener {
                    Log.d(TAG, "DIAG_CLOSE firestore_update_success")
                }
                ?.addOnFailureListener { e ->
                    Log.w(TAG, "DIAG_CLOSE firestore_update_failure=${e.javaClass.simpleName}")
                }
            activeSessionId = null
            activeSessionStartedAtMs = 0L
            clearOpenSessionRecord(context)
        } catch (t: Throwable) {
            Log.w(TAG, "endAutomationRun failed: ${t.javaClass.simpleName}")
        }
    }

    /**
     * Registers a reason code against the active session. Dormant until the scanner/cancel/click
     * instrumentation subset lands; single atomic increment, never blocks or throws.
     */
    fun report(reason: DiagnosticReason) {
        if (activeSessionId == null) return
        counters.incrementAndGet(reason.ordinal)
    }

    private fun reconcileUnexpectedEnd(context: Context) {
        val prefs = prefs(context)
        val openId = prefs.getString(KEY_OPEN_SESSION_ID, null)
        val startedAtMs = prefs.getLong(KEY_OPEN_STARTED_AT, 0L)
        if (openId == null) return
        clearOpenSessionRecord(context)
        Diagnostics.logRunStateDiag("DIAG_SESSION $UNEXPECTED_END id=$openId started=$startedAtMs")
        firestore(context)?.collection(COLLECTION_DIAGNOSTIC_SESSIONS)
            ?.document(openId)
            ?.update(
                buildUnexpectedEndUpdate(
                    endedAtMs = System.currentTimeMillis(),
                    startedAtMs = startedAtMs
                )
            )
            ?.addOnFailureListener { e ->
                Log.w(TAG, "reconcile update failed: ${e.message}")
            }
    }

    private fun loadConfig(context: Context) {
        if (configRequested) return
        configRequested = true
        firestore(context)?.collection("app_config")?.document("diagnostics")?.get()
            ?.addOnSuccessListener { doc ->
                if (doc.exists()) {
                    enabled = doc.getBoolean("enabled") ?: true
                    (doc.get("maxSessionsPerDay") as? Number)?.let {
                        maxSessionsPerDay = it.toInt().coerceAtLeast(0)
                    }
                }
            }
            ?.addOnFailureListener { e ->
                Log.w(TAG, "config read failed: ${e.message}")
            }
    }

    private fun openDocument(context: Context, id: String, ownerUid: String): Map<String, Any> =
        buildOpenDocument(
            id = id,
            ownerUid = ownerUid,
            clientKey = clientKey(context),
            appVersionCode = BuildConfig.VERSION_CODE,
            appVersionName = BuildConfig.VERSION_NAME,
            sdkInt = Build.VERSION.SDK_INT
        )

    /**
     * Pure OPEN-document field builder. Holds the single source of truth for the OPEN write so the
     * field shape (schemaVersion, sessionId, ownerUid, clientKey, ...) can be verified with JVM
     * unit tests without touching Context/BuildConfig/Firestore.
     */
    internal fun buildOpenDocument(
        id: String,
        ownerUid: String,
        clientKey: String,
        appVersionCode: Int,
        appVersionName: String,
        sdkInt: Int
    ): Map<String, Any> = mapOf(
        "schemaVersion" to OPEN_SCHEMA_VERSION,
        "sessionId" to id,
        FIELD_OWNER_UID to ownerUid,
        "clientKey" to clientKey,
        "appVersionCode" to appVersionCode,
        "appVersionName" to appVersionName,
        "sdkInt" to sdkInt,
        "endKind" to OPEN,
        "automationRunning" to true,
        "automation" to mapOf("runs" to 1, "stops" to 0),
        "createdAt" to FieldValue.serverTimestamp()
    )

    /**
     * Pure CLOSE-document field builder. Note: this map intentionally omits FIELD_OWNER_UID so a
     * merge() at CLOSE preserves the owner written at OPEN instead of replacing it.
     */
    internal fun buildCloseDocument(
        endKind: String,
        startedAtMs: Long,
        endedAtMs: Long,
        counterCodes: Map<String, Int>
    ): Map<String, Any> = mapOf(
        "endKind" to endKind,
        "endedAtMs" to endedAtMs,
        "durationMs" to (if (startedAtMs > 0) (endedAtMs - startedAtMs).coerceAtLeast(0) else 0L),
        "automationRunning" to false,
        "automation" to mapOf("runs" to 1, "stops" to 1),
        "codes" to counterCodes,
        "orderTraces" to DiagnosticOrderTrace.buildCloseTraces(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    /**
     * Pure RECONCILE update builder. Uses update() semantics (no merge), and intentionally omits
     * FIELD_OWNER_UID so an UNEXPECTED_END reconciliation never rewrites the owner written at OPEN.
     */
    internal fun buildUnexpectedEndUpdate(
        endedAtMs: Long,
        startedAtMs: Long = 0L
    ): Map<String, Any> = mapOf(
        "endKind" to UNEXPECTED_END,
        "endedAtMs" to endedAtMs,
        "durationMs" to (if (startedAtMs > 0) (endedAtMs - startedAtMs).coerceAtLeast(0) else 0L),
        "automationRunning" to false,
        "automation" to mapOf("runs" to 1, "stops" to 0),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    /**
     * Resolves the authenticated Firebase UID that owns this device session. This is the ONLY
     * ownership authority for the OPEN document; never fabricated and never replaced by a
     * clientKey/account id. Returns null (fail closed) when no Firebase Auth session exists.
     */
    internal fun currentOwnerUid(): String? =
        try {
            FirebaseManager.firebaseAuth?.currentUser?.uid
        } catch (t: Throwable) {
            Log.w(TAG, "owner uid unavailable: ${t.message}")
            null
        }

    private fun snapshotAndResetCounters(): Map<String, Int> {
        val values = DiagnosticReason.values()
        val out = HashMap<String, Int>()
        for ((index, reason) in values.withIndex()) {
            val count = counters.getAndSet(index, 0)
            if (count > 0) out[reason.code] = count
        }
        return out
    }

    private fun incrementDailyBudget(context: Context): Boolean {
        val prefs = prefs(context)
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val storedDay = prefs.getString(KEY_DAY, null)
        if (storedDay != today) {
            prefs.edit()
                .putString(KEY_DAY, today)
                .putInt(KEY_SESSIONS_TODAY, 1)
                .apply()
            return true
        }
        val count = prefs.getInt(KEY_SESSIONS_TODAY, 0)
        if (count >= maxSessionsPerDay) return false
        prefs.edit().putInt(KEY_SESSIONS_TODAY, count + 1).apply()
        return true
    }

    private fun clientKey(context: Context): String {
        val prefs = prefs(context)
        prefs.getString(KEY_CLIENT_KEY, null)?.let { return it }
        val key = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_CLIENT_KEY, key).apply()
        return key
    }

    private fun persistOpenSessionRecord(context: Context, id: String, startedAtMs: Long) {
        prefs(context).edit()
            .putString(KEY_OPEN_SESSION_ID, id)
            .putLong(KEY_OPEN_STARTED_AT, startedAtMs)
            .apply()
    }

    private fun clearOpenSessionRecord(context: Context) {
        prefs(context).edit()
            .remove(KEY_OPEN_SESSION_ID)
            .remove(KEY_OPEN_STARTED_AT)
            .apply()
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun firestore(context: Context): FirebaseFirestore? =
        try {
            FirebaseManager.firestore
        } catch (t: Throwable) {
            Log.w(TAG, "Firestore unavailable: ${t.message}")
            null
        }

    enum class DiagnosticReason(val code: String) {
        SCAN_THROTTLED("SCAN.THROTTLED"),
        SCAN_OWN_APP("SCAN.OWN_APP"),
        SCAN_MODULE_GATED("SCAN.MODULE_GATED"),
        SCAN_POLICY_GATED("SCAN.POLICY_GATED"),
        SCAN_MAIN_SCREEN("SCAN.MAIN_SCREEN"),
        SCAN_NO_ACCEPT_NODE("SCAN.NO_ACCEPT_NODE"),
        SCAN_NO_ORDER_CONTEXT("SCAN.NO_ORDER_CONTEXT"),
        SCAN_FIELDS_NOT_READY("SCAN.FIELDS_NOT_READY"),
        SCAN_SCOPE_UNREADABLE("SCAN.SCOPE_UNREADABLE"),
        SCAN_TREE_WALK_INCOMPLETE("SCAN.TREE_WALK_INCOMPLETE"),
        SCAN_SUPPRESSED_HANDLED("SCAN.SUPPRESSED_HANDLED"),
        SCAN_TOMBSTONE_BLOCKED("SCAN.TOMBSTONE_BLOCKED"),
        SCAN_SLOW("SCAN.SLOW"),
        SCAN_FUNNEL_EXCEPTION("SCAN.FUNNEL_EXCEPTION"),
        CORR_NO_EVIDENCE("CORR.NO_EVIDENCE"),
        CORR_NO_SHARED_CARD("CORR.NO_SHARED_CARD"),
        CORR_PKG_MISMATCH("CORR.PKG_MISMATCH"),
        CORR_UNREADABLE_ROOT("CORR.UNREADABLE_ROOT"),
        CORR_EXCEPTION("CORR.EXCEPTION"),
        CLICK_NOT_CONFIRMED("CLICK.NOT_CONFIRMED"),
        CLICK_STALE_NODE("CLICK.STALE_NODE"),
        CLICK_GESTURE_FALLBACK("CLICK.GESTURE_FALLBACK"),
        CLICK_GESTURE_UNVERIFIED("CLICK.GESTURE_UNVERIFIED"),
        CLICK_WRONG_PACKAGE("CLICK.WRONG_PACKAGE"),
        CLICK_REJECT_FAILED("CLICK.REJECT_FAILED"),
        CLICK_ACCEPT_UNCONFIRMED_NO_REASON("CLICK.ACCEPT_UNCONFIRMED_NO_REASON"),
        ACTION_LOCK_BUSY("ACTION.LOCK_BUSY"),
        REJECT_DECISION_REACHED("REJECT.DECISION_REACHED"),
        REJECT_DISABLED("REJECT.DISABLED"),
        CANCEL_NO_CANDIDATE("CANCEL.NO_CANDIDATE"),
        CANCEL_CLICK_FAILED("CANCEL.CLICK_FAILED"),
        CANCEL_NOT_CONFIRMED("CANCEL.NOT_CONFIRMED"),
        CANCEL_ATTEMPT_LIMIT("CANCEL.ATTEMPT_LIMIT"),
        CANCEL_SCOPE_UNREADABLE("CANCEL.SCOPE_UNREADABLE"),
        CANCEL_CONFIRM_PKG_CHANGED("CANCEL.CONFIRM_PKG_CHANGED"),
        CANCEL_TOMBSTONE_FAILED("CANCEL.TOMBSTONE_FAILED"),
        CANCEL_EXCEPTION("CANCEL.EXCEPTION"),
        NAV_TARGET_NOT_FOUND("NAV.TARGET_NOT_FOUND"),
        NAV_STALE_CONTEXT("NAV.STALE_CONTEXT"),
        NAV_CLICK_FAILED("NAV.CLICK_FAILED"),
        NAV_GESTURE_FAILED("NAV.GESTURE_FAILED"),
        RUN_START_SUPPRESSED("RUN.START_SUPPRESSED"),
        RUN_BUBBLE_RECREATE_FAILED("RUN.BUBBLE_RECREATE_FAILED"),
        RUN_FGS_NOTIFICATION_FALLBACK("RUN.FGS_NOTIFICATION_FALLBACK"),
        RUN_OVERLAY_RECREATE_FAILED("RUN.OVERLAY_RECREATE_FAILED")
    }
}

package com.example.service

import android.util.Log
import com.google.firebase.auth.FirebaseAuthException

/**
 * Structured diagnostic logger for the Firebase email+password login flow.
 *
 * Emits the three temporary diagnostic markers the task requires:
 *  - LOGIN_START        fired when a login attempt begins (email only).
 *  - LOGIN_AUTH_SUCCESS fired when Firebase Auth itself succeeds.
 *  - LOGIN_AUTH_FAILURE fired when Firebase Auth fails, including the
 *                       exception class and (when available) the Firebase
 *                       auth error code.
 *
 * SECURITY: no password, password length, auth token, or secret is ever
 * logged. Only a normalized email (LOGIN_START) and the exception class +
 * error code (LOGIN_AUTH_FAILURE) are emitted. Raw server message text is
 * deliberately NOT included in the failure log.
 */
object LoginDiagnostics {
    private const val TAG = "LoginDiagnostics"

    /** Markers must remain stable; tests assert on these prefixes. */
    private const val LOGIN_START = "LOGIN_START"
    private const val LOGIN_AUTH_SUCCESS = "LOGIN_AUTH_SUCCESS"
    private const val LOGIN_AUTH_FAILURE = "LOGIN_AUTH_FAILURE"

    /**
     * Logs the start of a login attempt. Only the (already-normalized) email
     * is included — never the password.
     */
    fun logLoginStart(email: String) {
        Log.i(TAG, formatLoginStart(email))
    }

    /** Logs that Firebase Authentication itself succeeded. */
    fun logLoginAuthSuccess() {
        Log.i(TAG, formatLoginAuthSuccess())
    }

    /**
     * Logs an auth failure with its exception class and Firebase error code
     * (when available). Never logs the raw message text.
     */
    fun logLoginAuthFailure(e: Exception?) {
        Log.e(TAG, formatLoginAuthFailure(e))
    }

    // ------------------------------------------------------------------
    // Formatters (unit-testable pure string builders)
    // ------------------------------------------------------------------

    fun formatLoginStart(email: String): String = "$LOGIN_START email=$email"

    fun formatLoginAuthSuccess(): String = LOGIN_AUTH_SUCCESS

    fun formatLoginAuthFailure(e: Exception?): String =
        "$LOGIN_AUTH_FAILURE ${failureDetail(e)}"

    /**
     * Builds "ClassName:errorCode". When the exception is not a Firebase Auth
     * exception (e.g. a network failure) or the code is unavailable, "null" is
     * emitted for the code. A null exception yields "UNKNOWN:null".
     */
    fun failureDetail(e: Exception?): String {
        val className = e?.javaClass?.simpleName ?: "UNKNOWN"
        val errorCode = if (e is FirebaseAuthException) e.errorCode else null
        return "$className:$errorCode"
    }
}

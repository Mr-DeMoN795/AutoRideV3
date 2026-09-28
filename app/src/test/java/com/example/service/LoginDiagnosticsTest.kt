package com.example.service

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit tests for [LoginDiagnostics] — the structured diagnostic logger for
 * the Firebase email+password login flow.
 *
 * Verifies:
 *  - LOGIN_START format includes expected prefix, no password
 *  - LOGIN_AUTH_SUCCESS format is correct
 *  - LOGIN_AUTH_FAILURE format includes exception class and Firebase error code
 *  - No sensitive data (password, tokens, secrets) appears in any log line
 *  - Null exception and missing error code are handled gracefully
 *
 * Runs under Robolectric because constructing the concrete Firebase exception
 * types requires Android's TextUtils to be mocked.
 *
 * NOTE: These tests assert the contract of LoginDiagnostics. The actual Android
 * Log.i calls are not verified here (they require instrumentation); instead we
 * test the formatted string output which is the diagnostic payload.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoginDiagnosticsTest {

    // ------------------------------------------------------------------
    // LOGIN_START
    // ------------------------------------------------------------------

    @Test
    fun `loginStart format includes prefix and email`() {
        val msg = LoginDiagnostics.formatLoginStart("user@example.com")
        assertTrue("should start with LOGIN_START", msg.startsWith("LOGIN_START"))
        assertTrue("should contain email", msg.contains("user@example.com"))
    }

    @Test
    fun `loginStart format does NOT contain password`() {
        val msg = LoginDiagnostics.formatLoginStart("user@example.com")
        assertFalse("must not log password", msg.contains("password"))
        assertFalse("must not log password length", msg.contains("len="))
    }

    // ------------------------------------------------------------------
    // LOGIN_AUTH_SUCCESS
    // ------------------------------------------------------------------

    @Test
    fun `loginAuthSuccess format includes prefix`() {
        val msg = LoginDiagnostics.formatLoginAuthSuccess()
        assertTrue("should start with LOGIN_AUTH_SUCCESS", msg.startsWith("LOGIN_AUTH_SUCCESS"))
    }

    @Test
    fun `loginAuthSuccess does not contain sensitive data`() {
        val msg = LoginDiagnostics.formatLoginAuthSuccess()
        assertFalse("must not log token", msg.contains("token"))
        assertFalse("must not log uid", msg.contains("uid"))
    }

    // ------------------------------------------------------------------
    // LOGIN_AUTH_FAILURE — Exception type
    // ------------------------------------------------------------------

    @Test
    fun `loginAuthFailure includes exception class name`() {
        val e = FirebaseAuthInvalidCredentialsException(
            "ERROR_WRONG_PASSWORD", "The password is invalid."
        )
        val msg = LoginDiagnostics.formatLoginAuthFailure(e)
        assertTrue(
            "should contain exception class",
            msg.contains("FirebaseAuthInvalidCredentialsException")
        )
    }

    @Test
    fun `loginAuthFailure includes Firebase error code`() {
        val e = FirebaseAuthInvalidCredentialsException(
            "ERROR_WRONG_PASSWORD", "The password is invalid."
        )
        val msg = LoginDiagnostics.formatLoginAuthFailure(e)
        assertTrue("should contain error code", msg.contains("ERROR_WRONG_PASSWORD"))
    }

    @Test
    fun `loginAuthFailure for network exception includes class name`() {
        val e = FirebaseNetworkException("Network error")
        val msg = LoginDiagnostics.formatLoginAuthFailure(e)
        assertTrue(msg.contains("FirebaseNetworkException"))
    }

    @Test
    fun `loginAuthFailure for too-many-requests includes class name`() {
        val e = FirebaseTooManyRequestsException("rate limited")
        val msg = LoginDiagnostics.formatLoginAuthFailure(e)
        assertTrue(msg.contains("FirebaseTooManyRequestsException"))
    }

    @Test
    fun `loginAuthFailure for generic FirebaseAuthException includes class`() {
        val e = FirebaseAuthException("ERROR_INTERNAL", "internal error")
        val msg = LoginDiagnostics.formatLoginAuthFailure(e)
        assertTrue(msg.contains("FirebaseAuthException"))
        assertTrue(msg.contains("ERROR_INTERNAL"))
    }

    @Test
    fun `loginAuthFailure for invalid user includes class and code`() {
        val e = FirebaseAuthInvalidUserException(
            "ERROR_USER_NOT_FOUND", "no user record"
        )
        val msg = LoginDiagnostics.formatLoginAuthFailure(e)
        assertTrue(msg.contains("FirebaseAuthInvalidUserException"))
        assertTrue(msg.contains("ERROR_USER_NOT_FOUND"))
    }

    // ------------------------------------------------------------------
    // LOGIN_AUTH_FAILURE — Null / missing error code
    // ------------------------------------------------------------------

    @Test
    fun `loginAuthFailure with null exception includes prefix and UNKNOWN`() {
        val msg = LoginDiagnostics.formatLoginAuthFailure(null)
        assertTrue("should start with LOGIN_AUTH_FAILURE", msg.startsWith("LOGIN_AUTH_FAILURE"))
        assertTrue("should include UNKNOWN for null exception", msg.contains("UNKNOWN"))
    }

    @Test
    fun `loginAuthFailure with non-firebase exception includes class name`() {
        val e = IllegalStateException("some error")
        val msg = LoginDiagnostics.formatLoginAuthFailure(e)
        assertTrue(msg.contains("IllegalStateException"))
    }

    @Test
    fun `loginAuthFailure logs class and code regardless of raw message`() {
        // The diagnostic must be independent of the (possibly null/unhelpful)
        // raw server message: only the exception class and Firebase error code
        // are emitted, never the server's message text.
        val e = FirebaseAuthException("CODE", "some server detail that must not leak")
        val msg = LoginDiagnostics.formatLoginAuthFailure(e)
        assertTrue(msg.contains("FirebaseAuthException"))
        assertTrue(msg.contains("CODE"))
        assertFalse("raw message must never be echoed", msg.contains("some server detail"))
    }

    // ------------------------------------------------------------------
    // LOGIN_AUTH_FAILURE — No sensitive data
    // ------------------------------------------------------------------

    @Test
    fun `loginAuthFailure must not contain password`() {
        val e = FirebaseAuthInvalidCredentialsException("CODE", "wrong password")
        val msg = LoginDiagnostics.formatLoginAuthFailure(e)
        assertFalse("must not log password in raw text", msg.contains("wrong password"))
    }

    @Test
    fun `loginAuthFailure must not contain token or secret`() {
        val e = FirebaseAuthException("CODE", "An error with token abc123secret occurred")
        val msg = LoginDiagnostics.formatLoginAuthFailure(e)
        assertFalse("must not contain raw exception message text", msg.contains("abc123secret"))
    }

    // ------------------------------------------------------------------
    // Classification → failure-kind-to-diagnostic-detail
    // ------------------------------------------------------------------

    @Test
    fun `classifyLoginFailure kind maps to expected diagnostic detail`() {
        // Verify each LoginFailureKind produces the correct diagnostic detail string
        val eCred = FirebaseAuthInvalidCredentialsException("ERROR_WRONG_PASSWORD", "x")
        assertEquals(
            "FirebaseAuthInvalidCredentialsException:ERROR_WRONG_PASSWORD",
            LoginDiagnostics.failureDetail(eCred)
        )

        val eUser = FirebaseAuthInvalidUserException("ERROR_USER_NOT_FOUND", "x")
        assertEquals(
            "FirebaseAuthInvalidUserException:ERROR_USER_NOT_FOUND",
            LoginDiagnostics.failureDetail(eUser)
        )

        val eNet = FirebaseNetworkException("x")
        assertEquals(
            "FirebaseNetworkException:null",
            LoginDiagnostics.failureDetail(eNet)
        )

        val eRate = FirebaseTooManyRequestsException("x")
        assertEquals(
            "FirebaseTooManyRequestsException:null",
            LoginDiagnostics.failureDetail(eRate)
        )

        val eGeneric = FirebaseAuthException("ERROR_INTERNAL", "x")
        assertEquals(
            "FirebaseAuthException:ERROR_INTERNAL",
            LoginDiagnostics.failureDetail(eGeneric)
        )
    }

    @Test
    fun `failureDetail with null exception returns UNKNOWN`() {
        assertEquals("UNKNOWN:null", LoginDiagnostics.failureDetail(null))
    }
}

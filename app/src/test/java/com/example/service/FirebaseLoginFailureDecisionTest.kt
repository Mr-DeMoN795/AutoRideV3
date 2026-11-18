package com.example.service

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression tests for the PRODUCTION login-failure wiring in [FirebaseManager]:
 * `resolveLoginFailureMessage` must delegate to [LoginErrorMapper] so that
 *
 *  1. a network failure ALWAYS surfaces the localized network message;
 *  2. recognized auth failures surface clear localized user messages instead of
 *     raw Firebase server text;
 *  3. NO condition can resolve a failed login to success — the simulated login
 *     fallback was removed, so a genuine configuration/sandbox condition now
 *     surfaces a generic user-facing message (fail CLOSED) instead of granting
 *     a fake account, Dashboard access, subscription, or device ownership.
 *
 * Runs under Robolectric because constructing the concrete Firebase exception
 * types requires Android's TextUtils to be mocked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FirebaseLoginFailureDecisionTest {

    // ------------------------------------------------------------------
    // 1. NETWORK FAILURE -> localized user message (never success)
    // ------------------------------------------------------------------

    @Test
    fun `network exception resolves to localized network message`() {
        val e = FirebaseNetworkException("Network error has occurred.")
        assertEquals(
            "Unable to connect to Firebase. Check your internet connection and try again.",
            FirebaseManager.resolveLoginFailureMessage(e, "Network error has occurred.", "en")
        )
    }

    @Test
    fun `network message with no exception resolves to localized network message`() {
        assertEquals(
            "Unable to connect to Firebase. Check your internet connection and try again.",
            FirebaseManager.resolveLoginFailureMessage(null, "Unable to connect to the server", "en")
        )
    }

    @Test
    fun `mixed network and config keywords always resolve to network message`() {
        // Worst case in the original bug: raw text contains a genuine config
        // keyword AND "network". Network must win — and failure always stays a failure.
        assertEquals(
            "Unable to connect to Firebase. Check your internet connection and try again.",
            FirebaseManager.resolveLoginFailureMessage(null, "Network error while checking the api key configuration", "en")
        )
    }

    // ------------------------------------------------------------------
    // 2. RECOGNIZED AUTH FAILURES -> localized user messages
    // ------------------------------------------------------------------

    @Test
    fun `invalid credentials resolve to credential specific message`() {
        val e = FirebaseAuthInvalidCredentialsException("ERROR_WRONG_PASSWORD", "The password is invalid.")
        assertEquals(
            "The email or password is incorrect.",
            FirebaseManager.resolveLoginFailureMessage(e, "The password is invalid.", "en")
        )
    }

    @Test
    fun `invalid user resolves to account not found message`() {
        val e = FirebaseAuthInvalidUserException("ERROR_USER_NOT_FOUND", "no user record.")
        assertEquals(
            "No account was found with this email.",
            FirebaseManager.resolveLoginFailureMessage(e, "no user record.", "en")
        )
    }

    @Test
    fun `too many requests resolves to retry later message`() {
        val e = FirebaseTooManyRequestsException("too many requests")
        assertEquals(
            "Too many attempts. Please wait and try again.",
            FirebaseManager.resolveLoginFailureMessage(e, "too many requests", "en")
        )
    }

    @Test
    fun `generic auth failure resolves to generic login message`() {
        val e = FirebaseAuthException("ERROR_INTERNAL_ERROR", "An internal error has occurred.")
        assertEquals(
            "Login failed. Please try again.",
            FirebaseManager.resolveLoginFailureMessage(e, "An internal error has occurred.", "en")
        )
    }

    // ------------------------------------------------------------------
    // 3. GENUINE CONFIG/SANDBOX CONDITIONS FAIL CLOSED (removed fallback)
    // ------------------------------------------------------------------

    @Test
    fun `not authorized config condition fails closed with generic message`() {
        val raw = "This app is not authorized to use Firebase Authentication. " +
            "Please verify the package name and SHA-1 are configured in the Firebase Console."
        assertEquals(
            "a config condition must NEVER grant a simulated login",
            "Login failed. Please try again.",
            FirebaseManager.resolveLoginFailureMessage(null, raw, "en")
        )
    }

    @Test
    fun `default firebase app not initialized fails closed with generic message`() {
        val raw = "Default FirebaseApp is not initialized in this process."
        assertEquals(
            "Login failed. Please try again.",
            FirebaseManager.resolveLoginFailureMessage(null, raw, "en")
        )
    }

    @Test
    fun `recaptcha disabled config condition fails closed with generic message`() {
        val raw = "Recaptcha verification is disabled, but the request requires it."
        assertEquals(
            "Login failed. Please try again.",
            FirebaseManager.resolveLoginFailureMessage(null, raw, "en")
        )
    }

    // ------------------------------------------------------------------
    // Localization
    // ------------------------------------------------------------------

    @Test
    fun `network failure message is localized to Arabic`() {
        val e = FirebaseNetworkException("Network error")
        assertEquals(
            "تعذر الاتصال. تحقق من اتصالك بالإنترنت وحاول مرة أخرى.",
            FirebaseManager.resolveLoginFailureMessage(e, "Network error", "ar")
        )
    }
}
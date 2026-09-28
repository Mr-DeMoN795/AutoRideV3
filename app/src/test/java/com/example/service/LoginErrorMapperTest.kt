package com.example.service

import com.example.service.LoginFailureKind.GENERIC
import com.example.service.LoginFailureKind.INVALID_CREDENTIALS
import com.example.service.LoginFailureKind.NETWORK
import com.example.service.LoginFailureKind.TOO_MANY_REQUESTS
import com.example.service.LoginFailureKind.USER_NOT_FOUND
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthWebException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tests for [LoginErrorMapper] — the single source of truth for Firebase login
 * failure classification and user-facing messaging.
 *
 * Runs under Robolectric because constructing the concrete Firebase exception
 * types (e.g. [com.google.firebase.FirebaseNetworkException]) calls into
 * Android's TextUtils, which is only mocked in the Robolectric environment.
 *
 * Regression focus (from the logout → login "wrong credentials" diagnosis):
 *   1. Invalid credentials  -> credential-specific localized message.
 *   2. Invalid/nonexistent user -> account-not-found message.
 *   3. Network failure      -> network message.
 *   4. Network failure is NEVER remapped to a configuration condition.
 *   5. Too many requests    -> retry-later message.
 *   6. Generic Firebase auth failure -> generic login failure message.
 *   7. Post-login ownership errors remain distinct from credential errors.
 *   8. Password input is passed unchanged to Firebase (never trimmed/modified).
 *   9. Configuration/sandbox conditions classify as GENERIC (fail CLOSED); the
 *      simulated-login fallback has been removed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoginErrorMapperTest {

    // ------------------------------------------------------------------
    // 1. INVALID CREDENTIALS
    // ------------------------------------------------------------------

    @Test
    fun `invalid credentials exception maps to credential specific message`() {
        val e = FirebaseAuthInvalidCredentialsException(
            "ERROR_WRONG_PASSWORD",
            "The password is invalid or the user does not have a password."
        )
        assertEquals(INVALID_CREDENTIALS, LoginErrorMapper.classifyLoginFailure(e, ""))
        assertEquals(
            "The email or password is incorrect.",
            LoginErrorMapper.mapLoginError(e, "", "en")
        )
    }

    @Test
    fun `malformed credential maps to credential specific message`() {
        val e = FirebaseAuthInvalidCredentialsException(
            "ERROR_INVALID_EMAIL",
            "The email address is badly formatted."
        )
        assertEquals(INVALID_CREDENTIALS, LoginErrorMapper.classifyLoginFailure(e, ""))
    }

    @Test
    fun `invalid credentials message fallback works when exception type unknown`() {
        val raw = "The supplied auth credential is malformed or has expired."
        assertEquals(INVALID_CREDENTIALS, LoginErrorMapper.classifyLoginFailure(null, raw))
        assertEquals(
            "The email or password is incorrect.",
            LoginErrorMapper.mapLoginError(null, raw, "en")
        )
    }

    @Test
    fun `invalid credentials maps to Arabic message`() {
        val e = FirebaseAuthInvalidCredentialsException("ERROR_WRONG_PASSWORD", "wrong password")
        assertEquals(
            "البريد الإلكتروني أو كلمة المرور غير صحيح.",
            LoginErrorMapper.mapLoginError(e, "", "ar")
        )
    }

    // ------------------------------------------------------------------
    // 2. USER NOT FOUND / INVALID USER
    // ------------------------------------------------------------------

    @Test
    fun `invalid user exception maps to account-not-found message`() {
        val e = FirebaseAuthInvalidUserException(
            "ERROR_USER_NOT_FOUND",
            "There is no user record corresponding to this identifier."
        )
        assertEquals(USER_NOT_FOUND, LoginErrorMapper.classifyLoginFailure(e, ""))
        assertEquals(
            "No account was found with this email.",
            LoginErrorMapper.mapLoginError(e, "", "en")
        )
    }

    @Test
    fun `user-not-found message fallback works when exception type unknown`() {
        assertEquals(USER_NOT_FOUND, LoginErrorMapper.classifyLoginFailure(null, "no user record found"))
        assertEquals(
            "No account was found with this email.",
            LoginErrorMapper.mapLoginError(null, "There is no user record corresponding to this identifier.", "en")
        )
    }

    @Test
    fun `user not found maps to Arabic message`() {
        val e = FirebaseAuthInvalidUserException("ERROR_USER_NOT_FOUND", "no user record")
        assertEquals(
            "لم يتم العثور على حساب بهذا البريد الإلكتروني.",
            LoginErrorMapper.mapLoginError(e, "", "ar")
        )
    }

    // ------------------------------------------------------------------
    // 3. NETWORK FAILURE
    // ------------------------------------------------------------------

    @Test
    fun `network exception maps to network message`() {
        val e = FirebaseNetworkException(
            "Network error (such as timeout, interrupted connection or unreachable host) has occurred."
        )
        assertEquals(NETWORK, LoginErrorMapper.classifyLoginFailure(e, ""))
        assertEquals(
            "Unable to connect to Firebase. Check your internet connection and try again.",
            LoginErrorMapper.mapLoginError(e, "", "en")
        )
    }

    @Test
    fun `network message fallback works when exception type unknown`() {
        assertEquals(NETWORK, LoginErrorMapper.classifyLoginFailure(null, "Network error: unable to reach host"))
        assertEquals(
            "Unable to connect to Firebase. Check your internet connection and try again.",
            LoginErrorMapper.mapLoginError(null, "Network error", "en")
        )
    }

    @Test
    fun `network failure maps to Arabic message`() {
        val e = FirebaseNetworkException("network failure")
        assertEquals(
            "تعذر الاتصال. تحقق من اتصالك بالإنترنت وحاول مرة أخرى.",
            LoginErrorMapper.mapLoginError(e, "", "ar")
        )
    }

    // ------------------------------------------------------------------
    // 4. NETWORK FAILURE IS NEVER CLASSIFIED AS CONFIGURATION/SIMULATED
    // ------------------------------------------------------------------

    @Test
    fun `firebase network exception is detected as network`() {
        assertTrue(
            LoginErrorMapper.isNetworkFailure(
                FirebaseNetworkException("Network error has occurred."),
                ""
            )
        )
    }

    @Test
    fun `network keyword in raw message is detected as network`() {
        assertTrue(LoginErrorMapper.isNetworkFailure(null, "Network error has occurred."))
        assertTrue(LoginErrorMapper.isNetworkFailure(null, "Unable to connect to the server"))
        assertTrue(LoginErrorMapper.isNetworkFailure(null, "The request timed out"))
    }

    @Test
    fun `config matcher no longer exists - config conditions fail closed`() {
        // The simulated-login fallback was removed. A configuration condition
        // is now classified as a generic failure, never as success.
        val configMessage = "This app is not authorized to use Firebase Authentication. " +
            "Please verify that the correct package name and SHA-1 are configured in the Firebase Console."
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(null, configMessage))
    }

    @Test
    fun `network exception never classifies as generic login success path`() {
        assertEquals(NETWORK, LoginErrorMapper.classifyLoginFailure(FirebaseNetworkException("x"), ""))
    }

    // ------------------------------------------------------------------
    // 5. TOO MANY REQUESTS
    // ------------------------------------------------------------------

    @Test
    fun `too many requests exception maps to retry-later message`() {
        val e = FirebaseTooManyRequestsException(
            "We have blocked all requests from this device due to unusual activity. Try again later."
        )
        assertEquals(TOO_MANY_REQUESTS, LoginErrorMapper.classifyLoginFailure(e, ""))
        assertEquals(
            "Too many attempts. Please wait and try again.",
            LoginErrorMapper.mapLoginError(e, "", "en")
        )
    }

    @Test
    fun `too many requests message fallback works when exception type unknown`() {
        assertEquals(TOO_MANY_REQUESTS, LoginErrorMapper.classifyLoginFailure(null, "too many requests, please slow down"))
    }

    @Test
    fun `too many requests maps to Arabic message`() {
        val e = FirebaseTooManyRequestsException("too many requests")
        assertEquals(
            "محاولات كثيرة جداً. يرجى الانتظار والمحاولة مرة أخرى.",
            LoginErrorMapper.mapLoginError(e, "", "ar")
        )
    }

    // ------------------------------------------------------------------
    // 6. GENERIC FIREBASE AUTH FAILURE
    // ------------------------------------------------------------------

    @Test
    fun `generic firebase auth exception maps to generic login failure message`() {
        val e = FirebaseAuthException("ERROR_INTERNAL_ERROR", "An internal error has occurred.")
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(e, ""))
        assertEquals(
            "Login failed. Please try again.",
            LoginErrorMapper.mapLoginError(e, "", "en")
        )
    }

    @Test
    fun `firebase auth web exception maps to generic login failure message`() {
        val e = FirebaseAuthWebException("ERROR_INTERNAL_ERROR", "An internal error has occurred.")
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(e, ""))
        assertEquals("Login failed. Please try again.", LoginErrorMapper.mapLoginError(e, "", "en"))
    }

    @Test
    fun `unknown exception type falls back to generic message`() {
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(IllegalStateException("boom"), ""))
        assertEquals(
            "Login failed. Please try again.",
            LoginErrorMapper.mapLoginError(IllegalStateException("boom"), "", "en")
        )
    }

    @Test
    fun `null exception and blank raw message maps to generic`() {
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(null, ""))
        assertEquals("Login failed. Please try again.", LoginErrorMapper.mapLoginError(null, "", "en"))
        assertEquals("فشل تسجيل الدخول. يرجى المحاولة مرة أخرى.", LoginErrorMapper.mapLoginError(null, "", "ar"))
    }

    @Test
    fun `generic failure maps to Arabic message`() {
        assertEquals(
            "فشل تسجيل الدخول. يرجى المحاولة مرة أخرى.",
            LoginErrorMapper.mapLoginError(FirebaseAuthException("ERROR_UNKNOWN", "x"), "", "ar")
        )
    }

    @Test
    fun `non-arabic lang falls back to english`() {
        assertEquals(
            "The email or password is incorrect.",
            LoginErrorMapper.mapLoginError(
                FirebaseAuthInvalidCredentialsException("ERROR_WRONG_PASSWORD", "wrong password"),
                "",
                "fr"
            )
        )
    }

    // ------------------------------------------------------------------
    // 7. POST-LOGIN OWNERSHIP ERRORS REMAIN DISTINCT
    // ------------------------------------------------------------------

    @Test
    fun `ownership error code is never remapped to a credential message`() {
        // The login flow passes DEVICE_OWNERSHIP_* codes straight to onFailure
        // WITHOUT routing through mapLoginError. If one slipped through, it must
        // NOT be collapsed into an INVALID_CREDENTIALS / generic message.
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(null, "DEVICE_OWNERSHIP_MISMATCH"))
    }

    @Test
    fun `ownership failure is never network classified by code alone`() {
        // "UNVERIFIED" must not accidentally match the "network" classifier.
        assertFalse(LoginErrorMapper.isNetworkFailure(null, "DEVICE_OWNERSHIP_UNVERIFIED"))
    }

    @Test
    fun `approval disabled and auth state lost codes stay distinct`() {
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(null, "APPROVAL_DISABLED"))
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(null, "AUTH_STATE_LOST"))
    }

    // ------------------------------------------------------------------
    // 8. PASSWORD IS PASSED UNCHANGED TO FIREBASE
    // ------------------------------------------------------------------

    @Test
    fun `password with leading and trailing spaces is never trimmed`() {
        val credentials = LoginErrorMapper.prepareLoginCredentials("User@Example.com", "  pass word  123  ")
        assertEquals("  pass word  123  ", credentials.password)
    }

    @Test
    fun `password with internal spaces is never modified`() {
        val credentials = LoginErrorMapper.prepareLoginCredentials("a@b.com", "my secret pass phrase")
        assertEquals("my secret pass phrase", credentials.password)
    }

    @Test
    fun `password is byte-for-byte identical to input`() {
        val password = " p@ss w0rd \u00A0 \t "
        val credentials = LoginErrorMapper.prepareLoginCredentials("a@b.com", password)
        assertEquals(password, credentials.password)
    }

    @Test
    fun `only surrounding whitespace is stripped from the email`() {
        val credentials = LoginErrorMapper.prepareLoginCredentials("  User@Example.com  ", "pw")
        assertEquals("User@Example.com", credentials.email)
    }

    // ------------------------------------------------------------------
    // 9. CONFIG/SANDBOX CONDITIONS FAIL CLOSED (simulated fallback removed)
    // ------------------------------------------------------------------

    @Test
    fun `not authorized config condition fails closed as generic`() {
        val configMessage = "This app is not authorized to use Firebase Authentication. " +
            "Please verify that the correct package name and SHA-1 are configured in the Firebase Console."
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(null, configMessage))
        assertEquals(
            "Login failed. Please try again.",
            LoginErrorMapper.mapLoginError(null, configMessage, "en")
        )
    }

    @Test
    fun `recaptcha disabled config condition fails closed as generic`() {
        val msg = "Recaptcha verification is disabled, but the request requires it."
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(null, msg))
    }

    @Test
    fun `api key config condition fails closed as generic`() {
        val msg = "Your API key is restricted to prevent this app from being used."
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(null, msg))
    }

    @Test
    fun `default firebase app not initialized fails closed as generic`() {
        val msg = "Default FirebaseApp is not initialized in this process. " +
            "Make sure to call FirebaseApp.initializeApp(Context) first."
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(null, msg))
    }

    @Test
    fun `wrong password stays classified as invalid credentials`() {
        val e = FirebaseAuthInvalidCredentialsException("ERROR_WRONG_PASSWORD", "The password is invalid")
        assertEquals(INVALID_CREDENTIALS, LoginErrorMapper.classifyLoginFailure(e, "The password is invalid"))
    }

    @Test
    fun `unknown user stays classified as user not found`() {
        val e = FirebaseAuthInvalidUserException("ERROR_USER_NOT_FOUND", "no user record")
        assertEquals(USER_NOT_FOUND, LoginErrorMapper.classifyLoginFailure(e, "no user record"))
    }

    @Test
    fun `generic auth internal error stays classified as generic`() {
        val e = FirebaseAuthException("ERROR_INTERNAL_ERROR", "An internal error has occurred.")
        assertEquals(GENERIC, LoginErrorMapper.classifyLoginFailure(e, "An internal error has occurred."))
    }
}
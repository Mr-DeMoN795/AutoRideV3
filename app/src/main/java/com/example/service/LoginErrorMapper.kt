package com.example.service

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException

/**
 * Classification of a real Firebase login failure. Used to pick the exact
 * user-facing message. The simulated-login fallback has been REMOVED: no login
 * failure ever resolves to success.
 */
enum class LoginFailureKind {
    /** FirebaseAuthInvalidCredentialsException: wrong password or malformed credential. */
    INVALID_CREDENTIALS,

    /** FirebaseAuthInvalidUserException: no account exists for this email. */
    USER_NOT_FOUND,

    /** FirebaseNetworkException / network-style failure: never simulated. */
    NETWORK,

    /** FirebaseTooManyRequestsException: rate limited. */
    TOO_MANY_REQUESTS,

    /** Any other Firebase Auth / unknown failure, including configuration/sandbox conditions. */
    GENERIC
}

/** The exact inputs forwarded to the Firebase Auth call. */
data class LoginCredentials(val email: String, val password: String)

/**
 * Single source of truth for login failure classification and user-facing
 * message mapping.
 *
 * Purpose (logout -> login "wrong credentials" diagnosis path):
 *  - Stop showing raw Firebase localizedMessage text to the user.
 *  - FAIL CLOSED: a network failure, a credential failure, or a broken/disabled
 *    Firebase configuration never results in a simulated login success.
 *  - Keep passwords untouched: [prepareLoginCredentials] strips surrounding
 *    whitespace from the EMAIL only; the password is passed through byte-for-byte.
 */
object LoginErrorMapper {

    private val INVALID_CREDENTIAL_MARKERS = listOf(
        "invalid-credential",
        "invalid credential",
        "invalid credentials",
        "wrong-password",
        "wrong password",
        "password is invalid",
        "malformed or has expired",
        "the supplied auth credential"
    )

    private val USER_NOT_FOUND_MARKERS = listOf(
        "user-not-found",
        "user not found",
        "no user record",
        "no account was found",
        "no user found"
    )

    // Network markers live in their own list because a network failure is
    // ALWAYS classified as NETWORK and never matched against anything else.
    private val NETWORK_MARKERS = listOf(
        "network",
        "unable to connect",
        "timed out",
        "timeout",
        "unreachable host",
        "connection failed",
        "socket timeout"
    )

    private val TOO_MANY_MARKERS = listOf(
        "too-many-requests",
        "too many requests",
        "too many attempts"
    )

    // English user-facing messages (Arabic below). Raw server exception text is
    // NEVER exposed to the user here.
    private const val EN_INVALID_CREDENTIALS = "The phone number or password is incorrect."
    private const val EN_USER_NOT_FOUND = "No account was found with this phone number."
    private const val EN_NETWORK = "Unable to connect to Firebase. Check your internet connection and try again."
    private const val EN_TOO_MANY = "Too many attempts. Please wait and try again."
    private const val EN_GENERIC = "Login failed. Please try again."

    private const val AR_INVALID_CREDENTIALS = "رقم الهاتف أو كلمة المرور غير صحيح."
    private const val AR_USER_NOT_FOUND = "لم يتم العثور على حساب برقم الهاتف هذا."
    private const val AR_NETWORK = "تعذر الاتصال. تحقق من اتصالك بالإنترنت وحاول مرة أخرى."
    private const val AR_TOO_MANY = "محاولات كثيرة جداً. يرجى الانتظار والمحاولة مرة أخرى."
    private const val AR_GENERIC = "فشل تسجيل الدخول. يرجى المحاولة مرة أخرى."

    // ------------------------------------------------------------------
    // Classification
    // ------------------------------------------------------------------

    /**
     * Classifies a login failure from the Firebase exception type first, with a
     * keyword-based fallback for cases where only the localized message is
     * available. Network always wins: a network failure can never be classified
     * as a credential/user/config issue.
     */
    fun classifyLoginFailure(e: Exception?, raw: String): LoginFailureKind {
        return when {
            e is FirebaseNetworkException -> LoginFailureKind.NETWORK
            e is FirebaseAuthInvalidCredentialsException -> LoginFailureKind.INVALID_CREDENTIALS
            e is FirebaseAuthInvalidUserException -> LoginFailureKind.USER_NOT_FOUND
            e is FirebaseTooManyRequestsException -> LoginFailureKind.TOO_MANY_REQUESTS
            matches(raw, NETWORK_MARKERS) || matches(e?.message, NETWORK_MARKERS) -> LoginFailureKind.NETWORK
            matches(raw, INVALID_CREDENTIAL_MARKERS) || matches(e?.message, INVALID_CREDENTIAL_MARKERS) -> LoginFailureKind.INVALID_CREDENTIALS
            matches(raw, USER_NOT_FOUND_MARKERS) || matches(e?.message, USER_NOT_FOUND_MARKERS) -> LoginFailureKind.USER_NOT_FOUND
            matches(raw, TOO_MANY_MARKERS) || matches(e?.message, TOO_MANY_MARKERS) -> LoginFailureKind.TOO_MANY_REQUESTS
            e is FirebaseAuthException -> LoginFailureKind.GENERIC
            else -> LoginFailureKind.GENERIC
        }
    }

    /** True when the failure is a network problem, from the exception or the message. */
    fun isNetworkFailure(e: Exception?, raw: String): Boolean {
        if (e is FirebaseNetworkException) return true
        return matches(raw, NETWORK_MARKERS) || matches(e?.message, NETWORK_MARKERS)
    }

    // ------------------------------------------------------------------
    // User-facing messages
    // ------------------------------------------------------------------

    /** Maps a login failure to a clear, localized, non-technical message. */
    fun mapLoginError(e: Exception?, raw: String, appLang: String): String {
        return mapKindToMessage(classifyLoginFailure(e, raw), appLang)
    }

    fun mapKindToMessage(kind: LoginFailureKind, appLang: String): String {
        val ar = appLang == "ar"
        return when (kind) {
            LoginFailureKind.INVALID_CREDENTIALS -> if (ar) AR_INVALID_CREDENTIALS else EN_INVALID_CREDENTIALS
            LoginFailureKind.USER_NOT_FOUND -> if (ar) AR_USER_NOT_FOUND else EN_USER_NOT_FOUND
            LoginFailureKind.NETWORK -> if (ar) AR_NETWORK else EN_NETWORK
            LoginFailureKind.TOO_MANY_REQUESTS -> if (ar) AR_TOO_MANY else EN_TOO_MANY
            LoginFailureKind.GENERIC -> if (ar) AR_GENERIC else EN_GENERIC
        }
    }

    // ------------------------------------------------------------------
    // Credential passthrough
    // ------------------------------------------------------------------

    /**
     * Prepares the values forwarded to Firebase. Passwords may legitimately
     * contain spaces (leading, trailing and internal) and are returned VERBATIM.
     * Only the email gets surrounding whitespace stripped, matching the existing
     * AuthScreen behaviour.
     */
    fun prepareLoginCredentials(email: String, password: String): LoginCredentials {
        return LoginCredentials(
            email = email.trim(),
            password = password
        )
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun matches(text: String?, markers: List<String>): Boolean {
        if (text.isNullOrBlank()) return false
        val lower = text.lowercase()
        return markers.any { lower.contains(it) }
    }
}
package com.example.service

/**
 * Pure, testable presentation decisions for the pre-login breadcrumbs shown on
 * [com.example.ui.AuthScreen] when the startup device-eligibility probe returned
 * [DeviceEligibility.UNKNOWN].
 *
 * UNKNOWN means "new-account eligibility could not be confirmed" — it does NOT
 * necessarily mean the internet is unavailable. So the UNKNOWN banner must be a
 * NEUTRAL (non-error) message, never the red "check your internet / server
 * unavailable" error wording. Real network errors (Firebase login network failure,
 * post-login ownership verification failure) are surfaced separately and keep
 * their error presentation.
 */
object AuthBannerMessage {

    /** Neutral Arabic copy for the UNKNOWN eligibility banner. */
    private const val UNKNOWN_AR =
        "يمكنك تسجيل الدخول إلى حسابك الحالي. إنشاء حساب جديد غير متاح حتى يتم التحقق من الجهاز."

    /** Neutral English copy for the UNKNOWN eligibility banner. */
    private const val UNKNOWN_EN =
        "You can sign in to your existing account. Creating a new account is unavailable until this device can be verified."

    /**
     * Neutral message shown for [DeviceEligibility.UNKNOWN] at startup. Explains
     * that login remains available while new-account creation is blocked until the
     * device can be verified. Selects the Arabic or English copy from [ar].
     */
    fun unknownEligibilityMessage(ar: Boolean): String =
        if (ar) UNKNOWN_AR else UNKNOWN_EN

    /**
     * The UNKNOWN eligibility banner is informational, NOT an error. Callers must
     * render it without red error styling / warning icons / error wording.
     */
    fun unknownEligibilityIsError(): Boolean = false
}
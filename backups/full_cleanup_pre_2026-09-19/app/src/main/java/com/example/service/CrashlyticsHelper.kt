package com.example.service

import com.google.firebase.crashlytics.FirebaseCrashlytics

/**
 * Thin helper around Firebase Crashlytics used to record the startup stage and
 * add breadcrumbs. Keeps the Crashlytics SDK isolated in one place so callsites
 * stay minimal. Only non-sensitive diagnostics are recorded; no passwords,
 * tokens, or credentials are ever logged.
 */
object CrashlyticsHelper {

    private val crashlytics: FirebaseCrashlytics?
        get() = try {
            FirebaseCrashlytics.getInstance()
        } catch (e: Exception) {
            null
        }

    /** Records the current startup stage as both a breadcrumb and the startup_stage custom key. */
    fun stage(stage: String) {
        val cl = crashlytics ?: return
        try {
            cl.setCustomKey("startup_stage", stage)
            cl.log("startup_stage=$stage")
        } catch (e: Exception) {
            // Crashlytics recording must never break the app flow.
        }
    }

    /** Adds a plain diagnostic breadcrumb (no sensitive data). */
    fun log(message: String) {
        val cl = crashlytics ?: return
        try {
            cl.log(message)
        } catch (e: Exception) {
            // Crashlytics recording must never break the app flow.
        }
    }

    /** Associates future crash reports with the Firebase Auth UID only. */
    fun setUser(uid: String?) {
        val cl = crashlytics ?: return
        try {
            if (uid.isNullOrBlank()) {
                cl.setUserId("unauthenticated")
            } else {
                cl.setUserId(uid)
            }
        } catch (e: Exception) {
            // Crashlytics recording must never break the app flow.
        }
    }

    /**
     * Safe Crashlytics end-to-end test. Records a NON-FATAL exception instead of
     * crashing the app. It is only ever invoked via an explicit adb Intent extra
     * (crashlytics_test=true) and never in normal app flow.
     */
    fun recordTestReport() {
        val cl = crashlytics ?: return
        try {
            cl.setCustomKey("test_report", true)
            cl.log("Manual Crashlytics end-to-end test triggered via adb intent extra")
            cl.recordException(
                IllegalStateException("Crashlytics end-to-end test report (non-fatal)")
            )
        } catch (e: Exception) {
            // Crashlytics recording must never break the app flow.
        }
    }
}

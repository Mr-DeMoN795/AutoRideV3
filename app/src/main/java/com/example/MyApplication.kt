package com.example

import android.app.Application
import com.example.service.DiagnosticReporter
import com.example.service.SimulationRemovalMigration
import com.example.settings.RejectSettings

class MyApplication : Application() {

    override fun onCreate() {
        super.onCreate()

        // Remove all legacy simulated-account state (simulated login, simulated
        // UIDs, placeholder phones). Idempotent — safe to run on every process
        // start; completes in negligible time.
        SimulationRemovalMigration.cleanup(this)

        // Reject Non-Matching Orders is a strict opt-in feature: it defaults to OFF and is
        // forced OFF once as a one-time migration for users upgrading from older versions where
        // it may have defaulted ON. Runs at process start, before the UI or the scanning service
        // read the setting. Never resets the user's choice afterward.
        RejectSettings.migrateOnce(this)

        // 🔐 Check integrity at app launch
        if (TamperDetection.isAppTampered(this)) {
            handleTamperedApp()
        }

        // Remote diagnostic sessions: reconcile any stale OPEN session from a previous process as
        // UNEXPECTED_END and cache the remote on/off flag. Read-only and non-blocking.
        DiagnosticReporter.onProcessStart(this)

        // Remote kill switch is validated against Firestore by MainActivity's startup check.
        // Firestore is the master switch: the local flag alone must never lock the app,
        // because it may hold a stale value after the developer re-enables the app remotely.
    }

    private fun handleTamperedApp() {
        // Launch lockout screen and clear all tasks
        val intent = android.content.Intent(this, TamperedActivity::class.java).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                    android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
    }
}

package com.example

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import java.security.MessageDigest

object TamperDetection {

    // ⚠️ PASTE YOUR HASH HERE (from SignatureHelper above)
    // We use a template placeholder by default. If this is unchanged, we will not lock
    // the user out so that the app remains testable in development and the preview emulator.
    private const val VALID_SIGNATURE_HASH = "YOUR_BASE64_SHA256_HASH_HERE"

    // Only allow installs from these sources
    private val VALID_INSTALLERS = setOf(
        "com.android.vending",        // Google Play Store
        "com.google.android.feedback", // Play Store feedback
        null,                          // Direct ADB install / Android Studio / AI Studio development
        ""                             // Empty installer
    )

    /**
     * Returns true if the app has been tampered with.
     * Safe to call on any thread.
     *
     * Behaviour:
     * - Debug builds (installed via Android Studio "Run") always return false so development
     *   on a phone or emulator is never blocked.
     * - Release builds that still use the placeholder hash run in LOGGING-ONLY (safe) mode
     *   so nothing locks until the real release hash is configured.
     * - Once the real hash is set, release builds enforce signature + installer + debugger
     *   + emulator checks.
     */
    fun isAppTampered(context: Context): Boolean {
        // Log the current signature so user can find it in Logcat
        SignatureHelper.printSignatureHash(context)

        // Never lock debug builds: Android Studio "Run" installs debuggable APKs signed with
        // the debug keystore, whose signature differs from the release key. Blocking them would
        // lock your own phone/emulator during development.
        if (isDebuggable(context)) {
            android.util.Log.d("MY_SIGNATURE", "Debuggable build detected. Tamper protection is bypassed for development.")
            return false
        }

        // If the placeholder is still used, do not activate lockout yet.
        // This acts as a safe mode until the developer configures the real release hash.
        if (VALID_SIGNATURE_HASH == "YOUR_BASE64_SHA256_HASH_HERE") {
            android.util.Log.w("MY_SIGNATURE", "VALID_SIGNATURE_HASH is still using the placeholder. Tamper protection is running in LOGGING-ONLY mode.")
            return false
        }

        return !isSignatureValid(context)
            || !isInstallerValid(context)
            || isDebuggerAttached()
            || isRunningInEmulatorSuspiciously(context)
    }

    // --- Debug Build Detection ---
    private fun isDebuggable(context: Context): Boolean {
        return (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    // --- Signature Check ---
    private fun isSignatureValid(context: Context): Boolean {
        return try {
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNATURES
                )
            }

            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                packageInfo.signatures
            }

            signatures?.any { sig ->
                val md = MessageDigest.getInstance("SHA-256")
                md.update(sig.toByteArray())
                val hash = Base64.encodeToString(md.digest(), Base64.NO_WRAP)
                hash == VALID_SIGNATURE_HASH
            } ?: false
        } catch (e: Exception) {
            false // Any error = treat as tampered
        }
    }

    // --- Installer Source Check ---
    private fun isInstallerValid(context: Context): Boolean {
        return try {
            val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.packageManager
                    .getInstallSourceInfo(context.packageName)
                    .installingPackageName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getInstallerPackageName(context.packageName)
            }
            installer in VALID_INSTALLERS
        } catch (e: Exception) {
            false
        }
    }

    // --- Debugger Check ---
    private fun isDebuggerAttached(): Boolean {
        return android.os.Debug.isDebuggerConnected()
    }

    // --- Basic Emulator Check ---
    // Only enforced for release (non-debuggable) builds. Debug builds are allowed so the
    // developer can still test on an emulator in Android Studio without being locked out.
    private fun isRunningInEmulatorSuspiciously(context: Context): Boolean {
        val fingerprint = Build.FINGERPRINT ?: ""
        val isEmulator = fingerprint.contains("generic") ||
                fingerprint.contains("vbox") ||
                Build.MODEL.contains("Emulator") ||
                Build.MODEL.contains("Android SDK built")

        if (isEmulator) {
            android.util.Log.d("MY_SIGNATURE", "Running in emulator environment.")
        }

        return isEmulator && !isDebuggable(context)
    }
}

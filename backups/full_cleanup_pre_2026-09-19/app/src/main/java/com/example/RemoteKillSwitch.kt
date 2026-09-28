package com.example

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.example.service.AutoClickerService
import com.example.service.FirebaseManager
import com.example.service.CrashlyticsHelper
import com.google.firebase.firestore.FirebaseFirestore

object RemoteKillSwitch {
    private const val TAG = "RemoteKillSwitch"
    private const val PREFS_NAME = "taxi_clicker_prefs"
    private const val KEY_APP_DISABLED = "app_permanently_disabled"

    private const val LOCKOUT_COALESCE_WINDOW_MS = 1000L
    private var lastLockoutLaunchAtMs = 0L

    /**
     * Checks if the app is locally flagged as disabled.
     */
    fun isAppDisabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_APP_DISABLED, false)
    }

    /**
     * Flags the app locally as disabled.
     */
    fun disableAppLocally(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_APP_DISABLED, true).apply()
    }

    /**
     * Clears the local disabled flag so the app can be re-enabled when the remote switch is off.
     */
    fun enableAppLocally(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_APP_DISABLED, false).apply()
    }

    /**
     * Directs the user permanently to DisabledActivity.
     *
     * Coalesces near-simultaneous duplicate invocations (e.g. the startup
     * one-shot check and the realtime listener's initial snapshot) so the
     * lockout activity is launched at most once per short window. The guard
     * is purely in-process and time-based: it cannot permanently suppress a
     * legitimate later lockout, and it is independent of the persisted
     * disabled flag.
     */
    @Synchronized
    fun triggerLockout(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLockoutLaunchAtMs < LOCKOUT_COALESCE_WINDOW_MS) {
            Log.d(TAG, "Suppressing duplicate lockout launch")
            return
        }
        lastLockoutLaunchAtMs = now

        // Stop any in-progress automation (scanning, active cancellation, overlay, foreground
        // notification) via the service's existing stop command. Accessibility stays intact.
        try {
            context.startService(
                Intent(context, AutoClickerService::class.java)
                    .setAction(AutoClickerService.ACTION_STOP_OVERLAY)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send stop command to AutoClickerService: ${e.message}")
        }

        val intent = Intent(context, DisabledActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        context.startActivity(intent)
        if (context is Activity) {
            context.finish()
        }
    }

    /**
     * Fetches the global configuration from Firestore and validates if the application or its current
     * versionName/versionCode is disabled. Checks are performed on Firestore path "app_config/kill_switch".
     * The app is disabled when "disable_all" is true, OR the current version appears in "disabled_versions".
     */
    fun checkRemoteKillSwitch(context: Context, onResult: (isDisabled: Boolean) -> Unit = {}) {
        try {
            CrashlyticsHelper.stage("kill_switch_check")
            val db = FirebaseManager.firestore ?: FirebaseFirestore.getInstance()
            db.collection("app_config").document("kill_switch").get()
                .addOnSuccessListener { document ->
                    if (document != null && document.exists()) {
                        val globalDisable = document.getBoolean("disable_all") ?: false

                        // Per-version blocking (matches either versionName or versionCode)
                        val disabledVersions = document.get("disabled_versions") as? List<*>
                        val versionBlocked = disabledVersions != null &&
                            isVersionMatched(disabledVersions, context)

                        if (globalDisable || versionBlocked) {
                            Log.w(TAG, "Kill-switch activated remotely! GlobalDisable: $globalDisable, VersionBlocked: $versionBlocked")
                            CrashlyticsHelper.log("remote kill switch ACTIVATED (global=$globalDisable, versionBlocked=$versionBlocked)")
                            disableAppLocally(context)
                            onResult(true)
                            return@addOnSuccessListener
                        }
                    } else {
                        Log.w(TAG, "Kill-switch document does not exist in Firestore! Make sure you created 'app_config' collection and 'kill_switch' document.")
                    }
                    // Firestore is the master switch: clear the local flag whenever the remote state is enabled
                    CrashlyticsHelper.log("remote kill switch check OK")
                    enableAppLocally(context)
                    onResult(false)
                }
                .addOnFailureListener { e ->
                    val errorMsg = e.message ?: "Unknown error"
                    Log.e(TAG, "Failed to fetch remote kill switch configuration: $errorMsg")
                    CrashlyticsHelper.log("remote kill switch check FAILED: $errorMsg")
                    
                    // Show a toast message to the developer to easily diagnose Firestore connection issues
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        android.widget.Toast.makeText(
                            context,
                            "Kill Switch Check Failed:\n$errorMsg\n\n(Verify Firestore Security Rules / Connection!)",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    onResult(isAppDisabled(context))
                }
        } catch (e: Exception) {
            Log.e(TAG, "Error obtaining Firestore instance: ${e.message}")
            onResult(isAppDisabled(context))
        }
    }

    /**
     * Checks whether the current app version appears in the disabled versions list.
     * Matches either versionName or versionCode (exact match, or bracketed strings like ["1", "1.0"]).
     */
    private fun isVersionMatched(disabledVersions: List<*>, context: Context): Boolean {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val currentVersionName = packageInfo.versionName ?: ""
        val currentVersionCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            packageInfo.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            packageInfo.versionCode
        }

        for (item in disabledVersions) {
            if (item == null) continue
            val strItem = item.toString().trim()
            if (strItem == currentVersionName || strItem == currentVersionCode.toString()) {
                return true
            }
            // Handle bracketed array representations like ["1", "1.0"] or ["1","1.0"]
            if (strItem.startsWith("[") && strItem.endsWith("]")) {
                val content = strItem.substring(1, strItem.length - 1)
                val parts = content.split(",")
                for (part in parts) {
                    val cleaned = part.trim().removeSurrounding("\"").removeSurrounding("'").trim()
                    if (cleaned == currentVersionName || cleaned == currentVersionCode.toString()) {
                        return true
                    }
                }
            }
        }
        return false
    }

    /**
     * Listen to remote kill switch in real-time to disable live-running applications.
     */
    fun listenToKillSwitch(
        context: Context,
        onDisabledTriggered: () -> Unit
    ): com.google.firebase.firestore.ListenerRegistration? {
        return try {
            CrashlyticsHelper.stage("kill_switch_listener")
            val db = FirebaseManager.firestore ?: FirebaseFirestore.getInstance()
            db.collection("app_config").document("kill_switch")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        val errorMsg = error.message ?: "Unknown error"
                        Log.e(TAG, "Error listening to remote kill switch", error)
                        CrashlyticsHelper.log("remote kill switch listener error: $errorMsg")
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            android.widget.Toast.makeText(
                                context,
                                "Kill Switch Real-time Listener Failed:\n$errorMsg\n\n(Verify Firestore Rules!)",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                        return@addSnapshotListener
                    }

                    if (snapshot != null && snapshot.exists()) {
                        val globalDisable = snapshot.getBoolean("disable_all") ?: false

                        // Per-version blocking (matches either versionName or versionCode)
                        val disabledVersions = snapshot.get("disabled_versions") as? List<*>
                        val versionBlocked = disabledVersions != null &&
                            isVersionMatched(disabledVersions, context)

                        if (globalDisable || versionBlocked) {
                            CrashlyticsHelper.log("remote kill switch listener triggered disabled state")
                            disableAppLocally(context)
                            onDisabledTriggered()
                        } else {
                            // Remote switch cleared while app is running → re-enable locally
                            enableAppLocally(context)
                        }
                    }
                }
        } catch (e: Exception) {
            Log.e(TAG, "Error adding snapshot listener: ${e.message}")
            null
        }
    }
}

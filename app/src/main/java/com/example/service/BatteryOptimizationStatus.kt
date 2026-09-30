package com.example.service

import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * Read-only battery optimization diagnostic helper.
 *
 * Checks whether AutoRide is currently exempt from Android battery optimization / Doze.
 * Never prompts, never requests exemption, never launches settings, and never holds a wake lock.
 */
object BatteryOptimizationStatus {

    enum class BatteryOptimizationState {
        EXEMPT,
        RESTRICTED,
        UNKNOWN
    }

    fun check(context: Context): BatteryOptimizationState {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    ?: return BatteryOptimizationState.UNKNOWN
                val packageName = context.packageName
                if (powerManager.isIgnoringBatteryOptimizations(packageName)) {
                    BatteryOptimizationState.EXEMPT
                } else {
                    BatteryOptimizationState.RESTRICTED
                }
            } else {
                // Prior to Android M (API 23), battery optimization restriction mode did not exist
                BatteryOptimizationState.EXEMPT
            }
        } catch (_: Throwable) {
            // Fail-open: Never allow battery status queries to throw or disrupt automation
            BatteryOptimizationState.UNKNOWN
        }
    }
}

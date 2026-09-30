package com.example.service

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings

/**
 * Diagnostic data snapshot and status formatting layer for AutoRide.
 *
 * Provides read-only visibility into service connectivity, protection status,
 * event pipeline health, and battery optimization state.
 * Contains ZERO order details, location text, or accessibility node data.
 */
data class DiagnosticSnapshot(
    val serviceConnected: Boolean,
    val keepAliveRunning: Boolean,
    val healthClassification: ServiceHealth.HealthState,
    val lastAccessibilityEventAtMs: Long?,
    val lastRelevantTaxiEventAtMs: Long?,
    val lastServiceInterruptedAtMs: Long?,
    val lastServiceDestroyedAtMs: Long?,
    val batteryOptimizationStatus: BatteryOptimizationStatus.BatteryOptimizationState
) {
    val accessibilityStatusText: String
        get() = if (serviceConnected) "Connected" else "Disconnected"

    val protectionStatusText: String
        get() = if (keepAliveRunning) "Running" else "Not Running"

    val eventPipelineStatusText: String
        get() = when (healthClassification) {
            ServiceHealth.HealthState.CONNECTED_ACTIVE -> "Active"
            ServiceHealth.HealthState.CONNECTED_IDLE -> "Idle"
            ServiceHealth.HealthState.DISCONNECTED -> "Disconnected"
        }

    val taxiEventActivityStatusText: String
        get() = eventPipelineStatusText

    val batteryStatusText: String
        get() = when (batteryOptimizationStatus) {
            BatteryOptimizationStatus.BatteryOptimizationState.EXEMPT -> "Unrestricted"
            BatteryOptimizationStatus.BatteryOptimizationState.RESTRICTED -> "Restricted"
            BatteryOptimizationStatus.BatteryOptimizationState.UNKNOWN -> "Unknown"
        }
}

object ServiceDiagnostics {

    fun capture(
        context: Context,
        nowMs: Long = SystemClock.elapsedRealtime(),
        recencyThresholdMs: Long = ServiceHealth.DEFAULT_RECENCY_THRESHOLD_MS
    ): DiagnosticSnapshot {
        return try {
            val healthSnapshot = ServiceHealth.getSnapshot(nowMs, recencyThresholdMs)
            val keepAlive = KeepAliveService.isKeepAliveRunning
            val batteryStatus = BatteryOptimizationStatus.check(context)

            DiagnosticSnapshot(
                serviceConnected = healthSnapshot.serviceConnected,
                keepAliveRunning = keepAlive,
                healthClassification = healthSnapshot.state,
                lastAccessibilityEventAtMs = healthSnapshot.lastAccessibilityEventAtMs,
                lastRelevantTaxiEventAtMs = healthSnapshot.lastRelevantTaxiEventAtMs,
                lastServiceInterruptedAtMs = healthSnapshot.lastServiceInterruptedAtMs,
                lastServiceDestroyedAtMs = healthSnapshot.lastServiceDestroyedAtMs,
                batteryOptimizationStatus = batteryStatus
            )
        } catch (_: Throwable) {
            // Fail-open: return safe fallback
            DiagnosticSnapshot(
                serviceConnected = false,
                keepAliveRunning = false,
                healthClassification = ServiceHealth.HealthState.DISCONNECTED,
                lastAccessibilityEventAtMs = null,
                lastRelevantTaxiEventAtMs = null,
                lastServiceInterruptedAtMs = null,
                lastServiceDestroyedAtMs = null,
                batteryOptimizationStatus = BatteryOptimizationStatus.BatteryOptimizationState.UNKNOWN
            )
        }
    }

    fun formatRelativeTime(
        elapsedRealtimeMs: Long?,
        nowMs: Long = SystemClock.elapsedRealtime()
    ): String {
        if (elapsedRealtimeMs == null || elapsedRealtimeMs <= 0L) return "Never"
        val diffMs = (nowMs - elapsedRealtimeMs).coerceAtLeast(0L)
        val seconds = diffMs / 1000
        return when {
            seconds < 60 -> if (seconds <= 1) "1 second ago" else "$seconds seconds ago"
            seconds < 3600 -> {
                val minutes = seconds / 60
                if (minutes <= 1) "1 minute ago" else "$minutes minutes ago"
            }
            seconds < 86400 -> {
                val hours = seconds / 3600
                if (hours <= 1) "1 hour ago" else "$hours hours ago"
            }
            else -> {
                val days = seconds / 86400
                if (days <= 1) "1 day ago" else "$days days ago"
            }
        }
    }

    fun generateDiagnosticReport(
        context: Context,
        nowMs: Long = SystemClock.elapsedRealtime()
    ): String {
        val snapshot = capture(context, nowMs)
        return buildString {
            appendLine("AutoRide Diagnostic Report")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android Version: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Accessibility: ${snapshot.accessibilityStatusText}")
            appendLine("Protection Service: ${snapshot.protectionStatusText}")
            appendLine("Taxi Event Activity: ${snapshot.taxiEventActivityStatusText}")
            appendLine("Battery Optimization: ${snapshot.batteryStatusText}")
            appendLine("Last Accessibility Event: ${formatRelativeTime(snapshot.lastAccessibilityEventAtMs, nowMs)}")
            appendLine("Last Relevant Taxi Event: ${formatRelativeTime(snapshot.lastRelevantTaxiEventAtMs, nowMs)}")
            appendLine("Last Service Interruption: ${formatRelativeTime(snapshot.lastServiceInterruptedAtMs, nowMs)}")
            appendLine("Last Service Destruction: ${formatRelativeTime(snapshot.lastServiceDestroyedAtMs, nowMs)}")
        }
    }

    fun createAccessibilitySettingsIntent(): Intent {
        return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }

    fun createBatterySettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        } else {
            Intent(Settings.ACTION_SETTINGS)
        }
    }
}

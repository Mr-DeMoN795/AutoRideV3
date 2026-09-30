package com.example.service

import android.os.SystemClock

/**
 * Passive Accessibility Health and Heartbeat Monitor.
 *
 * Observes and records lightweight service lifecycle and event timestamps.
 * Completely decoupled from scanners, parsing, matching, Accept, Reject, sound, and navigation.
 * Never stores order details, passenger info, location text, or accessibility node contents.
 */
object ServiceHealth {

    const val DEFAULT_RECENCY_THRESHOLD_MS = 60_000L

    enum class HealthState {
        CONNECTED_ACTIVE,
        CONNECTED_IDLE,
        DISCONNECTED
    }

    data class ServiceHealthSnapshot(
        val serviceConnected: Boolean,
        val serviceConnectedAtMs: Long?,
        val lastAccessibilityEventAtMs: Long?,
        val lastRelevantTaxiEventAtMs: Long?,
        val lastServiceInterruptedAtMs: Long?,
        val lastServiceDestroyedAtMs: Long?,
        val state: HealthState
    )

    private val lock = Any()

    @Volatile
    private var serviceConnected: Boolean = false

    @Volatile
    private var serviceConnectedAtMs: Long? = null

    @Volatile
    private var lastAccessibilityEventAtMs: Long? = null

    @Volatile
    private var lastRelevantTaxiEventAtMs: Long? = null

    @Volatile
    private var lastServiceInterruptedAtMs: Long? = null

    @Volatile
    private var lastServiceDestroyedAtMs: Long? = null

    fun recordServiceConnected(nowMs: Long = SystemClock.elapsedRealtime()) {
        try {
            synchronized(lock) {
                serviceConnected = true
                serviceConnectedAtMs = nowMs
            }
        } catch (_: Throwable) {
            // Fail-open: Never allow health recording to fail callers
        }
    }

    fun recordAccessibilityEvent(nowMs: Long = SystemClock.elapsedRealtime()) {
        try {
            lastAccessibilityEventAtMs = nowMs
        } catch (_: Throwable) {
            // Fail-open: Constant-time assignment
        }
    }

    fun recordRelevantTaxiEvent(nowMs: Long = SystemClock.elapsedRealtime()) {
        try {
            lastRelevantTaxiEventAtMs = nowMs
        } catch (_: Throwable) {
            // Fail-open: Constant-time assignment
        }
    }

    fun recordServiceInterrupted(nowMs: Long = SystemClock.elapsedRealtime()) {
        try {
            synchronized(lock) {
                lastServiceInterruptedAtMs = nowMs
            }
        } catch (_: Throwable) {
            // Fail-open
        }
    }

    fun recordServiceDestroyed(nowMs: Long = SystemClock.elapsedRealtime()) {
        try {
            synchronized(lock) {
                serviceConnected = false
                lastServiceDestroyedAtMs = nowMs
            }
        } catch (_: Throwable) {
            // Fail-open
        }
    }

    fun classify(
        nowMs: Long = SystemClock.elapsedRealtime(),
        recencyThresholdMs: Long = DEFAULT_RECENCY_THRESHOLD_MS
    ): HealthState {
        val connected = serviceConnected
        if (!connected) return HealthState.DISCONNECTED

        val lastEvent = lastAccessibilityEventAtMs
        return if (lastEvent != null && (nowMs - lastEvent) in 0..recencyThresholdMs) {
            HealthState.CONNECTED_ACTIVE
        } else {
            HealthState.CONNECTED_IDLE
        }
    }

    fun getSnapshot(
        nowMs: Long = SystemClock.elapsedRealtime(),
        recencyThresholdMs: Long = DEFAULT_RECENCY_THRESHOLD_MS
    ): ServiceHealthSnapshot {
        synchronized(lock) {
            return ServiceHealthSnapshot(
                serviceConnected = serviceConnected,
                serviceConnectedAtMs = serviceConnectedAtMs,
                lastAccessibilityEventAtMs = lastAccessibilityEventAtMs,
                lastRelevantTaxiEventAtMs = lastRelevantTaxiEventAtMs,
                lastServiceInterruptedAtMs = lastServiceInterruptedAtMs,
                lastServiceDestroyedAtMs = lastServiceDestroyedAtMs,
                state = classify(nowMs, recencyThresholdMs)
            )
        }
    }

    fun reset() {
        synchronized(lock) {
            serviceConnected = false
            serviceConnectedAtMs = null
            lastAccessibilityEventAtMs = null
            lastRelevantTaxiEventAtMs = null
            lastServiceInterruptedAtMs = null
            lastServiceDestroyedAtMs = null
        }
    }
}

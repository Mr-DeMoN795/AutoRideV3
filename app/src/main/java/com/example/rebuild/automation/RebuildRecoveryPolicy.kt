package com.example.rebuild.automation

/**
 * Pure timing policy for the rebuilt scanner.
 *
 * The fast path is event-driven. BURST_DELAYS_MS is a short render-completion retry sequence,
 * not a permanent poll. Periodic recovery is deliberately slower: 100 ms while a supported taxi
 * foreground is known, and 500 ms after the foreground is known to be unsupported/absent.
 */
object RebuildRecoveryPolicy {
    val BURST_DELAYS_MS = longArrayOf(2L, 8L, 16L, 32L)

    const val SUPPORTED_RECOVERY_MS = 100L
    const val UNSUPPORTED_RECOVERY_MS = 500L
    const val REQUIRED_UNSUPPORTED_OBSERVATIONS = 2

    fun recoveryDelayMs(lastForegroundSupported: Boolean?): Long =
        if (lastForegroundSupported == false) UNSUPPORTED_RECOVERY_MS
        else SUPPORTED_RECOVERY_MS
}

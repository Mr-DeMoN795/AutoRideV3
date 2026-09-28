package com.example.service

// Stage 3 — Fallback acquisition budget.
//
// The 2 ms fallback loop waits for a legitimate order while the selected taxi app is (or may be)
// foreground. Acquiring the active window every 2 ms is only meaningful then: while ANY unsupported
// app is foreground, each acquisition resolves a huge unrelated accessibility root that is
// immediately discarded — pure wasted tree-walk/parse work done at busy-spin pace.
//
// This policy keeps the 2 ms floor untouched for supported/unknown foregrounds and paces
// unsupported-foreground acquisition at a slow recheck interval. It never lowers the pacing floor,
// never delays a supported app's reaction (a supported foreground acquires at the same 2 ms ceiling
// as before), and never affects the immediate accessibility-event path (the primary reaction path).
object FallbackAcquisitionPolicy {

    // The acquisition floor. MUST stay identical to AutoClickerService.FALLBACK_POLL_DELAY_MS so
    // supported-taxi reaction speed is byte-for-byte unchanged.
    const val FAST_ACQUIRE_INTERVAL_MS = AutoClickerService.FALLBACK_POLL_DELAY_MS

    // Re-check interval for a KNOWN-unsupported foreground package. Slow enough to stop wasted
    // acquisitions, fast enough to notice a package switch (switch back to the taxi) promptly.
    const val SLOW_RECHECK_INTERVAL_MS = 500L

    // Pure decision, fully unit-tested.
    //
    //   lastPackageSupported == null   -> unknown (never acquired, or previous root had no package):
    //                                     acquire at the fast floor so the environment is learned.
    //   lastPackageSupported == true    -> selected taxi foreground: acquire at the fast 2 ms floor.
    //   lastPackageSupported == false   -> unrelated app foreground: only re-acquire on the slow
    //                                      interval.
    fun shouldAcquire(
        lastPackageSupported: Boolean?,
        lastAcquireElapsedRealtime: Long,
        nowElapsedRealtime: Long
    ): Boolean {
        if (lastPackageSupported == null) return true
        val budget = if (lastPackageSupported) FAST_ACQUIRE_INTERVAL_MS else SLOW_RECHECK_INTERVAL_MS
        return nowElapsedRealtime - lastAcquireElapsedRealtime >= budget
    }
}
package com.example.service

/**
 * Pure, testable policy for the subscription near-expiry warning.
 *
 * Single source of truth for the "< 24 hours remaining" decision that used to be
 * inlined in AutoClickerDashboard (MainActivity.kt), plus the relative remaining-time
 * formatting. This object intentionally has NO Android/Compose dependencies so the
 * 24-hour rule and bilingual formatting are unit-testable.
 *
 * The warning is now shown as an in-app Dashboard dialog only — it no longer posts
 * an Android system notification, so no sound / tray entry is produced.
 */
object SubscriptionWarningPolicy {

    /** Existing near-expiry window: warn only when strictly less than 24h remain. */
    const val WARNING_WINDOW_MS: Long = 24L * 60 * 60 * 1000L

    /**
     * True when the subscription expiry is within the near-expiry window
     * (0 < remaining time < 24h), mirroring the original
     * `diffMs > 0L && diffMs < 24 * 60 * 60 * 1000L` rule exactly.
     * Expired (now >= expiresAt) and no-subscription (expiresAt <= 0) are false.
     */
    fun shouldShowWarning(expiresAtMs: Long, nowMs: Long): Boolean =
        expiresAtMs > 0L && nowMs < expiresAtMs && (expiresAtMs - nowMs) < WARNING_WINDOW_MS

    /**
     * Once-per-expiry guard: warn when the expiry is inside the window AND the same
     * expiry has not already been flagged for display. Preserves the original
     * `subscriptionExpiresAtMs != hasShownSubscriptionWarningForThisExpiry` behavior
     * so Compose recomposition never re-shows the dialog for the same expiry.
     */
    fun shouldTriggerForExpiry(expiresAtMs: Long, hasShownForExpiry: Long, nowMs: Long): Boolean =
        expiresAtMs != hasShownForExpiry && shouldShowWarning(expiresAtMs, nowMs)

    /** Relative remaining-time wording shown in the warning dialog / profile status. */
    fun formatRemainingTime(expiresAtMs: Long, nowMs: Long, ar: Boolean): String {
        val diffMs = expiresAtMs - nowMs
        if (diffMs <= 0) {
            return if (ar) "منتهي" else "Expired"
        }

        val totalMinutes = diffMs / (60 * 1000)
        val totalHours = totalMinutes / 60
        val totalDays = totalHours / 24

        val remainingHours = totalHours % 24
        val remainingMinutes = totalMinutes % 60

        return if (ar) {
            if (totalDays > 0) {
                listOfNotNull(
                    arabicDays(totalDays),
                    remainingHours.takeIf { it > 0 }?.let(::arabicHours)
                ).joinToString(" و")
            } else if (totalHours > 0) {
                listOfNotNull(
                    arabicHours(totalHours),
                    remainingMinutes.takeIf { it > 0 }?.let(::arabicMinutes)
                ).joinToString(" و")
            } else {
                if (totalMinutes > 0) arabicMinutes(totalMinutes) else "أقل من دقيقة"
            }
        } else {
            if (totalDays > 0) {
                "$totalDays days & $remainingHours hours"
            } else if (totalHours > 0) {
                "$totalHours hours & $remainingMinutes minutes"
            } else {
                "$totalMinutes minutes"
            }
        }
    }

    private fun arabicDays(value: Long): String = when (value) {
        1L -> "يوم"
        2L -> "يومان"
        in 3L..10L -> "$value أيام"
        else -> "$value يومًا"
    }

    private fun arabicHours(value: Long): String = when (value) {
        1L -> "ساعة"
        2L -> "ساعتان"
        in 3L..10L -> "$value ساعات"
        else -> "$value ساعة"
    }

    private fun arabicMinutes(value: Long): String = when (value) {
        1L -> "دقيقة"
        2L -> "دقيقتان"
        in 3L..10L -> "$value دقائق"
        else -> "$value دقيقة"
    }
}

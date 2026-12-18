package com.example.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build

enum class SubscriptionMilestone(
    val keySuffix: String,
    val leadTimeMs: Long,
    val requestCode: Int
) {
    THREE_DAYS("3d", 3L * 24L * 60L * 60L * 1000L, 6101),
    ONE_DAY("1d", 24L * 60L * 60L * 1000L, 6102),
    TWELVE_HOURS("12h", 12L * 60L * 60L * 1000L, 6103)
}

/**
 * Schedules and triggers local AlarmManager reminders at 3 days, 1 day, and 12 hours
 * before subscription expiry, deduplicated per (expiresAtMs, milestone).
 */
object SubscriptionReminderScheduler {
    const val ACTION_SUBSCRIPTION_REMINDER = "com.example.action.SUBSCRIPTION_REMINDER"
    const val EXTRA_MILESTONE = "extra_milestone"
    const val EXTRA_EXPIRES_AT_MS = "extra_expires_at_ms"

    @Volatile
    private var appContext: Context? = null

    fun registerAppContext(context: Context) {
        appContext = context.applicationContext ?: context
    }

    internal fun appContextOrNull(): Context? = appContext

    private fun notifPrefs(context: Context): SharedPreferences =
        (context.applicationContext ?: context).getSharedPreferences(NotificationHistoryStore.PREFS_NAME, Context.MODE_PRIVATE)

    private fun sentKey(expiresAtMs: Long, keySuffix: String): String =
        "sub_rem_${expiresAtMs}_${keySuffix}"

    private fun isSent(context: Context, expiresAtMs: Long, keySuffix: String): Boolean =
        notifPrefs(context).getBoolean(sentKey(expiresAtMs, keySuffix), false)

    private fun markSent(context: Context, expiresAtMs: Long, keySuffix: String) {
        notifPrefs(context).edit().putBoolean(sentKey(expiresAtMs, keySuffix), true).apply()
    }

    private fun buildPendingIntent(
        context: Context,
        milestone: SubscriptionMilestone,
        expiresAtMs: Long,
        flags: Int
    ): PendingIntent? {
        val appCtx = context.applicationContext ?: context
        val intent = Intent(appCtx, SubscriptionReminderReceiver::class.java).apply {
            action = ACTION_SUBSCRIPTION_REMINDER
            putExtra(EXTRA_MILESTONE, milestone.keySuffix)
            putExtra(EXTRA_EXPIRES_AT_MS, expiresAtMs)
        }
        return PendingIntent.getBroadcast(
            appCtx,
            milestone.requestCode,
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun cancelAll(context: Context) {
        runCatching {
            val appCtx = context.applicationContext ?: context
            val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            for (milestone in SubscriptionMilestone.entries) {
                val pi = buildPendingIntent(appCtx, milestone, 0L, PendingIntent.FLAG_NO_CREATE)
                if (pi != null) {
                    am.cancel(pi)
                    pi.cancel()
                }
            }
        }
    }

    /**
     * Schedules future milestone alarms (3d, 1d, 12h before [expiresAtMs]).
     * If [nowMs] is already inside a milestone window, triggers only the most urgent
     * unsent milestone once and marks earlier windows handled to avoid notification bursts.
     */
    fun scheduleForExpiry(
        context: Context,
        expiresAtMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): List<SubscriptionMilestone> {
        val appCtx = context.applicationContext ?: context
        cancelAll(appCtx)
        if (expiresAtMs <= nowMs) return emptyList()

        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val scheduled = mutableListOf<SubscriptionMilestone>()
        val overdue = mutableListOf<SubscriptionMilestone>()

        for (milestone in SubscriptionMilestone.entries) {
            if (isSent(appCtx, expiresAtMs, milestone.keySuffix)) continue
            val triggerAtMs = expiresAtMs - milestone.leadTimeMs
            if (triggerAtMs > nowMs) {
                val pi = buildPendingIntent(appCtx, milestone, expiresAtMs, PendingIntent.FLAG_UPDATE_CURRENT)
                if (am != null && pi != null) {
                    runCatching {
                        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
                        if (canExact) {
                            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                        } else {
                            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                        }
                        scheduled.add(milestone)
                    }
                }
            } else {
                overdue.add(milestone)
            }
        }

        if (overdue.isNotEmpty()) {
            // Only notify the most urgent overdue window (smallest leadTimeMs), suppress earlier ones.
            val urgent = overdue.minByOrNull { it.leadTimeMs }
            for (m in overdue) {
                if (m != urgent) markSent(appCtx, expiresAtMs, m.keySuffix)
            }
            if (urgent != null) {
                triggerReminder(appCtx, urgent, expiresAtMs)
            }
        }

        return scheduled
    }

    fun rescheduleFromSavedPrefs(
        context: Context,
        nowMs: Long = System.currentTimeMillis()
    ) {
        runCatching {
            val appCtx = context.applicationContext ?: context
            val prefs = DeviceSessionPrefs.get(appCtx)
            val status = prefs.getString("subscription_verification_status", null)
            val expiresAtMs = prefs.getLong("subscription_expires_at_ms", 0L)
            if (status == SubscriptionStatus.ACTIVE.name && expiresAtMs > nowMs) {
                scheduleForExpiry(appCtx, expiresAtMs, nowMs)
            } else {
                cancelAll(appCtx)
            }
        }
    }

    fun onReminderTriggered(
        context: Context,
        milestoneKeySuffix: String?,
        expiresAtMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val appCtx = context.applicationContext ?: context
        if (expiresAtMs <= nowMs) return false
        val milestone = SubscriptionMilestone.entries.firstOrNull { it.keySuffix == milestoneKeySuffix } ?: return false

        // Skip if subscription was renewed or cleared to a different expiry/status
        val sessionPrefs = DeviceSessionPrefs.get(appCtx)
        val savedStatus = sessionPrefs.getString("subscription_verification_status", null)
        val savedExpiry = sessionPrefs.getLong("subscription_expires_at_ms", 0L)
        if (savedExpiry > 0L && savedExpiry != expiresAtMs) return false
        if (savedStatus != null && savedStatus != SubscriptionStatus.ACTIVE.name) return false

        return triggerReminder(appCtx, milestone, expiresAtMs)
    }

    private fun triggerReminder(
        context: Context,
        milestone: SubscriptionMilestone,
        expiresAtMs: Long
    ): Boolean {
        if (isSent(context, expiresAtMs, milestone.keySuffix)) return false
        markSent(context, expiresAtMs, milestone.keySuffix)

        val ar = OrderNotificationHelper.isArabic(context)
        val (title, body) = when (milestone) {
            SubscriptionMilestone.THREE_DAYS -> if (ar) {
                "تذكير الاشتراك • 3 أيام متبقية" to "سينتهي اشتراك Auto Ride خلال 3 أيام. يرجى التجديد لتجنب توقف الخدمة."
            } else {
                "Subscription Reminder • 3 Days Left" to "Your Auto Ride subscription expires in 3 days. Renew soon to avoid interruption."
            }
            SubscriptionMilestone.ONE_DAY -> if (ar) {
                "تذكير الاشتراك • يوم واحد متبقي" to "سينتهي اشتراك Auto Ride خلال 24 ساعة. يرجى التجديد قريباً."
            } else {
                "Subscription Reminder • 1 Day Left" to "Your Auto Ride subscription expires within 24 hours. Please renew soon."
            }
            SubscriptionMilestone.TWELVE_HOURS -> if (ar) {
                "تنبيه عاجل • 12 ساعة على انتهاء الاشتراك" to "تبقى أقل من 12 ساعة على انتهاء اشتراك Auto Ride."
            } else {
                "Urgent Reminder • 12 Hours Left" to "Less than 12 hours remain before your Auto Ride subscription expires."
            }
        }

        OrderNotificationHelper.showSubscriptionReminder(
            context = context,
            milestoneKey = "${expiresAtMs}_${milestone.keySuffix}",
            title = title,
            message = body
        )
        return true
    }
}

package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles local subscription reminder alarms and reschedules alarms + periodic announcement sync on boot.
 */
class SubscriptionReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context?.applicationContext ?: context ?: return
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                SubscriptionReminderScheduler.registerAppContext(ctx)
                SubscriptionReminderScheduler.rescheduleFromSavedPrefs(ctx)
                if (DeviceSessionPrefs.get(ctx).getBoolean("is_logged_in", false)) {
                    AnnouncementSyncJobService.schedule(ctx)
                }
            }
            SubscriptionReminderScheduler.ACTION_SUBSCRIPTION_REMINDER -> {
                val milestone = intent.getStringExtra(SubscriptionReminderScheduler.EXTRA_MILESTONE)
                val expiresAtMs = intent.getLongExtra(SubscriptionReminderScheduler.EXTRA_EXPIRES_AT_MS, 0L)
                SubscriptionReminderScheduler.onReminderTriggered(ctx, milestone, expiresAtMs)
            }
        }
    }
}

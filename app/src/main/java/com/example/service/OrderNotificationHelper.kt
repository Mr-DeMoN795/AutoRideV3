package com.example.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.R
import java.util.Locale

/**
 * Centralized notification dispatcher covering:
 * - Order alerts ("autoride_order_alerts") — silent heads-up alerts so SoundHelper never clashes
 * - Live run pinned status ("autoride_live_run") — low-priority ongoing KeepAlive status
 * - Subscription expiry alerts ("autoride_subscription_alerts") — high-priority reminders + history
 * - Admin messages ("autoride_admin_messages") — sticky until swiped/tapped + history
 */
object OrderNotificationHelper {
    const val CHANNEL_ID = "autoride_order_alerts"
    const val CHANNEL_LIVE_RUN = "autoride_live_run"
    const val CHANNEL_SUBSCRIPTION = "autoride_subscription_alerts"
    const val CHANNEL_ADMIN_MESSAGES = "autoride_admin_messages"

    private const val PREFS_NAME = "taxi_clicker_prefs"

    internal const val NOTIFICATION_ID_ACCEPTED = 3001
    internal const val NOTIFICATION_ID_REJECTED = 3002
    internal const val NOTIFICATION_ID_BLOCKED = 3003
    internal const val NOTIFICATION_ID_PROTECTION = 3004
    private const val NOTIFICATION_ID_SUB_BASE = 4100
    private const val NOTIFICATION_ID_ADMIN_BASE = 5000
    internal const val PINNED_SCAN_THROTTLE_MS = 2500L

    private val pinnedLock = Any()
    private var lastPinnedKey: String? = null
    private var lastPinnedNonActionAtMs: Long = 0L

    internal fun resetPinnedThrottleForTests() {
        synchronized(pinnedLock) {
            lastPinnedKey = null
            lastPinnedNonActionAtMs = 0L
        }
    }

    internal fun isArabic(context: Context): Boolean = runCatching {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val defaultLang = if ((context.resources.configuration.locales.get(0)?.language ?: Locale.getDefault().language).startsWith("ar")) "ar" else "en"
        (prefs.getString("app_lang", defaultLang) ?: defaultLang) == "ar"
    }.getOrDefault(false)

    private fun localizeProvider(providerName: String, ar: Boolean): String {
        val trimmed = providerName.trim()
        return when {
            trimmed.equals("Jeeny", ignoreCase = true) -> if (ar) "جيني" else "Jeeny"
            trimmed.equals("Petra", ignoreCase = true) || trimmed.equals("Petra Ride", ignoreCase = true) ->
                if (ar) "بترا رايد" else "Petra Ride"
            else -> trimmed
        }
    }

    private fun formatOrderDetails(priceText: String?, etaText: String?, fallback: String): String {
        val parts = listOfNotNull(
            priceText?.trim()?.takeIf { it.isNotEmpty() },
            etaText?.trim()?.takeIf { it.isNotEmpty() }
        )
        return if (parts.isNotEmpty()) parts.joinToString(" • ") else fallback
    }

    private fun ensureChannel(
        context: Context,
        channelId: String,
        name: String,
        descriptionText: String,
        importance: Int,
        showBadge: Boolean
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(channelId) == null) {
            val channel = NotificationChannel(channelId, name, importance).apply {
                description = descriptionText
                setSound(null, null)
                enableVibration(false)
                setShowBadge(showBadge)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun ensureOrderChannel(context: Context, ar: Boolean) = ensureChannel(
        context = context,
        channelId = CHANNEL_ID,
        name = if (ar) "تنبيهات الطلبات" else "Order Alerts",
        descriptionText = if (ar) "إشعارات قبول ورفض الطلبات وحالة الحماية" else "Heads-up alerts for accepted, rejected, blocked orders, and protection status",
        importance = NotificationManager.IMPORTANCE_HIGH,
        showBadge = true
    )

    private fun ensureLiveRunChannel(context: Context, ar: Boolean) = ensureChannel(
        context = context,
        channelId = CHANNEL_LIVE_RUN,
        name = if (ar) "حالة التشغيل المباشرة" else "Live Run Status",
        descriptionText = if (ar) "إشعار مستمر لحالة الفحص والقبول أثناء التشغيل" else "Ongoing status while Auto Ride protection is active",
        importance = NotificationManager.IMPORTANCE_LOW,
        showBadge = false
    )

    private fun ensureSubscriptionChannel(context: Context, ar: Boolean) = ensureChannel(
        context = context,
        channelId = CHANNEL_SUBSCRIPTION,
        name = if (ar) "تنبيهات الاشتراك" else "Subscription Alerts",
        descriptionText = if (ar) "تذكيرات قرب انتهاء صلاحية الاشتراك" else "Reminders before your subscription expires",
        importance = NotificationManager.IMPORTANCE_HIGH,
        showBadge = true
    )

    private fun ensureAdminChannel(context: Context, ar: Boolean) = ensureChannel(
        context = context,
        channelId = CHANNEL_ADMIN_MESSAGES,
        name = if (ar) "رسائل الإدارة" else "Admin Messages",
        descriptionText = if (ar) "إشعارات وإعلانات الإدارة المهمة" else "Important announcements and updates from Auto Ride",
        importance = NotificationManager.IMPORTANCE_HIGH,
        showBadge = true
    )

    private fun launchPendingIntent(appCtx: Context, requestCode: Int): PendingIntent? {
        val launchIntent = appCtx.packageManager?.getLaunchIntentForPackage(appCtx.packageName) ?: return null
        return PendingIntent.getActivity(
            appCtx,
            requestCode,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun postNotification(
        context: Context,
        notificationId: Int,
        title: String,
        body: String,
        timeoutAfterMs: Long? = null,
        category: String = NotificationCompat.CATEGORY_STATUS
    ) {
        runCatching {
            val appCtx = context.applicationContext ?: context
            val compatManager = NotificationManagerCompat.from(appCtx)
            if (!compatManager.areNotificationsEnabled()) return

            val ar = isArabic(appCtx)
            ensureOrderChannel(appCtx, ar)

            val contentIntent = launchPendingIntent(appCtx, notificationId)
            val builder = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(category)
                .setSound(null)
                .setVibrate(null)
                .setAutoCancel(true)
                .apply {
                    if (contentIntent != null) setContentIntent(contentIntent)
                    if (timeoutAfterMs != null && timeoutAfterMs > 0L) setTimeoutAfter(timeoutAfterMs)
                }

            compatManager.notify(notificationId, builder.build())
        }
    }

    fun notifyOrderAccepted(
        context: Context,
        providerName: String,
        priceText: String?,
        etaText: String?
    ) {
        runCatching {
            val appCtx = context.applicationContext ?: context
            val ar = isArabic(appCtx)
            val provider = localizeProvider(providerName, ar)
            val title = if (ar) "تم قبول الطلب • $provider" else "Order Accepted • $provider"
            val body = formatOrderDetails(
                priceText = priceText,
                etaText = etaText,
                fallback = if (ar) "تم تنفيذ القبول بنجاح" else "Accepted automatically"
            )
            postNotification(
                context = appCtx,
                notificationId = NOTIFICATION_ID_ACCEPTED,
                title = title,
                body = body,
                timeoutAfterMs = 8000L
            )
        }
    }

    fun notifyOrderRejected(
        context: Context,
        providerName: String,
        priceText: String?,
        etaText: String?
    ) {
        runCatching {
            val appCtx = context.applicationContext ?: context
            val ar = isArabic(appCtx)
            val provider = localizeProvider(providerName, ar)
            val title = if (ar) "تم رفض الطلب • $provider" else "Order Rejected • $provider"
            val body = formatOrderDetails(
                priceText = priceText,
                etaText = etaText,
                fallback = if (ar) "لم يطابق شروط الطلب" else "Order did not match conditions"
            )
            postNotification(
                context = appCtx,
                notificationId = NOTIFICATION_ID_REJECTED,
                title = title,
                body = body,
                timeoutAfterMs = 5000L
            )
        }
    }

    fun notifyBlockedLocation(
        context: Context,
        blockedText: String,
        matchedText: String
    ) {
        runCatching {
            val appCtx = context.applicationContext ?: context
            val ar = isArabic(appCtx)
            val title = if (ar) "تم تخطي طلب • موقع محظور" else "Blocked Location Skipped"
            val cleanBlocked = blockedText.trim()
            val cleanMatched = matchedText.trim()
            val body = if (cleanMatched.isNotEmpty() && !cleanMatched.equals(cleanBlocked, ignoreCase = true)) {
                if (ar) "محظور: $cleanBlocked ($cleanMatched)" else "Blocked: $cleanBlocked ($cleanMatched)"
            } else {
                if (ar) "موقع محظور: $cleanBlocked" else "Blocked location: $cleanBlocked"
            }
            postNotification(
                context = appCtx,
                notificationId = NOTIFICATION_ID_BLOCKED,
                title = title,
                body = body,
                timeoutAfterMs = 7000L
            )
        }
    }

    fun notifyProtectionStopped(
        context: Context,
        reason: String
    ) {
        runCatching {
            val appCtx = context.applicationContext ?: context
            val ar = isArabic(appCtx)
            val title = if (ar) "توقف Auto Ride عن العمل" else "Auto Ride Stopped"
            val body = reason.trim().ifEmpty {
                if (ar) "يرجى التحقق من أذونات الخدمة" else "Please verify app permissions"
            }
            NotificationHistoryStore.addIfNew(
                appCtx,
                NotificationRecord(
                    id = "system_stopped_${System.currentTimeMillis()}",
                    title = title,
                    message = body,
                    type = NotificationType.SYSTEM,
                    timestampMs = System.currentTimeMillis(),
                    isRead = false
                )
            )
            postNotification(
                context = appCtx,
                notificationId = NOTIFICATION_ID_PROTECTION,
                title = title,
                body = body,
                category = NotificationCompat.CATEGORY_ERROR
            )
        }
    }

    fun updatePinnedRunStatus(
        context: Context,
        providerName: String?,
        statusText: String
    ) {
        runCatching {
            val appCtx = context.applicationContext ?: context
            val compatManager = NotificationManagerCompat.from(appCtx)
            if (!compatManager.areNotificationsEnabled()) return

            val ar = isArabic(appCtx)
            val cleanStatus = statusText.trim().ifEmpty {
                if (ar) "الحماية نشطة" else KeepAliveService.NOTIFICATION_TEXT
            }
            val normalizedProvider = providerName?.trim().orEmpty()
            val cacheKey = "$normalizedProvider|$cleanStatus"
            val isActionUpdate = cleanStatus.startsWith("Accepted", ignoreCase = true) ||
                cleanStatus.startsWith("Rejected", ignoreCase = true) ||
                cleanStatus.startsWith("تم القبول") ||
                cleanStatus.startsWith("تم الرفض")
            val nowMs = SystemClock.elapsedRealtime()

            synchronized(pinnedLock) {
                if (cacheKey == lastPinnedKey) return
                if (!isActionUpdate && lastPinnedKey != null && (nowMs - lastPinnedNonActionAtMs) < PINNED_SCAN_THROTTLE_MS) {
                    return
                }
                lastPinnedKey = cacheKey
                lastPinnedNonActionAtMs = nowMs
            }

            ensureLiveRunChannel(appCtx, ar)

            val localizedProvider = normalizedProvider.takeIf { it.isNotEmpty() }?.let { localizeProvider(it, ar) }
            val title = if (localizedProvider != null) {
                if (ar) "اوتو رايد • $localizedProvider" else "Auto Ride • $localizedProvider"
            } else {
                if (ar) "اوتو رايد" else "Auto Ride"
            }
            val contentIntent = launchPendingIntent(appCtx, KeepAliveService.NOTIFICATION_ID)

            val builder = NotificationCompat.Builder(appCtx, CHANNEL_LIVE_RUN)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(cleanStatus)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setSound(null)
                .setVibrate(null)
                .apply {
                    if (contentIntent != null) setContentIntent(contentIntent)
                }

            compatManager.notify(KeepAliveService.NOTIFICATION_ID, builder.build())
        }
    }

    fun clearPinnedRunStatus(context: Context) {
        runCatching {
            synchronized(pinnedLock) {
                lastPinnedKey = null
                lastPinnedNonActionAtMs = 0L
            }
            val appCtx = context.applicationContext ?: context
            val compatManager = NotificationManagerCompat.from(appCtx)
            if (KeepAliveService.isKeepAliveRunning && ProductShellAccessibilityService.isOverlayActiveFlow.value) {
                updatePinnedRunStatus(appCtx, null, KeepAliveService.NOTIFICATION_TEXT)
            } else {
                compatManager.cancel(KeepAliveService.NOTIFICATION_ID)
            }
        }
    }

    fun showSubscriptionReminder(
        context: Context,
        milestoneKey: String,
        title: String,
        message: String
    ) {
        runCatching {
            val appCtx = context.applicationContext ?: context
            val cleanKey = milestoneKey.trim().ifEmpty { "default" }
            val cleanTitle = title.trim()
            val cleanMsg = message.trim()
            NotificationHistoryStore.addIfNew(
                appCtx,
                NotificationRecord(
                    id = "sub_$cleanKey",
                    title = cleanTitle,
                    message = cleanMsg,
                    type = NotificationType.SUBSCRIPTION,
                    timestampMs = System.currentTimeMillis(),
                    isRead = false
                )
            )

            val compatManager = NotificationManagerCompat.from(appCtx)
            if (!compatManager.areNotificationsEnabled()) return

            val ar = isArabic(appCtx)
            ensureSubscriptionChannel(appCtx, ar)

            val notificationId = NOTIFICATION_ID_SUB_BASE + (cleanKey.hashCode() and 0x0FFF)
            val contentIntent = launchPendingIntent(appCtx, notificationId)
            val builder = NotificationCompat.Builder(appCtx, CHANNEL_SUBSCRIPTION)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(cleanTitle)
                .setContentText(cleanMsg)
                .setStyle(NotificationCompat.BigTextStyle().bigText(cleanMsg))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setSound(null)
                .setVibrate(null)
                .setAutoCancel(true)
                .apply {
                    if (contentIntent != null) setContentIntent(contentIntent)
                }

            compatManager.notify(notificationId, builder.build())
        }
    }

    fun showAdminMessage(
        context: Context,
        announcementId: String,
        title: String,
        message: String
    ) {
        runCatching {
            val appCtx = context.applicationContext ?: context
            val cleanId = announcementId.trim()
            if (cleanId.isEmpty()) return
            val ar = isArabic(appCtx)
            val cleanTitle = title.trim().ifEmpty {
                if (ar) "رسالة من الإدارة" else "Admin Message"
            }
            val cleanMsg = message.trim()

            NotificationHistoryStore.addIfNew(
                appCtx,
                NotificationRecord(
                    id = cleanId,
                    title = cleanTitle,
                    message = cleanMsg,
                    type = NotificationType.ADMIN_MESSAGE,
                    timestampMs = System.currentTimeMillis(),
                    isRead = false
                )
            )

            if (NotificationHistoryStore.wasAdminNotificationPosted(appCtx, cleanId)) return

            val compatManager = NotificationManagerCompat.from(appCtx)
            if (!compatManager.areNotificationsEnabled()) return

            ensureAdminChannel(appCtx, ar)

            val notificationId = NOTIFICATION_ID_ADMIN_BASE + (cleanId.hashCode() and 0x0FFF)
            val contentIntent = launchPendingIntent(appCtx, notificationId)
            val builder = NotificationCompat.Builder(appCtx, CHANNEL_ADMIN_MESSAGES)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(cleanTitle)
                .setContentText(cleanMsg)
                .setStyle(NotificationCompat.BigTextStyle().bigText(cleanMsg))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setSound(null)
                .setVibrate(null)
                .setAutoCancel(false)
                .setOngoing(false)
                .apply {
                    if (contentIntent != null) setContentIntent(contentIntent)
                }

            compatManager.notify(notificationId, builder.build())
            NotificationHistoryStore.markAdminNotificationPosted(appCtx, cleanId)
        }
    }
}

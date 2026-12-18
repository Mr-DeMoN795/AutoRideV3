package com.example.service

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OrderNotificationHelperTest {

    private lateinit var context: Context
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("app_lang", "en")
            .commit()
        context.getSharedPreferences(NotificationHistoryStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        NotificationHistoryStore.clearAll(context)
        OrderNotificationHelper.resetPinnedThrottleForTests()
        KeepAliveService.isKeepAliveRunning = false
        ProductShellAccessibilityService.isOverlayActiveFlow.value = false
        shadowOf(notificationManager).setNotificationsEnabled(true)
    }

    @Test
    fun `channel uses IMPORTANCE_HIGH with sound and vibration disabled`() {
        OrderNotificationHelper.notifyOrderAccepted(context, "Jeeny", "3.50 JOD", "4 min")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = notificationManager.getNotificationChannel(OrderNotificationHelper.CHANNEL_ID)
            assertNotNull(channel)
            assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
            assertNull(channel.sound)
            assertFalse(channel.shouldVibrate())
        }
    }

    @Test
    fun `notifications respect disabled permission and fail open`() {
        shadowOf(notificationManager).setNotificationsEnabled(false)

        OrderNotificationHelper.notifyOrderAccepted(context, "Jeeny", "3.50 JOD", "4 min")
        OrderNotificationHelper.notifyOrderRejected(context, "Petra Ride", "1.20 JOD", "15 min")
        OrderNotificationHelper.notifyBlockedLocation(context, "Airport", "Queen Alia Airport")
        OrderNotificationHelper.notifyProtectionStopped(context, "Overlay disabled")

        assertEquals(0, shadowOf(notificationManager).allNotifications.size)
    }

    @Test
    fun `accepted and rejected notifications format English and timeout cleanly`() {
        OrderNotificationHelper.notifyOrderAccepted(context, "Jeeny", "3.50 JOD", "4 min")
        val accepted = shadowOf(notificationManager).getNotification(OrderNotificationHelper.NOTIFICATION_ID_ACCEPTED)
        assertNotNull(accepted)
        assertEquals("Order Accepted • Jeeny", accepted.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("3.50 JOD • 4 min", accepted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertTrue((accepted.flags and Notification.FLAG_AUTO_CANCEL) != 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            assertEquals(8000L, accepted.timeoutAfter)
        }

        OrderNotificationHelper.notifyOrderRejected(context, "Petra Ride", "1.20 JOD", "15 min")
        val rejected = shadowOf(notificationManager).getNotification(OrderNotificationHelper.NOTIFICATION_ID_REJECTED)
        assertNotNull(rejected)
        assertEquals("Order Rejected • Petra Ride", rejected.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("1.20 JOD • 15 min", rejected.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertTrue((rejected.flags and Notification.FLAG_AUTO_CANCEL) != 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            assertEquals(5000L, rejected.timeoutAfter)
        }
    }

    @Test
    fun `Arabic app_lang switches titles to Arabic for all notification types`() {
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("app_lang", "ar")
            .commit()

        OrderNotificationHelper.notifyOrderAccepted(context, "Jeeny", "3.50 د.أ", "4 د")
        val accepted = shadowOf(notificationManager).getNotification(OrderNotificationHelper.NOTIFICATION_ID_ACCEPTED)
        assertEquals("تم قبول الطلب • جيني", accepted.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())

        OrderNotificationHelper.notifyOrderRejected(context, "Petra Ride", "1.20 د.أ", "15 د")
        val rejected = shadowOf(notificationManager).getNotification(OrderNotificationHelper.NOTIFICATION_ID_REJECTED)
        assertEquals("تم رفض الطلب • بترا رايد", rejected.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())

        OrderNotificationHelper.notifyBlockedLocation(context, "المطار", "مطار الملكة علياء")
        val blocked = shadowOf(notificationManager).getNotification(OrderNotificationHelper.NOTIFICATION_ID_BLOCKED)
        assertNotNull(blocked)
        assertTrue(blocked.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.contains("المطار") == true)

        OrderNotificationHelper.notifyProtectionStopped(context, "توقف إمكانية الوصول")
        val stopped = shadowOf(notificationManager).getNotification(OrderNotificationHelper.NOTIFICATION_ID_PROTECTION)
        assertNotNull(stopped)
        assertEquals("توقف إمكانية الوصول", stopped.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `pinned live run notification updates KeepAlive ID and clears cleanly`() {
        OrderNotificationHelper.updatePinnedRunStatus(context, "Jeeny", "Accepted • 3.50 JOD")

        val pinned = shadowOf(notificationManager).getNotification(KeepAliveService.NOTIFICATION_ID)
        assertNotNull(pinned)
        assertEquals("Auto Ride • Jeeny", pinned.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("Accepted • 3.50 JOD", pinned.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertTrue((pinned.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertTrue((pinned.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = notificationManager.getNotificationChannel(OrderNotificationHelper.CHANNEL_LIVE_RUN)
            assertNotNull(channel)
            assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        }

        OrderNotificationHelper.clearPinnedRunStatus(context)
        assertNull(shadowOf(notificationManager).getNotification(KeepAliveService.NOTIFICATION_ID))
    }

    @Test
    fun `admin message posts sticky notification once and records in history`() {
        OrderNotificationHelper.showAdminMessage(context, "ann_42", "System Update", "Please update tonight.")
        OrderNotificationHelper.showAdminMessage(context, "ann_42", "System Update", "Please update tonight.")

        val records = NotificationHistoryStore.getAll(context)
        assertEquals(1, records.size)
        assertEquals(NotificationType.ADMIN_MESSAGE, records[0].type)
        assertEquals(1, NotificationHistoryStore.unreadCount(context))

        val posted = shadowOf(notificationManager).allNotifications
            .filter {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    it.channelId == OrderNotificationHelper.CHANNEL_ADMIN_MESSAGES
                } else true
            }
        assertEquals(1, posted.size)
        assertTrue((posted[0].flags and Notification.FLAG_AUTO_CANCEL) == 0)
        assertTrue((posted[0].flags and Notification.FLAG_ONGOING_EVENT) == 0)
    }

    @Test
    fun `pinned live run throttles Scanning updates and deduplicates identical status while Accepted and Rejected update immediately`() {
        OrderNotificationHelper.updatePinnedRunStatus(context, "Jeeny", "Scanning • 2.50 JOD")
        val first = shadowOf(notificationManager).getNotification(KeepAliveService.NOTIFICATION_ID)
        assertEquals("Scanning • 2.50 JOD", first.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        // Within 2500ms window, another non-action Scanning update is throttled
        ShadowSystemClock.advanceBy(Duration.ofMillis(500L))
        OrderNotificationHelper.updatePinnedRunStatus(context, "Jeeny", "Scanning • 3.00 JOD")
        val stillFirst = shadowOf(notificationManager).getNotification(KeepAliveService.NOTIFICATION_ID)
        assertEquals("Scanning • 2.50 JOD", stillFirst.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        // After 2500ms window elapses, Scanning update is delivered
        ShadowSystemClock.advanceBy(Duration.ofMillis(2100L))
        OrderNotificationHelper.updatePinnedRunStatus(context, "Jeeny", "Scanning • 3.00 JOD")
        val updatedScanning = shadowOf(notificationManager).getNotification(KeepAliveService.NOTIFICATION_ID)
        assertEquals("Scanning • 3.00 JOD", updatedScanning.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        // Accepted and Rejected bypass throttle and update immediately
        OrderNotificationHelper.updatePinnedRunStatus(context, "Jeeny", "Accepted • 3.50 JOD • 12 ms")
        val accepted = shadowOf(notificationManager).getNotification(KeepAliveService.NOTIFICATION_ID)
        assertEquals("Accepted • 3.50 JOD • 12 ms", accepted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        OrderNotificationHelper.updatePinnedRunStatus(context, "Petra Ride", "Rejected • 1.20 JOD • 14 ms")
        val rejected = shadowOf(notificationManager).getNotification(KeepAliveService.NOTIFICATION_ID)
        assertEquals("Rejected • 1.20 JOD • 14 ms", rejected.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        // Exact duplicate is skipped (cancelling underlying notification verifies notify() was not re-invoked)
        notificationManager.cancel(KeepAliveService.NOTIFICATION_ID)
        OrderNotificationHelper.updatePinnedRunStatus(context, "Petra Ride", "Rejected • 1.20 JOD • 14 ms")
        assertNull(shadowOf(notificationManager).getNotification(KeepAliveService.NOTIFICATION_ID))
    }
}

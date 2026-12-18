package com.example.service

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.ui.AutoRideHomeScreen
import com.example.ui.AutoRideNotificationsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NotificationHistoryAndReminderTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var alarmManager: AlarmManager
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        context.getSharedPreferences(NotificationHistoryStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        DeviceSessionPrefs.get(context).edit().clear().commit()
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("app_lang", "en")
            .commit()
        NotificationHistoryStore.clearAll(context)
        SubscriptionReminderScheduler.registerAppContext(context)
        shadowOf(notificationManager).setNotificationsEnabled(true)
    }

    @Test
    fun `NotificationHistoryStore persists newest-first, dedupes, marks read, and deletes`() {
        val addedOld = NotificationHistoryStore.addIfNew(
            context,
            NotificationRecord("id_1", "Older", "Msg 1", NotificationType.SYSTEM, 1000L)
        )
        val addedNew = NotificationHistoryStore.addIfNew(
            context,
            NotificationRecord("id_2", "Newer", "Msg 2", NotificationType.ADMIN_MESSAGE, 2000L)
        )
        val duplicate = NotificationHistoryStore.addIfNew(
            context,
            NotificationRecord("id_2", "Dup", "Dup", NotificationType.ADMIN_MESSAGE, 3000L)
        )

        assertTrue(addedOld)
        assertTrue(addedNew)
        assertFalse(duplicate)
        assertEquals(2, NotificationHistoryStore.unreadCountFlow.value)

        val all = NotificationHistoryStore.getAll(context)
        assertEquals(listOf("id_2", "id_1"), all.map { it.id })

        NotificationHistoryStore.markAllRead(context)
        assertEquals(0, NotificationHistoryStore.unreadCount(context))
        assertTrue(NotificationHistoryStore.getAll(context).all { it.isRead })

        NotificationHistoryStore.deleteById(context, "id_1")
        assertEquals(listOf("id_2"), NotificationHistoryStore.getAll(context).map { it.id })

        NotificationHistoryStore.clearAll(context)
        assertTrue(NotificationHistoryStore.getAll(context).isEmpty())
    }

    @Test
    fun `SubscriptionReminderScheduler schedules 3d 1d 12h alarms and dedupes triggers`() {
        val nowMs = 1_700_000_000_000L
        val expiresAtMs = nowMs + 5L * 24L * 60L * 60L * 1000L

        val scheduled = SubscriptionReminderScheduler.scheduleForExpiry(context, expiresAtMs, nowMs)
        assertEquals(3, scheduled.size)
        assertEquals(3, shadowOf(alarmManager).scheduledAlarms.size)

        val firstTrigger = SubscriptionReminderScheduler.onReminderTriggered(
            context,
            SubscriptionMilestone.THREE_DAYS.keySuffix,
            expiresAtMs,
            nowMs
        )
        val duplicateTrigger = SubscriptionReminderScheduler.onReminderTriggered(
            context,
            SubscriptionMilestone.THREE_DAYS.keySuffix,
            expiresAtMs,
            nowMs
        )
        assertTrue(firstTrigger)
        assertFalse(duplicateTrigger)
        assertEquals(1, NotificationHistoryStore.getAll(context).size)
        assertEquals(NotificationType.SUBSCRIPTION, NotificationHistoryStore.getAll(context)[0].type)
    }

    @Test
    fun `SubscriptionStateStore save schedules reminders when active and cancels when expired`() {
        val prefs = DeviceSessionPrefs.get(context)
        val futureExpiry = System.currentTimeMillis() + 6L * 24L * 60L * 60L * 1000L

        SubscriptionStateStore.save(
            prefs,
            "uid_123",
            SubscriptionState.active(futureExpiry, SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT),
            context
        )
        assertEquals(3, shadowOf(alarmManager).scheduledAlarms.size)

        SubscriptionStateStore.save(
            prefs,
            "uid_123",
            SubscriptionState.expired(futureExpiry - 10_000_000_000L, SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT),
            context
        )
        assertEquals(0, shadowOf(alarmManager).scheduledAlarms.size)
    }

    @Test
    fun `AutoRideHomeScreen shows unread badge and opens notifications`() {
        var clickedBell = 0

        compose.setContent {
            MaterialTheme {
                AutoRideHomeScreen(
                    isArabic = false,
                    isRunning = false,
                    selectedTaxi = TaxiApp.JEENY,
                    soundEnabled = true,
                    rejectEnabled = false,
                    navigationEnabled = false,
                    conditionSummary = "Price >= 2.50 JOD",
                    blockedLocations = emptyList(),
                    onProfile = {},
                    onOptions = {},
                    onLanguageToggle = {},
                    onRunToggle = {},
                    onTaxiSelected = {},
                    onSoundToggle = {},
                    onRejectToggle = {},
                    onNavigationToggle = {},
                    onOrderConditions = {},
                    onBlockedLocations = {},
                    unreadNotificationsCount = 2,
                    onNotifications = { clickedBell++ }
                )
            }
        }

        compose.onNodeWithTag("notifications_unread_badge").assertIsDisplayed()
        compose.onNodeWithTag("notifications_button").performClick()
        compose.runOnIdle { assertEquals(1, clickedBell) }
    }

    @Test
    fun `AutoRideNotificationsScreen renders items and supports delete and clear all`() {
        var deletedId: String? = null
        var clearedAll = false

        val items = listOf(
            NotificationRecord("n1", "Admin Notice", "Welcome drivers", NotificationType.ADMIN_MESSAGE, 1_700_000_000_000L),
            NotificationRecord("n2", "Expiring Soon", "1 day left", NotificationType.SUBSCRIPTION, 1_699_999_000_000L)
        )

        compose.setContent {
            MaterialTheme {
                AutoRideNotificationsScreen(
                    isArabic = false,
                    notifications = items,
                    onBack = {},
                    onDelete = { deletedId = it },
                    onClearAll = { clearedAll = true }
                )
            }
        }

        compose.onNodeWithText("Admin Notice").assertIsDisplayed()
        compose.onNodeWithText("Welcome drivers").assertIsDisplayed()
        compose.onNodeWithTag("delete_notification_n1").performClick()
        compose.onNodeWithTag("clear_all_notifications_button").performClick()
        compose.runOnIdle {
            assertEquals("n1", deletedId)
            assertTrue(clearedAll)
        }
    }
}

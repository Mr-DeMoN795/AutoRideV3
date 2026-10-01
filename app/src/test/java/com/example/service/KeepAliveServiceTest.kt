package com.example.service

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeepAliveServiceTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `1 onServiceConnected alone does not request KeepAlive startup`() {
        val service = ProductShellAccessibilityService()
        var startupRequested = 0
        service.keepAliveStarter = { startupRequested++ }

        service.onServiceConnected()

        assertEquals(0, startupRequested)
        assertTrue(ProductShellAccessibilityService.isServiceRunning)
    }

    @Test
    fun `2 Accessibility teardown requests KeepAlive stop`() {
        val service = ProductShellAccessibilityService()
        var stopRequested = 0
        service.keepAliveStopper = { stopRequested++ }

        service.onDestroy()

        assertEquals(1, stopRequested)
        assertFalse(ProductShellAccessibilityService.isServiceRunning)
    }

    @Test
    fun `3 explicit RUN KeepAlive startup failure is fail-open`() {
        val service = ProductShellAccessibilityService()
        service.keepAliveStarter = { throw RuntimeException("Simulated unexpected startup crash") }

        // Must not throw or crash
        service.requestKeepAliveStart()

        assertTrue(ProductShellAccessibilityService.isServiceRunning)
    }

    @Test
    fun `4 SecurityException during startup is fail-open`() {
        val service = ProductShellAccessibilityService()
        service.keepAliveStarter = { throw SecurityException("Simulated security permission error") }

        // Must not throw or propagate
        service.requestKeepAliveStart()
    }

    @Test
    fun `5 IllegalStateException during startup is fail-open`() {
        val service = ProductShellAccessibilityService()
        service.keepAliveStarter = { throw IllegalStateException("ForegroundServiceStartNotAllowedException simulator") }

        // Must not throw or propagate
        service.requestKeepAliveStart()
    }

    @Test
    fun `6 repeated start attempts are safe`() {
        // Repeated start intent requests
        repeat(5) {
            KeepAliveService.start(context)
        }

        // Service controller lifecycle repeated startCommand calls
        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        controller.startCommand(0, 1)
        controller.startCommand(0, 2)
        controller.startCommand(0, 3)

        val notificationManager = context.getSystemService(NotificationManager::class.java)
        assertNotNull(notificationManager.getNotificationChannel(KeepAliveService.CHANNEL_ID))
    }

    @Test
    fun `7 repeated stop attempts are safe`() {
        repeat(5) {
            KeepAliveService.stop(context)
        }
    }

    @Test
    fun `8 KeepAliveService has no scanner dependencies`() {
        val forbiddenSubstrings = listOf(
            "OrderMatcher",
            "OrderSnapshot",
            "SettingsSnapshot",
            "ConditionTypes",
            "BlockedLocation",
            "TaxiApp",
            "Jeeny",
            "Petra",
            "Scanner",
            "AccessibilityNodeInfo"
        )

        val serviceClass = KeepAliveService::class.java

        // Inspect fields
        for (field in serviceClass.declaredFields) {
            val fieldTypeName = field.type.name
            for (forbidden in forbiddenSubstrings) {
                assertFalse(
                    "Field ${field.name} depends on $forbidden",
                    fieldTypeName.contains(forbidden)
                )
            }
        }

        // Inspect methods
        for (method in serviceClass.declaredMethods) {
            val returnTypeName = method.returnType.name
            for (forbidden in forbiddenSubstrings) {
                assertFalse(
                    "Method ${method.name} return type depends on $forbidden",
                    returnTypeName.contains(forbidden)
                )
            }
            for (paramType in method.parameterTypes) {
                for (forbidden in forbiddenSubstrings) {
                    assertFalse(
                        "Method ${method.name} parameter depends on $forbidden",
                        paramType.name.contains(forbidden)
                    )
                }
            }
        }
    }

    @Test
    fun `9 KeepAlive failure does not change Petra action or transient state`() {
        val service = ProductShellAccessibilityService()
        service.lastPetraActionKey = "action_key_petra_99"
        service.lastPetraActionAtMs = 99999L

        service.keepAliveStarter = { throw SecurityException("Denied start") }
        service.requestKeepAliveStart()

        assertEquals("action_key_petra_99", service.lastPetraActionKey)
        assertEquals(99999L, service.lastPetraActionAtMs)
    }

    @Test
    fun `10 KeepAlive failure does not change Jeeny action or transient state`() {
        val service = ProductShellAccessibilityService()
        service.expiredJeenyAcceptFingerprint = "fingerprint_jeeny_88"
        service.activeBlockedOrderFingerprint = "blocked_order_fingerprint_88"
        service.activeBlockedConfiguredText = "blocked_zone_88"

        service.keepAliveStarter = { throw IllegalStateException("Disallowed start") }
        service.requestKeepAliveStart()

        assertEquals("fingerprint_jeeny_88", service.expiredJeenyAcceptFingerprint)
        assertEquals("blocked_order_fingerprint_88", service.activeBlockedOrderFingerprint)
        assertEquals("blocked_zone_88", service.activeBlockedConfiguredText)
    }

    @Test
    fun `11 KeepAlive does not call Accept or Reject`() {
        val serviceClass = KeepAliveService::class.java
        for (method in serviceClass.declaredMethods) {
            val nameLower = method.name.lowercase()
            assertFalse(
                "KeepAliveService should not contain accept methods: ${method.name}",
                nameLower.contains("accept")
            )
            assertFalse(
                "KeepAliveService should not contain reject methods: ${method.name}",
                nameLower.contains("reject")
            )
        }
    }

    @Test
    fun `12 notification channel is low-importance and silent`() {
        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        controller.startCommand(0, 1)

        val notificationManager = context.getSystemService(NotificationManager::class.java)
        val channel = notificationManager.getNotificationChannel(KeepAliveService.CHANNEL_ID)
        assertNotNull("Channel should be created", channel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertNull("Channel should have no sound", channel.sound)
        assertFalse("Channel should not vibrate", channel.shouldVibrate())

        val shadowNotificationManager = shadowOf(notificationManager)
        val notifications = shadowNotificationManager.allNotifications
        assertTrue("At least one notification should be posted", notifications.isNotEmpty())
        val notification = notifications.first()
        val shadowNotification = shadowOf(notification)
        assertEquals("AutoRide", shadowNotification.contentTitle)
        assertEquals("Protection active", shadowNotification.contentText)
    }

    @Test
    fun `13 manifest foreground service declaration is correct`() {
        val componentName = ComponentName(context, KeepAliveService::class.java)
        val serviceInfo = context.packageManager.getServiceInfo(componentName, PackageManager.GET_META_DATA)

        assertNotNull("KeepAliveService must be declared in AndroidManifest.xml", serviceInfo)
        assertFalse("KeepAliveService must not be exported", serviceInfo.exported)
        assertTrue(
            "KeepAliveService must have specialUse foregroundServiceType",
            (serviceInfo.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) != 0
        )

        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val permissions = packageInfo.requestedPermissions?.toList() ?: emptyList()
        assertTrue(
            "FOREGROUND_SERVICE permission must be requested",
            permissions.contains("android.permission.FOREGROUND_SERVICE")
        )
        assertTrue(
            "FOREGROUND_SERVICE_SPECIAL_USE permission must be requested",
            permissions.contains("android.permission.FOREGROUND_SERVICE_SPECIAL_USE")
        )
    }

    @Test
    fun `14 service destruction clears running state and foreground notification`() {
        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        assertTrue(KeepAliveService.isKeepAliveRunning)
        assertTrue(shadowOf(notificationManager).allNotifications.isNotEmpty())

        controller.destroy()

        assertFalse(KeepAliveService.isKeepAliveRunning)
        assertTrue(shadowOf(notificationManager).allNotifications.isEmpty())
    }
}

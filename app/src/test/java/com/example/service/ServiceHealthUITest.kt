package com.example.service

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.ui.ServiceHealthCard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServiceHealthUITest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ServiceHealth.reset()
        KeepAliveService.isKeepAliveRunning = false
    }

    @After
    fun tearDown() {
        ServiceHealth.reset()
        KeepAliveService.isKeepAliveRunning = false
    }

    private fun createSampleSnapshot(
        serviceConnected: Boolean = true,
        keepAliveRunning: Boolean = true,
        healthClassification: ServiceHealth.HealthState = ServiceHealth.HealthState.CONNECTED_ACTIVE,
        batteryOptimizationStatus: BatteryOptimizationStatus.BatteryOptimizationState = BatteryOptimizationStatus.BatteryOptimizationState.EXEMPT
    ): DiagnosticSnapshot {
        return DiagnosticSnapshot(
            serviceConnected = serviceConnected,
            keepAliveRunning = keepAliveRunning,
            healthClassification = healthClassification,
            lastAccessibilityEventAtMs = 100_000L,
            lastRelevantTaxiEventAtMs = 100_000L,
            lastServiceInterruptedAtMs = null,
            lastServiceDestroyedAtMs = null,
            batteryOptimizationStatus = batteryOptimizationStatus
        )
    }

    @Test
    fun `1 Connected Accessibility displays Connected`() {
        val snapshot = createSampleSnapshot(serviceConnected = true)
        assertEquals("Connected", snapshot.accessibilityStatusText)
    }

    @Test
    fun `2 Disconnected Accessibility displays Disconnected`() {
        val snapshot = createSampleSnapshot(serviceConnected = false)
        assertEquals("Disconnected", snapshot.accessibilityStatusText)
    }

    @Test
    fun `3 KeepAlive running displays Running`() {
        val snapshot = createSampleSnapshot(keepAliveRunning = true)
        assertEquals("Running", snapshot.protectionStatusText)
    }

    @Test
    fun `4 KeepAlive stopped displays Not Running`() {
        val snapshot = createSampleSnapshot(keepAliveRunning = false)
        assertEquals("Not Running", snapshot.protectionStatusText)
    }

    @Test
    fun `5 Active pipeline displays Active`() {
        val snapshot = createSampleSnapshot(healthClassification = ServiceHealth.HealthState.CONNECTED_ACTIVE)
        assertEquals("Active", snapshot.eventPipelineStatusText)
    }

    @Test
    fun `6 Idle pipeline displays Idle`() {
        val snapshot = createSampleSnapshot(healthClassification = ServiceHealth.HealthState.CONNECTED_IDLE)
        assertEquals("Idle", snapshot.eventPipelineStatusText)
    }

    @Test
    fun `7 battery EXEMPT displays Unrestricted`() {
        val snapshot = createSampleSnapshot(batteryOptimizationStatus = BatteryOptimizationStatus.BatteryOptimizationState.EXEMPT)
        assertEquals("Unrestricted", snapshot.batteryStatusText)
    }

    @Test
    fun `8 battery RESTRICTED displays Restricted`() {
        val snapshot = createSampleSnapshot(batteryOptimizationStatus = BatteryOptimizationStatus.BatteryOptimizationState.RESTRICTED)
        assertEquals("Restricted", snapshot.batteryStatusText)
    }

    @Test
    fun `9 battery UNKNOWN displays Unknown`() {
        val snapshot = createSampleSnapshot(batteryOptimizationStatus = BatteryOptimizationStatus.BatteryOptimizationState.UNKNOWN)
        assertEquals("Unknown", snapshot.batteryStatusText)
    }

    @Test
    fun `10 Accessibility settings action creates the correct settings intent`() {
        val intent = ServiceDiagnostics.createAccessibilitySettingsIntent()
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, intent.action)
    }

    @Test
    fun `11 Battery settings action creates the correct settings intent`() {
        val intent = ServiceDiagnostics.createBatterySettingsIntent(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, intent.action)
        } else {
            assertEquals(Settings.ACTION_SETTINGS, intent.action)
        }
    }

    @Test
    fun `12 diagnostic report contains health data`() {
        ServiceHealth.recordServiceConnected(100_000L)
        val report = ServiceDiagnostics.generateDiagnosticReport(context, nowMs = 110_000L)

        assertTrue(report.contains("AutoRide Diagnostic Report"))
        assertTrue(report.contains("Accessibility: Connected"))
        assertTrue(report.contains("Device:"))
        assertTrue(report.contains("Android Version:"))
        assertTrue(report.contains("Taxi Event Activity:"))
        assertTrue(report.contains("Battery Optimization:"))
    }

    @Test
    fun `13 diagnostic report contains no order location or user-sensitive information`() {
        val report = ServiceDiagnostics.generateDiagnosticReport(context)
        val forbidden = listOf(
            "price",
            "passenger",
            "location",
            "pickup",
            "dropoff",
            "fingerprint",
            "firebase",
            "phone",
            "token",
            "password",
            "email",
            "uid"
        )
        val lower = report.lowercase()
        for (word in forbidden) {
            assertFalse("Diagnostic report contains sensitive word $word", lower.contains(word))
        }
    }

    @Test
    fun `14 relative time formatting works`() {
        assertEquals("Never", ServiceDiagnostics.formatRelativeTime(null))
        assertEquals("Never", ServiceDiagnostics.formatRelativeTime(-1L))
        assertEquals("Never", ServiceDiagnostics.formatRelativeTime(0L))

        val nowMs = 500_000_000L
        assertEquals("1 second ago", ServiceDiagnostics.formatRelativeTime(nowMs - 1_000L, nowMs = nowMs))
        assertEquals("45 seconds ago", ServiceDiagnostics.formatRelativeTime(nowMs - 45_000L, nowMs = nowMs))
        assertEquals("3 minutes ago", ServiceDiagnostics.formatRelativeTime(nowMs - 180_000L, nowMs = nowMs))
        assertEquals("2 hours ago", ServiceDiagnostics.formatRelativeTime(nowMs - 7_200_000L, nowMs = nowMs))
        assertEquals("2 days ago", ServiceDiagnostics.formatRelativeTime(nowMs - 172_800_000L, nowMs = nowMs))
    }

    @Test
    fun `15 unavailable diagnostics do not crash`() {
        val brokenContext = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? {
                throw RuntimeException("Crash simulation")
            }
        }
        val snapshot = ServiceDiagnostics.capture(brokenContext)
        assertNotNull(snapshot)
        assertEquals("Disconnected", snapshot.accessibilityStatusText)
        assertEquals("Not Running", snapshot.protectionStatusText)
        assertEquals("Unknown", snapshot.batteryStatusText)
    }

    @Test
    fun `16 UI actions do not invoke scanner`() {
        val methods = ServiceDiagnostics::class.java.declaredMethods.map { it.name.lowercase() }
        for (m in methods) {
            assertFalse("ServiceDiagnostics contains scanner call: $m", m.contains("scan"))
            assertFalse("ServiceDiagnostics contains matcher call: $m", m.contains("match"))
            assertFalse("ServiceDiagnostics contains parser call: $m", m.contains("parse"))
        }
    }

    @Test
    fun `17 UI actions do not invoke Accept`() {
        val methods = ServiceDiagnostics::class.java.declaredMethods.map { it.name.lowercase() }
        for (m in methods) {
            assertFalse("ServiceDiagnostics contains Accept call: $m", m.contains("accept"))
        }
    }

    @Test
    fun `18 UI actions do not invoke Reject`() {
        val methods = ServiceDiagnostics::class.java.declaredMethods.map { it.name.lowercase() }
        for (m in methods) {
            assertFalse("ServiceDiagnostics contains Reject call: $m", m.contains("reject"))
        }
    }
}

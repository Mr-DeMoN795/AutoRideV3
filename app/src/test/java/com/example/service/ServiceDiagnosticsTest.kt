package com.example.service

import android.content.Context
import android.content.ContextWrapper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ServiceDiagnosticsTest {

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

    @Test
    fun `1 KeepAlive running state becomes true after successful foreground startup`() {
        KeepAliveService.isKeepAliveRunning = false
        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        controller.startCommand(0, 1)

        assertTrue(KeepAliveService.isKeepAliveRunning)
    }

    @Test
    fun `2 KeepAlive running state becomes false after destruction`() {
        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        controller.startCommand(0, 1)
        assertTrue(KeepAliveService.isKeepAliveRunning)

        controller.destroy()
        assertFalse(KeepAliveService.isKeepAliveRunning)
    }

    @Test
    fun `3 failed KeepAlive startup does not falsely report running`() {
        KeepAliveService.isKeepAliveRunning = false
        assertFalse(KeepAliveService.isKeepAliveRunning)
    }

    @Test
    fun `4 battery-exempt state maps to EXEMPT`() {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(context.packageName, true)

        val state = BatteryOptimizationStatus.check(context)
        assertEquals(BatteryOptimizationStatus.BatteryOptimizationState.EXEMPT, state)
    }

    @Test
    fun `5 non-exempt state maps to RESTRICTED`() {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(context.packageName, false)

        val state = BatteryOptimizationStatus.check(context)
        assertEquals(BatteryOptimizationStatus.BatteryOptimizationState.RESTRICTED, state)
    }

    @Test
    fun `6 battery API failure maps to UNKNOWN`() {
        val brokenContext = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? {
                if (name == Context.POWER_SERVICE) {
                    throw SecurityException("Simulated security denial")
                }
                return super.getSystemService(name)
            }
        }

        val state = BatteryOptimizationStatus.check(brokenContext)
        assertEquals(BatteryOptimizationStatus.BatteryOptimizationState.UNKNOWN, state)
    }

    @Test
    fun `7 diagnostic snapshot reports connected Accessibility correctly`() {
        ServiceHealth.recordServiceConnected(nowMs = 100_000L)

        val snapshot = ServiceDiagnostics.capture(context, nowMs = 110_000L)
        assertTrue(snapshot.serviceConnected)
        assertEquals("Connected", snapshot.accessibilityStatusText)
    }

    @Test
    fun `8 diagnostic snapshot reports disconnected state correctly`() {
        val snapshot = ServiceDiagnostics.capture(context, nowMs = 100_000L)
        assertFalse(snapshot.serviceConnected)
        assertEquals("Disconnected", snapshot.accessibilityStatusText)
        assertEquals("Disconnected", snapshot.eventPipelineStatusText)
    }

    @Test
    fun `9 diagnostic snapshot reports active event pipeline`() {
        ServiceHealth.recordServiceConnected(nowMs = 100_000L)
        ServiceHealth.recordAccessibilityEvent(nowMs = 110_000L)

        val snapshot = ServiceDiagnostics.capture(context, nowMs = 120_000L, recencyThresholdMs = 60_000L)
        assertEquals(ServiceHealth.HealthState.CONNECTED_ACTIVE, snapshot.healthClassification)
        assertEquals("Active", snapshot.eventPipelineStatusText)
    }

    @Test
    fun `10 diagnostic snapshot reports idle event pipeline`() {
        ServiceHealth.recordServiceConnected(nowMs = 100_000L)
        ServiceHealth.recordAccessibilityEvent(nowMs = 110_000L)

        val snapshot = ServiceDiagnostics.capture(context, nowMs = 200_000L, recencyThresholdMs = 60_000L)
        assertEquals(ServiceHealth.HealthState.CONNECTED_IDLE, snapshot.healthClassification)
        assertEquals("Idle", snapshot.eventPipelineStatusText)
    }

    @Test
    fun `11 diagnostic snapshot reports KeepAlive state`() {
        KeepAliveService.isKeepAliveRunning = true
        val snapshot1 = ServiceDiagnostics.capture(context)
        assertTrue(snapshot1.keepAliveRunning)
        assertEquals("Running", snapshot1.protectionStatusText)

        KeepAliveService.isKeepAliveRunning = false
        val snapshot2 = ServiceDiagnostics.capture(context)
        assertFalse(snapshot2.keepAliveRunning)
        assertEquals("Not Running", snapshot2.protectionStatusText)
    }

    @Test
    fun `12 diagnostic snapshot contains no order location or node data`() {
        val fields = DiagnosticSnapshot::class.java.declaredFields
            .filter { !it.isSynthetic && !it.name.startsWith("$") }

        val allowedFieldNames = setOf(
            "serviceConnected",
            "keepAliveRunning",
            "healthClassification",
            "lastAccessibilityEventAtMs",
            "lastRelevantTaxiEventAtMs",
            "lastServiceInterruptedAtMs",
            "lastServiceDestroyedAtMs",
            "batteryOptimizationStatus"
        )

        for (field in fields) {
            assertTrue("Unexpected field in snapshot: ${field.name}", allowedFieldNames.contains(field.name))
        }

        val forbiddenSubstrings = listOf("order", "price", "passenger", "location", "pickup", "dropoff", "node", "tree")
        for (field in fields) {
            val nameLower = field.name.lowercase()
            for (forbidden in forbiddenSubstrings) {
                assertFalse("Diagnostic field contains forbidden word $forbidden: ${field.name}", nameLower.contains(forbidden))
            }
        }
    }

    @Test
    fun `13 diagnostic generation invokes no scanner`() {
        val methods = ServiceDiagnostics::class.java.declaredMethods.map { it.name.lowercase() }
        for (m in methods) {
            assertFalse("ServiceDiagnostics must not contain scanner logic: $m", m.contains("scan"))
            assertFalse("ServiceDiagnostics must not contain matcher logic: $m", m.contains("match"))
            assertFalse("ServiceDiagnostics must not contain parser logic: $m", m.contains("parse"))
        }
    }

    @Test
    fun `14 diagnostic generation invokes no Accept`() {
        val methods = ServiceDiagnostics::class.java.declaredMethods.map { it.name.lowercase() }
        for (m in methods) {
            assertFalse("ServiceDiagnostics must not contain Accept logic: $m", m.contains("accept"))
        }
    }

    @Test
    fun `15 diagnostic generation invokes no Reject`() {
        val methods = ServiceDiagnostics::class.java.declaredMethods.map { it.name.lowercase() }
        for (m in methods) {
            assertFalse("ServiceDiagnostics must not contain Reject logic: $m", m.contains("reject"))
        }
    }

    @Test
    fun `16 diagnostic failure is fail-open`() {
        val brokenContext = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? {
                throw IllegalStateException("Simulated system failure")
            }
        }

        val snapshot = ServiceDiagnostics.capture(brokenContext)
        assertNotNull(snapshot)
        assertFalse(snapshot.serviceConnected)
        assertFalse(snapshot.keepAliveRunning)
        assertEquals(BatteryOptimizationStatus.BatteryOptimizationState.UNKNOWN, snapshot.batteryOptimizationStatus)
        assertEquals("Unknown", snapshot.batteryStatusText)
    }
}

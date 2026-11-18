package com.example.service

import android.view.accessibility.AccessibilityEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ServiceHealthTest {

    @Before
    fun setUp() {
        ServiceHealth.reset()
    }

    @After
    fun tearDown() {
        ServiceHealth.reset()
    }

    @Test
    fun `1 service connection sets connected state`() {
        val service = ProductShellAccessibilityService()
        service.keepAliveStarter = {}
        service.onServiceConnected()

        val snapshot = ServiceHealth.getSnapshot()
        assertTrue(snapshot.serviceConnected)
    }

    @Test
    fun `2 service connection records timestamp`() {
        val service = ProductShellAccessibilityService()
        service.keepAliveStarter = {}
        service.onServiceConnected()

        val snapshot = ServiceHealth.getSnapshot()
        assertNotNull(snapshot.serviceConnectedAtMs)
        assertTrue(snapshot.serviceConnectedAtMs!! > 0L)
    }

    @Test
    fun `3 Accessibility event updates lastAccessibilityEventAtMs`() {
        val service = ProductShellAccessibilityService()
        service.keepAliveStarter = {}

        val event = AccessibilityEvent.obtain()
        event.packageName = "com.google.android.apps.nexuslauncher"

        service.onAccessibilityEvent(event)

        val snapshot = ServiceHealth.getSnapshot()
        assertNotNull(snapshot.lastAccessibilityEventAtMs)
        assertTrue(snapshot.lastAccessibilityEventAtMs!! > 0L)
        assertNull(snapshot.lastRelevantTaxiEventAtMs)
    }

    @Test
    fun `4 Jeeny event updates lastRelevantTaxiEventAtMs`() {
        val service = ProductShellAccessibilityService()
        service.keepAliveStarter = {}

        val event = AccessibilityEvent.obtain()
        event.packageName = ProductShellAccessibilityService.JEENY_PACKAGE

        service.onAccessibilityEvent(event)

        val snapshot = ServiceHealth.getSnapshot()
        assertNotNull(snapshot.lastAccessibilityEventAtMs)
        assertNotNull(snapshot.lastRelevantTaxiEventAtMs)
        assertTrue(snapshot.lastRelevantTaxiEventAtMs!! > 0L)
    }

    @Test
    fun `5 Petra event updates lastRelevantTaxiEventAtMs`() {
        val service = ProductShellAccessibilityService()
        service.keepAliveStarter = {}

        val event = AccessibilityEvent.obtain()
        event.packageName = ProductShellAccessibilityService.PETRA_PACKAGE

        service.onAccessibilityEvent(event)

        val snapshot = ServiceHealth.getSnapshot()
        assertNotNull(snapshot.lastAccessibilityEventAtMs)
        assertNotNull(snapshot.lastRelevantTaxiEventAtMs)
        assertTrue(snapshot.lastRelevantTaxiEventAtMs!! > 0L)
    }

    @Test
    fun `6 unrelated package does NOT update relevant taxi timestamp`() {
        val service = ProductShellAccessibilityService()
        service.keepAliveStarter = {}

        val event = AccessibilityEvent.obtain()
        event.packageName = "com.android.settings"

        service.onAccessibilityEvent(event)

        val snapshot = ServiceHealth.getSnapshot()
        assertNotNull(snapshot.lastAccessibilityEventAtMs)
        assertNull(snapshot.lastRelevantTaxiEventAtMs)
    }

    @Test
    fun `7 interruption records interruption timestamp`() {
        val service = ProductShellAccessibilityService()
        service.onInterrupt()

        val snapshot = ServiceHealth.getSnapshot()
        assertNotNull(snapshot.lastServiceInterruptedAtMs)
        assertTrue(snapshot.lastServiceInterruptedAtMs!! > 0L)
    }

    @Test
    fun `8 destroy records disconnected and destroyed state`() {
        val service = ProductShellAccessibilityService()
        service.keepAliveStarter = {}
        service.keepAliveStopper = {}

        service.onServiceConnected()
        service.onDestroy()

        val snapshot = ServiceHealth.getSnapshot()
        assertFalse(snapshot.serviceConnected)
        assertNotNull(snapshot.lastServiceDestroyedAtMs)
        assertTrue(snapshot.lastServiceDestroyedAtMs!! > 0L)
        assertEquals(ServiceHealth.HealthState.DISCONNECTED, snapshot.state)
    }

    @Test
    fun `9 active classification works`() {
        ServiceHealth.recordServiceConnected(nowMs = 100_000L)
        ServiceHealth.recordAccessibilityEvent(nowMs = 110_000L)

        val state = ServiceHealth.classify(nowMs = 120_000L, recencyThresholdMs = 60_000L)
        assertEquals(ServiceHealth.HealthState.CONNECTED_ACTIVE, state)
    }

    @Test
    fun `10 idle classification works without triggering recovery`() {
        ServiceHealth.recordServiceConnected(nowMs = 100_000L)
        ServiceHealth.recordAccessibilityEvent(nowMs = 110_000L)

        val state = ServiceHealth.classify(nowMs = 180_000L, recencyThresholdMs = 60_000L)
        assertEquals(ServiceHealth.HealthState.CONNECTED_IDLE, state)

        // Informational only - service remains connected and no recovery is triggered
        val snapshot = ServiceHealth.getSnapshot(nowMs = 180_000L)
        assertTrue(snapshot.serviceConnected)
        assertEquals(ServiceHealth.HealthState.CONNECTED_IDLE, snapshot.state)
    }

    @Test
    fun `11 disconnected classification works`() {
        val state = ServiceHealth.classify(nowMs = 100_000L)
        assertEquals(ServiceHealth.HealthState.DISCONNECTED, state)
    }

    @Test
    fun `12 health recording failure is fail-open`() {
        // Even if negative/extreme timestamps are passed, it records safely without exception
        ServiceHealth.recordServiceConnected(-999L)
        ServiceHealth.recordAccessibilityEvent(-999L)
        ServiceHealth.recordRelevantTaxiEvent(-999L)
        ServiceHealth.recordServiceInterrupted(-999L)
        ServiceHealth.recordServiceDestroyed(-999L)

        val snapshot = ServiceHealth.getSnapshot()
        assertNotNull(snapshot)
    }

    @Test
    fun `13 heartbeat does not invoke scanner`() {
        val healthMethods = ServiceHealth::class.java.declaredMethods.map { it.name.lowercase() }
        for (m in healthMethods) {
            assertFalse("ServiceHealth must not contain scanner logic: $m", m.contains("scan"))
            assertFalse("ServiceHealth must not contain matcher logic: $m", m.contains("match"))
            assertFalse("ServiceHealth must not contain parser logic: $m", m.contains("parse"))
        }
    }

    @Test
    fun `14 heartbeat does not invoke Accept`() {
        val healthMethods = ServiceHealth::class.java.declaredMethods.map { it.name.lowercase() }
        for (m in healthMethods) {
            assertFalse("ServiceHealth must not contain Accept logic: $m", m.contains("accept"))
        }
    }

    @Test
    fun `15 heartbeat does not invoke Reject`() {
        val healthMethods = ServiceHealth::class.java.declaredMethods.map { it.name.lowercase() }
        for (m in healthMethods) {
            assertFalse("ServiceHealth must not contain Reject logic: $m", m.contains("reject"))
        }
    }

    @Test
    fun `16 health subsystem stores no order location or node content`() {
        val snapshotFields = ServiceHealth.ServiceHealthSnapshot::class.java.declaredFields
            .filter { !it.isSynthetic && !it.name.startsWith("$") }

        val allowedFieldNames = setOf(
            "serviceConnected",
            "serviceConnectedAtMs",
            "lastAccessibilityEventAtMs",
            "lastRelevantTaxiEventAtMs",
            "lastServiceInterruptedAtMs",
            "lastServiceDestroyedAtMs",
            "state"
        )

        for (field in snapshotFields) {
            assertTrue("Unexpected field in snapshot: ${field.name}", allowedFieldNames.contains(field.name))
            assertFalse("No String fields allowed in health snapshot: ${field.name}", field.type == String::class.java)
        }

        val forbiddenSubstrings = listOf("order", "price", "passenger", "location", "pickup", "dropoff", "node")
        for (field in ServiceHealth::class.java.declaredFields) {
            val nameLower = field.name.lowercase()
            for (forbidden in forbiddenSubstrings) {
                assertFalse("ServiceHealth contains forbidden field $forbidden: ${field.name}", nameLower.contains(forbidden))
            }
        }
    }

    @Test
    fun `17 Step 16_1 KeepAlive observation reads snapshot without mutating health state`() {
        ServiceHealth.recordServiceConnected(nowMs = 50_000L)
        ServiceHealth.recordAccessibilityEvent(nowMs = 60_000L)

        val snapshot = KeepAliveService.getHealthSnapshot()
        assertEquals(true, snapshot.serviceConnected)
        assertEquals(60_000L, snapshot.lastAccessibilityEventAtMs)
    }
}

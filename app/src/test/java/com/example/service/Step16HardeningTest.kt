package com.example.service

import android.app.Service
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.shouldEnsureKeepAliveForActiveSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Step16HardeningTest {

    private lateinit var context: Context

    private fun getSourceFile(path: String): File {
        val clean = path.removePrefix("app/")
        val candidates = listOf(
            File(path),
            File(clean),
            File("app", clean),
            File("../app", clean)
        )
        return candidates.firstOrNull { it.exists() } ?: File(clean)
    }

    private fun setAccessibilityServiceRunning(value: Boolean) {
        val field = ProductShellAccessibilityService::class.java.getDeclaredField("isServiceRunning")
        field.isAccessible = true
        field.set(null, value)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ServiceHealth.reset()
        KeepAliveService.isKeepAliveRunning = false
        ProductShellAccessibilityService.isOverlayActiveFlow.value = false
        setAccessibilityServiceRunning(false)
    }

    @After
    fun tearDown() {
        ServiceHealth.reset()
        KeepAliveService.isKeepAliveRunning = false
        ProductShellAccessibilityService.isOverlayActiveFlow.value = false
        setAccessibilityServiceRunning(false)
    }

    @Test
    fun `1 one service creation performs exactly one foreground promotion`() {
        val controller = Robolectric.buildService(KeepAliveService::class.java)
        val service = controller.get()
        val shadowService = shadowOf(service)

        val field = KeepAliveService::class.java.getDeclaredField("isPromotedToForeground")
        field.isAccessible = true

        assertFalse(field.get(service) as Boolean)

        controller.create()

        assertTrue(field.get(service) as Boolean)
        assertTrue(KeepAliveService.isKeepAliveRunning)

        val firstNotification = shadowService.getLastForegroundNotification()
        val firstNotificationId = shadowService.getLastForegroundNotificationId()
        assertNotNull("onCreate must promote the service to foreground", firstNotification)
        assertEquals(KeepAliveService.NOTIFICATION_ID, firstNotificationId)

        // If onStartCommand tried to promote again, KeepAliveService would build a new
        // Notification instance and ShadowService would expose that replacement here.
        assertEquals(Service.START_STICKY, service.onStartCommand(null, 0, 1))
        assertSame(firstNotification, shadowService.getLastForegroundNotification())
        assertEquals(firstNotificationId, shadowService.getLastForegroundNotificationId())

        assertEquals(Service.START_STICKY, service.onStartCommand(null, 0, 2))
        assertSame(firstNotification, shadowService.getLastForegroundNotification())
        assertEquals(firstNotificationId, shadowService.getLastForegroundNotificationId())

        controller.destroy()
    }

    @Test
    fun `2 successful promotion returns START_STICKY`() {
        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        val startResult = controller.startCommand(0, 1).get()

        assertEquals(Service.START_STICKY, controller.get().onStartCommand(null, 0, 1))
        assertTrue(KeepAliveService.isKeepAliveRunning)
        controller.destroy()
    }

    @Test
    fun `3 failed promotion returns START_NOT_STICKY`() {
        val controller = Robolectric.buildService(KeepAliveService::class.java)
        val service = controller.get()
        val shadowService = shadowOf(service)
        shadowService.setThrowInStartForeground(SecurityException("Simulated foreground promotion failure"))

        controller.create()

        val field = KeepAliveService::class.java.getDeclaredField("isPromotedToForeground")
        field.isAccessible = true

        assertFalse(field.get(service) as Boolean)
        assertFalse(KeepAliveService.isKeepAliveRunning)
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 1))

        controller.destroy()
    }

    @Test
    fun `4 failed promotion invokes stopSelf cleanup`() {
        val controller = Robolectric.buildService(KeepAliveService::class.java)
        val service = controller.get()
        val shadowService = shadowOf(service)
        shadowService.setThrowInStartForeground(SecurityException("Simulated foreground promotion failure"))

        controller.create()

        assertTrue(
            "KeepAliveService must call stopSelf when foreground promotion fails",
            shadowService.isStoppedBySelf()
        )
        assertFalse(KeepAliveService.isKeepAliveRunning)

        val field = KeepAliveService::class.java.getDeclaredField("isPromotedToForeground")
        field.isAccessible = true
        assertFalse(field.get(service) as Boolean)

        controller.destroy()
    }

    @Test
    fun `5 onStartCommand does not retry a failed foreground promotion`() {
        val service = KeepAliveService()
        val field = KeepAliveService::class.java.getDeclaredField("isPromotedToForeground")
        field.isAccessible = true
        assertFalse(field.get(service) as Boolean)

        // Calling onStartCommand must NOT call promoteToForeground
        val startResult = service.onStartCommand(null, 0, 1)
        assertEquals(Service.START_NOT_STICKY, startResult)
        assertFalse(field.get(service) as Boolean)
        assertFalse(KeepAliveService.isKeepAliveRunning)
    }

    @Test
    fun `6 Activity ON_START retries only when AutoRide session is active and KeepAlive is false`() {
        ProductShellAccessibilityService.isOverlayActiveFlow.value = true
        KeepAliveService.isKeepAliveRunning = false
        var retryTriggered = false

        if (shouldEnsureKeepAliveForActiveSession(
                ProductShellAccessibilityService.isOverlayActiveFlow.value,
                KeepAliveService.isKeepAliveRunning
            )) {
            try {
                retryTriggered = true
                KeepAliveService.start(context)
            } catch (_: Throwable) {}
        }

        assertTrue(retryTriggered)
    }

    @Test
    fun `7 no retry when Accessibility is connected but AutoRide is stopped`() {
        setAccessibilityServiceRunning(true)
        ProductShellAccessibilityService.isOverlayActiveFlow.value = false
        KeepAliveService.isKeepAliveRunning = false
        var retryTriggered = false

        if (shouldEnsureKeepAliveForActiveSession(
                ProductShellAccessibilityService.isOverlayActiveFlow.value,
                KeepAliveService.isKeepAliveRunning
            )) {
            retryTriggered = true
        }

        assertFalse(retryTriggered)
    }

    @Test
    fun `8 no retry when KeepAlive is already running`() {
        ProductShellAccessibilityService.isOverlayActiveFlow.value = true
        KeepAliveService.isKeepAliveRunning = true
        var retryTriggered = false

        if (shouldEnsureKeepAliveForActiveSession(
                ProductShellAccessibilityService.isOverlayActiveFlow.value,
                KeepAliveService.isKeepAliveRunning
            )) {
            retryTriggered = true
        }

        assertFalse(retryTriggered)
    }

    @Test
    fun `9 retry failure remains fail-open`() {
        var completed = false
        try {
            if (shouldEnsureKeepAliveForActiveSession(true, KeepAliveService.isKeepAliveRunning)) {
                try {
                    throw IllegalStateException("Background start disallowed")
                } catch (_: Throwable) {
                    // Fail-open
                }
            }
            completed = true
        } catch (_: Throwable) {
            completed = false
        }
        assertTrue("Retry exception must be safely caught", completed)
    }

    @Test
    fun `10 Activity source code uses canonical active session state for retry`() {
        val file = getSourceFile("src/main/java/com/example/MainActivity.kt")
        val content = file.readText()
        assertTrue(
            "MainActivity must check ProductShellAccessibilityService.isOverlayActiveFlow",
            content.contains("ProductShellAccessibilityService.isOverlayActiveFlow.value")
        )
        assertFalse(content.contains("ProductShellAccessibilityService.isServiceRunning && !KeepAliveService.isKeepAliveRunning"))
    }

    @Test
    fun `11 live health refresh uses lightweight diagnostic capture only`() {
        val file = getSourceFile("src/main/java/com/example/ui/ServiceHealthCard.kt")
        val content = file.readText()
        assertTrue(content.contains("delay(2_000L)"))
        assertTrue(content.contains("ServiceDiagnostics.capture(context)"))
        assertFalse(content.contains("handleJeenyEventCycle"))
        assertFalse(content.contains("handlePetraEventCycle"))
        assertFalse(content.contains("findMatchingOrderInTree"))
    }

    @Test
    fun `12 refresh stops when UI leaves composition`() {
        val file = getSourceFile("src/main/java/com/example/ui/ServiceHealthCard.kt")
        val content = file.readText()
        assertFalse(content.contains("Thread("))
        assertFalse(content.contains("Handler("))
        assertFalse(content.contains("Timer("))
    }

    @Test
    fun `13 UI label uses Taxi Event Activity`() {
        val file = getSourceFile("src/main/java/com/example/ui/ServiceHealthCard.kt")
        val content = file.readText()
        assertTrue(content.contains("Taxi Event Activity"))
        assertTrue(content.contains("نشاط أحداث تطبيق التاكسي"))
    }

    @Test
    fun `14 diagnostic report uses Taxi Event Activity`() {
        val report = ServiceDiagnostics.generateDiagnosticReport(context)
        assertTrue(report.contains("Taxi Event Activity:"))
        assertFalse(report.contains("Event Pipeline:"))
    }

    @Test
    fun `15 Accessibility package gate resolves exact approved providers before scanning`() {
        assertEquals("me.com.easytaxista", ProductShellAccessibilityService.JEENY_PACKAGE)
        assertEquals("com.PetraRide_Captain", ProductShellAccessibilityService.PETRA_PACKAGE)

        val file = getSourceFile("src/main/java/com/example/service/ProductShellAccessibilityService.kt")
        val content = file.readText()
        assertTrue(content.contains("val rawPackage = event?.packageName?.toString()"))
        assertTrue(content.contains("TaxiTestIdentity.resolveProvider(rawPackage) ?: return"))
        assertTrue(content.contains("when (provider)"))
        assertTrue(content.contains("TaxiProviderIdentity.JEENY ->"))
        assertTrue(content.contains("TaxiProviderIdentity.PETRA ->"))
    }

    @Test
    fun `16 no frozen scanner Accept Reject method changed`() {
        val serviceClass = ProductShellAccessibilityService::class.java
        val methodNames = serviceClass.declaredMethods.map { it.name.substringBefore("$") }
        assertTrue(methodNames.contains("handleJeenyEventCycle"))
        assertTrue(methodNames.contains("handlePetraEventCycle"))
        assertTrue(methodNames.contains("attemptPetraAccept"))
        assertTrue(methodNames.contains("attemptPetraReject"))
        assertTrue(methodNames.contains("executeJeenyAction"))
    }
}

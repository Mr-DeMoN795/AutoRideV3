package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class ProtectionHealthMonitorTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `battery issue contains accurate bilingual explanations and critical flag`() {
        val issue = ProtectionHealthMonitor.createIssue(ProtectionIssueType.BATTERY_UNRESTRICTED, context)
        assertTrue(issue.isCritical)
        assertEquals("إعدادات البطارية ليست (غير مقيد)", issue.localizedTitle(true))
        assertEquals("Battery Optimization is Restricting App", issue.localizedTitle(false))
        assertTrue(issue.localizedDescription(true).contains("الخلفية"))
        assertTrue(issue.localizedDescription(false).contains("background"))
        assertTrue(issue.localizedFixHint(true).contains("غير مقيد"))
        assertTrue(issue.localizedFixHint(false).contains("Unrestricted"))
    }

    @Test
    fun `accessibility issue contains clear reconnection steps`() {
        val issue = ProtectionHealthMonitor.createIssue(ProtectionIssueType.ACCESSIBILITY, context)
        assertTrue(issue.isCritical)
        assertEquals("خدمة إمكانية الوصول غير متصلة", issue.localizedTitle(true))
        assertEquals("Accessibility Service Disconnected", issue.localizedTitle(false))
        assertTrue(issue.localizedFixHint(true).contains("إعادة تشغيلها"))
    }

    @Test
    fun `overlay issue contains display over apps instructions`() {
        val issue = ProtectionHealthMonitor.createIssue(ProtectionIssueType.OVERLAY, context)
        assertTrue(issue.isCritical)
        assertEquals("تم إلغاء إذن الظهور فوق التطبيقات", issue.localizedTitle(true))
        assertEquals("Display Over Apps Permission Lost", issue.localizedTitle(false))
    }

    @Test
    fun `all issue types produce non-empty titles and hints`() {
        ProtectionIssueType.values().forEach { type ->
            val issue = ProtectionHealthMonitor.createIssue(type, context)
            assertFalse(issue.localizedTitle(true).isBlank())
            assertFalse(issue.localizedTitle(false).isBlank())
            assertFalse(issue.localizedDescription(true).isBlank())
            assertFalse(issue.localizedDescription(false).isBlank())
            assertFalse(issue.localizedFixHint(true).isBlank())
            assertFalse(issue.localizedFixHint(false).isBlank())
        }
    }

    @Test
    fun `direct fix dispatches safely without unhandled exception`() {
        ProtectionIssueType.values().forEach { type ->
            val issue = ProtectionHealthMonitor.createIssue(type, context)
            // Verify safe execution
            var failed = false
            try {
                issue.executeDirectFix(context)
            } catch (t: Throwable) {
                failed = true
            }
            assertFalse("Direct fix failed for $type", failed)
        }
    }

    @Test
    fun `evaluateCritical returns an issue when accessibility is not running`() {
        ProductShellAccessibilityService.isServiceRunning = false
        val critical = ProtectionHealthMonitor.evaluateCritical(context)
        assertNotNull(critical)
        assertEquals(ProtectionIssueType.ACCESSIBILITY, critical?.type)
    }
}

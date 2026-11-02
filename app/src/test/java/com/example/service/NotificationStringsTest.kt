package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Guards the foreground-service notification title/text (issue: garbled Arabic on device).
 *
 * The service reads these via getString(...) on a context whose locale was applied in
 * attachBaseContext. The values-ar resources must carry the exact Arabic literals while the
 * default resources carry English. If either resource file is ever re-encoded (the corruption
 * that produced "Ø£ÙˆØªÙˆ Ø±Ø§ÙŠØ¯" on device), these assertions fail.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationStringsTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `notification strings resolve to Arabic under an Arabic locale`() {
        val original = RuntimeEnvironment.getQualifiers()
        RuntimeEnvironment.setQualifiers("ar")
        try {
            assertEquals(
                "Title must be the exact Arabic literal",
                "اوتو رايد نشط",
                context().getString(R.string.notification_title_active)
            )
            assertEquals(
                "Text must be the exact Arabic literal",
                "تطبيق اوتو رايد يبحث عن طلبات مطابقة لشروطك.",
                context().getString(R.string.notification_text_active)
            )
        } finally {
            RuntimeEnvironment.setQualifiers(original)
        }
    }

    @Test
    fun `notification strings resolve to English under the default locale`() {
        val original = RuntimeEnvironment.getQualifiers()
        RuntimeEnvironment.setQualifiers("en")
        try {
            assertEquals(
                "Default title must resolve to Auto Ride is Active",
                "Auto Ride is Active",
                context().getString(R.string.notification_title_active)
            )
            assertEquals(
                "Default text must resolve to English scanning description",
                "Auto Ride is scanning for orders matching your criteria.",
                context().getString(R.string.notification_text_active)
            )
        } finally {
            RuntimeEnvironment.setQualifiers(original)
        }
    }
}
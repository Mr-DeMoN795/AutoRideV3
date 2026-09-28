package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * RED-first tests for the near-expiry subscription warning policy introduced to
 * replace the Android system notification with an in-app Dashboard dialog.
 *
 * Background: the app previously posted a system notification (ID 99110, channel
 * taxi_clicker_channel, IMPORTANCE_HIGH => default sound) plus an in-app dialog,
 * but the dialog only rendered inside the Profile overlay. We move the dialog to
 * Dashboard scope, remove the notification, and extract the "< 24 hours" decision
 * into a pure policy object so it is unit-testable.
 */
class SubscriptionWarningPolicyTest {

    private val HOUR = 60L * 60L * 1000L

    // ------------------------------------------------------------------
    // 1. Threshold behavior (< 24h strictly, 0 < remaining <= 24h boundary)
    // ------------------------------------------------------------------

    @Test
    fun `25 hours remaining does not warn`() {
        val now = 1_000_000L
        assertFalse(
            "More than 24h remaining must NOT trigger the warning",
            SubscriptionWarningPolicy.shouldShowWarning(now + 25 * HOUR, now)
        )
    }

    @Test
    fun `exactly 24 hours remaining preserves existing boundary (no warning)`() {
        val now = 1_000_000L
        assertFalse(
            "Existing code used strictly-less-than 24h, so exactly 24h must NOT warn",
            SubscriptionWarningPolicy.shouldShowWarning(now + 24 * HOUR, now)
        )
    }

    @Test
    fun `23 hours 59 minutes remaining warns`() {
        val now = 1_000_000L
        assertTrue(
            "A hair under 24h must warn",
            SubscriptionWarningPolicy.shouldShowWarning(now + 23 * HOUR + 59 * 60 * 1000L, now)
        )
    }

    @Test
    fun `1 minute remaining warns`() {
        val now = 1_000_000L
        assertTrue(
            "1 minute remaining must warn",
            SubscriptionWarningPolicy.shouldShowWarning(now + 60 * 1000L, now)
        )
    }

    @Test
    fun `already expired never warns`() {
        val now = 1_000_000L
        assertFalse(SubscriptionWarningPolicy.shouldShowWarning(now - 1L, now))
        assertFalse(SubscriptionWarningPolicy.shouldShowWarning(now, now))
    }

    @Test
    fun `no subscription (expiry zero) never warns`() {
        val now = 1_000_000L
        assertFalse(SubscriptionWarningPolicy.shouldShowWarning(0L, now))
        assertFalse(SubscriptionWarningPolicy.shouldShowWarning(-5L, now))
    }

    // ------------------------------------------------------------------
    // 2. Once-per-expiry guard
    // ------------------------------------------------------------------

    @Test
    fun `same expiry is guarded from repeated display`() {
        val now = 1_000_000L
        val expiresAt = now + 60 * 1000L
        assertTrue(
            "First encounter must warn",
            SubscriptionWarningPolicy.shouldTriggerForExpiry(expiresAt, hasShownForExpiry = 0L, nowMs = now)
        )
        assertFalse(
            "Same expiry already shown must NOT warn again",
            SubscriptionWarningPolicy.shouldTriggerForExpiry(expiresAt, hasShownForExpiry = expiresAt, nowMs = now)
        )
    }

    @Test
    fun `a different later expiry within window can warn again`() {
        val now = 1_000_000L
        val shownExpiry = now + 60 * 1000L
        val newExpiry = shownExpiry + 60 * 1000L
        assertTrue(
            "A renewed, still-near-expiry date not yet shown must warn",
            SubscriptionWarningPolicy.shouldTriggerForExpiry(newExpiry, hasShownForExpiry = shownExpiry, nowMs = now)
        )
    }

    // ------------------------------------------------------------------
    // 3. Remaining-time formatting (existing wording preserved)
    // ------------------------------------------------------------------

    @Test
    fun `expired remaining time formats as expired`() {
        val now = 1_000_000L
        assertEquals("Expired", SubscriptionWarningPolicy.formatRemainingTime(now, now, ar = false))
        assertEquals("منتهي", SubscriptionWarningPolicy.formatRemainingTime(now, now, ar = true))
    }

    @Test
    fun `remaining time formats hours and minutes in english`() {
        val now = 1_000_000L
        assertEquals(
            "23 hours & 59 minutes",
            SubscriptionWarningPolicy.formatRemainingTime(now + 23 * HOUR + 59 * 60 * 1000L, now, ar = false)
        )
    }

    @Test
    fun `remaining time formats one minute naturally in arabic`() {
        val now = 1_000_000L
        assertEquals(
            "دقيقة",
            SubscriptionWarningPolicy.formatRemainingTime(now + 60 * 1000L, now, ar = true)
        )
    }

    @Test
    fun `remaining time formats arabic dual units naturally`() {
        val now = 1_000_000L
        assertEquals(
            "ساعتان ودقيقتان",
            SubscriptionWarningPolicy.formatRemainingTime(now + 2 * HOUR + 2 * 60 * 1000L, now, ar = true)
        )
    }

    @Test
    fun `remaining time formats arabic plural hours and minutes naturally`() {
        val now = 1_000_000L
        assertEquals(
            "10 ساعات و10 دقائق",
            SubscriptionWarningPolicy.formatRemainingTime(now + 10 * HOUR + 10 * 60 * 1000L, now, ar = true)
        )
    }

    @Test
    fun `remaining time omits the numeral for one arabic hour`() {
        val now = 1_000_000L
        assertEquals(
            "ساعة و10 دقائق",
            SubscriptionWarningPolicy.formatRemainingTime(now + HOUR + 10 * 60 * 1000L, now, ar = true)
        )
    }

    @Test
    fun `remaining time formats arabic day singular dual and plural naturally`() {
        val now = 1_000_000L
        assertEquals("يوم وساعة", SubscriptionWarningPolicy.formatRemainingTime(now + 25 * HOUR, now, ar = true))
        assertEquals("يومان وساعتان", SubscriptionWarningPolicy.formatRemainingTime(now + 50 * HOUR, now, ar = true))
        assertEquals("10 أيام و10 ساعات", SubscriptionWarningPolicy.formatRemainingTime(now + 250 * HOUR, now, ar = true))
    }

    @Test
    fun `remaining time keeps the existing english singular wording`() {
        val now = 1_000_000L
        assertEquals(
            "1 minutes",
            SubscriptionWarningPolicy.formatRemainingTime(now + 60 * 1000L, now, ar = false)
        )
    }

    @Test
    fun `remaining time formats days when over 24h`() {
        val now = 1_000_000L
        assertEquals(
            "2 days & 3 hours",
            SubscriptionWarningPolicy.formatRemainingTime(now + 51 * HOUR + 30 * 60 * 1000L, now, ar = false)
        )
    }

    // ------------------------------------------------------------------
    // 4. Source-level guards (no system notification remains; shared
    //    foreground-service notification infrastructure stays intact)
    // ------------------------------------------------------------------

    @Test
    fun `near expiry path no longer posts a system notification`() {
        val src = readModuleFile("src/main/java/com/example/MainActivity.kt")
        assertFalse(
            "System-notification call must be gone from the near-expiry path",
            src.contains("showSubscriptionWarningNotification", ignoreCase = true)
        )
        assertFalse(
            "Notification ID 99110 must no longer exist anywhere",
            src.contains("99110")
        )
    }

    @Test
    fun `foreground service notification channel remains intact`() {
        val controllerSrc = readModuleFile(
            "src/main/java/com/example/service/ForegroundServiceController.kt"
        )
        val serviceSrc = readModuleFile("src/main/java/com/example/service/AutoClickerService.kt")
        assertTrue(controllerSrc.contains("taxi_clicker_channel"))
        assertTrue(controllerSrc.contains("startForeground", ignoreCase = true))
        assertTrue(serviceSrc.contains("ForegroundServiceController.show(this)"))
        assertTrue(serviceSrc.contains("ForegroundServiceController.stop(this)"))
    }

    // ------------------------------------------------------------------

    private fun readModuleFile(relativePath: String): String {
        val candidates = listOf(
            relativePath,
            "app/$relativePath",
            "../app/$relativePath"
        )
        for (candidate in candidates) {
            val file = File(System.getProperty("user.dir"), candidate)
            if (file.exists()) {
                return file.readText()
            }
        }
        error("Could not locate $relativePath from user.dir=${System.getProperty("user.dir")}")
    }
}

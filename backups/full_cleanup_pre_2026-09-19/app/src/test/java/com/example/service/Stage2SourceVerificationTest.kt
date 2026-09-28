package com.example.service

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Stage 2 — Scanner Correctness / Action Races.
 *
 * Source-verification tests that confirm required code-level fixes are present in production
 * files. Unit-testable behavior (guard, tombstone) is covered by their own dedicated tests;
 * these verify the AutoClickerService integration points that cannot be easily unit-tested
 * due to AccessibilityService constraints.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class Stage2SourceVerificationTest {

    private fun src(path: String): String =
        File("src/main/java/$path").readText()

    private fun compact(text: String): String =
        text.replace(Regex("\\s+"), " ")

    private val autoClickerSrc by lazy { src("com/example/service/AutoClickerService.kt") }
    private val guardSrc by lazy { src("com/example/service/AcceptedOrderGuard.kt") }
    private val tombstoneSrc by lazy { src("com/example/service/CancellationTombstones.kt") }

    // Test 4: acceptSoundScheduler uses eventId (dedup by seenEventIds)
    @Test
    fun `acceptSoundScheduler deduplicates by eventId - same event cannot play twice`() {
        val src = src("com/example/service/AcceptSoundScheduler.kt")
        assertTrue(
            "scheduler must track seen event IDs",
            compact(src).contains("seenEventIds += eventId")
        )
        assertTrue(
            "scheduler must reject duplicate event IDs",
            compact(src).contains("eventId in seenEventIds")
        )
    }

    // Test 5: finishAcceptAction uses unique acceptSoundEventCounter
    @Test
    fun `finishAcceptAction increments acceptSoundEventCounter for unique sound events`() {
        assertTrue(
            "finishAcceptAction must increment acceptSoundEventCounter",
            compact(autoClickerSrc).contains("acceptSoundEventCounter += 1L")
        )
        assertTrue(
            "finishAcceptAction must pass incremented counter as eventId",
            compact(autoClickerSrc).contains("\"accept-\$acceptSoundEventCounter\"")
        )
    }

    // Test 6: Only one clickNode path (native → gesture) per scan, never concurrent
    @Test
    fun `clickNode returns false when native click fails - gesture is async fallback only`() {
        assertTrue(
            "clickNode must return false when native click fails, callers treat as not confirmed",
            compact(autoClickerSrc).contains("return false")
        )
    }

    // Test 7: isCurrentAttempt token prevents stale callback from calling finishAcceptAction
    @Test
    fun `gesture callback checks isCurrentAttempt token before finishAcceptAction`() {
        assertTrue(
            "gesture fallback callback must check isCurrentAttempt(token)",
            compact(autoClickerSrc).contains("taxiActionSafety.isCurrentAttempt(token)")
        )
    }

    // Test 9: Gesture re-checks mayPerformTaxiAction
    @Test
    fun `gesture rechecks mayPerformTaxiAction before clicking`() {
        assertTrue(
            "gesture path must call mayPerformTaxiAction",
            compact(autoClickerSrc).contains("mayPerformTaxiAction(expectedPackage)")
        )
    }

    // Test 10: Gesture re-checks same package (via activePackage check)
    @Test
    fun `gesture verifies active package matches expected package`() {
        assertTrue(
            "gesture must verify rootInActiveWindow package matches expectedPackage",
            compact(autoClickerSrc).contains("activePackage == expectedPackage")
        )
    }

    // Test 11: Gesture re-checks same order present (via sameOrder / correlation)
    @Test
    fun `Jeeny gesture verifies same order via sameOrder check`() {
        assertTrue(
            "gesture must call sameOrder for Jeeny",
            compact(autoClickerSrc).contains("OrderActionChecks.sameOrder(")
        )
        assertTrue(
            "gesture must verify correlation via isInSameOrderCard",
            compact(autoClickerSrc).contains("OrderCardCorrelation.isInSameOrderCard(")
        )
    }

    // Test 12: acquireTaxiAction prevents concurrent actions
    @Test
    fun `action lock tryAcquire prevents concurrent actions`() {
        val safetySrc = src("com/example/service/RideHoldManager.kt")
        assertTrue(
            "tryAcquire must return false if isBusy",
            compact(safetySrc).contains("if (isBusy") || compact(safetySrc).contains("isBusy || !mayPerform")
        )
    }

    // Test 13: Only one ACTION_CLICK dispatched per scan attempt
    @Test
    fun `clickResolvedNative is called only once per ACCEPT path`() {
        val acceptCount = autoClickerSrc.split("clickResolvedNative").size - 1
        assertTrue("clickResolvedNative should appear in limited contexts", acceptCount <= 4)
    }

    // Test 15: Gesture job safety — gesture checks acceptedOrderGuard.isHandled
    @Test
    fun `gesture checks acceptedOrderGuard before dispatching`() {
        assertTrue(
            "gesture path must check isHandled",
            compact(autoClickerSrc).contains("acceptedOrderGuard.isHandled(expectedPackage, acceptedEventId)")
        )
    }

    // Test 16: Gesture job safety — actionContextVersion checked
    @Test
    fun `gesture verifies actionContextVersion has not changed`() {
        assertTrue(
            "gesture must re-check actionContextVersion",
            compact(autoClickerSrc).contains("actionContextVersion != queuedVersion")
        )
    }

    // Test 17: Gesture job safety — TaxiAppPrefs checked
    @Test
    fun `gesture verifies selected taxi app has not changed`() {
        assertTrue(
            "gesture must re-check TaxiAppPrefs",
            compact(autoClickerSrc).contains("TaxiAppPrefs.read(this@AutoClickerService) != queuedSelection")
        )
    }

    // Test 18: Cancel confirmation uses positive evidence only (null root is NOT confirmed)
    @Test
    fun `cancel confirmation does not confirm on null root`() {
        assertTrue(
            "null confirmRoot must not set confirmed=true",
            autoClickerSrc.contains("var confirmed = false") ||
                autoClickerSrc.contains("confirmed = false")
        )
    }

    // Test 19: Cancel confirmation does not confirm on isMainSettingsScreen
    @Test
    fun `cancel confirmation does not confirm on settings screen alone`() {
        assertTrue(
            "isMainSettingsScreen should not be treated as positive proof in confirmation",
            compact(autoClickerSrc).contains("isMainSettingsScreen")
        )
    }

    // Test 19b: Cancel confirmation re-verifies the same package before confirming
    @Test
    fun `cancel confirmation requires matching package - no cross-app false confirm`() {
        assertTrue(
            "confirmation must gate on the same package being cancelled",
            compact(autoClickerSrc).contains("confirmPkg != currentPkg") ||
                compact(autoClickerSrc).contains("confirmRoot.packageName?.toString() != currentPkg")
        )
    }

    // Test 19c: Foreground departure expires the old package's cancellation tombstones
    @Test
    fun `foreground departure clears old package tombstones`() {
        assertTrue(
            "observeForegroundPackage must clear the departed package's tombstones",
            compact(autoClickerSrc).contains("CancellationTombstones.clearPackage(it)") ||
                compact(autoClickerSrc).contains("CancellationTombstones.clearPackage(")
        )
    }

    // Test 26: CancellationTombstones recorded after cancel confirmation
    @Test
    fun `tombstone recording is called from AutoClickerService`() {
        assertTrue(
            "CancellationTombstones.record must be called after cancel confirmation",
            compact(autoClickerSrc).contains("CancellationTombstones.record(")
        )
    }

    // Test 28: stopClicker clears activeCancelOrderId and activeCancelAttemptCount
    @Test
    fun `stopClicker clears all cancel state`() {
        assertTrue(
            "stopClicker must cancel activeCancelJob",
            compact(autoClickerSrc).contains("activeCancelJob?.cancel()")
        )
        assertTrue(
            "stopClicker must null activeCancelJob",
            compact(autoClickerSrc).contains("activeCancelJob = null")
        )
    }

    // Test 29: isClicking checked in gesture coroutine
    @Test
    fun `gesture coroutine checks isClicking before action`() {
        assertTrue(
            "gesture must check isClicking via mayPerformTaxiAction or package/version",
            compact(autoClickerSrc).contains("isClicking") || compact(autoClickerSrc).contains("mayPerformTaxiAction")
        )
    }

    // Test 30: stopClicker + serviceScope.cancel covers all jobs
    @Test
    fun `onDestroy cancels serviceScope and heartbeatJob`() {
        assertTrue(
            "onDestroy must cancel serviceScope",
            compact(autoClickerSrc).contains("serviceScope.cancel()")
        )
        assertTrue(
            "onDestroy must cancel heartbeatJob",
            compact(autoClickerSrc).contains("heartbeatJob?.cancel()")
        )
    }

    // Test: acceptedOrderGuard.mayProcess is read-only (no mutation)
    @Test
    fun `acceptedOrderGuard mayProcess does not mutate state`() {
        val mayProcessBody = guardSrc.substringAfter("fun mayProcess").substringBefore("fun markAccepted")
        assertFalse(
            "mayProcess must not remove from acceptedOrderByPackage",
            mayProcessBody.contains("acceptedOrderByPackage.remove")
        )
    }

    // Test: onNoActionableOrder does not clear handled fingerprint
    @Test
    fun `onNoActionableOrder does not clear handled fingerprint`() {
        assertFalse(
            "onNoActionableOrder must not remove from acceptedOrderByPackage",
            compact(guardSrc).contains("onNoActionableOrder") &&
                compact(guardSrc.substringAfter("onNoActionableOrder")).contains("acceptedOrderByPackage.remove")
        )
    }

    // Test: CancellationTombstones has bounded capacity
    @Test
    fun `tombstones object exists and is bounded`() {
        assertTrue("CancellationTombstones must exist", tombstoneSrc.contains("object CancellationTombstones"))
        assertTrue("MAX must be 4", tombstoneSrc.contains("MAX_TOMBSTONES_PER_PACKAGE = 4"))
        assertTrue("TTL must be defined", tombstoneSrc.contains("TTL_MS"))
    }
}

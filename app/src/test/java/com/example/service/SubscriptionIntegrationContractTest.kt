package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SubscriptionIntegrationContractTest {
    private val base = File(if (File("src/main").exists()) "." else "app")
    private fun source(path: String) = File(base, "src/main/java/com/example/$path").readText()

    @Test fun `startup entitlement read is explicitly server only and read only`() {
        val startup = source("service/DeviceManager.kt")
            .substringAfter("fun performStartupVerification")
            .substringBefore("fun syncSubscriptionFromFirestore")
        assertTrue(startup.contains("docRef.get(Source.SERVER)"))
        assertFalse(startup.contains("docRef.update(\"updatedAt\""))
        assertTrue(startup.contains("SubscriptionState.unverified()"))
    }

    @Test fun `profile refresh is server only and never falls back to local active`() {
        val sync = source("service/DeviceManager.kt")
            .substringAfter("fun syncSubscriptionFromFirestore")
            .substringBefore("fun listenToSubscriptionFromFirestore")
        assertTrue(sync.contains("get(Source.SERVER)"))
        assertTrue(sync.contains("SubscriptionState.unverified()"))
        assertFalse(sync.contains("getBoolean(\"is_subscribed\""))
    }

    @Test fun `realtime cache and pending writes are unverified`() {
        val listener = source("service/DeviceManager.kt").substringAfter("fun listenToSubscriptionFromFirestore")
        assertTrue(listener.contains("metadata.isFromCache"))
        assertTrue(listener.contains("metadata.hasPendingWrites"))
        assertTrue(listener.contains("SubscriptionState.unverified()"))
    }

    @Test fun `expired dialog and service use central policies`() {
        val main = source("MainActivity.kt")
        val service = source("service/AutoClickerService.kt")
        val gate = source("service/AutomationEligibilityGate.kt")
        assertTrue(main.contains("SubscriptionUiPolicy.shouldShowExpiredDialog(startupSubscriptionState)"))
        assertTrue(main.contains("SubscriptionUiPolicy.canUseProtectedAutomation(subscriptionState)"))
        assertTrue(main.contains("Transient UNVERIFIED never stops a running protected"))
        assertTrue(main.contains("action = AutoClickerService.ACTION_STOP_OVERLAY"))
        assertTrue(service.contains("AutomationEligibilityGate.canStartFromVerifiedRuntime("))
        assertTrue(service.contains("AutomationEligibilityGate.restoreDecision("))
        assertTrue(gate.contains("SubscriptionRuntimeState.current("))
        assertTrue(gate.contains("SubscriptionStateStore.load("))
    }

    // ─── CASE B wiring: the running-session stop decision must go through
    // SubscriptionResiliencePolicy so temporary internet loss never stops a
    // session that started verified ACTIVE. ───────────────────────────────

    @Test fun `running session stop decision uses resilience policy not raw transient`() {
        val main = source("MainActivity.kt")
             .substringAfter("CASE B stop decision")
             .substringBefore("ACTION_STOP_OVERLAY")
        assertTrue(main.contains("LaunchedEffect(subscriptionState)"))
        assertTrue(main.contains("SubscriptionResiliencePolicy.resolveForRunningSession("))
        assertTrue(main.contains("runningMaxKnownNow"))
    }

    @Test fun `transient unverified is never persisted as the last known entitlement`() {
        val device = source("service/DeviceManager.kt")
            .substringAfter("fun saveNormalizedSubscription")
            .substringBefore("fun saveMapToSafeStorage")
        assertTrue(device.contains("SubscriptionStatus.UNVERIFIED"))
        assertTrue(device.contains("SubscriptionStatus.LOADING"))
        assertTrue(device.contains("return"))
    }

    @Test fun `transient listener signals do not write to the persisted store`() {
        val listener = source("service/DeviceManager.kt").substringAfter("fun listenToSubscriptionFromFirestore")
        assertTrue(listener.contains("metadata.isFromCache"))
        assertTrue(listener.contains("metadata.hasPendingWrites"))
        assertTrue(listener.contains("SubscriptionState.unverified()"))
        assertTrue(listener.contains("return"))           // transient path returns before any store write
        assertTrue(listener.contains("SubscriptionState.inactive()"))
    }

    @Test fun `authoritative inactive is derived on server reads`() {
        val startup = source("service/DeviceManager.kt")
            .substringAfter("fun performStartupVerification")
            .substringBefore("fun syncSubscriptionFromFirestore")
        val sync = source("service/DeviceManager.kt")
            .substringAfter("fun syncSubscriptionFromFirestore")
            .substringBefore("fun listenToSubscriptionFromFirestore")
        assertTrue(startup.contains("SubscriptionState.inactive()"))
        assertTrue(sync.contains("SubscriptionState.inactive()"))
    }

    // ─── CASE A: the no-internet cold-start popup is untouched and startup
    // remains fail-closed (server-only). Nothing in the startup path may use
    // the running-session resilience policy. ──────────────────────────────

    @Test fun `cold start no internet popup strings and retry are unchanged`() {
        val main = source("MainActivity.kt")
        assertTrue(main.contains("لا يوجد اتصال بالإنترنت"))
        assertTrue(main.contains("الرجاء الاتصال بالإنترنت للمتابعة."))
        assertTrue(main.contains("Please connect to the internet to continue."))
        assertTrue(main.contains("No Internet Connection"))
        assertTrue(main.contains("Retry"))
        assertTrue(main.contains("STARTUP_NO_CONNECTION"))
    }

    @Test fun `cold startup stays fail closed and never uses the running session resolver`() {
        val main = source("MainActivity.kt")
        val startupRegion = main.substringBefore("CASE B stop decision")
        assertTrue(startupRegion.contains("STARTUP_NO_CONNECTION"))
        assertFalse(startupRegion.contains("SubscriptionResiliencePolicy.resolveForRunningSession("))
        assertFalse(startupRegion.contains("SubscriptionResiliencePolicy.canKeepRunning("))
    }

    @Test fun `closing verified expired dialog does not unlock dashboard`() {
        val dialog = source("MainActivity.kt")
            .substringAfter("Trial / Subscription ended popups")
            .substringBefore("While the verified-expired flow")
        assertTrue(dialog.contains("finish()"))
        assertFalse(dialog.substringAfter("dismissButton").contains("isStartupLoading = false"))
    }

    @Test fun `device trial bookkeeping cannot deactivate paid user`() {
        val deviceCheck = source("service/DeviceCheck.kt")
            .substringAfter("Update Firestore 'trial_expired' if changed")
            .substringBefore("Store local preferences")
        assertFalse(deviceCheck.contains("collection(\"users\")"))
        assertFalse(deviceCheck.contains("subscriptionActive"))
    }

    @Test fun `obsolete client subscription writer cannot grant entitlement`() {
        val writer = source("service/DeviceManager.kt")
            .substringAfter("fun saveSubscriptionToFirestore")
            .substringBefore("private fun checkDeviceRegistrationAcrossCollections")
        assertTrue(writer.contains("onFailure("))
        assertFalse(writer.contains("collection(\"users\")"))
        assertFalse(writer.contains("subscriptionActive\"] = true"))
    }
}

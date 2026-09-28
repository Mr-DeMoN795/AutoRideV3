package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceSessionMigrationTest {
    @Test fun updatePreservedLegacySubscriptionHintsAreNotAuthoritative() {
        val ordinary = context.getSharedPreferences("taxi_clicker_prefs", 0)
        val secure = context.getSharedPreferences("device_session_prefs", 0)
        ordinary.edit().clear().commit()
        secure.edit().clear().commit()
        ordinary.edit()
            .putBoolean("is_subscribed", true)
            .putLong("subscription_expires_at_ms", Long.MAX_VALUE)
            .putString("subscription_verification_status", "ACTIVE")
            .putString("subscription_verified_uid", "uid")
            .commit()

        assertEquals(
            SubscriptionStatus.UNVERIFIED,
            SubscriptionStateStore.load(DeviceSessionPrefs.get(context), "uid", 1L).status
        )
    }

    @Test fun verifiedStateIsScopedToFirebaseUid() {
        val prefs = DeviceSessionPrefs.get(context)
        context.getSharedPreferences("device_session_prefs", 0).edit().clear().commit()
        SubscriptionStateStore.save(
            prefs,
            "uid-a",
            SubscriptionState.active(2_000L, SubscriptionExpiryField.SUBSCRIPTION_ENDS_AT)
        )
        assertEquals(SubscriptionStatus.ACTIVE, SubscriptionStateStore.load(prefs, "uid-a", 1_000L).status)
        assertEquals(SubscriptionStatus.UNVERIFIED, SubscriptionStateStore.load(prefs, "uid-b", 1_000L).status)
        assertEquals(SubscriptionStatus.UNVERIFIED, SubscriptionRuntimeState.current("uid-b", 1_000L).status)
    }

    @Test fun serverAndRetryWiringUseTheVerifiedFlow() {
        val base = java.io.File(if (java.io.File("src/main").exists()) "." else "app")
        val check = java.io.File(base, "src/main/java/com/example/service/DeviceCheck.kt").readText()
            .substringBefore("private fun processFoundDeviceDocument")
        assertTrue(check.contains(".get(com.google.firebase.firestore.Source.SERVER)"))
        assertTrue(check.contains("!task.result.metadata.isFromCache"))
        assertTrue(check.contains("VERIFICATION_TIMEOUT_MS = 30_000L"))
        assertFalse(check.contains("if (localCacheUsed)"))
        val screen = java.io.File(base, "src/main/java/com/example/ui/AuthScreen.kt").readText()
        assertTrue(screen.contains("LaunchedEffect(verificationRetry)"))
        assertTrue(screen.contains("verificationRetry++"))
        assertTrue(screen.contains("R.string.device_verification_retry"))
        assertTrue(screen.contains("DeviceCheck.checkIfDeviceUsed(context)"))
    }
    @Test fun backupExcludesOnlySecurityFileInAllTransports() {
        fun xml(path: String): org.w3c.dom.Document {
            val base = java.io.File(if (java.io.File("src/main").exists()) "." else "app")
            return javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(java.io.File(base, "src/main/res/xml/$path"))
        }
        val legacy = xml("backup_rules.xml")
        val modern = xml("data_extraction_rules.xml")
        val xpath = javax.xml.xpath.XPathFactory.newInstance().newXPath()
        for ((doc, section) in listOf(legacy to "full-backup-content", modern to "data-extraction-rules/cloud-backup", modern to "data-extraction-rules/device-transfer")) {
            assertEquals("1", xpath.evaluate("count(/$section/exclude[@domain='sharedpref' and @path='device_session_prefs.xml'])", doc))
            assertEquals("0", xpath.evaluate("count(/$section/exclude[@domain='sharedpref' and (@path='taxi_clicker_prefs.xml' or @path='.')])", doc))
        }
    }

    @Test fun invalidSessionRecoveryDoesNotDiscardAnotherOrValidSession() {
        for (code in listOf("ERROR_USER_NOT_FOUND", "ERROR_USER_TOKEN_EXPIRED", "ERROR_INVALID_USER_TOKEN")) {
            assertTrue(DeviceSecurity.mayRecoverInvalidSession(code, "old", "old"))
            assertTrue(DeviceSecurity.mayRecoverInvalidSession(code, "old", null))
            assertFalse(DeviceSecurity.mayRecoverInvalidSession(code, "old", "new"))
        }
        for (code in listOf(null, "ERROR_NETWORK_REQUEST_FAILED", "ERROR_USER_DISABLED")) {
            assertFalse(DeviceSecurity.mayRecoverInvalidSession(code, "old", "old"))
        }
    }

    @Test fun securityWritesAreIsolatedAndNeverCopyLegacyPhone() {
        val legacy = context.getSharedPreferences("taxi_clicker_prefs", 0)
        val routed = DeviceSessionPrefs.get(context)
        for (marker in listOf("simulate", "simulated", "simulated_user")) {
            legacy.edit().putString("user_phone", marker).commit()
            assertNull(routed.getString("user_phone", null))
        }
        routed.edit().putString("user_phone", PhoneHelper.normalizeSupportedPhone("0791234567"))
            .putString("app_lang", "en").putFloat("price_condition", 7f).commit()
        assertEquals("+962791234567", context.getSharedPreferences("device_session_prefs", 0).getString("user_phone", null))
        assertFalse(legacy.contains("user_phone"))
        assertEquals("en", legacy.getString("app_lang", null))
        assertEquals(7f, legacy.getFloat("price_condition", 0f))
    }
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test fun legacyIdentityIsNotTrustedAndSettingsSurvive() {
        val legacy = context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
        legacy.edit().putBoolean("device_has_account_created", true)
            .putBoolean("is_logged_in", true).putBoolean("is_logged_in_simulated", true)
            .putString("user_phone", "simulated_user").putString("user_email", "old")
            .putString("linked_account_email", "old").putString("simulated_user_uid", "sim_old")
            .putString("app_lang", "ar").putFloat("price_condition", 4f).commit()
        val prefs = DeviceSessionPrefs.get(context)
        for (key in DeviceSessionPrefs.securityKeys) assertFalse(key, prefs.contains(key))
        assertFalse(FirebaseManager.isLoggedIn(context))
        assertEquals("ar", prefs.getString("app_lang", null))
        assertEquals(4f, prefs.getFloat("price_condition", 0f))
        DeviceSessionPrefs.reconcile(context, DeviceEligibility.UNKNOWN)
        assertTrue(legacy.getBoolean("device_has_account_created", false))
        DeviceSessionPrefs.reconcile(context, DeviceEligibility.CONFIRMED_UNUSED)
        assertFalse(prefs.getBoolean("device_has_account_created", true))
        assertFalse(legacy.contains("device_has_account_created"))
        for (key in DeviceSessionPrefs.securityKeys) assertFalse(key, legacy.contains(key))
        DeviceSessionPrefs.reconcile(context, DeviceEligibility.CONFIRMED_USED)
        assertTrue(context.getSharedPreferences("device_session_prefs", 0).getBoolean("device_has_account_created", false))
    }

    @Test fun serverResultsOverrideLocalHints() {
        for (local in listOf(true, false)) {
            assertEquals(DeviceEligibility.CONFIRMED_UNUSED, DeviceSecurity.decideDeviceEligibility(true, local, CollectionReadResult.NOT_FOUND, CollectionReadResult.NOT_FOUND))
            assertEquals(DeviceEligibility.CONFIRMED_USED, DeviceSecurity.decideDeviceEligibility(true, local, CollectionReadResult.FOUND, null))
            assertEquals(DeviceEligibility.CONFIRMED_USED, DeviceSecurity.decideDeviceEligibility(true, local, CollectionReadResult.NOT_FOUND, CollectionReadResult.FOUND))
            assertEquals(DeviceEligibility.UNKNOWN, DeviceSecurity.decideDeviceEligibility(false, local, null, null))
            assertEquals(DeviceEligibility.UNKNOWN, DeviceSecurity.decideDeviceEligibility(true, local, CollectionReadResult.READ_FAILED, null))
            assertEquals(DeviceEligibility.UNKNOWN, DeviceSecurity.decideDeviceEligibility(true, local, CollectionReadResult.NOT_FOUND, CollectionReadResult.READ_FAILED))
        }
    }
}

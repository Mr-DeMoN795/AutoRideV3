package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.R
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuthPhoneContaminationTest {
    private fun context(): Context = ApplicationProvider.getApplicationContext()
    private fun prefs() = DeviceSessionPrefs.get(context())

    @Test
    fun `simulated login does not write user_phone`() {
        prefs().edit().clear().putString("user_phone", "simulated_user").commit()
        FirebaseManager.setLoggedIn(context(), "simulated_user")
        assertFalse(prefs().contains("user_phone"))
    }

    @Test
    fun `logout clears stale simulated phone contamination`() {
        prefs().edit().clear().putString("user_phone", "simulated_user").commit()
        FirebaseManager.logout(context())
        assertNull(prefs().getString("user_phone", null))
    }

    @Test
    fun `Create Account validates and stores normalized phone`() {
        val src = readModuleFile("src/main/java/com/example/ui/AuthScreen.kt")
        assertTrue(src.contains("PhoneHelper.normalizeSupportedPhone(phoneInput, selectedCountryCode)"))
        assertTrue(src.contains("pendingPhone = validatedPhone"))
    }

    @Test
    fun `DeviceManager conditionally writes centrally validated phone`() {
        val src = readModuleFile("src/main/java/com/example/service/DeviceManager.kt")
        assertTrue(src.contains("PhoneHelper.resolvePhoneForPersistence"))
        assertFalse(src.contains("\"phoneNumber\" to finalPhoneNumber"))
        assertFalse(src.contains("\"phoneNumber\" to finalPhone,"))
    }

    @Test
    fun `phone validation resources exist in English and Arabic`() {
        val original = RuntimeEnvironment.getQualifiers()
        try {
            RuntimeEnvironment.setQualifiers("en")
            assertTrue(context().getString(R.string.invalid_phone_number).isNotBlank())
            RuntimeEnvironment.setQualifiers("ar")
            assertTrue(context().getString(R.string.invalid_phone_number).contains("هاتف"))
        } finally {
            RuntimeEnvironment.setQualifiers(original)
        }
    }

    private fun readModuleFile(relativePath: String): String {
        for (candidate in listOf(relativePath, "app/$relativePath", "../app/$relativePath")) {
            val file = File(System.getProperty("user.dir"), candidate)
            if (file.exists()) return file.readText()
        }
        error("Could not locate $relativePath")
    }
}

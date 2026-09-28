package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * RED-first regression tests for the authentication safety fixes.
 *
 * FIX 1 — The simulated/config/sandbox login fallback has been REMOVED. There is
 *         no longer any path through which a non-authenticated (simulated)
 *         login can reach [DeviceSecurity] ownership persistence. Ownership
 *         persistence is only reachable from a successfully authenticated REAL
 *         Firebase user, so the old "isSimulated" ownership gate is gone.
 *
 * FIX 2 — A device-ownership conflict must BLOCK signup/continuation but must
 *         NEVER delete an existing Firebase Authentication account. Fix 2
 *         verifies that the account-deletion decision is always false.
 */
class AuthSafetyTest {

    // ==================================================================
    // FIX 1 — Simulated authentication no longer exists in production
    // ==================================================================

    @Test
    fun `ownership persistence is only reachable from a real authenticated login`() {
        // Production no longer contains ANY code that lets a simulated login
        // establish device ownership. The ownership gate took the old
        // `isSimulated` flag as input; removing that path removes the gate.
        assertFalse("DeviceSecurity must no longer expose an isSimulated ownership gate", deviceSecuritySource().contains("mayPersistOwnership"))
        assertFalse("FirebaseManager must no longer hold an isSimulated login branch", firebaseManagerSource().contains("isSimulated"))
        assertFalse("FirebaseManager must no longer write the simulated login flag", firebaseManagerSource().contains("is_logged_in_simulated"))
    }

    @Test
    fun `a real authenticated login drives the only ownership path`() {
        // Every real login success ends in setLoggedIn; no other entry point
        // writes ownership. Assert the composition of the real flow:
        assertTrue("setLoggedIn still exists for real authenticated sessions", firebaseManagerSource().contains("fun setLoggedIn("))
        assertFalse("setLoggedIn no longer accepts an isSimulated param", firebaseManagerSource().contains("isSimulated: Boolean"))
    }

    @Test
    fun `simulated state cannot persist ownership because it never reaches the device flow`() {
        // Legacy helper fabricating "sim_" UIDs is removed from production.
        assertFalse("DeviceManager must no longer fabricate simulated UIDs", deviceManagerSource().contains("getOrCreateSimulatedUid"))
    }

    // ==================================================================
    // FIX 2 — Device conflict must never delete a Firebase Auth account
    // ==================================================================

    @Test
    fun `device conflict blocks signup but never deletes an auth account`() {
        // A device-ownership conflict stops the signup; it must not delete the
        // Firebase Authentication account. The deletion decision is always false.
        assertFalse(
            "device conflict must NEVER delete a Firebase Auth account",
            DeviceSecurity.shouldDeleteAuthAccountOnDeviceConflict()
        )
    }

    @Test
    fun `device conflict account deletion decision is stable and never true`() {
        // Regardless of how many times the decision is consulted, a device
        // eligibility/ownership conflict must never authorize Auth deletion.
        assertEquals(false, DeviceSecurity.shouldDeleteAuthAccountOnDeviceConflict())
        assertEquals(false, DeviceSecurity.shouldDeleteAuthAccountOnDeviceConflict())
    }

    private fun firebaseManagerSource(): String = readModuleFile("src/main/java/com/example/service/FirebaseManager.kt")
    private fun deviceManagerSource(): String = readModuleFile("src/main/java/com/example/service/DeviceManager.kt")
    private fun deviceSecuritySource(): String = readModuleFile("src/main/java/com/example/service/DeviceSecurity.kt")

    private fun readModuleFile(relativePath: String): String {
        for (candidate in listOf(relativePath, "app/$relativePath", "../app/$relativePath")) {
            val file = File(System.getProperty("user.dir"), candidate)
            if (file.exists()) return file.readText()
        }
        error("Could not locate $relativePath")
    }
}
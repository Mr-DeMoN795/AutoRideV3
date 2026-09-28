package com.example.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Stage 3F — Post-accept continuity wiring. Source verification.
 *
 * After a successful Accept the scanner must continue normally: no RideHold overlay, no Complete
 * screen, no pause, no bubble removal. `actionsHeld` can never become true again (RideHold is
 * disconnected and its persisted keys are scrubbed before the manager is constructed).
 */
class Stage3FPostAcceptContinuationTest {

    private fun serviceSrc(): String =
        File("src/main/java/com/example/service/AutoClickerService.kt").readText()

    @Test
    fun `finishAcceptAction no longer triggers RideHold overlay`() {
        val src = serviceSrc()
        assertFalse(
            "successful Accept must not call showRideHoldOverlay",
            src.contains("persistentHoldActivated")
        )
        assertFalse(
            "showRideHoldOverlay must not exist in the service",
            src.contains("fun showRideHoldOverlay")
        )
    }

    @Test
    fun `shared start path always shows the bubble regardless of hold`() {
        val src = serviceSrc()
        assertFalse(
            "start path must not branch on rideHoldManager.isOnHold",
            src.contains("if (rideHoldManager.isOnHold) {")
        )
        assertTrue(
            "start path must always create the bubble",
            src.contains("overlayController.showBubble()")
        )
    }

    @Test
    fun `watchdog no longer has a hold overlay branch`() {
        val src = serviceSrc()
        assertFalse(src.contains("ExpectedOverlay.HOLD"))
        assertFalse(src.contains("reportHoldObserved"))
        assertFalse(src.contains("isRideHoldAttached"))
    }

    @Test
    fun `bubble close callback routes through explicit user stop`() {
        val src = serviceSrc()
        assertTrue(
            "OverlayController must be constructed with the close-callback lambda",
            src.contains("OverlayController(this) {")
        )
        val closeIdx = src.indexOf("OverlayController(this) {")
        val stopIdx = src.indexOf("stopForExplicitUserStop()", closeIdx)
        assertTrue(
            "bubble close must route through the explicit-user-stop path",
            closeIdx >= 0 && stopIdx > closeIdx
        )
    }

    @Test
    fun `RideHold key scrub runs before manager construction`() {
        val src = serviceSrc()
        val scrubIdx = src.indexOf("LegacyRideHoldCleanup.run(applicationContext)")
        val managerIdx = src.indexOf("rideHoldManager = RideHoldManager(")
        assertTrue("cleanup must be invoked in onCreate", scrubIdx >= 0)
        assertTrue("RideHoldManager must still be constructed", managerIdx >= 0)
        assertTrue(
            "cleanup must run BEFORE RideHoldManager so stale keys cannot load into memory",
            scrubIdx >= 0 && managerIdx > scrubIdx
        )
    }

    @Test
    fun `TaxiActionSafety finishAccept no longer establishes hold`() {
        val client = File("src/main/java/com/example/service/RideHoldManager.kt").readText()
        assertTrue(
            "Stage 3F disconnect marker must be present",
            client.contains("Stage 3F: RideHold permanently disconnected")
        )
        assertTrue(
            "onAcceptResult call must be commented out inside finishAccept",
            client.contains("//     holdActivated = rideHoldManager.onAcceptResult(true, sourcePackage)")
        )
    }

    @Test
    fun `accepted order guard remains the duplicate-prevention mechanism`() {
        val src = serviceSrc()
        assertTrue(
            "AcceptedOrderGuard must still mark accepted orders",
            src.contains("acceptedOrderGuard.markAccepted(")
        )
        assertTrue(
            "acceptedOrderGuard must still guard handled orders",
            src.contains("acceptedOrderGuard.isHandled(")
        )
    }
}
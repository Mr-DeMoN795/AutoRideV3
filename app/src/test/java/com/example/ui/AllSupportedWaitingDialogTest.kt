package com.example.ui

import com.example.service.AcceptedTaxiProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AllSupportedWaitingDialogTest {
    @Test
    fun `English waiting copy is exact for both providers`() {
        val jeeny = allSupportedWaitingCopy(false, AcceptedTaxiProvider.JEENY)
        val petra = allSupportedWaitingCopy(false, AcceptedTaxiProvider.PETRA)

        assertEquals("Auto Ride is Waiting", jeeny.title)
        assertEquals("An order was accepted from:", jeeny.acceptedFrom)
        assertEquals("Jeeny", jeeny.providerName)
        assertEquals("Petra Ride", petra.providerName)
        assertEquals("No other order will be accepted until the current trip is finished.", jeeny.explanation)
        assertEquals("Continue", jeeny.continueLabel)
    }

    @Test
    fun `Arabic waiting copy is exact for both providers`() {
        val jeeny = allSupportedWaitingCopy(true, AcceptedTaxiProvider.JEENY)
        val petra = allSupportedWaitingCopy(true, AcceptedTaxiProvider.PETRA)

        assertEquals("اوتو رايد في وضع الانتظار", jeeny.title)
        assertEquals("تم قبول طلب من:", jeeny.acceptedFrom)
        assertEquals("جيني", jeeny.providerName)
        assertEquals("بترا رايد", petra.providerName)
        assertEquals("لن يتم قبول أي طلب آخر حتى تنتهي الرحلة الحالية.", jeeny.explanation)
        assertEquals("إكمال", jeeny.continueLabel)
    }

    @Test
    fun `copy feeds the authoritative system overlay and MainActivity has no duplicate`() {
        val projectDir = File(requireNotNull(System.getProperty("user.dir")))
        val overlaySource = File(projectDir, "src/main/java/com/example/overlay/OverlayController.kt").readText()
        val activitySource = File(projectDir, "src/main/java/com/example/MainActivity.kt").readText()

        assertTrue(overlaySource.contains("TYPE_APPLICATION_OVERLAY"))
        assertTrue(overlaySource.contains("WindowManager.LayoutParams.MATCH_PARENT"))
        assertTrue(overlaySource.contains("KEYCODE_BACK"))
        assertTrue(overlaySource.contains("View.LAYOUT_DIRECTION_RTL"))
        assertTrue(!activitySource.contains("AllSupportedWaitingDialog("))
        assertTrue(!activitySource.contains("AllSupportedWaitingController.state.collectAsState()"))
    }
}

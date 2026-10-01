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

        assertEquals("أوتو رايد في وضع الانتظار", jeeny.title)
        assertEquals("تم قبول طلب من:", jeeny.acceptedFrom)
        assertEquals("جيني", jeeny.providerName)
        assertEquals("بترا رايد", petra.providerName)
        assertEquals("لن يتم قبول أي طلب آخر حتى تنتهي الرحلة الحالية.", jeeny.explanation)
        assertEquals("إكمال", jeeny.continueLabel)
    }

    @Test
    fun `dialog is state-driven RTL-aware and non-dismissible`() {
        val projectDir = File(requireNotNull(System.getProperty("user.dir")))
        val dialogSource = File(projectDir, "src/main/java/com/example/ui/AllSupportedWaitingDialog.kt").readText()
        val activitySource = File(projectDir, "src/main/java/com/example/MainActivity.kt").readText()

        assertTrue(dialogSource.contains("onDismissRequest = {}"))
        assertTrue(dialogSource.contains("dismissOnBackPress = false"))
        assertTrue(dialogSource.contains("dismissOnClickOutside = false"))
        assertTrue(dialogSource.contains("LayoutDirection.Rtl"))
        assertTrue(activitySource.contains("AllSupportedWaitingController.state.collectAsState()"))
        assertTrue(activitySource.contains("onContinue = { AllSupportedWaitingController.clear() }"))
    }
}

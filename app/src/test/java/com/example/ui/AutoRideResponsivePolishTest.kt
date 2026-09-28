package com.example.ui

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.service.TaxiApp
import com.example.service.TaxiAppPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AutoRideResponsivePolishTest {
    private fun main() = File("src/main/java/com/example/MainActivity.kt").readText()
    private fun ui() = File("src/main/java/com/example/ui/AutoRideRedesign.kt").readText()

    private fun providerCallback(): String = main()
        .substringAfter("onTaxiSelected = {")
        .substringBefore("onSoundToggle = {")

    @Test fun `jeeny selection persists without start or bubble wiring`() = assertSelectionOnly(TaxiApp.JEENY)
    @Test fun `petra selection persists without start or bubble wiring`() = assertSelectionOnly(TaxiApp.PETRA_RIDE)
    @Test fun `all supported selection persists without start or bubble wiring`() = assertSelectionOnly(TaxiApp.ALL_SUPPORTED)

    private fun assertSelectionOnly(app: TaxiApp) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        TaxiAppPrefs.write(context, app)
        assertEquals(app, TaxiAppPrefs.read(context))
        val callback = providerCallback()
        assertTrue(callback.contains("TaxiAppPrefs.write(context, it)"))
        assertFalse(callback.contains("startService"))
        assertFalse(callback.contains("ACTION_START_OVERLAY"))
        assertFalse(callback.contains("showBubble"))
        assertFalse(callback.contains("desiredRunning"))
    }

    @Test fun `stopped service does not reconcile provider selection into a bubble`() {
        val service = File("src/main/java/com/example/service/AutoClickerService.kt").readText()
        val selectionBranch = service.substringAfter("if (key == TaxiAppPrefs.KEY_SELECTED_TAXI_APP)")
            .substringBefore("if (key == PostAcceptNavigationPrefs.KEY_ENABLED")
        assertTrue(selectionBranch.contains("if (isClicking)"))
        assertTrue(selectionBranch.contains("activeOrderPauseController.reconcile()"))
    }

    @Test fun `comparison controls share one style and eta stays fixed less or equal`() {
        val main = main()
        assertTrue(ui().contains("fun ComparisonChoiceButton"))
        assertTrue(main.split("ComparisonChoiceButton(").size - 1 >= 3)
        assertTrue(main.contains("onClick = null"))
        assertFalse(main.contains("tempTimeGreater"))
        assertFalse(main.contains("tempTimeEnabled"))
    }

    @Test fun `responsive dimension resources and bounded content are used`() {
        listOf(
            "src/main/res/values/dimens.xml",
            "src/main/res/values-sw600dp/dimens.xml",
            "src/main/res/values-sw840dp/dimens.xml",
            "src/main/res/values-w1000dp/dimens.xml"
        ).forEach { assertTrue("missing $it", File(it).isFile) }
        val ui = ui()
        assertTrue(ui.contains("dimensionResource"))
        assertTrue(ui.contains("widthIn(max = contentMaxWidth)"))
        assertTrue(ui.contains("BoxWithConstraints"))
        assertTrue(ui.contains("VerticalScrollIndicator"))
    }

    @Test fun `blocked input precedes scrollable list and footer remains outside list`() {
        val dialog = ui().substringAfter("fun BlockedLocationsDraftDialog")
            .substringBefore("fun AutoRideOptionsScreen")
        assertTrue(dialog.indexOf("OutlinedTextField") < dialog.indexOf("LazyColumn"))
        assertTrue(dialog.indexOf("LazyColumn") < dialog.indexOf("onSave(draft)"))
        assertTrue(dialog.contains("rememberLazyListState"))
    }

    @Test fun `profile uses derived public id and removes copy and help rows`() {
        val main = main()
        val profile = ui().substringAfter("fun AutoRideProfileScreen")
        assertTrue(main.contains("PublicAccountId.fromFirebaseUid("))
        assertFalse(main.contains("LEGACY_PUBLIC_ACCOUNT_ID"))
        assertFalse(main.contains("profileAccountId = FirebaseManager.firebaseAuth?.currentUser?.uid"))
        assertFalse(profile.contains("onCopyAccountId"))
        assertFalse(profile.contains("Help & Support"))
        assertFalse(profile.contains("Coming soon"))
        assertTrue(main.contains("FirebaseManager.logout(context)"))
    }
}

package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PostAcceptNavigationUserToggleTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `default is enabled to preserve existing navigation behavior`() {
        assertTrue(PostAcceptNavigationPrefs.DEFAULT_ENABLED)
        assertTrue(PostAcceptNavigationPrefs.isEnabled(context))
    }

    @Test
    fun `setting persists enabled and disabled values across new reads`() {
        PostAcceptNavigationPrefs.write(context, false)
        assertFalse(PostAcceptNavigationPrefs.isEnabled(ApplicationProvider.getApplicationContext()))

        PostAcceptNavigationPrefs.write(context, true)
        assertTrue(PostAcceptNavigationPrefs.isEnabled(ApplicationProvider.getApplicationContext()))
    }

    @Test
    fun `enabled confirmed accepts schedule for every selection mode`() {
        for (mode in TaxiApp.entries) {
            assertEquals(
                PostAcceptNavigationRoute.SCHEDULE,
                PostAcceptNavigationPolicy.route(true, true, mode)
            )
        }
    }

    @Test
    fun `disabled single-provider modes continue without navigation or pause`() {
        for (mode in listOf(TaxiApp.JEENY, TaxiApp.PETRA_RIDE)) {
            assertEquals(
                PostAcceptNavigationRoute.SKIP,
                PostAcceptNavigationPolicy.route(true, false, mode)
            )
        }
    }

    @Test
    fun `disabled all-supported mode skips navigation and pauses immediately`() {
        assertEquals(
            PostAcceptNavigationRoute.SKIP_AND_PAUSE,
            PostAcceptNavigationPolicy.route(true, false, TaxiApp.ALL_SUPPORTED)
        )
    }

    @Test
    fun `reject and no-action outcomes never schedule regardless of setting`() {
        for (enabled in listOf(false, true)) {
            for (mode in TaxiApp.entries) {
                assertEquals(
                    PostAcceptNavigationRoute.SKIP,
                    PostAcceptNavigationPolicy.route(false, enabled, mode)
                )
            }
        }
    }

    @Test
    fun `service gates timer creation and Home tile owns the navigation preference`() {
        val service = File("src/main/java/com/example/service/AutoClickerService.kt").readText()
        val main = File("src/main/java/com/example/MainActivity.kt").readText()
        val bubble = File("src/main/java/com/example/overlay/OverlayController.kt").readText()
        val homeUi = File("src/main/java/com/example/ui/AutoRideRedesign.kt").readText()
        val homeToggle = main.substringAfter("onNavigationToggle = {")
            .substringBefore("onOrderConditions =")
        val finish = File(
            "src/main/java/com/example/service/AcceptConfirmationCoordinator.kt"
        ).readText()

        assertTrue(finish.contains("PostAcceptNavigationPrefs.isEnabled(context)"))
        assertTrue(finish.contains("PostAcceptNavigationRoute.SKIP_AND_PAUSE"))
        assertTrue(finish.contains("enterActiveOrderPause(it)"))
        assertTrue(
            finish.indexOf("PostAcceptNavigationPrefs.isEnabled(context)") <
                finish.indexOf("postAcceptNavigationScheduler.schedule(request)")
        )
        val singleProviderOff = finish.substringAfter("PostAcceptNavigationRoute.SKIP ->")
            .substringBefore("PostAcceptNavigationRoute.SKIP_AND_PAUSE")
        val allSupportedOff = finish.substringAfter("PostAcceptNavigationRoute.SKIP_AND_PAUSE ->")
            .substringBefore("PostAcceptNavigationRoute.SCHEDULE")
        assertTrue(singleProviderOff.contains("return@launch"))
        assertFalse(singleProviderOff.contains("postAcceptNavigationScheduler"))
        assertFalse(singleProviderOff.contains("stopClicker(") || singleProviderOff.contains("isClicking = false"))
        assertTrue(allSupportedOff.contains("enterActiveOrderPause(it)"))
        assertTrue(allSupportedOff.contains("return@launch"))
        assertFalse(allSupportedOff.contains("postAcceptNavigationScheduler"))
        assertTrue(homeUi.contains("Auto Opens Map"))
        assertTrue(homeUi.contains("onNavigationToggle"))
        assertTrue(homeToggle.contains("postAcceptNavigationEnabled = !postAcceptNavigationEnabled"))
        assertTrue(homeToggle.contains("PostAcceptNavigationPrefs.write(context, postAcceptNavigationEnabled)"))
        assertTrue(main.contains("PostAcceptNavigationPrefs.KEY_ENABLED"))
        assertFalse(bubble.contains("PostAcceptNavigationPrefs"))
    }

    @Test
    fun `bubble Order Conditions has no duplicate navigation control or preference write`() {
        val bubble = File("src/main/java/com/example/overlay/OverlayController.kt").readText()
        val editor = bubble.substringAfter("fun showSettingsEditor()")
            .substringBefore("fun showBlockedAreaWarning")

        assertFalse(editor.contains("فتح الملاحة بعد قبول الطلب"))
        assertFalse(editor.contains("Open Navigation After Accept"))
        assertFalse(editor.contains("navigationCheckbox"))
        assertFalse(editor.contains("PostAcceptNavigationPrefs"))
        assertTrue(editor.contains("PRICE CONDITION CARD"))
        assertTrue(editor.contains("ETA (TIME) CONDITION CARD"))
    }

    @Test
    fun `Home Order Conditions opening and saving do not change navigation preference`() {
        val main = File("src/main/java/com/example/MainActivity.kt").readText()
        val dialog = main.substringAfter("if (showConditionsDialog)")
            .substringBefore("fun PermissionRow(")

        assertFalse(dialog.contains("PostAcceptNavigationPrefs.write"))
        assertFalse(dialog.contains("Open Navigation After Accept"))
        assertFalse(dialog.contains("فتح الملاحة بعد قبول الطلب"))
    }

    @Test
    fun `disabling setting cancels any pending delayed lifecycle`() {
        val service = File("src/main/java/com/example/service/AutoClickerService.kt").readText()
        val observer = File("src/main/java/com/example/service/AutomationSettingsObserver.kt").readText()
        val callback = service.substringAfter("private fun onNavigationDisabled()")
            .substringBefore("private val isCurrentlyHandlingAccept")

        assertTrue(observer.contains("key == PostAcceptNavigationPrefs.KEY_ENABLED"))
        assertTrue(observer.contains("onNavigationDisabled()"))
        assertTrue(service.contains("onNavigationDisabled = ::onNavigationDisabled"))
        assertTrue(callback.contains("postAcceptFlowController.cancelPending(\"SETTING_DISABLED\")"))
        assertTrue(callback.contains("cancelled?.selectedMode == TaxiApp.ALL_SUPPORTED"))
    }
}

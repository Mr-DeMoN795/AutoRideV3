package com.example.overlay

import android.content.Context
import android.os.Build
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.service.AcceptedTaxiProvider
import com.example.service.AllSupportedWaitingController
import com.example.service.ProductShellAccessibilityService
import com.example.service.TaxiApp
import com.example.service.TaxiAppPrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AllSupportedWaitingOverlayTest {
    private lateinit var context: Context
    private lateinit var controller: OverlayController

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ShadowSettings.setCanDrawOverlays(true)
        AllSupportedWaitingController.clear()
        ProductShellAccessibilityService.isOverlayActiveFlow.value = true
        controller = OverlayController(context, {})
    }

    @After
    fun cleanup() {
        controller.removeWindows()
        AllSupportedWaitingController.clear()
        ProductShellAccessibilityService.isOverlayActiveFlow.value = false
    }

    private fun waitingRoot(): View {
        val field = OverlayController::class.java.getDeclaredField("waitingPopupView")
        field.isAccessible = true
        return requireNotNull(field.get(controller) as? View)
    }

    private fun findText(root: View, value: String): TextView? {
        if (root is TextView && root.text.toString() == value) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                findText(root.getChildAt(index), value)?.let { return it }
            }
        }
        return null
    }

    @Test
    fun `waiting popup is a full-screen application overlay`() {
        assertTrue(controller.showAllSupportedWaitingPopup(AcceptedTaxiProvider.JEENY, false) {})

        val params = waitingRoot().layoutParams as WindowManager.LayoutParams
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, params.width)
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, params.height)
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, params.type)
        assertEquals(0, params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        assertTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
    }

    @Test
    fun `repeated show owns one window and one callback`() {
        var firstCallbacks = 0
        var secondCallbacks = 0
        assertTrue(controller.showAllSupportedWaitingPopup(AcceptedTaxiProvider.JEENY, false) { firstCallbacks++ })
        val firstRoot = waitingRoot()

        assertTrue(controller.showAllSupportedWaitingPopup(AcceptedTaxiProvider.PETRA, true) { secondCallbacks++ })

        assertSame(firstRoot, waitingRoot())
        assertEquals(2, controller.waitingPopupShowRequestCount)
        assertEquals(1, controller.waitingPopupAttachCount)
        assertTrue(findText(firstRoot, "Continue")!!.performClick())
        assertEquals(1, firstCallbacks)
        assertEquals(0, secondCallbacks)
    }

    @Test
    fun `outside touch and Back are consumed without clearing waiting`() {
        AllSupportedWaitingController.enter(AcceptedTaxiProvider.JEENY, "internal")
        controller.showAllSupportedWaitingPopup(AcceptedTaxiProvider.JEENY, false) {
            AllSupportedWaitingController.clear()
        }
        val root = waitingRoot()

        assertTrue(root.performClick())
        assertTrue(root.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
        assertTrue(AllSupportedWaitingController.current.isWaiting)
        assertTrue(controller.isWaitingPopupOwned())
    }

    @Test
    fun `Continue removes popup clears waiting and preserves selection and RUN`() {
        TaxiAppPrefs.write(context, TaxiApp.ALL_SUPPORTED)
        AllSupportedWaitingController.enter(AcceptedTaxiProvider.PETRA, "internal")
        controller.showAllSupportedWaitingPopup(AcceptedTaxiProvider.PETRA, false) {
            AllSupportedWaitingController.clear()
        }

        assertTrue(findText(waitingRoot(), "Continue")!!.performClick())

        assertFalse(controller.isWaitingPopupOwned())
        assertFalse(AllSupportedWaitingController.current.isWaiting)
        assertEquals(TaxiApp.ALL_SUPPORTED, TaxiAppPrefs.read(context))
        assertTrue(ProductShellAccessibilityService.isOverlayActiveFlow.value)
    }
}

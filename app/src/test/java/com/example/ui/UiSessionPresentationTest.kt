package com.example.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.service.ProductShellAccessibilityService
import com.example.service.TaxiApp
import com.example.routeRunToggle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UiSessionPresentationTest {
    @get:Rule val compose = createComposeRule()
    @Before fun setup() { ProductShellAccessibilityService.isOverlayActiveFlow.value = false }
    @After fun cleanup() { ProductShellAccessibilityService.isOverlayActiveFlow.value = false }

    private fun content(arabic: Boolean = false, onToggle: () -> Unit = {}) {
        compose.setContent {
            val active by ProductShellAccessibilityService.isOverlayActiveFlow.collectAsState()
            MaterialTheme {
                AutoRideHomeScreen(arabic, active, TaxiApp.JEENY, false, false, false, "", emptyList(),
                    {}, {}, {}, onToggle, {}, {}, {}, {}, {}, {})
            }
        }
    }
    @Test fun `stopped state displays RUN and start request alone does not display STOP`() {
        var requested = 0
        content(onToggle = { requested++ })
        compose.onNodeWithText("RUN").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, requested) }
        compose.onNodeWithText("RUN").assertIsDisplayed()
    }
    @Test fun `canonical active state displays STOP and stop state returns to RUN`() {
        content()
        compose.runOnIdle { ProductShellAccessibilityService.isOverlayActiveFlow.value = true }
        compose.onNodeWithText("STOP").assertIsDisplayed()
        compose.runOnIdle { ProductShellAccessibilityService.isOverlayActiveFlow.value = false }
        compose.onNodeWithText("RUN").assertIsDisplayed()
    }
    @Test fun `RUN is green and STOP is red`() {
        assertEquals(Color(0xFF19A85B), runStopButtonColor(false))
        assertEquals(Color(0xFFE83F50), runStopButtonColor(true))
    }
    @Test fun `active toggle dispatches STOP without entering START validation`() {
        var stops = 0
        var startValidations = 0
        routeRunToggle(isActive = true, stop = { stops++ }, start = { startValidations++ })
        assertEquals(1, stops)
        assertEquals(0, startValidations)
    }
    @Test fun `Arabic displays the requested start and stop labels`() {
        content(arabic = true)
        compose.onNodeWithText("تشغيل").assertIsDisplayed()
        compose.runOnIdle { ProductShellAccessibilityService.isOverlayActiveFlow.value = true }
        compose.onNodeWithText("إيقاف").assertIsDisplayed()
    }
    @Test fun `screen remount reads current canonical state instead of a stale UI flag`() {
        val show = mutableStateOf(true)
        compose.setContent {
            if (show.value) {
                val active by ProductShellAccessibilityService.isOverlayActiveFlow.collectAsState()
                MaterialTheme {
                    AutoRideHomeScreen(false, active, TaxiApp.JEENY, false, false, false, "", emptyList(),
                        {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
                }
            }
        }
        compose.runOnIdle { ProductShellAccessibilityService.isOverlayActiveFlow.value = true }
        compose.onNodeWithText("STOP").assertIsDisplayed()
        compose.runOnIdle { show.value = false }
        compose.runOnIdle { ProductShellAccessibilityService.isOverlayActiveFlow.value = false; show.value = true }
        compose.onNodeWithText("RUN").assertIsDisplayed()
    }
}

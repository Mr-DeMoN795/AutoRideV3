package com.example.simulator

import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaxiSimulatorActivityTest {
    private fun views(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()

    private fun text(activity: TaxiSimulatorActivity) = views(activity.window.decorView)
        .filterIsInstance<TextView>().map { it.text.toString() }

    private fun offer(delay: Long = 0L) = Robolectric.buildActivity(TaxiSimulatorActivity::class.java,
        Intent().putExtra("offer", true).putExtra("price", "4.25").putExtra("eta", "6")
            .putExtra("stops", "Library;Hospital").putExtra("delay_ms", delay))
        .setup()

    @Test fun `offer uses the configured values and simulator package`() {
        val controller = offer(); val activity = controller.get()
        assertTrue(activity.packageName in setOf("com.example.mocktaxi", "com.example.mockpetra"))
        assertTrue(text(activity).any { it.contains("4.25") })
        assertTrue(text(activity).contains("6 minutes"))
        assertTrue(text(activity).containsAll(listOf("Library", "Hospital")))
        controller.pause().stop().destroy()
    }
    @Test fun `Accept button produces a confirmed trip and records exactly one click`() {
        val controller = offer(); val activity = controller.get()
        val button = views(activity.window.decorView).filterIsInstance<Button>().first { it.text.toString().startsWith("Accept") }
        assertTrue(button.performClick())
        assertTrue(text(activity).contains("Active trip"))
        assertTrue(text(activity).any { it.contains("accepted=1") && it.contains("last=ACCEPT") })
        val navigation = views(activity.window.decorView).filterIsInstance<Button>().first { it.text == "Directions" || it.text == "Navigate With google" }
        navigation.performClick()
        assertTrue(text(activity).any { it.contains("navigated=1") })
        controller.pause().stop().destroy()
    }
    @Test fun `Reject button removes offer and records the click`() {
        val controller = offer(); val activity = controller.get()
        views(activity.window.decorView).filterIsInstance<Button>().first { it.text == "Reject" }.performClick()
        assertTrue(text(activity).contains("Offer dismissed"))
        assertFalse(text(activity).any { it == "Accept" || it == "Accept offer" })
        assertTrue(text(activity).any { it.contains("rejected=1") })
        controller.pause().stop().destroy()
    }
    @Test fun `partial rendering exposes evidence only after the configured delay`() {
        val controller = offer(500L); val activity = controller.get()
        val fare = views(activity.window.decorView).filterIsInstance<TextView>().first { it.text.toString().contains("4.25") }
        assertEquals(View.GONE, fare.visibility)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals(View.VISIBLE, fare.visibility)
        controller.pause().stop().destroy()
    }
}

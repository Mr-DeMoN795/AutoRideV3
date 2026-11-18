package com.example.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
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
    fun `setting keeps its default and persisted values`() {
        assertTrue(PostAcceptNavigationPrefs.DEFAULT_ENABLED)
        assertTrue(PostAcceptNavigationPrefs.isEnabled(context))
        PostAcceptNavigationPrefs.write(context, false)
        assertFalse(PostAcceptNavigationPrefs.isEnabled(context))
        PostAcceptNavigationPrefs.write(context, true)
        assertTrue(PostAcceptNavigationPrefs.isEnabled(context))
    }

    @Test
    fun `home keeps the Auto Opens Map product setting`() {
        val main = File("src/main/java/com/example/MainActivity.kt").readText()
        val ui = File("src/main/java/com/example/ui/AutoRideRedesign.kt").readText()
        assertTrue(main.contains("PostAcceptNavigationPrefs.write(context"))
        assertTrue(main.contains("PostAcceptNavigationPrefs.KEY_ENABLED"))
        assertTrue(ui.contains("Auto Opens Map"))
    }
}

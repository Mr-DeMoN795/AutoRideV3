package com.example

import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge

class TamperedActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Block Back using the modern OnBackPressedDispatcher so it works for BOTH button
        // and gesture navigation (the deprecated onBackPressed() override was never invoked for
        // back gestures on Android 13+/API 36+, letting users escape the tampered lockout).
        // Preserves the security requirement that Back cannot bypass the tampered state.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Do nothing to prevent escaping.
            }
        })

        // Pure white screen — no layout, no UI, not touchable
        window.setFlags(
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        )
        window.decorView.setBackgroundColor(android.graphics.Color.WHITE)
        setContentView(android.widget.FrameLayout(this).apply {
            setBackgroundColor(android.graphics.Color.WHITE)
        })
    }

    // Block all touch events
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        return true
    }

    // Block menu
    override fun onCreateOptionsMenu(menu: android.view.Menu?): Boolean {
        return false
    }
}

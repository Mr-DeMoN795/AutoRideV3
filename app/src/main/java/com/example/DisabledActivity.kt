package com.example

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class DisabledActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Intercept Back using the modern OnBackPressedDispatcher so it works for BOTH button
        // and gesture navigation (the deprecated onBackPressed() override was never invoked for
        // back gestures on Android 13+, letting users escape the lockout). Preserves the security
        // requirement that Back cannot bypass the disabled/tampered state.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Do nothing to prevent escaping the lockout.
            }
        })
        
        val prefs = getSharedPreferences("taxi_clicker_prefs", MODE_PRIVATE)
        val lang = prefs.getString("app_lang", "ar") ?: "ar"

        val rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#17191A")) // Dark slate matching the theme
        }
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(60, 60, 60, 60)
        }

        // Lock/Warning Icon
        val iconView = ImageView(this).apply {
            setImageResource(android.R.drawable.ic_lock_lock)
            setColorFilter(Color.parseColor("#E5A823")) // Yellow accent matching Auto Ride Clicker
            val params = LinearLayout.LayoutParams(160, 160).apply {
                bottomMargin = 40
            }
            layoutParams = params
        }
        container.addView(iconView)

        // Title
        val titleView = TextView(this).apply {
            text = if (lang == "ar") "تم إيقاف التطبيق نهائياً" else "Application Disabled"
            setTextColor(Color.WHITE)
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 20
            }
            layoutParams = params
        }
        container.addView(titleView)

        // Message
        val messageView = TextView(this).apply {
            text = if (lang == "ar") {
                "تم تعطيل هذا التطبيق أو الإصدار الخاص بك من قبل المطور.\nيرجى التواصل مع الإدارة للتفاصيل."
            } else {
                "This application or your current version has been permanently disabled by the developer.\nPlease contact administration for details."
            }
            setTextColor(Color.parseColor("#9E9E9E")) // Light gray
            textSize = 15f
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.3f)
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 60 // Spacing before language buttons
            }
            layoutParams = params
        }
        container.addView(messageView)

        // Language Buttons Row (EN and AR)
        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        // Helper to generate styled language buttons
        fun createLanguageButton(textStr: String, isSelected: Boolean, onClick: () -> Unit): TextView {
            return TextView(this@DisabledActivity).apply {
                text = textStr
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(40, 20, 40, 20)
                
                val bg = GradientDrawable().apply {
                    cornerRadius = 20f
                    if (isSelected) {
                        setColor(Color.parseColor("#E5A823")) // Yellow accent for selected
                    } else {
                        setColor(Color.parseColor("#2C2E30")) // Dark slate for unselected
                    }
                }
                background = bg
                setTextColor(if (isSelected) Color.BLACK else Color.WHITE)
                
                setOnClickListener { onClick() }
                
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    rightMargin = 15
                    leftMargin = 15
                }
                layoutParams = params
            }
        }

        val arBtn = createLanguageButton("العربية", lang == "ar") {
            prefs.edit().putString("app_lang", "ar").apply()
            recreate()
        }

        val enBtn = createLanguageButton("English", lang == "en") {
            prefs.edit().putString("app_lang", "en").apply()
            recreate()
        }

        buttonRow.addView(arBtn)
        buttonRow.addView(enBtn)
        container.addView(buttonRow)

        rootLayout.addView(container, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        ))

        setContentView(rootLayout)
    }
}

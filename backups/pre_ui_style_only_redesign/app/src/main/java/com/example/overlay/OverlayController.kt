package com.example.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.PixelFormat
import android.graphics.Rect
import com.example.bubble.BubbleHealth
import com.example.R
import com.example.service.CrashlyticsHelper
import com.example.service.CurrencyHelper
import com.example.service.PostAcceptNavigationPrefs

// Manages the overlay windows that float above other apps: the gold floating taxi bubble with its
// close X, and the full-screen "Order Acceptance Conditions" settings editor. Behavior is
// unchanged from the previous in-service implementation — this is a mechanical extraction of the
// WindowManager / view-building responsibility out of AutoClickerService.
//
// Stage 3F: the bubble close X has been restored (post-device-validation), reusing the original
// UI exactly. The X routes through onCloseRequested -> AutoClickerService.stopForExplicitUserStop()
// (the existing explicit-user-stop path only). Tapping the bubble itself opens the settings
// editor (showSettingsEditor). RideHold overlay behavior is NOT restored.
class OverlayController(
    private val context: Context,
    private val onCloseRequested: () -> Unit
) {

    private val windowManager: WindowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

private var bubbleView: View? = null
    private var floatingDialogView: View? = null
    private var blockedAreaView: View? = null
    private var activeOrderPauseView: View? = null

    fun showBubble() {
        // Idempotency: never stack a duplicate bubble overlay if a prior START raced with or
        // completed after this one. Remove any existing bubble first; removal of a view that
        // is already detached throws IllegalArgumentException, which is the expected safe case.
        bubbleView?.let { existing ->
            try {
                windowManager.removeView(existing)
            } catch (_: IllegalArgumentException) {
                // Already detached — safe to continue.
            } catch (_: Exception) {
                // Any other WindowManager failure during pre-cleanup must not crash the caller.
            }
            bubbleView = null
        }
        val dp = { value: Float ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = context.resources.displayMetrics.widthPixels - dp(80f)
            y = context.resources.displayMetrics.heightPixels / 3
        }

        val container = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }

        val bubbleSize = dp(64f)
        val mainBubble = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(bubbleSize, bubbleSize).apply {
                setMargins(dp(8f), dp(8f), dp(8f), dp(8f))
            }

            val bg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E5A823")) // Premium gold/amber themed background
                setStroke(dp(2.5f), Color.WHITE) // White border
            }
            background = bg
        }

        val iconSize = dp(44f)
        val stateIcon = ImageView(context).apply {
            setImageResource(R.drawable.img_taxi_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setOval(0, 0, view.width, view.height)
                    }
                }
            }
        }
        mainBubble.addView(stateIcon)
        container.addView(mainBubble)

        val closeSize = dp(26f)
        val closeButton = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(closeSize, closeSize).apply {
                gravity = Gravity.TOP or Gravity.END
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E53935"))
                setStroke(dp(1f), Color.WHITE)
            }
        }
        val closeIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_close)
            setColorFilter(Color.WHITE)
            layoutParams = FrameLayout.LayoutParams(dp(15f), dp(15f), Gravity.CENTER)
        }
        closeButton.addView(closeIcon)
        container.addView(closeButton)

        closeButton.setOnClickListener {
            onCloseRequested()
        }

        mainBubble.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var isDrag = false
            private val touchSlop = 10

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isDrag = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - initialTouchX
                        val dy = event.rawY - initialTouchY
                        if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) {
                            isDrag = true
                        }
                        if (isDrag) {
                            params.x = initialX + dx.toInt()
                            params.y = initialY + dy.toInt()
                            try {
                                windowManager.updateViewLayout(container, params)
                            } catch (_: IllegalArgumentException) {
                                // Window was removed under an active drag (e.g. watchdog repair);
                                // stop the gesture so the stale view can never be re-added.
                                isDrag = false
                            }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!isDrag) {
                            showSettingsEditor()
                        }
                        return true
                    }
                }
                return false
            }
        })

        try {
            windowManager.addView(container, params)
            bubbleView = container
            CrashlyticsHelper.stage("bubble_overlay_added")
        } catch (e: Exception) {
            // Overlay permission missing or a transient WindowManager failure. Never crash and
            // never leave a half-set bubble state: clear bubbleView so the service watchdog sees a
            // missing bubble and can retry.
            bubbleView = null
            CrashlyticsHelper.stage("bubble_overlay_add_failed")
        }
    }

private fun removeBubble() {
        bubbleView?.let {
            try { windowManager.removeView(it) } catch (_: IllegalArgumentException) { }
            catch (_: Exception) { }
        }
        bubbleView = null
    }

    // Temporarily hides the floating bubble while the ALL_SUPPORTED active-order pause popup is
    // showing. The service suppresses the bubble watchdog (HideReason.PAUSED) before calling this so
    // the watchdog never recreates the hidden bubble until the user resumes via the popup's إكمال.
    fun hideBubbleForPause() {
        removeBubble()
    }

    // True only while a bubble view exists AND is currently attached to the window. This is the
    // single source of truth for the bubble watchdog: after a successful addView it is true; after
    // an addView failure, an intentional removeWindows(), or an OS window teardown it is false.
    fun isBubbleAttached(): Boolean =
        bubbleView?.isAttachedToWindow == true

    // Detects whether the bubble is genuinely usable on screen. `isBubbleAttached()` alone is not
    // enough: the system can silently drop an overlay window (no client-side teardown dispatch),
    // leaving isAttachedToWindow true while the window manager no longer tracks or shows the bubble.
    // A cheap relayout probe throws when the window manager has lost the window, and the overlap of
    // the bubble with the visible display frame catches bubbles that ended up off-screen or buried
    // (e.g. after a drag restrained by the system). The watchdog consumes this instead of the raw
    // attachment flag so a "zombie" bubble is repaired instead of believed healthy.
    fun isBubbleHealthy(): Boolean {
        val v = bubbleView ?: return false
        if (!v.isAttachedToWindow || v.windowToken == null) return false
        var overlap = 0.0
        var liveness = BubbleHealth.WmLiveness.NORMAL
        try {
            windowManager.updateViewLayout(v, v.layoutParams)
            val loc = IntArray(2).also { v.getLocationOnScreen(it) }
            val visibleFrame = Rect()
            v.getWindowVisibleDisplayFrame(visibleFrame)
            val inter = Rect(visibleFrame)
            if (inter.intersect(loc[0], loc[1], loc[0] + v.width, v.height + loc[1])) {
                val total = (v.width.toLong() * v.height).toDouble()
                overlap = if (total <= 0.0) 0.0 else (inter.width().toLong() * inter.height()).toDouble() / total
            }
        } catch (e: Exception) {
            liveness = BubbleHealth.WmLiveness.PROBE_THREW
        }
        return !BubbleHealth.needsRepair(
            viewNull = false,
            attached = true,
            hasToken = true,
            overlapFraction = overlap,
            wmLiveness = liveness
        )
    }

    fun updateBubbleUI() {
        val container = bubbleView as? FrameLayout ?: return
        val mainBubble = container.getChildAt(0) as? FrameLayout ?: return
        val dp = { value: Float ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()
        }

        (mainBubble.background as? GradientDrawable)?.apply {
            setColor(Color.parseColor("#E5A823")) // Premium steady gold/amber themed background
            setStroke(dp(2.5f), Color.WHITE) // White border
        }
    }

    fun showSettingsEditor() {
        if (floatingDialogView != null) return // Already showing

        val prefs = context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
        val lang = prefs.getString("app_lang", "ar") ?: "ar"
        fun t(ar: String, en: String): String = if (lang == "ar") ar else en

        val dp = { value: Float ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()
        }

        // Scale with the user's system font-size setting so number inputs/underline lines
        // never clip text on devices with large font scales. Text itself already uses SP.
        val fontScale = context.resources.configuration.fontScale.coerceIn(1f, 2f)
        val fsDp = { value: Float -> dp(value * fontScale) }

        // Numeric-input guard (mirrors the Compose dialog's per-keystroke check): typed/pasted
        // text may only contain ASCII, Arabic (٠-٩), or Persian (۰-۹) digits — anything else is
        // stripped, so values like "-99" or "1a" can never reach the parser. CurrencyHelper's
        // toEnglishDigits() then transliterates any remaining non-ASCII digits on save.
        val digitsOnlyFilter = android.text.InputFilter { source, _, _, _, _, _ ->
            val stripped = source.filter { it.isDigit() || it in '\u0660'..'\u0669' || it in '\u06F0'..'\u06F9' }
            if (stripped.length != source.length) stripped else null
        }

        // Window params for full screen translucent overlay to capture back/dismiss taps and keyboard focus
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        // Full screen root layout
        val rootLayout = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#99000000")) // Semi-transparent black background
        }

        // Center card container (ScrollView to support small screen heights and keyboard showing).
        // WRAP_CONTENT height keeps short content compact and centered on normal screens, while
        // the ScrollView is constrained to the usable screen, so everything (including the Save
        // button at the bottom) stays reachable by scrolling on short screens, large font/display
        // scaling, or when the keyboard is open. Extra card bottom padding reserves space for the
        // gesture navigation bar / keyboard.
        val densityFloat = context.resources.displayMetrics.density
        val screenWidthDpF = context.resources.displayMetrics.widthPixels / densityFloat
        val dialogWidthDp = minOf(360f, screenWidthDpF - 16f)
        val scrollView = android.widget.ScrollView(context).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = true
            layoutParams = FrameLayout.LayoutParams(
                dp(dialogWidthDp),
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val cardLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // Extra bottom padding keeps the Save button clear of the gesture nav bar / keyboard
            // when the dialog content is fully scrolled to the bottom.
            setPadding(dp(20f), dp(20f), dp(20f), dp(44f))
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor("#2B2C30")) // Deep gray dialog background
                cornerRadius = dp(24f).toFloat()
            }
            background = bg
        }
        scrollView.addView(cardLayout)
        rootLayout.addView(scrollView)

        // Title
        val titleText = TextView(context).apply {
            text = t("شروط قبول الطلب", "Order Acceptance Conditions")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(16f)
            }
        }
        cardLayout.addView(titleText)

        // Read current draft state. Price and ETA are independently optional.
        val isPriceEnabled = prefs.getBoolean("is_price_enabled", true)
        var isPriceGreater = prefs.getBoolean("is_price_greater", true)
        var priceCondition = prefs.getFloat("price_condition", 2.50f)

        val isTimeEnabled = prefs.getBoolean("is_time_enabled", true)
        var isTimeGreater = prefs.getBoolean("is_time_greater", false)
        var timeCondition = prefs.getInt("time_condition", 0)

        val isPriceSet = prefs.getBoolean("is_price_set", false)
        val isTimeSet = prefs.getBoolean("is_time_set", false)
        val postAcceptNavigationEnabled = PostAcceptNavigationPrefs.isEnabled(context)

        val defaultDinar = priceCondition.toInt()
        val defaultQuroosh = Math.round((priceCondition - defaultDinar) * 100).toInt()

        // ----------------- POST-ACCEPT NAVIGATION -----------------
        val navigationCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = if (lang == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E1F22"))
                cornerRadius = dp(16f).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(16f)
            }
        }
        val navigationLabel = TextView(context).apply {
            text = t("فتح الملاحة بعد قبول الطلب", "Open Navigation After Accept")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val navigationCheckbox = CheckBox(context).apply {
            isChecked = postAcceptNavigationEnabled
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#10B981"))
            text = ""
        }
        navigationCard.addView(navigationLabel)
        navigationCard.addView(navigationCheckbox)
        cardLayout.addView(navigationCard)

        // ----------------- PRICE CONDITION CARD -----------------
        val priceCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor("#1E1F22"))
                cornerRadius = dp(16f).toFloat()
            }
            background = bg
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(16f)
            }
        }

        val priceHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = if (lang == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        val priceLabel = TextView(context).apply {
            text = t("شرط السعر", "Price Condition")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        val priceEnableContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val priceCheckbox = CheckBox(context).apply {
            isChecked = isPriceEnabled
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#10B981"))
            text = ""
        }
        val priceEnableLabel = TextView(context).apply {
            text = t("تفعيل", "Enable")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        priceEnableContainer.addView(priceCheckbox)
        priceEnableContainer.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(4f), 1)
        })
        priceEnableContainer.addView(priceEnableLabel)
        val priceSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        priceHeader.addView(priceEnableContainer)
        priceHeader.addView(priceSpacer)
        priceHeader.addView(priceLabel)
        priceCard.addView(priceHeader)

        // Price Input Row (Dinar & Piastres - FORCED LTR)
        val priceInputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR // Forced LTR
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12f)
                bottomMargin = dp(12f)
            }
        }

        // Dinar EditText Container
        val dinarContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val dinarEdit = EditText(context).apply {
            setText(if (isPriceSet) defaultDinar.toString() else "")
            setHint("0")
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            background = null
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(digitsOnlyFilter, android.text.InputFilter.LengthFilter(3))
            layoutParams = LinearLayout.LayoutParams(fsDp(60f), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val dinarLine = View(context).apply {
            setBackgroundColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(fsDp(60f), dp(1f))
        }
        val dinarLabel = TextView(context).apply {
            text = CurrencyHelper.getCurrencySymbol(context, lang == "ar")
            setTextColor(Color.GRAY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4f)
            }
        }
        dinarContainer.addView(dinarEdit)
        dinarContainer.addView(dinarLine)
        dinarContainer.addView(dinarLabel)

        // Dot separator
        val dotText = TextView(context).apply {
            text = "."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(12f)
                rightMargin = dp(12f)
                bottomMargin = dp(12f)
            }
        }

        // Piastres EditText Container
        val piastresContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val piastresEdit = EditText(context).apply {
            setText(if (isPriceSet) String.format(java.util.Locale.ENGLISH, "%02d", defaultQuroosh) else "")
            setHint("00")
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            background = null
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(digitsOnlyFilter, android.text.InputFilter.LengthFilter(2))
            layoutParams = LinearLayout.LayoutParams(fsDp(60f), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val piastresLine = View(context).apply {
            setBackgroundColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(fsDp(60f), dp(1f))
        }
        val piastresLabel = TextView(context).apply {
            text = CurrencyHelper.getSubUnitSymbol(context, lang == "ar")
            setTextColor(Color.GRAY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4f)
            }
        }
        piastresContainer.addView(piastresEdit)
        piastresContainer.addView(piastresLine)
        piastresContainer.addView(piastresLabel)

        priceInputRow.addView(dinarContainer)
        priceInputRow.addView(dotText)
        priceInputRow.addView(piastresContainer)
        priceCard.addView(priceInputRow)

        // Comparison Method Title
        val priceCompTitle = TextView(context).apply {
            text = t("طريقة مقارنة السعر", "Price Comparison Method")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8f)
            }
        }
        priceCard.addView(priceCompTitle)

        // Price Toggle Row Buttons
        val priceToggleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val priceLessBtn = TextView(context).apply {
            text = t("أقل أو يساوي", "Less or Equal")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(6f)
            }
        }
        val priceGreaterBtn = TextView(context).apply {
            text = t("أكبر أو يساوي", "Greater or Equal")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(6f)
            }
        }

        fun styleToggleBtn(btn: TextView, isActive: Boolean) {
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor(if (isActive) "#10B981" else "#323338"))
                cornerRadius = dp(12f).toFloat()
            }
            btn.background = bg
            btn.setTextColor(if (isActive) Color.WHITE else Color.parseColor("#99FFFFFF"))
        }

        var currentPriceGreater = isPriceGreater
        priceLessBtn.setOnClickListener {
            currentPriceGreater = false
            styleToggleBtn(priceLessBtn, true)
            styleToggleBtn(priceGreaterBtn, false)
        }
        priceGreaterBtn.setOnClickListener {
            currentPriceGreater = true
            styleToggleBtn(priceLessBtn, false)
            styleToggleBtn(priceGreaterBtn, true)
        }
        styleToggleBtn(priceLessBtn, !currentPriceGreater)
        styleToggleBtn(priceGreaterBtn, currentPriceGreater)

        priceToggleRow.addView(priceLessBtn)
        priceToggleRow.addView(priceGreaterBtn)
        priceCard.addView(priceToggleRow)
        cardLayout.addView(priceCard)

        // ----------------- ETA (TIME) CONDITION CARD -----------------
        val timeCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor("#1E1F22"))
                cornerRadius = dp(16f).toFloat()
            }
            background = bg
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(16f)
            }
        }

        val timeHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = if (lang == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        val timeLabel = TextView(context).apply {
            text = t("الوقت المقدر للوصول", "ETA Condition")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        val timeCheckbox = CheckBox(context).apply {
            isChecked = isTimeEnabled
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FFC247"))
            text = ""
        }
        val timeEnableLabel = TextView(context).apply {
            text = t("تفعيل", "Enable")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        val timeEnableContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(timeCheckbox)
            addView(timeEnableLabel)
        }
        val timeSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        timeHeader.addView(timeEnableContainer)
        timeHeader.addView(timeSpacer)
        timeHeader.addView(timeLabel)
        timeCard.addView(timeHeader)

        // Time Input
        val timeInputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12f)
                bottomMargin = dp(12f)
            }
        }
        val timeContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val timeEdit = EditText(context).apply {
            setText(if (isTimeSet) timeCondition.toString() else "")
            setHint("0")
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            background = null
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(digitsOnlyFilter, android.text.InputFilter.LengthFilter(3))
            layoutParams = LinearLayout.LayoutParams(fsDp(100f), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val timeLine = View(context).apply {
            setBackgroundColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(fsDp(100f), dp(1f))
        }
        val timeInputLabel = TextView(context).apply {
            text = t("الوقت بالدقائق", "Time in Mins")
            setTextColor(Color.GRAY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4f)
            }
        }
        timeContainer.addView(timeEdit)
        timeContainer.addView(timeLine)
        timeContainer.addView(timeInputLabel)
        timeInputRow.addView(timeContainer)
        timeCard.addView(timeInputRow)

        // Time Comparison Method Title
        val timeCompTitle = TextView(context).apply {
            text = t("طريقة مقارنة الوقت", "Time Comparison Method")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8f)
            }
        }
        timeCard.addView(timeCompTitle)

        val timeToggleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val timeLessBtn = TextView(context).apply {
            text = t("أقل أو يساوي", "Less or Equal")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(6f)
            }
        }
        val timeGreaterBtn = TextView(context).apply {
            text = t("أكبر أو يساوي", "Greater or Equal")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(6f)
            }
        }
        var currentTimeGreater = isTimeGreater
        timeLessBtn.setOnClickListener {
            currentTimeGreater = false
            styleToggleBtn(timeLessBtn, true)
            styleToggleBtn(timeGreaterBtn, false)
        }
        timeGreaterBtn.setOnClickListener {
            currentTimeGreater = true
            styleToggleBtn(timeLessBtn, false)
            styleToggleBtn(timeGreaterBtn, true)
        }
        styleToggleBtn(timeLessBtn, !currentTimeGreater)
        styleToggleBtn(timeGreaterBtn, currentTimeGreater)
        timeToggleRow.addView(timeLessBtn)
        timeToggleRow.addView(timeGreaterBtn)
        timeCard.addView(timeToggleRow)
        cardLayout.addView(timeCard)

        // ----------------- BOTTOM SAVE & CANCEL TEXTBUTTONS (FORCED LTR) -----------------
        val bottomButtonsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR // Forced LTR
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8f)
            }
        }

        val saveBtn = TextView(context).apply {
            text = t("حفظ", "Save")
            setTextColor(Color.parseColor("#10B981"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))

            val outValue = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
            setBackgroundResource(outValue.resourceId)
            isClickable = true
            isFocusable = true
        }

        val bottomSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(32f), 1)
        }

        val cancelBtn = TextView(context).apply {
            text = t("إلغاء", "Cancel")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, android.graphics.Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))

            val outValue = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
            setBackgroundResource(outValue.resourceId)
            isClickable = true
            isFocusable = true
        }

        cancelBtn.setOnClickListener {
            try {
                windowManager.removeView(rootLayout)
            } catch (_: IllegalArgumentException) {
                // Already detached — safe to continue.
            }
            floatingDialogView = null
        }

        saveBtn.setOnClickListener {
                val tempDinar = CurrencyHelper.toEnglishDigits(dinarEdit.text.toString().trim())
                val tempQuroosh = CurrencyHelper.toEnglishDigits(piastresEdit.text.toString().trim())
                val tempTime = CurrencyHelper.toEnglishDigits(timeEdit.text.toString().trim())

            val hasPriceInput = tempDinar.isNotEmpty() || tempQuroosh.isNotEmpty()
            val hasTimeInput = tempTime.isNotEmpty()

            val defaultDinar = priceCondition.toInt()
            val defaultQuroosh = Math.round((priceCondition - defaultDinar) * 100).toInt()

            val parsedDinar = if (hasPriceInput) (tempDinar.toIntOrNull() ?: 0) else defaultDinar
            val parsedQuroosh = if (hasPriceInput) (tempQuroosh.toIntOrNull() ?: 0).coerceIn(0, 99) else defaultQuroosh
            val parsedPrice = parsedDinar + (parsedQuroosh / 100f)
            val parsedTime = if (hasTimeInput) (tempTime.toIntOrNull() ?: 0) else timeCondition

            val newPriceCondition = if (hasPriceInput) parsedPrice else priceCondition
            val newTimeCondition = if (hasTimeInput) parsedTime else timeCondition

            val finalIsPriceSet = hasPriceInput
            val finalIsTimeSet = hasTimeInput

            PostAcceptNavigationPrefs.write(context, navigationCheckbox.isChecked)

            prefs.edit()
                .putFloat("price_condition", newPriceCondition)
                .putInt("time_condition", newTimeCondition)
                .putBoolean("is_price_enabled", priceCheckbox.isChecked)
                .putBoolean("is_price_greater", currentPriceGreater)
                .putBoolean("is_time_enabled", timeCheckbox.isChecked)
                .putBoolean("is_time_greater", currentTimeGreater)
                .putBoolean("is_price_set", finalIsPriceSet)
                .putBoolean("is_time_set", finalIsTimeSet)
                .apply()

            // Dismiss dialog
            try {
                windowManager.removeView(rootLayout)
            } catch (_: IllegalArgumentException) {
                // Already detached — safe to continue.
            }
            floatingDialogView = null

            // Show confirmation Toast
            android.widget.Toast.makeText(context, t("تم حفظ الشروط الجديدة بنجاح", "New conditions saved successfully"), android.widget.Toast.LENGTH_SHORT).show()
        }

        bottomButtonsRow.addView(saveBtn)
        bottomButtonsRow.addView(bottomSpacer)
        bottomButtonsRow.addView(cancelBtn)
        cardLayout.addView(bottomButtonsRow)

        // Tapping outside the dialog card dismisses the dialog (and hides the keyboard).
        rootLayout.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                val rect = Rect()
                scrollView.getGlobalVisibleRect(rect)
                if (!rect.contains(event.x.toInt(), event.y.toInt())) {
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                    imm?.hideSoftInputFromWindow(rootLayout.windowToken, 0)
                    dinarEdit.clearFocus()
                    piastresEdit.clearFocus()
                    timeEdit.clearFocus()
                    try {
                        windowManager.removeView(rootLayout)
                    } catch (_: IllegalArgumentException) {
                        // Already detached — safe to continue.
                    }
                    floatingDialogView = null
                    return@setOnTouchListener true
                }
            }
            false
        }

        // Idempotency: never stack a duplicate conditions dialog. If one is already attached
        // (e.g. the overlay was tapped twice), remove the existing one before adding this.
        floatingDialogView?.let { existing ->
            try {
                windowManager.removeView(existing)
            } catch (_: IllegalArgumentException) {
                // Already detached — safe to continue.
            }
            floatingDialogView = null
        }

        windowManager.addView(rootLayout, params)
        floatingDialogView = rootLayout
        CrashlyticsHelper.stage("floating_conditions_dialog_added")
    }

    // True while the "Blocked Area" warning overlay is currently attached to the window.
    fun isBlockedAreaWarningVisible(): Boolean = blockedAreaView != null

    // Shows a compact, highly-visible "Blocked Area" warning above whatever app is in the
    // foreground (including taxi apps). It is INFORMATIONAL ONLY: it never accepts/rejects/clicks
    // the underlying order or app. `onOkay` is invoked when the user taps the Okay button, which
    // only dismisses the warning. This reuses the existing WindowManager overlay architecture —
    // it does not launch MainActivity and adds no foreground service.
    //
    // Idempotent: if a warning is already showing it is NOT replaced (prevents re-triggering on the
    // same order from the frequent scan loop). Overlay permission is assumed checked by the caller;
    // addView failure is swallowed so the decision still stays MANUAL without crashing.
    fun showBlockedAreaWarning(onOkay: () -> Unit, matchedLocation: String?) {
        if (blockedAreaView != null) return

        val lang = context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .getString("app_lang", "ar") ?: "ar"
        fun t(ar: String, en: String): String = if (lang == "ar") ar else en

        val dp = { value: Float ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()
        }
        val fontScale = context.resources.configuration.fontScale.coerceIn(1f, 2f)
        val fsDp = { value: Float -> dp(value * fontScale) }

        // Overlay window: centered, near the top, does not take input focus so it floats above the
        // taxi app, but the card receives its own touches (FLAG_NOT_FOCUSABLE keeps the IME/system
        // bars alone while still allowing taps within the window to be handled).
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        val screenWidthDpF = context.resources.displayMetrics.widthPixels / context.resources.displayMetrics.density
        val cardWidthDp = minOf(320f, screenWidthDpF - 24f)

        val rootLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(20f), dp(24f), dp(22f))
            val bg = GradientDrawable().apply {
                // Red warning style so it is unmistakable.
                setColor(Color.parseColor("#C62828"))
                cornerRadius = dp(20f).toFloat()
            }
            background = bg
            elevation = dp(12f).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                dp(cardWidthDp),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // Title
        rootLayout.addView(TextView(context).apply {
            text = t("منطقة محظورة", "Blocked Area")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10f) }
        })

        // Body message
        rootLayout.addView(TextView(context).apply {
            text = t(
                "يحتوي هذا الطلب على موقع محظور.",
                "This order contains a blocked location."
            )
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10f) }
        })

        // Optional matched location (user-configured blocked entry, not a rider/address/ID).
        if (!matchedLocation.isNullOrBlank()) {
            rootLayout.addView(TextView(context).apply {
                text = matchedLocation
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14f) }
            })
        }

        // Okay button (only dismisses the warning; it must never reach the taxi app underneath).
        rootLayout.addView(TextView(context).apply {
            text = t("حسنًا", "Okay")
            setTextColor(Color.parseColor("#C62828"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(24f), fsDp(12f), dp(24f), fsDp(12f))
            val btnBg = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(12f).toFloat()
            }
            background = btnBg
            isClickable = true
            isFocusable = true
            setOnClickListener { onOkay() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })

        try {
            windowManager.addView(rootLayout, params)
            blockedAreaView = rootLayout
            CrashlyticsHelper.stage("blocked_area_warning_shown")
        } catch (e: Exception) {
            // Overlay permission missing or transient failure. Never crash; the order stays MANUAL
            // and unaccepted/unrejected. The caller logs the unavailable-warning diagnostic.
            blockedAreaView = null
        }
    }

    // Removes the "Blocked Area" warning, if any. Safe to call repeatedly and when not showing.
    fun dismissBlockedAreaWarning() {
        blockedAreaView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: IllegalArgumentException) {
                // Already detached — safe to continue.
            }
            blockedAreaView = null
        }
    }

    // ALL_SUPPORTED active-order pause popup. MANUAL pause: shown only after a positively confirmed
    // Accept while ALL_SUPPORTED is selected. While visible, the bubble is hidden (the service
    // suppresses its watchdog first). Pressing إكمال (Complete) runs `onComplete`, which the service
    // uses to clear the pause, dismiss this popup, restore the bubble, and resume scanning.
    //
    // This is informational/presentational UI only: it owns no scanner, stop, desiredRunning, or
    // pause-state logic. It never shows for JEENY-only or PETRA_RIDE-only selections. There is no
    // timer and no auto-dismiss — the user ends the pause by pressing إكمال.
    fun showActiveOrderPause(providerName: String, onComplete: () -> Unit) {
        if (activeOrderPauseView != null) return

        val dp = { value: Float ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        val screenWidthDpF = context.resources.displayMetrics.widthPixels / context.resources.displayMetrics.density
        val cardWidthDp = minOf(320f, screenWidthDpF - 24f)

        val rootLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f), dp(20f), dp(24f), dp(22f))
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor("#2B2C30"))
                cornerRadius = dp(20f).toFloat()
            }
            background = bg
            elevation = dp(12f).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                dp(cardWidthDp),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // Title
        rootLayout.addView(TextView(context).apply {
            text = context.getString(R.string.active_order_pause_title)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6f) }
        })

        // Line 1: "تم قبول طلب من:" / "An order was accepted from:"
        rootLayout.addView(TextView(context).apply {
            text = context.getString(R.string.active_order_pause_accepted_from)
            setTextColor(Color.parseColor("#B9BBC3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4f) }
        })

        // Provider name (the order provider that triggered the pause)
        if (providerName.isNotBlank()) {
            rootLayout.addView(TextView(context).apply {
                text = providerName
                setTextColor(Color.parseColor("#E5A823"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10f) }
            })
        }

        // Line 2: "لن يتم قبول أي طلب آخر حتى تنتهي الرحلة الحالية."
        rootLayout.addView(TextView(context).apply {
            text = context.getString(R.string.active_order_pause_message)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16f) }
        })

        // إكمال (Complete) — the ONLY way to resume. Runs the service-provided resume callback.
        rootLayout.addView(TextView(context).apply {
            text = context.getString(R.string.active_order_pause_complete)
            setTextColor(Color.parseColor("#2B2C30"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(24f), dp(12f), dp(24f), dp(12f))
            val btnBg = GradientDrawable().apply {
                setColor(Color.parseColor("#E5A823"))
                cornerRadius = dp(12f).toFloat()
            }
            background = btnBg
            isClickable = true
            isFocusable = true
            setOnClickListener { onComplete() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })

        try {
            windowManager.addView(rootLayout, params)
            activeOrderPauseView = rootLayout
            CrashlyticsHelper.stage("all_supported_pause_popup_shown")
        } catch (e: Exception) {
            // Overlay permission missing or transient failure. Never crash; the pause state is still
            // active and gated even if the popup cannot be drawn.
            activeOrderPauseView = null
        }
    }

    fun isActiveOrderPauseVisible(): Boolean = activeOrderPauseView != null

    // Removes the active-order pause popup, if any. Safe to call repeatedly and when not showing.
    fun dismissActiveOrderPause() {
        activeOrderPauseView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: IllegalArgumentException) {
                // Already detached — safe to continue.
            }
            activeOrderPauseView = null
        }
    }

    // Detaches and clears the overlay windows managed by this controller (bubble + dialog). It
    // does NOT stop the foreground service or clear isOverlayActive — the caller (service) owns
    // those lifecycle/side effects.
fun removeWindows() {
        dismissActiveOrderPause()
        dismissBlockedAreaWarning()
        floatingDialogView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: IllegalArgumentException) {
                // Already detached — safe to continue.
            }
            floatingDialogView = null
        }
        bubbleView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: IllegalArgumentException) {
                // Already detached — safe to continue.
            }
            bubbleView = null
        }
    }
}

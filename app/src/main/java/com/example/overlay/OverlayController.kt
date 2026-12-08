package com.example.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import com.example.bubble.BubbleHealth
import com.example.R
import com.example.service.CurrencyHelper
import com.example.service.AcceptedTaxiProvider
import com.example.ui.allSupportedWaitingCopy

// Owns the product-shell floating bubble and its local conditions editor.
// It contains presentation and persisted UI settings only.
//
// The bubble close X routes through onCloseRequested to the service's explicit user-stop path.
// Tapping the bubble opens the local conditions editor.
class OverlayController(
    private val context: Context,
    private val onCloseRequested: () -> Unit,
    private val onBubbleAttachmentChanged: (Boolean) -> Unit = {}
) {

    private val windowManager: WindowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var bubbleView: View? = null
    private var floatingDialogView: View? = null
    private var waitingPopupView: View? = null

    internal var waitingPopupShowRequestCount: Int = 0
        private set
    internal var waitingPopupAttachCount: Int = 0
        private set

    fun showBubble(): Boolean {
        // Idempotency: a repeated START must not replace or stack an already attached bubble.
        bubbleView?.let { existing ->
            if (existing.isAttachedToWindow) {
                onBubbleAttachmentChanged(true)
                return true
            }
            try {
                windowManager.removeView(existing)
            } catch (_: IllegalArgumentException) {
                // Already detached — safe to continue.
            } catch (_: Exception) {
                // Any other WindowManager failure during pre-cleanup must not crash the caller.
            }
            if (bubbleView === existing) {
                bubbleView = null
                onBubbleAttachmentChanged(false)
            }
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
        container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                onBubbleAttached(view)
            }
            override fun onViewDetachedFromWindow(view: View) {
                onBubbleDetached(view)
            }
        })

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
                            val maxX = (context.resources.displayMetrics.widthPixels - container.width.coerceAtLeast(dp(64f))).coerceAtLeast(0)
                            val maxY = (context.resources.displayMetrics.heightPixels - container.height.coerceAtLeast(dp(64f))).coerceAtLeast(0)
                            params.x = (initialX + dx.toInt()).coerceIn(0, maxX)
                            params.y = (initialY + dy.toInt()).coerceIn(0, maxY)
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

        return attachOwnedBubble(container) {
            windowManager.addView(container, params)
        }
    }

    /**
     * Claims ownership before entering WindowManager.addView(). Android may dispatch the attach
     * listener synchronously from inside addView(), so assigning bubbleView afterwards loses the
     * only authoritative active-state callback.
     */
    internal fun attachOwnedBubble(container: View, addView: () -> Unit): Boolean {
        bubbleView = container
        return try {
            addView()
            if (bubbleView === container && container.isAttachedToWindow) {
                onBubbleAttachmentChanged(true)
            }
            true
        } catch (_: Exception) {
            if (bubbleView === container) {
                bubbleView = null
            }
            onBubbleAttachmentChanged(false)
            false
        }
    }

    internal fun onBubbleAttached(view: View) {
        if (bubbleView === view) onBubbleAttachmentChanged(true)
    }

    internal fun onBubbleDetached(view: View) {
        if (bubbleView === view) {
            bubbleView = null
            onBubbleAttachmentChanged(false)
        }
    }

    private fun removeBubble() {
        bubbleView?.let { owned ->
            try { windowManager.removeView(owned) } catch (_: IllegalArgumentException) { }
            catch (_: Exception) { }
            if (bubbleView === owned) {
                bubbleView = null
                onBubbleAttachmentChanged(false)
            }
        }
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

    /** Shows the blocking ALL_SUPPORTED trip-waiting UI above the current taxi app. */
    fun showAllSupportedWaitingPopup(
        provider: AcceptedTaxiProvider,
        isArabic: Boolean,
        onContinue: () -> Unit
    ): Boolean {
        waitingPopupShowRequestCount++
        if (waitingPopupView != null) {
            Log.d(ALL_SUPPORTED_WAIT_TAG, "WAIT_POPUP_ALREADY_VISIBLE")
            return true
        }
        if (!Settings.canDrawOverlays(context)) {
            Log.d(ALL_SUPPORTED_WAIT_TAG, "WAIT_POPUP_SHOW_FAILED")
            return false
        }

        val dp = { value: Float ->
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                context.resources.displayMetrics
            ).toInt()
        }
        val copy = allSupportedWaitingCopy(isArabic, provider)
        val root = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                return if (event.keyCode == KeyEvent.KEYCODE_BACK) true else super.dispatchKeyEvent(event)
            }
        }.apply {
            layoutDirection = if (isArabic) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        val density = context.resources.displayMetrics.density
        val screenWidthDp = context.resources.displayMetrics.widthPixels / density
        val cardWidth = dp((screenWidthDp * 0.76f).coerceIn(260f, 320f))
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16f), dp(16f), dp(16f), dp(14f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(Color.parseColor("#FFF8E8"))
                setStroke(dp(2f), Color.parseColor("#D89A16"))
                cornerRadius = dp(18f).toFloat()
            }
            layoutParams = FrameLayout.LayoutParams(
                cardWidth,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun centeredText(textValue: String, sizeSp: Float, color: String, bold: Boolean): TextView =
            TextView(context).apply {
                text = textValue
                setTextColor(Color.parseColor(color))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

        card.addView(centeredText(copy.title, 16f, "#332719", true).apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(8f)
        })
        card.addView(centeredText(copy.acceptedFrom, 13f, "#332719", false).apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(3f)
        })
        card.addView(centeredText(copy.providerName, 16f, "#8B6E45", true).apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(8f)
        })
        card.addView(centeredText(copy.explanation, 12.5f, "#332719", false).apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(14f)
        })

        var continueHandled = false
        val continueButton = TextView(context).apply {
            text = copy.continueLabel
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#8B6E45"))
                cornerRadius = dp(12f).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                dp(130f),
                dp(38f)
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            setOnClickListener {
                if (continueHandled) return@setOnClickListener
                continueHandled = true
                isEnabled = false
                hideAllSupportedWaitingPopup()
                onContinue()
            }
        }
        card.addView(continueButton)
        root.addView(card)

        val params = WindowManager.LayoutParams(
            cardWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(28f)
        }

        waitingPopupView = root
        return try {
            windowManager.addView(root, params)
            waitingPopupAttachCount++
            Log.d(ALL_SUPPORTED_WAIT_TAG, "WAIT_POPUP_SHOW")
            true
        } catch (e: Exception) {
            if (waitingPopupView === root) waitingPopupView = null
            Log.d(ALL_SUPPORTED_WAIT_TAG, "WAIT_POPUP_SHOW_FAILED", e)
            false
        }
    }

    fun hideAllSupportedWaitingPopup() {
        waitingPopupView?.let { owned ->
            try {
                windowManager.removeView(owned)
            } catch (_: IllegalArgumentException) {
                // Already detached.
            } catch (_: Exception) {
                // Teardown is best-effort and must never affect the canonical RUN state.
            }
            if (waitingPopupView === owned) waitingPopupView = null
        }
    }

    internal fun isWaitingPopupOwned(): Boolean = waitingPopupView != null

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

        // Calculate system navigation bar height to guarantee dialog never collides with 3-button task bar
        val navBarId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val navBarHeightPx = if (navBarId > 0) context.resources.getDimensionPixelSize(navBarId) else dp(56f)
        val initialSafeBottom = maxOf(navBarHeightPx + dp(24f), dp(84f))

        var dinarEditRef: EditText? = null
        var piastresEditRef: EditText? = null
        var timeEditRef: EditText? = null
        lateinit var rootLayout: FrameLayout
        fun dismissSettingsEditor() {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.hideSoftInputFromWindow(rootLayout.windowToken, 0)
            dinarEditRef?.clearFocus()
            piastresEditRef?.clearFocus()
            timeEditRef?.clearFocus()
            try {
                windowManager.removeView(rootLayout)
            } catch (_: IllegalArgumentException) {
                // Already detached — safe to continue.
            }
            floatingDialogView = null
        }

        // Full screen root layout with bottom inset padding so content is never covered by task navigation buttons
        rootLayout = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismissSettingsEditor()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(Color.parseColor("#99000000")) // Semi-transparent black background
            setPadding(dp(12f), dp(32f), dp(12f), initialSafeBottom)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
                setOnApplyWindowInsetsListener { _, insets ->
                    val navBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val sysInsets = insets.getInsets(android.view.WindowInsets.Type.navigationBars() or android.view.WindowInsets.Type.ime())
                        sysInsets.bottom
                    } else {
                        @Suppress("DEPRECATION")
                        insets.systemWindowInsetBottom
                    }
                    val safeBottom = maxOf(navBottom + dp(24f), navBarHeightPx + dp(24f), dp(84f))
                    setPadding(dp(12f), dp(32f), dp(12f), safeBottom)
                    insets
                }
            }
        }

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
            setPadding(dp(18f), dp(16f), dp(18f), dp(20f))
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor("#2B2C30")) // Deep gray dialog background
                cornerRadius = dp(24f).toFloat()
            }
            background = bg
        }
        scrollView.addView(cardLayout)
        rootLayout.addView(scrollView)

        // Title Header with Title & Close X button
        val titleHeader = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(16f)
            }
        }
        val titleText = TextView(context).apply {
            text = t("شروط قبول الطلب", "Order Conditions")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        val closeX = TextView(context).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            gravity = Gravity.CENTER
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.END or Gravity.CENTER_VERTICAL
            )
            val outValue = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
            setBackgroundResource(outValue.resourceId)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dismissSettingsEditor()
            }
        }
        titleHeader.addView(titleText)
        titleHeader.addView(closeX)
        cardLayout.addView(titleHeader)

        // Read current draft states for Unified, Jeeny, and Petra
        val isSeparateConditionsConfigured = prefs.getBoolean(
            com.example.settings.OrderConditionsPrefs.KEY_SEPARATE_CONDITIONS_ENABLED,
            false
        )
        var isSeparateEnabled = isSeparateConditionsConfigured
        var selectedCompany = "jeeny"

        fun splitPrice(price: Float): Pair<Int, Int> {
            val totalCents = kotlin.math.round(price.coerceAtLeast(0f) * 100f).toInt()
            return Pair(totalCents / 100, totalCents % 100)
        }

        // Unified draft
        var uPriceEnabled = prefs.getBoolean("is_price_enabled", true)
        var uPriceGreater = prefs.getBoolean("is_price_greater", true)
        val defaultPrice = prefs.getFloat("price_condition", 2.50f)
        val isPriceSet = prefs.getBoolean("is_price_set", false)
        val (defaultDinar, defaultQuroosh) = splitPrice(defaultPrice)
        var uDinar = if (isPriceSet) defaultDinar.toString() else ""
        var uQuroosh = if (isPriceSet) String.format(java.util.Locale.ENGLISH, "%02d", defaultQuroosh) else ""
        val defaultTime = prefs.getInt("time_condition", 0)
        val isTimeSet = prefs.getBoolean("is_time_set", false)
        var uTime = if (isTimeSet) defaultTime.toString() else ""

        // Jeeny draft
        val jeenyDraft = com.example.settings.OrderConditionsPrefs.readDraft(
            prefs,
            com.example.settings.OrderConditionsPrefs.PREFIX_JEENY
        )
        var jPriceEnabled = jeenyDraft.isPriceEnabled
        var jPriceGreater = jeenyDraft.isPriceGreater
        val (jDinarVal, jQurooshVal) = splitPrice(jeenyDraft.priceFloat)
        var jDinar = if (jeenyDraft.isPriceSet) jDinarVal.toString() else ""
        var jQuroosh = if (jeenyDraft.isPriceSet) String.format(java.util.Locale.ENGLISH, "%02d", jQurooshVal) else ""
        var jTime = if (jeenyDraft.isTimeSet) jeenyDraft.timeMinutes.toString() else ""

        // Petra draft
        val petraDraft = com.example.settings.OrderConditionsPrefs.readDraft(
            prefs,
            com.example.settings.OrderConditionsPrefs.PREFIX_PETRA
        )
        var pPriceEnabled = petraDraft.isPriceEnabled
        var pPriceGreater = petraDraft.isPriceGreater
        val (pDinarVal, pQurooshVal) = splitPrice(petraDraft.priceFloat)
        var pDinar = if (petraDraft.isPriceSet) pDinarVal.toString() else ""
        var pQuroosh = if (petraDraft.isPriceSet) String.format(java.util.Locale.ENGLISH, "%02d", pQurooshVal) else ""
        var pTime = if (petraDraft.isTimeSet) petraDraft.timeMinutes.toString() else ""

        // 0. Separate Conditions Switch Card
        val separateCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor("#1E1F22"))
                cornerRadius = dp(16f).toFloat()
            }
            background = bg
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12f)
            }
            layoutDirection = if (lang == "ar") View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        val separateTitle = TextView(context).apply {
            text = t("شروط مخصصة لكل شركة", "Separate conditions per company")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val separateSwitch = Switch(context).apply {
            isChecked = isSeparateEnabled
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val goldColor = Color.parseColor("#D4AF37")
                thumbTintList = android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(goldColor, Color.LTGRAY)
                )
                trackTintList = android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(Color.parseColor("#8B6E45"), Color.parseColor("#38393F"))
                )
            }
        }
        separateCard.addView(separateTitle)
        separateCard.addView(separateSwitch)
        cardLayout.addView(separateCard)

        // 0b. Company Tabs (Only visible when Separate Conditions is ON)
        val companyTabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(14f)
            }
            visibility = if (isSeparateEnabled) View.VISIBLE else View.GONE
        }

        val jeenyTabBtn = TextView(context).apply {
            text = "Jeeny • جيني"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(4f)
            }
        }

        val petraTabBtn = TextView(context).apply {
            text = "Petra • بترا"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(4f)
            }
        }

        fun updateTabStyles() {
            val jeenySelected = selectedCompany == "jeeny"
            val gold = Color.parseColor("#D4AF37")
            val dark = Color.parseColor("#1E1F22")

            val jBg = GradientDrawable().apply {
                setColor(if (jeenySelected) Color.parseColor("#3D2F1B") else dark)
                cornerRadius = dp(12f).toFloat()
                if (jeenySelected) setStroke(dp(1.5f), gold)
            }
            jeenyTabBtn.background = jBg
            jeenyTabBtn.setTextColor(if (jeenySelected) gold else Color.WHITE)

            val pBg = GradientDrawable().apply {
                setColor(if (!jeenySelected) Color.parseColor("#3D2F1B") else dark)
                cornerRadius = dp(12f).toFloat()
                if (!jeenySelected) setStroke(dp(1.5f), gold)
            }
            petraTabBtn.background = pBg
            petraTabBtn.setTextColor(if (!jeenySelected) gold else Color.WHITE)
        }

        companyTabsRow.addView(jeenyTabBtn)
        companyTabsRow.addView(petraTabBtn)
        cardLayout.addView(companyTabsRow)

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
            isChecked = if (!isSeparateEnabled) uPriceEnabled else if (selectedCompany == "jeeny") jPriceEnabled else pPriceEnabled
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
        }.also { dinarEditRef = it }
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
        }.also { piastresEditRef = it }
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
                setColor(Color.parseColor(if (isActive) "#FFC247" else "#323338"))
                cornerRadius = dp(12f).toFloat()
            }
            btn.background = bg
            btn.setTextColor(if (isActive) Color.parseColor("#17191A") else Color.parseColor("#99FFFFFF"))
        }

        var currentPriceGreater = if (!isSeparateEnabled) uPriceGreater else if (selectedCompany == "jeeny") jPriceGreater else pPriceGreater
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

        val timeSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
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
            setText(if (!isSeparateEnabled) uTime else if (selectedCompany == "jeeny") jTime else pTime)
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
        }.also { timeEditRef = it }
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

        val timeLessBtn = TextView(context).apply {
            text = t("أقل أو يساوي", "Less or Equal")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        styleToggleBtn(timeLessBtn, true)
        timeCard.addView(timeLessBtn)
        cardLayout.addView(timeCard)

        fun updateCardTitles() {
            if (!isSeparateEnabled) {
                priceLabel.text = t("شرط السعر", "Price Condition")
                timeLabel.text = t("الوقت المقدر للوصول", "ETA Condition")
            } else if (selectedCompany == "jeeny") {
                priceLabel.text = "${t("شرط السعر", "Price Condition")} • Jeeny"
                timeLabel.text = "${t("الوقت المقدر للوصول", "ETA Condition")} • Jeeny"
            } else {
                priceLabel.text = "${t("شرط السعر", "Price Condition")} • Petra Ride"
                timeLabel.text = "${t("الوقت المقدر للوصول", "ETA Condition")} • Petra Ride"
            }
        }

        fun saveInputsToActiveDraft() {
            val d = CurrencyHelper.toEnglishDigits(dinarEdit.text.toString().trim())
            val q = CurrencyHelper.toEnglishDigits(piastresEdit.text.toString().trim())
            val t = CurrencyHelper.toEnglishDigits(timeEdit.text.toString().trim())
            val pe = priceCheckbox.isChecked
            val pg = currentPriceGreater

            if (!isSeparateEnabled) {
                uDinar = d
                uQuroosh = q
                uTime = t
                uPriceEnabled = pe
                uPriceGreater = pg
            } else if (selectedCompany == "jeeny") {
                jDinar = d
                jQuroosh = q
                jTime = t
                jPriceEnabled = pe
                jPriceGreater = pg
            } else {
                pDinar = d
                pQuroosh = q
                pTime = t
                pPriceEnabled = pe
                pPriceGreater = pg
            }
        }

        fun loadInputsFromActiveDraft() {
            val d: String
            val q: String
            val t: String
            val pe: Boolean
            val pg: Boolean

            if (!isSeparateEnabled) {
                d = uDinar
                q = uQuroosh
                t = uTime
                pe = uPriceEnabled
                pg = uPriceGreater
            } else if (selectedCompany == "jeeny") {
                d = jDinar
                q = jQuroosh
                t = jTime
                pe = jPriceEnabled
                pg = jPriceGreater
            } else {
                d = pDinar
                q = pQuroosh
                t = pTime
                pe = pPriceEnabled
                pg = pPriceGreater
            }

            dinarEdit.setText(d)
            piastresEdit.setText(q)
            timeEdit.setText(t)
            priceCheckbox.isChecked = pe
            currentPriceGreater = pg
            styleToggleBtn(priceLessBtn, !currentPriceGreater)
            styleToggleBtn(priceGreaterBtn, currentPriceGreater)
            updateCardTitles()
            updateTabStyles()
        }

        separateSwitch.setOnCheckedChangeListener { _, isChecked ->
            saveInputsToActiveDraft()
            isSeparateEnabled = isChecked
            companyTabsRow.visibility = if (isSeparateEnabled) View.VISIBLE else View.GONE
            loadInputsFromActiveDraft()
        }

        jeenyTabBtn.setOnClickListener {
            if (selectedCompany != "jeeny") {
                saveInputsToActiveDraft()
                selectedCompany = "jeeny"
                loadInputsFromActiveDraft()
            }
        }

        petraTabBtn.setOnClickListener {
            if (selectedCompany != "petra") {
                saveInputsToActiveDraft()
                selectedCompany = "petra"
                loadInputsFromActiveDraft()
            }
        }

        updateTabStyles()
        updateCardTitles()
        loadInputsFromActiveDraft()

        // ----------------- BOTTOM SAVE & CANCEL BUTTONS (FORCED LTR) -----------------
        val bottomButtonsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR // Forced LTR
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(14f)
                bottomMargin = dp(4f)
            }
        }

        val saveBtn = TextView(context).apply {
            text = t("حفظ", "Save")
            setTextColor(Color.parseColor("#17191A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(28f), dp(12f), dp(28f), dp(12f))
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor("#FFC247")) // Accent gold button
                cornerRadius = dp(12f).toFloat()
            }
            background = bg
            isClickable = true
            isFocusable = true
        }

        val bottomSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16f), 1)
        }

        val cancelBtn = TextView(context).apply {
            text = t("إلغاء", "Cancel")
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(24f), dp(12f), dp(24f), dp(12f))
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor("#38393E"))
                cornerRadius = dp(12f).toFloat()
            }
            background = bg
            isClickable = true
            isFocusable = true
        }

        cancelBtn.setOnClickListener {
            dismissSettingsEditor()
        }

        saveBtn.setOnClickListener {
            saveInputsToActiveDraft()

            fun parseP(dinarStr: String, qurooshStr: String, fallbackPrice: Float): Pair<Float, Boolean> {
                val hasInput = dinarStr.isNotEmpty() || qurooshStr.isNotEmpty()
                if (!hasInput) return Pair(fallbackPrice, false)
                val d = dinarStr.toIntOrNull() ?: 0
                val q = (qurooshStr.toIntOrNull() ?: 0).coerceIn(0, 99)
                return Pair(d + (q / 100f), true)
            }

            fun parseT(timeStr: String, fallbackTime: Int): Pair<Int, Boolean> {
                if (timeStr.isEmpty()) return Pair(fallbackTime, false)
                val parsed = timeStr.toIntOrNull()
                if (parsed == null || parsed <= 0) return Pair(0, false)
                return Pair(parsed, true)
            }

            val (parsedUPrice, hasUPrice) = parseP(uDinar, uQuroosh, defaultPrice)
            val (parsedUTime, hasUTime) = parseT(uTime, defaultTime)

            val (parsedJPrice, hasJPrice) = parseP(jDinar, jQuroosh, jeenyDraft.priceFloat)
            val (parsedJTime, hasJTime) = parseT(jTime, jeenyDraft.timeMinutes)

            val (parsedPPrice, hasPPrice) = parseP(pDinar, pQuroosh, petraDraft.priceFloat)
            val (parsedPTime, hasPTime) = parseT(pTime, petraDraft.timeMinutes)

            val editor = prefs.edit()
            editor.putBoolean(
                com.example.settings.OrderConditionsPrefs.KEY_SEPARATE_CONDITIONS_ENABLED,
                isSeparateEnabled
            )

            // Unified
            editor.putFloat("price_condition", parsedUPrice)
            editor.putInt("time_condition", parsedUTime)
            editor.putBoolean("is_price_enabled", uPriceEnabled)
            editor.putBoolean("is_price_greater", uPriceGreater)
            editor.putBoolean("is_price_set", hasUPrice)
            editor.putBoolean("is_time_set", hasUTime)

            // Jeeny
            com.example.settings.OrderConditionsPrefs.saveDraft(
                editor,
                com.example.settings.OrderConditionsPrefs.PREFIX_JEENY,
                com.example.settings.ProviderConditionDraft(
                    priceFloat = parsedJPrice,
                    isPriceSet = hasJPrice,
                    isPriceEnabled = jPriceEnabled,
                    isPriceGreater = jPriceGreater,
                    timeMinutes = parsedJTime,
                    isTimeSet = hasJTime
                )
            )

            // Petra
            com.example.settings.OrderConditionsPrefs.saveDraft(
                editor,
                com.example.settings.OrderConditionsPrefs.PREFIX_PETRA,
                com.example.settings.ProviderConditionDraft(
                    priceFloat = parsedPPrice,
                    isPriceSet = hasPPrice,
                    isPriceEnabled = pPriceEnabled,
                    isPriceGreater = pPriceGreater,
                    timeMinutes = parsedPTime,
                    isTimeSet = hasPTime
                )
            )

            editor.apply()

            // Dismiss dialog
            dismissSettingsEditor()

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
                    dismissSettingsEditor()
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

        try {
            windowManager.addView(rootLayout, params)
            floatingDialogView = rootLayout
        } catch (e: Exception) {
            Log.e("OverlayController", "Failed to add floating conditions dialog to window manager", e)
            floatingDialogView = null
        }
    }

    private var blockedPopupView: View? = null
    private val blockedPopupHandler = Handler(Looper.getMainLooper())
    private var blockedPopupDismissRunnable: Runnable? = null

    /**
     * Displays a concise, non-blocking floating card informing the driver that an order was
     * matched to a blocked location and left untouched.
     */
    fun showBlockedLocationPopup(configuredBlockedText: String, matchedOrderText: String) {
        val isArabic = (context.getSharedPreferences("taxi_clicker_prefs", Context.MODE_PRIVATE)
            .getString("app_lang", "ar") ?: "ar") == "ar"
        val titleStr = if (isArabic) "تم رصد موقع محظور" else "Blocked Location Detected"
        val noteStr = if (isArabic) "تم تجاهل هذا الطلب دون أي إجراء." else "This order was left untouched."

        if (!Settings.canDrawOverlays(context)) {
            Toast.makeText(
                context,
                "$titleStr\n$configuredBlockedText\n$noteStr",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        Handler(Looper.getMainLooper()).post {
            removeBlockedPopup()

            val dp = { value: Float ->
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()
            }

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = if (isArabic) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(12f).toFloat()
                    setColor(Color.parseColor("#1E293B"))
                    setStroke(dp(1.5f), Color.parseColor("#EF4444"))
                }
                background = bg
            }

            val title = TextView(context).apply {
                text = titleStr
                setTextColor(Color.parseColor("#EF4444"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            card.addView(title)

            val blockedText = TextView(context).apply {
                text = configuredBlockedText
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, dp(4f), 0, 0)
            }
            card.addView(blockedText)

            if (matchedOrderText.isNotBlank() && matchedOrderText != configuredBlockedText) {
                val matchedText = TextView(context).apply {
                    text = if (isArabic) "المطابق: $matchedOrderText" else "Matched: $matchedOrderText"
                    setTextColor(Color.parseColor("#94A3B8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, dp(2f), 0, 0)
                }
                card.addView(matchedText)
            }

            val note = TextView(context).apply {
                text = noteStr
                setTextColor(Color.parseColor("#CBD5E1"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(4f), 0, 0)
            }
            card.addView(note)

            card.setOnClickListener {
                removeBlockedPopup()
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
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(40f)
            }

            try {
                windowManager.addView(card, params)
                blockedPopupView = card

                val runnable = Runnable { removeBlockedPopup() }
                blockedPopupDismissRunnable = runnable
                blockedPopupHandler.postDelayed(runnable, 6000L)
            } catch (e: Exception) {
                Log.w("OverlayController", "Failed to add blocked popup view", e)
            }
        }
    }

    fun removeBlockedPopup() {
        blockedPopupDismissRunnable?.let { blockedPopupHandler.removeCallbacks(it) }
        blockedPopupDismissRunnable = null
        blockedPopupView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {}
            blockedPopupView = null
        }
    }

    /** Detaches all product-shell overlay windows. */
    fun removeWindows() {
        hideAllSupportedWaitingPopup()
        removeBlockedPopup()
        floatingDialogView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: IllegalArgumentException) {
                // Already detached.
            }
            floatingDialogView = null
        }
        removeBubble()
    }

    private companion object {
        const val ALL_SUPPORTED_WAIT_TAG = "ALL_SUPPORTED_WAIT"
    }
}

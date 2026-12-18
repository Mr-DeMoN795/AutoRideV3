package com.example.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

class JeenyCaptureBoxManager(
    private val context: Context,
    private val onOrderRectChanged: (Rect) -> Unit,
    private val onRejectRectChanged: (Rect) -> Unit = {}
) {
    companion object {
        private const val TAG = "JeenyCaptureBoxMgr"
        private const val PREFS_NAME = "taxi_clicker_prefs"
        private const val PREFIX_ORDER = "jeeny_box"
        private const val PREFIX_REJECT = "reject_box"

        private const val MIN_WIDTH_PX = 200
        private const val MIN_HEIGHT_PX = 150
        private const val MIN_REJECT_WIDTH_PX = 100
        private const val MIN_REJECT_HEIGHT_PX = 90

        private fun loadRectForPrefix(context: Context, prefix: String, minW: Int, minH: Int): Rect? {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lKey = "${prefix}_left"; val tKey = "${prefix}_top"
            val rKey = "${prefix}_right"; val bKey = "${prefix}_bottom"
            if (!prefs.contains(lKey) || !prefs.contains(tKey) || !prefs.contains(rKey) || !prefs.contains(bKey)) return null
            val rect = Rect(prefs.getInt(lKey, 0), prefs.getInt(tKey, 0), prefs.getInt(rKey, 0), prefs.getInt(bKey, 0))
            return rect.takeIf { !it.isEmpty && it.width() >= minW && it.height() >= minH }
        }

        private fun saveRectForPrefix(context: Context, prefix: String, rect: Rect) {
            if (rect.isEmpty) return
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putInt("${prefix}_left", rect.left)
                .putInt("${prefix}_top", rect.top)
                .putInt("${prefix}_right", rect.right)
                .putInt("${prefix}_bottom", rect.bottom)
                .apply()
        }

        fun loadSavedRect(context: Context): Rect? = loadRectForPrefix(context, PREFIX_ORDER, MIN_WIDTH_PX, MIN_HEIGHT_PX)
        fun saveRect(context: Context, rect: Rect) = saveRectForPrefix(context, PREFIX_ORDER, rect)
        fun loadSavedRejectRect(context: Context): Rect? = loadRectForPrefix(context, PREFIX_REJECT, MIN_REJECT_WIDTH_PX, MIN_REJECT_HEIGHT_PX)
        fun saveRejectRect(context: Context, rect: Rect) = saveRectForPrefix(context, PREFIX_REJECT, rect)
    }

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var orderOverlayView: BoxOverlayView? = null
    private var rejectOverlayView: BoxOverlayView? = null

    @Volatile
    private var isOrderShown = false

    @Volatile
    private var isRejectShown = false

    private var isLocked = false

    @Volatile
    private var activeOrderRect: Rect? = null

    @Volatile
    private var activeRejectRect: Rect? = null

    private fun isArabicLocale(): Boolean {
        val lang = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("app_lang", "ar") ?: "ar"
        return lang == "ar"
    }

    private fun realScreenBounds(): Pair<Int, Int> {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = windowManager.currentWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) return bounds.width() to bounds.height()
            } else {
                @Suppress("DEPRECATION")
                val metrics = android.util.DisplayMetrics()
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay?.getRealMetrics(metrics)
                if (metrics.widthPixels > 0 && metrics.heightPixels > 0) return metrics.widthPixels to metrics.heightPixels
            }
        } catch (_: Throwable) {}
        return try {
            val dm = context.resources.displayMetrics
            dm.widthPixels.coerceAtLeast(400) to dm.heightPixels.coerceAtLeast(600)
        } catch (_: Throwable) {
            1080 to 2400
        }
    }

    private fun currentScreenWidth(): Int = realScreenBounds().first.coerceAtLeast(400)
    private fun currentScreenHeight(): Int = realScreenBounds().second.coerceAtLeast(600)

    fun defaultCenteredRect(): Rect {
        val sw = currentScreenWidth()
        val sh = currentScreenHeight()
        val defaultW = (sw * 0.8f).toInt() and 0xFFFE
        val defaultH = (sh * 0.35f).toInt() and 0xFFFE
        val cx = (sw - defaultW) / 2
        val cy = (sh - defaultH) / 2
        return Rect(cx, cy, cx + defaultW, cy + defaultH)
    }

    fun defaultRejectRect(): Rect {
        val sw = currentScreenWidth()
        val sh = currentScreenHeight()
        val left = 16
        val top = (sh * 0.05f).toInt()
        val width = ((sw * 0.28f).toInt().coerceAtLeast(180)) and 0xFFFE
        val height = ((sh * 0.14f).toInt().coerceAtLeast(140)) and 0xFFFE
        val right = minOf(sw, left + width)
        val bottom = minOf(sh, top + height)
        return Rect(left, top, right, bottom)
    }

    private fun preferredWindowType(): Int {
        return if (context is AccessibilityService) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun createLayoutParams(width: Int, height: Int): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            width,
            height,
            preferredWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private var orderParams = createLayoutParams(
        (currentScreenWidth() * 0.8f).toInt() and 0xFFFE,
        (currentScreenHeight() * 0.35f).toInt() and 0xFFFE
    )

    private var rejectParams = createLayoutParams(
        ((currentScreenWidth() * 0.28f).toInt().coerceAtLeast(180)) and 0xFFFE,
        ((currentScreenHeight() * 0.14f).toInt().coerceAtLeast(140)) and 0xFFFE
    )

    fun isShowing(): Boolean = isOrderShown && orderOverlayView?.isAttachedToWindow == true

    fun isRejectShowing(): Boolean = isRejectShown && rejectOverlayView?.isAttachedToWindow == true

    fun currentCaptureRect(): Rect? = activeOrderRect?.let { Rect(it) }

    fun currentRejectRect(): Rect? = activeRejectRect?.let { Rect(it) }

    fun show(
        savedOrderRect: Rect?,
        savedRejectRect: Rect? = null,
        showRejectBox: Boolean = false,
        locked: Boolean
    ) {
        mainHandler.post {
            val isAccessibilityContext = context is AccessibilityService
            if (!isAccessibilityContext && !Settings.canDrawOverlays(context)) {
                Log.e(TAG, "Cannot show Capture Box: overlay permission missing")
                return@post
            }

            isLocked = locked

            showOrderBoxInternal(savedOrderRect, locked)
            if (showRejectBox) {
                showRejectBoxInternal(savedRejectRect, locked)
            } else {
                hideRejectBoxInternal()
            }
        }
    }

    private fun showOrderBoxInternal(savedOrderRect: Rect?, locked: Boolean) {
        orderParams.type = preferredWindowType()
        updateFlags(orderParams, locked)

        val sw = currentScreenWidth()
        val sh = currentScreenHeight()
        val targetRect = if (savedOrderRect != null && !savedOrderRect.isEmpty &&
            savedOrderRect.width() >= MIN_WIDTH_PX && savedOrderRect.height() >= MIN_HEIGHT_PX
        ) {
            Rect(
                maxOf(0, savedOrderRect.left),
                maxOf(0, savedOrderRect.top),
                minOf(sw, savedOrderRect.right),
                minOf(sh, savedOrderRect.bottom)
            )
        } else {
            defaultCenteredRect()
        }

        val width = targetRect.width().coerceIn(MIN_WIDTH_PX, sw) and 0xFFFE
        val height = targetRect.height().coerceIn(MIN_HEIGHT_PX, sh) and 0xFFFE
        orderParams.width = width
        orderParams.height = height
        orderParams.x = targetRect.left.coerceIn(0, maxOf(0, sw - width))
        orderParams.y = targetRect.top.coerceIn(0, maxOf(0, sh - height))
        activeOrderRect = Rect(
            orderParams.x,
            orderParams.y,
            orderParams.x + orderParams.width,
            orderParams.y + orderParams.height
        )

        val existing = orderOverlayView
        if (isOrderShown && existing != null && existing.isAttachedToWindow) {
            existing.visibility = View.VISIBLE
            existing.setLocked(locked)
            safeUpdateViewLayout(existing, orderParams, "Main Order Box")
            return
        }

        if (existing != null) {
            safeRemoveViewImmediate(existing, "Main Order Box")
            orderOverlayView = null
            isOrderShown = false
        }

        val newView = BoxOverlayView(
            context = context,
            boxParams = orderParams,
            borderColor = Color.parseColor("#FF3D57"),
            fillColor = Color.parseColor("#22FF3D57"),
            badgeColor = Color.parseColor("#DDFF3D57"),
            unlockedBadgeAr = "مربع الطلب",
            unlockedBadgeEn = "ORDER BOX",
            minWidthPx = MIN_WIDTH_PX,
            minHeightPx = MIN_HEIGHT_PX,
            onActiveRectUpdate = { rect -> activeOrderRect = Rect(rect) }
        ).apply {
            setLocked(locked)
            onRectSaveListener = { rect ->
                if (!rect.isEmpty) {
                    activeOrderRect = Rect(rect)
                    onOrderRectChanged(rect)
                }
            }
        }
        orderOverlayView = newView

        if (addOverlayView(newView, orderParams, "Main Order Box")) {
            isOrderShown = true
        } else {
            isOrderShown = false
            orderOverlayView = null
            activeOrderRect = null
        }
    }

    private fun showRejectBoxInternal(savedRejectRect: Rect?, locked: Boolean) {
        rejectParams.type = preferredWindowType()
        updateFlags(rejectParams, locked)

        val sw = currentScreenWidth()
        val sh = currentScreenHeight()
        val targetRect = if (savedRejectRect != null && !savedRejectRect.isEmpty &&
            savedRejectRect.width() >= MIN_REJECT_WIDTH_PX && savedRejectRect.height() >= MIN_REJECT_HEIGHT_PX
        ) {
            Rect(
                maxOf(0, savedRejectRect.left),
                maxOf(0, savedRejectRect.top),
                minOf(sw, savedRejectRect.right),
                minOf(sh, savedRejectRect.bottom)
            )
        } else {
            defaultRejectRect()
        }

        val width = targetRect.width().coerceIn(MIN_REJECT_WIDTH_PX, sw) and 0xFFFE
        val height = targetRect.height().coerceIn(MIN_REJECT_HEIGHT_PX, sh) and 0xFFFE
        rejectParams.width = width
        rejectParams.height = height
        rejectParams.x = targetRect.left.coerceIn(0, maxOf(0, sw - width))
        rejectParams.y = targetRect.top.coerceIn(0, maxOf(0, sh - height))
        activeRejectRect = Rect(
            rejectParams.x,
            rejectParams.y,
            rejectParams.x + rejectParams.width,
            rejectParams.y + rejectParams.height
        )

        val existing = rejectOverlayView
        if (isRejectShown && existing != null && existing.isAttachedToWindow) {
            existing.visibility = View.VISIBLE
            existing.setLocked(locked)
            safeUpdateViewLayout(existing, rejectParams, "Reject Box")
            return
        }

        if (existing != null) {
            safeRemoveViewImmediate(existing, "Reject Box")
            rejectOverlayView = null
            isRejectShown = false
        }

        val newView = BoxOverlayView(
            context = context,
            boxParams = rejectParams,
            borderColor = Color.parseColor("#FF9800"),
            fillColor = Color.parseColor("#22FF9800"),
            badgeColor = Color.parseColor("#DDFF9800"),
            unlockedBadgeAr = "مربع الرفض",
            unlockedBadgeEn = "REJECT BOX",
            minWidthPx = MIN_REJECT_WIDTH_PX,
            minHeightPx = MIN_REJECT_HEIGHT_PX,
            onActiveRectUpdate = { rect -> activeRejectRect = Rect(rect) }
        ).apply {
            setLocked(locked)
            onRectSaveListener = { rect ->
                if (!rect.isEmpty) {
                    activeRejectRect = Rect(rect)
                    onRejectRectChanged(rect)
                }
            }
        }
        rejectOverlayView = newView

        if (addOverlayView(newView, rejectParams, "Reject Box")) {
            isRejectShown = true
        } else {
            isRejectShown = false
            rejectOverlayView = null
            activeRejectRect = null
        }
    }

    private fun safeUpdateViewLayout(
        view: View,
        params: WindowManager.LayoutParams,
        label: String
    ): Boolean = runCatching { windowManager.updateViewLayout(view, params) }
        .onFailure { e ->
            if (e is WindowManager.BadTokenException || e is IllegalArgumentException) {
                Log.w(TAG, "Ignoring $label layout update after token/window loss", e)
            } else {
                Log.e(TAG, "Error updating $label layout", e)
            }
        }
        .isSuccess

    private fun safeRemoveViewImmediate(view: View?, label: String) {
        if (view == null) return
        runCatching { windowManager.removeViewImmediate(view) }
            .onFailure { e ->
                if (e is WindowManager.BadTokenException || e is IllegalArgumentException) {
                    Log.w(TAG, "Ignoring $label removal after token/window loss", e)
                } else {
                    Log.e(TAG, "Error removing $label view", e)
                }
            }
    }

    private fun addOverlayView(
        view: View,
        params: WindowManager.LayoutParams,
        label: String
    ): Boolean {
        val primary = runCatching { windowManager.addView(view, params) }
        if (primary.isSuccess) return true
        val err = primary.exceptionOrNull()
        Log.e(TAG, "Failed to add $label with type=${params.type}", err)
        if (params.type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY &&
            Settings.canDrawOverlays(context)
        ) {
            params.type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val fallback = runCatching { windowManager.addView(view, params) }
            if (fallback.isSuccess) return true
            Log.e(TAG, "Fallback $label add failed", fallback.exceptionOrNull())
        }
        return false
    }

    private fun hideRejectBoxInternal() {
        safeRemoveViewImmediate(rejectOverlayView, "Reject Box")
        rejectOverlayView = null
        isRejectShown = false
        activeRejectRect = null
    }

    fun hide() {
        mainHandler.post {
            safeRemoveViewImmediate(orderOverlayView, "Main Order Box")
            orderOverlayView = null
            isOrderShown = false
            activeOrderRect = null

            hideRejectBoxInternal()
        }
    }

    fun setLocked(locked: Boolean) {
        mainHandler.post {
            isLocked = locked
            orderOverlayView?.setLocked(locked)
            updateFlags(orderParams, locked)
            val orderView = orderOverlayView
            if (isOrderShown && orderView != null && orderView.isAttachedToWindow) {
                safeUpdateViewLayout(orderView, orderParams, "Main Order Box lock state")
            }

            rejectOverlayView?.setLocked(locked)
            updateFlags(rejectParams, locked)
            val rejectView = rejectOverlayView
            if (isRejectShown && rejectView != null && rejectView.isAttachedToWindow) {
                safeUpdateViewLayout(rejectView, rejectParams, "Reject Box lock state")
            }
        }
    }

    private fun updateFlags(params: WindowManager.LayoutParams, locked: Boolean) {
        params.flags = if (locked) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }
    }

    inner class BoxOverlayView(
        context: Context,
        private val boxParams: WindowManager.LayoutParams,
        borderColor: Int,
        fillColor: Int,
        badgeColor: Int,
        private val unlockedBadgeAr: String,
        private val unlockedBadgeEn: String,
        private val minWidthPx: Int,
        private val minHeightPx: Int,
        private val onActiveRectUpdate: (Rect) -> Unit
    ) : View(context) {
        private val paint = Paint().apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = 6f
            isAntiAlias = true
        }
        private val fillPaint = Paint().apply {
            color = fillColor
            style = Paint.Style.FILL
        }
        private val cornerPaint = Paint().apply {
            color = borderColor
            style = Paint.Style.FILL
            isAntiAlias = true
        }
        private val textPaint = Paint().apply {
            color = Color.WHITE
            textSize = 28f
            isAntiAlias = true
            isFakeBoldText = true
        }
        private val badgePaint = Paint().apply {
            color = badgeColor
            style = Paint.Style.FILL
            isAntiAlias = true
        }

        private var locked = false
        var onRectSaveListener: ((Rect) -> Unit)? = null

        private var lastTouchX = 0f
        private var lastTouchY = 0f
        private var resizeMode = 0

        fun setLocked(l: Boolean) {
            locked = l
            paint.strokeWidth = if (locked) 4f else 8f
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(boxParams.width, boxParams.height)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()

            canvas.drawRect(0f, 0f, w, h, fillPaint)
            canvas.drawRect(0f, 0f, w, h, paint)

            val isArabic = isArabicLocale()
            if (!locked) {
                val handleRadius = 28f
                canvas.drawCircle(0f, 0f, handleRadius, cornerPaint)
                canvas.drawCircle(w, 0f, handleRadius, cornerPaint)
                canvas.drawCircle(0f, h, handleRadius, cornerPaint)
                canvas.drawCircle(w, h, handleRadius, cornerPaint)

                val badgeText = if (isArabic) unlockedBadgeAr else unlockedBadgeEn
                val badgeWidth = (textPaint.measureText(badgeText) + 28f).coerceAtMost((w - 20f).coerceAtLeast(90f))
                canvas.drawRoundRect(10f, 10f, 10f + badgeWidth, 60f, 12f, 12f, badgePaint)
                canvas.drawText(badgeText, 24f, 44f, textPaint)
            } else {
                val badgeText = if (isArabic) "مثبت" else "LOCKED"
                val badgeWidth = (textPaint.measureText(badgeText) + 28f).coerceAtMost((w - 20f).coerceAtLeast(80f))
                canvas.drawRoundRect(10f, 10f, 10f + badgeWidth, 56f, 12f, 12f, badgePaint)
                canvas.drawText(badgeText, 24f, 42f, textPaint)
            }
        }

        private fun saveCurrentRect() {
            val loc = intArrayOf(0, 0)
            getLocationOnScreen(loc)
            val sw = currentScreenWidth()
            val sh = currentScreenHeight()
            if (width > 0 && height > 0) {
                val left = maxOf(0, loc[0])
                val top = maxOf(0, loc[1])
                val right = minOf(sw, loc[0] + width)
                val bottom = minOf(sh, loc[1] + height)
                val rect = Rect(left, top, right, bottom)
                onRectSaveListener?.invoke(rect)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (locked) return false

            val x = event.rawX
            val y = event.rawY
            val w = width.toFloat()
            val h = height.toFloat()
            val sw = currentScreenWidth()
            val sh = currentScreenHeight()

            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = x
                    lastTouchY = y

                    val handleDist = minOf(72f, minOf(w, h) * 0.28f)
                    val lx = locX()
                    val ly = locY()
                    resizeMode = when {
                        x - lx < handleDist && y - ly < handleDist -> 1
                        lx + w - x < handleDist && y - ly < handleDist -> 2
                        x - lx < handleDist && ly + h - y < handleDist -> 3
                        lx + w - x < handleDist && ly + h - y < handleDist -> 4
                        else -> 5
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (x - lastTouchX).toInt()
                    val dy = (y - lastTouchY).toInt()
                    lastTouchX = x
                    lastTouchY = y

                    when (resizeMode) {
                        1 -> {
                            boxParams.width = (boxParams.width - dx).coerceIn(minWidthPx, sw) and 0xFFFE
                            boxParams.height = (boxParams.height - dy).coerceIn(minHeightPx, sh) and 0xFFFE
                            boxParams.x += dx
                            boxParams.y += dy
                        }
                        2 -> {
                            boxParams.width = (boxParams.width + dx).coerceIn(minWidthPx, sw) and 0xFFFE
                            boxParams.height = (boxParams.height - dy).coerceIn(minHeightPx, sh) and 0xFFFE
                            boxParams.y += dy
                        }
                        3 -> {
                            boxParams.width = (boxParams.width - dx).coerceIn(minWidthPx, sw) and 0xFFFE
                            boxParams.height = (boxParams.height + dy).coerceIn(minHeightPx, sh) and 0xFFFE
                            boxParams.x += dx
                        }
                        4 -> {
                            boxParams.width = (boxParams.width + dx).coerceIn(minWidthPx, sw) and 0xFFFE
                            boxParams.height = (boxParams.height + dy).coerceIn(minHeightPx, sh) and 0xFFFE
                        }
                        5 -> {
                            boxParams.x += dx
                            boxParams.y += dy
                        }
                    }

                    boxParams.x = boxParams.x.coerceIn(0, maxOf(0, sw - boxParams.width))
                    boxParams.y = boxParams.y.coerceIn(0, maxOf(0, sh - boxParams.height))
                    onActiveRectUpdate(
                        Rect(
                            boxParams.x,
                            boxParams.y,
                            boxParams.x + boxParams.width,
                            boxParams.y + boxParams.height
                        )
                    )

                    if (safeUpdateViewLayout(this, boxParams, "Capture Box touch move")) {
                        requestLayout()
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveCurrentRect()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        private fun locX(): Float {
            val loc = intArrayOf(0, 0)
            getLocationOnScreen(loc)
            return loc[0].toFloat()
        }

        private fun locY(): Float {
            val loc = intArrayOf(0, 0)
            getLocationOnScreen(loc)
            return loc[1].toFloat()
        }
    }
}

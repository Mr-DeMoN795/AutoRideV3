package com.example.extractor.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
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
import kotlinx.coroutines.CoroutineScope

class BoundingBoxOverlayManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onRectChanged: (Rect) -> Unit
) {
    companion object {
        private const val TAG = "OverlayMgr"
        private const val MIN_WIDTH_PX = 200
        private const val MIN_HEIGHT_PX = 150
    }

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayView: OverlayView? = null
    @Volatile
    private var isShown = false
    private var isLocked = false

    private fun currentScreenWidth(): Int = context.resources.displayMetrics.widthPixels.coerceAtLeast(400)
    private fun currentScreenHeight(): Int = context.resources.displayMetrics.heightPixels.coerceAtLeast(600)

    fun defaultCenteredRect(): Rect {
        val sw = currentScreenWidth()
        val sh = currentScreenHeight()
        val defaultW = (sw * 0.8f).toInt() and 0xFFFE
        val defaultH = (sh * 0.35f).toInt() and 0xFFFE
        val cx = (sw - defaultW) / 2
        val cy = (sh - defaultH) / 2
        return Rect(cx, cy, cx + defaultW, cy + defaultH)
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

    private var currentParams = WindowManager.LayoutParams(
        (currentScreenWidth() * 0.8f).toInt() and 0xFFFE,
        (currentScreenHeight() * 0.35f).toInt() and 0xFFFE,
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

    fun isShowing(): Boolean = isShown && overlayView?.isAttachedToWindow == true

    fun show(savedRect: Rect?, locked: Boolean) {
        mainHandler.post {
            Log.d(TAG, "show() called with savedRect=$savedRect, locked=$locked, isShown=$isShown")
            val isAccessibilityContext = context is AccessibilityService
            if (!isAccessibilityContext && !Settings.canDrawOverlays(context)) {
                Log.e(TAG, "Cannot show overlay: SYSTEM_ALERT_WINDOW permission not granted")
                return@post
            }

            isLocked = locked
            currentParams.type = preferredWindowType()
            updateFlags()

            val sw = currentScreenWidth()
            val sh = currentScreenHeight()
            val targetRect = if (savedRect != null && !savedRect.isEmpty && savedRect.width() >= MIN_WIDTH_PX && savedRect.height() >= MIN_HEIGHT_PX) {
                Rect(
                    maxOf(0, savedRect.left),
                    maxOf(0, savedRect.top),
                    minOf(sw, savedRect.right),
                    minOf(sh, savedRect.bottom)
                )
            } else {
                defaultCenteredRect()
            }

            val width = targetRect.width().coerceIn(MIN_WIDTH_PX, sw) and 0xFFFE
            val height = targetRect.height().coerceIn(MIN_HEIGHT_PX, sh) and 0xFFFE
            currentParams.width = width
            currentParams.height = height
            currentParams.x = targetRect.left.coerceIn(0, maxOf(0, sw - width))
            currentParams.y = targetRect.top.coerceIn(0, maxOf(0, sh - height))

            val existing = overlayView
            if (isShown && existing != null && existing.isAttachedToWindow) {
                existing.visibility = View.VISIBLE
                existing.setLocked(isLocked)
                try {
                    windowManager.updateViewLayout(existing, currentParams)
                    Log.d(TAG, "Updated existing overlay view layout")
                } catch (e: Exception) {
                    Log.e(TAG, "Error updating overlay layout", e)
                }
                return@post
            }

            if (existing != null) {
                try {
                    windowManager.removeViewImmediate(existing)
                } catch (_: Exception) {
                }
                overlayView = null
                isShown = false
            }

            val newView = OverlayView(context).apply {
                setLocked(isLocked)
                onRectSaveListener = { rect ->
                    if (!rect.isEmpty) {
                        onRectChanged(rect)
                    }
                }
            }
            overlayView = newView

            try {
                windowManager.addView(newView, currentParams)
                isShown = true
                Log.d(TAG, "Successfully added overlay view (type=${currentParams.type})")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to add overlay view with type=${currentParams.type}", e)
                if (currentParams.type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY &&
                    Settings.canDrawOverlays(context)
                ) {
                    currentParams.type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    } else {
                        @Suppress("DEPRECATION")
                        WindowManager.LayoutParams.TYPE_PHONE
                    }
                    try {
                        windowManager.addView(newView, currentParams)
                        isShown = true
                        Log.d(TAG, "Fallback overlay added with type=${currentParams.type}")
                        return@post
                    } catch (fallbackEx: Exception) {
                        Log.e(TAG, "Fallback overlay add failed", fallbackEx)
                    }
                }
                isShown = false
                overlayView = null
            }
        }
    }

    fun hide() {
        mainHandler.post {
            Log.d(TAG, "hide() called, isShown=$isShown")
            val view = overlayView ?: return@post
            try {
                windowManager.removeViewImmediate(view)
                Log.d(TAG, "Successfully removed overlay view")
            } catch (e: Exception) {
                Log.e(TAG, "Error removing overlay view", e)
            }
            overlayView = null
            isShown = false
        }
    }

    fun setLocked(locked: Boolean) {
        mainHandler.post {
            Log.d(TAG, "setLocked($locked)")
            isLocked = locked
            overlayView?.setLocked(locked)
            updateFlags()
            val view = overlayView
            if (isShown && view != null && view.isAttachedToWindow) {
                try {
                    windowManager.updateViewLayout(view, currentParams)
                } catch (e: Exception) {
                    Log.e(TAG, "Error updating layout on lock change", e)
                }
            }
        }
    }

    fun updateRect(rect: Rect) {
        if (rect.isEmpty || rect.width() < MIN_WIDTH_PX || rect.height() < MIN_HEIGHT_PX) return
        mainHandler.post {
            val sw = currentScreenWidth()
            val sh = currentScreenHeight()
            val width = rect.width().coerceIn(MIN_WIDTH_PX, sw) and 0xFFFE
            val height = rect.height().coerceIn(MIN_HEIGHT_PX, sh) and 0xFFFE
            currentParams.width = width
            currentParams.height = height
            currentParams.x = rect.left.coerceIn(0, maxOf(0, sw - width))
            currentParams.y = rect.top.coerceIn(0, maxOf(0, sh - height))
            val view = overlayView
            if (isShown && view != null && view.isAttachedToWindow) {
                try {
                    windowManager.updateViewLayout(view, currentParams)
                    view.invalidate()
                } catch (e: Exception) {
                    Log.e(TAG, "Error updating rect layout", e)
                }
            }
        }
    }

    fun resetToDefault(): Rect {
        val centered = defaultCenteredRect()
        updateRect(centered)
        return centered
    }

    private fun updateFlags() {
        currentParams.flags = if (isLocked) {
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

    inner class OverlayView(context: Context) : View(context) {
        private val paint = Paint().apply {
            color = android.graphics.Color.parseColor("#FF3D57")
            style = Paint.Style.STROKE
            strokeWidth = 6f
            isAntiAlias = true
        }
        private val fillPaint = Paint().apply {
            color = android.graphics.Color.parseColor("#22FF3D57")
            style = Paint.Style.FILL
        }
        private val cornerPaint = Paint().apply {
            color = android.graphics.Color.parseColor("#FF3D57")
            style = Paint.Style.FILL
            isAntiAlias = true
        }
        private val textPaint = Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = 30f
            isAntiAlias = true
            isFakeBoldText = true
        }
        private val badgePaint = Paint().apply {
            color = android.graphics.Color.parseColor("#DDFF3D57")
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
            setMeasuredDimension(currentParams.width, currentParams.height)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()

            canvas.drawRect(0f, 0f, w, h, fillPaint)
            canvas.drawRect(0f, 0f, w, h, paint)

            if (!locked) {
                val handleRadius = 32f
                canvas.drawCircle(0f, 0f, handleRadius, cornerPaint)
                canvas.drawCircle(w, 0f, handleRadius, cornerPaint)
                canvas.drawCircle(0f, h, handleRadius, cornerPaint)
                canvas.drawCircle(w, h, handleRadius, cornerPaint)

                canvas.drawRoundRect(12f, 12f, 390f, 68f, 12f, 12f, badgePaint)
                canvas.drawText("CAPTURE ZONE (DRAG)", 28f, 50f, textPaint)
            } else {
                canvas.drawRoundRect(12f, 12f, 180f, 60f, 12f, 12f, badgePaint)
                canvas.drawText("LOCKED", 28f, 46f, textPaint)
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

                    val handleDist = 80f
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
                            currentParams.width = (currentParams.width - dx).coerceIn(MIN_WIDTH_PX, sw) and 0xFFFE
                            currentParams.height = (currentParams.height - dy).coerceIn(MIN_HEIGHT_PX, sh) and 0xFFFE
                            currentParams.x += dx
                            currentParams.y += dy
                        }
                        2 -> {
                            currentParams.width = (currentParams.width + dx).coerceIn(MIN_WIDTH_PX, sw) and 0xFFFE
                            currentParams.height = (currentParams.height - dy).coerceIn(MIN_HEIGHT_PX, sh) and 0xFFFE
                            currentParams.y += dy
                        }
                        3 -> {
                            currentParams.width = (currentParams.width - dx).coerceIn(MIN_WIDTH_PX, sw) and 0xFFFE
                            currentParams.height = (currentParams.height + dy).coerceIn(MIN_HEIGHT_PX, sh) and 0xFFFE
                            currentParams.x += dx
                        }
                        4 -> {
                            currentParams.width = (currentParams.width + dx).coerceIn(MIN_WIDTH_PX, sw) and 0xFFFE
                            currentParams.height = (currentParams.height + dy).coerceIn(MIN_HEIGHT_PX, sh) and 0xFFFE
                        }
                        5 -> {
                            currentParams.x += dx
                            currentParams.y += dy
                        }
                    }

                    currentParams.x = currentParams.x.coerceIn(0, maxOf(0, sw - currentParams.width))
                    currentParams.y = currentParams.y.coerceIn(0, maxOf(0, sh - currentParams.height))

                    try {
                        windowManager.updateViewLayout(this, currentParams)
                        requestLayout()
                        invalidate()
                    } catch (e: Exception) {
                        Log.e(TAG, "Error updating layout during touch move", e)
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

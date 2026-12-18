package com.example.extractor.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import com.example.extractor.data.AppDatabase
import com.example.extractor.data.CaptureRepository
import com.example.extractor.data.PreferencesManager
import com.example.extractor.domain.CaptureValidator
import com.example.extractor.domain.NodeTreeParser
import com.example.extractor.model.AutoClickMode
import com.example.extractor.model.BoundingBoxPx
import com.example.extractor.model.ButtonElementDetail
import com.example.extractor.model.NodeSnapshot
import com.example.extractor.overlay.BoundingBoxOverlayManager
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class ExtractorAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "ExtractorService"
        private const val AUTO_CLICK_COOLDOWN_MS = 1500L
    }

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught coroutine exception in ExtractorService", throwable)
    }
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Default + serviceJob + exceptionHandler)
    private lateinit var preferencesManager: PreferencesManager
    private lateinit var captureRepository: CaptureRepository
    private lateinit var overlayManager: BoundingBoxOverlayManager
    private val validator = CaptureValidator()
    private val textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    @Volatile
    private var serviceConnected = false
    @Volatile
    private var masterEnabled = false
    @Volatile
    private var autoRejectBelowTwo = true
    @Volatile
    private var autoClickMode = AutoClickMode.NONE
    @Volatile
    private var targetPackage = ""
    @Volatile
    private var boxRect = Rect(100, 300, 980, 1100)
    @Volatile
    private var isLocked = false

    @Volatile
    private var lastAutoClickTimestamp = 0L

    private val isProcessing = AtomicBoolean(false)
    private var lastValidCaptureTimestamp = System.currentTimeMillis()
    private var lastDebugDumpTimestamp = 0L
    private val watchdogHandler = Handler(Looper.getMainLooper())
    private var currentTier = "TIER_1_SEMANTIC"

    private val watchdogRunnable = object : Runnable {
        override fun run() {
            serviceScope.launch {
                if (masterEnabled) {
                    val elapsed = System.currentTimeMillis() - lastValidCaptureTimestamp
                    if (elapsed >= 300_000 && currentTier == "TIER_1_SEMANTIC") {
                        currentTier = "TIER_2_DEEP_WINDOWS"
                        updateServiceFlagsForTier2(true)
                    } else if (elapsed >= 420_000 && currentTier == "TIER_2_DEEP_WINDOWS") {
                        currentTier = "TIER_3_OCR_FALLBACK"
                        triggerOcrFallback()
                    }
                }
            }
            watchdogHandler.postDelayed(this, 15_000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceConnected = true
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
            AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        serviceInfo = info

        if (::overlayManager.isInitialized && masterEnabled) {
            overlayManager.show(boxRect, isLocked)
            startContinuousScanning()
        }
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        serviceConnected = false
        if (::overlayManager.isInitialized) {
            overlayManager.hide()
        }
        return super.onUnbind(intent)
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "onCreate()")
        preferencesManager = PreferencesManager(this)
        val db = AppDatabase.getDatabase(this)
        captureRepository = CaptureRepository(this, db.captureDao())
        overlayManager = BoundingBoxOverlayManager(this, serviceScope) { newRect ->
            boxRect = newRect
            serviceScope.launch {
                preferencesManager.setBoxRect(newRect)
            }
        }
        boxRect = overlayManager.defaultCenteredRect()

        serviceScope.launch {
            launch {
                preferencesManager.masterSwitchFlow.collect { enabled ->
                    Log.d(TAG, "Master switch collected: $enabled (connected=$serviceConnected)")
                    masterEnabled = enabled
                    if (enabled) {
                        lastValidCaptureTimestamp = System.currentTimeMillis()
                        if (serviceConnected) {
                            overlayManager.show(boxRect, isLocked)
                        }
                        startContinuousScanning()
                    } else {
                        overlayManager.hide()
                        stopContinuousScanning()
                    }
                }
            }
            launch {
                preferencesManager.autoRejectBelowTwoFlow.collect { enabled ->
                    autoRejectBelowTwo = enabled
                }
            }
            launch {
                preferencesManager.autoClickModeFlow.collect { mode ->
                    autoClickMode = mode
                }
            }
            launch {
                preferencesManager.targetPackageFlow.collect { pkg ->
                    Log.d(TAG, "Target package collected: $pkg")
                    targetPackage = pkg
                    if (masterEnabled) {
                        lastValidCaptureTimestamp = System.currentTimeMillis()
                        startContinuousScanning()
                    }
                }
            }
            launch {
                preferencesManager.isBoxLockedFlow.collect { locked ->
                    isLocked = locked
                    overlayManager.setLocked(locked)
                }
            }
            launch {
                preferencesManager.boxRectFlow.collect { rect ->
                    if (rect != null && !rect.isEmpty) {
                        boxRect = rect
                        overlayManager.updateRect(rect)
                    } else {
                        val centered = overlayManager.resetToDefault()
                        boxRect = centered
                    }
                }
            }
        }

        watchdogHandler.postDelayed(watchdogRunnable, 15_000)
    }

    private var scanJob: Job? = null

    private fun startContinuousScanning() {
        if (scanJob?.isActive == true) return
        scanJob = serviceScope.launch {
            while (isActive) {
                delay(750L)
                if (masterEnabled && serviceConnected) {
                    if (!overlayManager.isShowing()) {
                        overlayManager.show(boxRect, isLocked)
                    }
                    if (isProcessing.compareAndSet(false, true)) {
                        try {
                            processActiveWindow(currentTier)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            Log.e(TAG, "Error in processActiveWindow", t)
                        } finally {
                            isProcessing.set(false)
                        }
                    }
                }
            }
        }
    }

    private fun stopContinuousScanning() {
        scanJob?.cancel()
        scanJob = null
    }

    private var lastOverlayCheckTimestamp = 0L
    private var lastEventScanTimestamp = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val now = System.currentTimeMillis()
        if (now - lastOverlayCheckTimestamp >= 500L &&
            masterEnabled &&
            serviceConnected &&
            ::overlayManager.isInitialized &&
            !overlayManager.isShowing()
        ) {
            lastOverlayCheckTimestamp = now
            overlayManager.show(boxRect, isLocked)
        }

        if (masterEnabled && serviceConnected && event != null) {
            val eventPkg = event.packageName?.toString() ?: ""
            val matchesTarget = eventPkg != packageName &&
                (targetPackage.isBlank() || eventPkg == targetPackage || eventPkg.contains(targetPackage) || targetPackage.contains(eventPkg))
            if (matchesTarget && now - lastEventScanTimestamp >= 150L) {
                lastEventScanTimestamp = now
                if (isProcessing.compareAndSet(false, true)) {
                    serviceScope.launch {
                        try {
                            processActiveWindow(currentTier)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            Log.e(TAG, "Error in event-triggered scan", t)
                        } finally {
                            isProcessing.set(false)
                        }
                    }
                }
            }
        }
    }

    private suspend fun processActiveWindow(tier: String) {
        val readStartNs = System.nanoTime()
        val allSnaps = mutableListOf<NodeSnapshot>()
        val parsedWindowIds = mutableSetOf<Int>()
        val wList = try {
            windows ?: emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Error getting windows", e)
            emptyList()
        }
        val winSize = wList.size
        val winDetails = buildString {
            for (window in wList) {
                var rootNode: AccessibilityNodeInfo? = null
                try {
                    rootNode = window.root
                    if (rootNode != null) {
                        val pkg = rootNode.packageName?.toString() ?: ""
                        append("[type=${window.type}, layer=${window.layer}, pkg=$pkg] ")
                        parsedWindowIds.add(rootNode.windowId)
                        if (pkg != packageName && (targetPackage.isBlank() || pkg == targetPackage || pkg.contains(targetPackage) || targetPackage.contains(pkg))) {
                            allSnaps.addAll(NodeTreeParser.parseTree(rootNode))
                            rootNode = null
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error parsing window root", e)
                } finally {
                    if (rootNode != null && Build.VERSION.SDK_INT < 33) {
                        try {
                            rootNode.recycle()
                        } catch (_: Exception) {
                        }
                    }
                    try {
                        if (Build.VERSION.SDK_INT < 33) {
                            @Suppress("DEPRECATION")
                            window.recycle()
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }

        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        }
        val rootPkg = try {
            root?.packageName?.toString() ?: "null"
        } catch (_: Exception) {
            "null"
        }
        if (root != null) {
            var rootConsumed = false
            try {
                if (!parsedWindowIds.contains(root.windowId)) {
                    val pkg = root.packageName?.toString() ?: ""
                    if (pkg != packageName && (targetPackage.isBlank() || pkg == targetPackage || pkg.contains(targetPackage) || targetPackage.contains(pkg))) {
                        allSnaps.addAll(NodeTreeParser.parseTree(root))
                        rootConsumed = true
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error parsing rootInActiveWindow", e)
            } finally {
                if (!rootConsumed && Build.VERSION.SDK_INT < 33) {
                    try {
                        root.recycle()
                    } catch (_: Exception) {
                    }
                }
            }
        }

        Log.d("ScanDiag", "rootPkg=$rootPkg winCount=$winSize windows=[$winDetails] totalCollectedNodes=${allSnaps.size}")

        val now = System.currentTimeMillis()
        if (now - lastDebugDumpTimestamp >= 2000L && masterEnabled && targetPackage.isNotBlank()) {
            lastDebugDumpTimestamp = now
            val distinctIds = allSnaps.mapNotNull { it.viewIdResourceName }.distinct()
            val distinctTexts = allSnaps.mapNotNull { it.text?.take(40) ?: it.contentDescription?.take(40) }.filter { it.isNotBlank() }.distinct()
            Log.d("DebugDump", "--- NODE TREE DUMP (target=$targetPackage) ---")
            Log.d("DebugDump", "Distinct ViewIds: $distinctIds")
            Log.d("DebugDump", "Distinct Texts/Desc: $distinctTexts")
        }

        if (allSnaps.isEmpty()) {
            validator.onNoOfferDetected()
            return
        }

        val result = NodeTreeParser.extractTransactionElements(allSnaps, boxRect)
        val readDurationMs = ((System.nanoTime() - readStartNs) / 1_000_000L).coerceAtLeast(1L)

        if (result == null) {
            validator.onNoOfferDetected()
            if (targetPackage.isNotBlank()) {
                val samples = allSnaps.take(15).joinToString(separator = "\n  ") {
                    "id=${it.viewIdResourceName} text='${it.text}' desc='${it.contentDescription}' clickable=${it.isClickable} bounds=${it.boundsInScreen}"
                }
                Log.d("CaptureDiag", "Extraction returned NULL for target=$targetPackage. Sample nodes (up to 15):\n  $samples")
            }
            return
        }

        val parsedPrice = NodeTreeParser.parsePriceAmount(result.price.text)
        val effectiveAction = resolveAutoClickAction(parsedPrice)
        val actionTaken = when (effectiveAction) {
            AutoClickMode.AUTO_ACCEPT -> "AUTO_ACCEPTED"
            AutoClickMode.AUTO_REJECT -> "AUTO_REJECTED"
            AutoClickMode.NONE -> "CAPTURED"
        }

        val record = validator.validateAndBuildRecord(
            targetPackage = targetPackage.ifBlank { rootPkg.takeIf { it != "null" } ?: "unknown.provider" },
            extractionTier = tier,
            boxRect = boxRect,
            result = result,
            readDurationMs = readDurationMs,
            actionTaken = actionTaken
        )
        if (record != null) {
            captureRepository.saveCapture(record)
            lastValidCaptureTimestamp = System.currentTimeMillis()
            Log.d(TAG, "Successfully captured and saved record: ${record.captureId} (${record.nodeType}, ${record.readDurationMs}ms, $actionTaken)")
            when (effectiveAction) {
                AutoClickMode.AUTO_ACCEPT -> performHumanTap(
                    buttonDetail = record.elements.acceptButton,
                    redBoundingBoxPx = record.redBoundingBoxPx,
                    isRejectTarget = false
                )
                AutoClickMode.AUTO_REJECT -> performHumanTap(
                    buttonDetail = record.elements.rejectButton,
                    redBoundingBoxPx = record.redBoundingBoxPx,
                    isRejectTarget = true
                )
                AutoClickMode.NONE -> Unit
            }
            if (currentTier != "TIER_1_SEMANTIC") {
                currentTier = "TIER_1_SEMANTIC"
                updateServiceFlagsForTier2(false)
            }
        }
    }

    private fun resolveAutoClickAction(parsedPrice: Double?): AutoClickMode {
        return if (autoRejectBelowTwo && parsedPrice != null && parsedPrice < 2.0) {
            AutoClickMode.AUTO_REJECT
        } else {
            autoClickMode
        }
    }

    private fun getScreenDimensions(): Pair<Int, Int> {
        return try {
            val wm = getSystemService(WINDOW_SERVICE) as? WindowManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
                val bounds = wm.currentWindowMetrics.bounds
                bounds.width().coerceAtLeast(100) to bounds.height().coerceAtLeast(100)
            } else {
                val dm = resources.displayMetrics
                dm.widthPixels.coerceAtLeast(100) to dm.heightPixels.coerceAtLeast(100)
            }
        } catch (_: Exception) {
            val dm = resources.displayMetrics
            dm.widthPixels.coerceAtLeast(100) to dm.heightPixels.coerceAtLeast(100)
        }
    }

    private fun performHumanTap(
        buttonDetail: ButtonElementDetail,
        redBoundingBoxPx: BoundingBoxPx? = null,
        isRejectTarget: Boolean = buttonDetail.resourceId?.contains("reject", ignoreCase = true) == true
    ): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastAutoClickTimestamp < AUTO_CLICK_COOLDOWN_MS) {
            Log.d(TAG, "[AutoClick] Skipped due to ${AUTO_CLICK_COOLDOWN_MS}ms post-click cooldown")
            return false
        }

        val (screenWidth, screenHeight) = getScreenDimensions()
        val isSyntheticPlaceholder = buttonDetail.resourceId == "fallback_accept" ||
            buttonDetail.resourceId == "fallback_reject"
        val tapPoint = if (!isSyntheticPlaceholder) {
            NodeTreeParser.computeHumanTapPoint(
                bounds = buttonDetail.boundsPx,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                redBoundingBoxPx = redBoundingBoxPx
            )
        } else {
            null
        }

        if (tapPoint != null) {
            val (tapX, tapY) = tapPoint
            val durationMs = (35..55).random().toLong()
            val dispatched = dispatchHumanGesture(tapX, tapY, durationMs)
            Log.d(
                TAG,
                "[AutoClick] rawBoundsPx=${buttonDetail.boundsPx} redBoundingBoxPx=$redBoundingBoxPx screen=${screenWidth}x${screenHeight} computedTap=($tapX,$tapY) dispatchGestureSucceeded=$dispatched"
            )
            if (dispatched) {
                lastAutoClickTimestamp = now
                return true
            }
            Log.w(
                TAG,
                "[AutoClick] method=GESTURE coords=($tapX,$tapY) dispatchGesture returned false, falling back to ACTION_CLICK"
            )
        } else {
            Log.d(
                TAG,
                "[AutoClick] rawBoundsPx=${buttonDetail.boundsPx} redBoundingBoxPx=$redBoundingBoxPx computedTap=null dispatchGestureSucceeded=false, falling back to ACTION_CLICK"
            )
        }

        val clickedCoords = tryClickLiveButtonNode(buttonDetail, isRejectTarget)
        if (clickedCoords != null) {
            val clampedX = clickedCoords.first.coerceIn(8, maxOf(8, screenWidth - 8))
            val clampedY = clickedCoords.second.coerceIn(8, maxOf(8, screenHeight - 8))
            lastAutoClickTimestamp = now
            Log.d(
                TAG,
                "[AutoClick] method=ACTION_CLICK rawBoundsPx=${buttonDetail.boundsPx} coords=($clampedX,$clampedY) result=onCompleted"
            )
            return true
        }
        Log.w(
            TAG,
            "[AutoClick] method=ACTION_CLICK rawBoundsPx=${buttonDetail.boundsPx} coords=(${buttonDetail.boundsPx.left.coerceIn(8, maxOf(8, screenWidth - 8))},${buttonDetail.boundsPx.top.coerceIn(8, maxOf(8, screenHeight - 8))}) result=onCancelled"
        )
        return false
    }

    private fun dispatchHumanGesture(tapX: Float, tapY: Float, durationMs: Long): Boolean {
        if (tapX < 0f || tapY < 0f) return false
        return try {
            val path = Path().apply { moveTo(tapX, tapY) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        Log.d(
                            TAG,
                            "[AutoClick] method=GESTURE coords=($tapX,$tapY) duration=${durationMs}ms result=onCompleted"
                        )
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        Log.w(
                            TAG,
                            "[AutoClick] method=GESTURE coords=($tapX,$tapY) duration=${durationMs}ms result=onCancelled"
                        )
                    }
                },
                watchdogHandler
            )
        } catch (e: Exception) {
            Log.e(TAG, "[AutoClick] method=GESTURE coords=($tapX,$tapY) failed", e)
            false
        }
    }

    private fun tryClickLiveButtonNode(
        buttonDetail: ButtonElementDetail,
        isRejectTarget: Boolean
    ): Pair<Int, Int>? {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        val wList = try { windows ?: emptyList() } catch (_: Exception) { emptyList() }
        for (w in wList) {
            try {
                val r = w.root
                if (r != null) {
                    val pkg = r.packageName?.toString() ?: ""
                    if (pkg != packageName && (targetPackage.isBlank() || pkg == targetPackage || pkg.contains(targetPackage) || targetPackage.contains(pkg))) {
                        roots.add(r)
                    } else if (Build.VERSION.SDK_INT < 33) {
                        try { r.recycle() } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (Build.VERSION.SDK_INT < 33) {
                    try { @Suppress("DEPRECATION") w.recycle() } catch (_: Exception) {}
                }
            }
        }
        if (roots.isEmpty()) {
            try {
                val active = rootInActiveWindow
                if (active != null) {
                    val pkg = active.packageName?.toString() ?: ""
                    if (pkg != packageName && (targetPackage.isBlank() || pkg == targetPackage || pkg.contains(targetPackage) || targetPackage.contains(pkg))) {
                        roots.add(active)
                    } else if (Build.VERSION.SDK_INT < 33) {
                        try { active.recycle() } catch (_: Exception) {}
                    }
                }
            } catch (_: Exception) {}
        }

        var clickedCoords: Pair<Int, Int>? = null
        val targetResId = buttonDetail.resourceId?.takeUnless {
            it == "fallback_accept" || it == "fallback_reject" || it == "ocr_accept" || it == "ocr_reject"
        }
        val targetText = buttonDetail.text.trim()
            .takeUnless { it == "Accept button found text label" || it == "Reject button found text label" }
        val targetBounds = Rect(
            buttonDetail.boundsPx.left,
            buttonDetail.boundsPx.top,
            buttonDetail.boundsPx.right,
            buttonDetail.boundsPx.bottom
        )

        for (root in roots) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var visited = 0
            while (queue.isNotEmpty() && visited < 2000 && clickedCoords == null) {
                val node = queue.poll() ?: continue
                visited++
                try {
                    val count = node.childCount
                    for (i in 0 until count) {
                        val child = try { node.getChild(i) } catch (_: Exception) { null }
                        if (child != null) queue.add(child)
                    }

                    if (!node.isVisibleToUser || !node.isEnabled) continue
                    val bounds = Rect()
                    node.getBoundsInScreen(bounds)
                    if (bounds.isEmpty) continue

                    val resId = node.viewIdResourceName
                    val text = node.text?.toString()?.trim()
                    val desc = node.contentDescription?.toString()?.trim()

                    val matchesId = !targetResId.isNullOrBlank() && resId == targetResId
                    val matchesBounds = !targetBounds.isEmpty && bounds == targetBounds
                    val matchesText = !targetText.isNullOrBlank() &&
                        (text.equals(targetText, ignoreCase = true) || desc.equals(targetText, ignoreCase = true))
                    val matchesSemantic = if (isRejectTarget) {
                        NodeTreeParser.isRejectCandidate(text, desc, resId, node.isClickable, bounds)
                    } else {
                        NodeTreeParser.isAcceptCandidate(text, desc, resId, node.isClickable)
                    }

                    if (matchesId || matchesBounds || matchesText || matchesSemantic) {
                        if (performClickOrParent(node)) {
                            clickedCoords = bounds.centerX() to bounds.centerY()
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    if (Build.VERSION.SDK_INT < 33) {
                        try { node.recycle() } catch (_: Exception) {}
                    }
                }
            }
            if (Build.VERSION.SDK_INT < 33) {
                while (queue.isNotEmpty()) {
                    val rem = queue.poll() ?: continue
                    try { rem.recycle() } catch (_: Exception) {}
                }
            }
        }
        return clickedCoords
    }

    private fun performClickOrParent(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        var parent = try { node.parent } catch (_: Exception) { null }
        var depth = 0
        while (parent != null && depth < 5) {
            var next: AccessibilityNodeInfo? = null
            try {
                if (parent.isVisibleToUser && parent.isEnabled && parent.isClickable) {
                    if (parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true
                    }
                }
                next = parent.parent
                depth++
            } catch (_: Exception) {
                break
            } finally {
                if (Build.VERSION.SDK_INT < 33) {
                    try { parent.recycle() } catch (_: Exception) {}
                }
            }
            parent = next
        }
        return false
    }

    private fun updateServiceFlagsForTier2(includeNotImportant: Boolean) {
        val info = serviceInfo ?: return
        info.flags = if (includeNotImportant) {
            info.flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        } else {
            info.flags and AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS.inv()
        }
        serviceInfo = info
    }

    private fun triggerOcrFallback() {
        if (Build.VERSION.SDK_INT < 30) return
        val ocrStartNs = System.nanoTime()
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                val hardwareBuffer = screenshot.hardwareBuffer
                val colorSpace = screenshot.colorSpace
                val bitmap = try {
                    Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to wrap hardware buffer", e)
                    null
                }
                if (bitmap != null) {
                    val softwareBitmap = try {
                        bitmap.copy(Bitmap.Config.ARGB_8888, false)
                    } catch (e: Throwable) {
                        Log.e(TAG, "Failed to copy screenshot bitmap", e)
                        null
                    } finally {
                        bitmap.recycle()
                        try {
                            hardwareBuffer.close()
                        } catch (_: Exception) {
                        }
                    }
                    if (softwareBitmap == null) return

                    val left = maxOf(0, boxRect.left)
                    val top = maxOf(0, boxRect.top)
                    val width = minOf(softwareBitmap.width - left, boxRect.width())
                    val height = minOf(softwareBitmap.height - top, boxRect.height())

                    if (width > 0 && height > 0) {
                        val croppedBitmap = Bitmap.createBitmap(softwareBitmap, left, top, width, height)
                        softwareBitmap.recycle()

                        val image = InputImage.fromBitmap(croppedBitmap, 0)
                        textRecognizer.process(image)
                            .addOnSuccessListener { visionText ->
                                croppedBitmap.recycle()
                                val rawOcr = visionText.text ?: ""
                                val lines = rawOcr.lines()
                                    .map { it.trim() }
                                    .filter { it.isNotBlank() }
                                    .filter { line ->
                                        val l = line.lowercase()
                                        !l.contains("locked") && !l.contains("capture zone") && !l.contains("drag") && !l.contains("capture")
                                    }

                                var foundPrice: String? = null
                                var foundEta: String? = null
                                var foundLocation = "N/A"
                                var foundAccept = "Accept"
                                var foundReject = "Reject"
                                var foundAcceptScreenBounds: Rect? = null
                                var foundRejectScreenBounds: Rect? = null

                                for (block in visionText.textBlocks) {
                                    for (textLine in block.lines) {
                                        val line = textLine.text.trim()
                                        if (line.isBlank()) continue
                                        val l = line.lowercase()
                                        if (l.contains("locked") || l.contains("capture zone") || l.contains("drag") || l.contains("capture")) {
                                            continue
                                        }
                                        if (foundPrice == null && (l.contains("jod") || l.contains("jd") || l.contains("د.أ") || l.contains("دينار") || l.contains("$") || Regex("""\b\d+(\.\d{1,3})?\s*(jd|jod|\$|دينار)\b""").containsMatchIn(l))) {
                                            foundPrice = line
                                        } else if (foundEta == null && (l.contains("min") || l.contains("minute") || l.contains("دقيقة") || l.contains("دقائق") || Regex("""\b\d+\s*(m|min|د)\b""").containsMatchIn(l))) {
                                            foundEta = line
                                        } else if (l.contains("قبول") || l.contains("accept") || l.contains("موافق")) {
                                            foundAccept = line
                                            textLine.boundingBox?.let { box ->
                                                foundAcceptScreenBounds = Rect(
                                                    box.left + left,
                                                    box.top + top,
                                                    box.right + left,
                                                    box.bottom + top
                                                )
                                            }
                                        } else if (l.contains("رفض") || l.contains("decline") || l.contains("cancel") || l.contains("إغلاق") || l.contains("إلغاء") || l.contains("الغاء") || l.contains("close")) {
                                            foundReject = line
                                            textLine.boundingBox?.let { box ->
                                                foundRejectScreenBounds = Rect(
                                                    box.left + left,
                                                    box.top + top,
                                                    box.right + left,
                                                    box.bottom + top
                                                )
                                            }
                                        } else if (foundLocation == "N/A" && (l.contains("km") || l.contains("كم") || l.contains("m") || l.contains("متر") || l.length > 6)) {
                                            foundLocation = line
                                        }
                                    }
                                }

                                if (foundPrice != null && foundEta != null) {
                                    val ocrDurationMs = ((System.nanoTime() - ocrStartNs) / 1_000_000L).coerceAtLeast(1L)
                                    val parsedOcrPrice = NodeTreeParser.parsePriceAmount(foundPrice)
                                    val effectiveAction = resolveAutoClickAction(parsedOcrPrice)
                                    val actionTaken = when (effectiveAction) {
                                        AutoClickMode.AUTO_ACCEPT -> "AUTO_ACCEPTED"
                                        AutoClickMode.AUTO_REJECT -> "AUTO_REJECTED"
                                        AutoClickMode.NONE -> "CAPTURED"
                                    }
                                    val record = validator.validateAndBuildOcrRecord(
                                        targetPackage = targetPackage.ifBlank { "unknown.provider" },
                                        boxRect = boxRect,
                                        priceText = foundPrice,
                                        etaText = foundEta,
                                        locationText = foundLocation,
                                        acceptText = foundAccept,
                                        rejectText = foundReject,
                                        readDurationMs = ocrDurationMs,
                                        actionTaken = actionTaken,
                                        acceptBounds = foundAcceptScreenBounds,
                                        rejectBounds = foundRejectScreenBounds
                                    )
                                    if (record != null) {
                                        serviceScope.launch {
                                            captureRepository.saveCapture(record)
                                            lastValidCaptureTimestamp = System.currentTimeMillis()
                                            currentTier = "TIER_1_SEMANTIC"
                                            when (effectiveAction) {
                                                AutoClickMode.AUTO_ACCEPT -> performHumanTap(
                                                    buttonDetail = record.elements.acceptButton,
                                                    redBoundingBoxPx = record.redBoundingBoxPx,
                                                    isRejectTarget = false
                                                )
                                                AutoClickMode.AUTO_REJECT -> performHumanTap(
                                                    buttonDetail = record.elements.rejectButton,
                                                    redBoundingBoxPx = record.redBoundingBoxPx,
                                                    isRejectTarget = true
                                                )
                                                AutoClickMode.NONE -> Unit
                                            }
                                        }
                                    }
                                }
                            }
                            .addOnFailureListener {
                                croppedBitmap.recycle()
                            }
                    } else {
                        softwareBitmap.recycle()
                    }
                } else {
                    try {
                        hardwareBuffer.close()
                    } catch (_: Exception) {
                    }
                }
            }

            override fun onFailure(errorCode: Int) {}
        })
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "onDestroy()")
        serviceConnected = false
        overlayManager.hide()
        stopContinuousScanning()
        watchdogHandler.removeCallbacks(watchdogRunnable)
        serviceJob.cancel()
    }
}

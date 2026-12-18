package com.example.extractor.domain

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.extractor.model.BoundingBoxPx
import com.example.extractor.model.NodeSnapshot
import java.util.ArrayDeque
import kotlin.random.Random

object NodeTreeParser {

    private const val MAX_TRAVERSED_NODES = 3000

    fun parseTree(rootNode: AccessibilityNodeInfo?): List<NodeSnapshot> {
        val snapshots = mutableListOf<NodeSnapshot>()
        if (rootNode == null) return snapshots

        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        queue.add(rootNode to false)
        var visitedCount = 0

        while (queue.isNotEmpty() && visitedCount < MAX_TRAVERSED_NODES) {
            val (node, parentIsCompose) = queue.poll() ?: continue
            visitedCount++
            try {
                val isVisible = node.isVisibleToUser
                val isEnabled = node.isEnabled

                val className = node.className?.toString()
                val viewId = node.viewIdResourceName
                val isComposeHere = parentIsCompose ||
                    (className?.contains("compose", ignoreCase = true) == true) ||
                    (viewId?.startsWith("compose", ignoreCase = true) == true)

                val bounds = Rect()
                node.getBoundsInScreen(bounds)

                val count = node.childCount
                for (i in 0 until count) {
                    val child = try {
                        node.getChild(i)
                    } catch (_: Exception) {
                        null
                    }
                    if (child != null) {
                        queue.add(child to isComposeHere)
                    }
                }

                if (bounds.isEmpty) continue

                val text = node.text?.toString()
                val contentDesc = node.contentDescription?.toString()
                val isClickable = node.isClickable || isClickableAncestor(node)
                val windowId = node.windowId

                if (!text.isNullOrBlank() || !contentDesc.isNullOrBlank() || !viewId.isNullOrBlank() || isClickable) {
                    snapshots.add(
                        NodeSnapshot(
                            text = text ?: contentDesc,
                            contentDescription = contentDesc,
                            viewIdResourceName = viewId,
                            className = className,
                            boundsInScreen = bounds,
                            isClickable = isClickable,
                            windowId = windowId,
                            isVisibleToUser = isVisible,
                            isEnabled = isEnabled,
                            isComposeNode = isComposeHere
                        )
                    )
                }
            } catch (_: Exception) {
                // Skip individual malformed/stale accessibility nodes without crashing service
            } finally {
                if (android.os.Build.VERSION.SDK_INT < 33) {
                    try {
                        node.recycle()
                    } catch (_: Exception) {
                    }
                }
            }
        }

        if (android.os.Build.VERSION.SDK_INT < 33) {
            while (queue.isNotEmpty()) {
                val (remaining, _) = queue.poll() ?: continue
                try {
                    remaining.recycle()
                } catch (_: Exception) {
                }
            }
        }

        return snapshots
    }

    private fun isClickableAncestor(node: AccessibilityNodeInfo): Boolean {
        var parent = try {
            node.parent
        } catch (_: Exception) {
            null
        }
        var depth = 0
        while (parent != null && depth < 6) {
            var nextParent: AccessibilityNodeInfo? = null
            try {
                if (parent.isVisibleToUser && parent.isEnabled && parent.isClickable) {
                    return true
                }
                nextParent = parent.parent
                depth++
            } catch (_: Exception) {
                break
            } finally {
                if (android.os.Build.VERSION.SDK_INT < 33) {
                    try {
                        parent.recycle()
                    } catch (_: Exception) {
                    }
                }
            }
            parent = nextParent
        }
        return false
    }

    private val INVISIBLE_MARKS_REGEX = Regex("[\u200e\u200f\u202a-\u202e]")

    fun normalizeVisibleText(str: String): String {
        return str
            .replace(INVISIBLE_MARKS_REGEX, "")
            .replace('\u00a0', ' ')
            .trim()
    }

    private fun normalize(str: String): String {
        return normalizeVisibleText(str)
    }

    fun extractTransactionElements(
        snapshots: List<NodeSnapshot>,
        captureRect: Rect
    ): ExtractedElementsResult? {
        val visibleSnapshots = snapshots.filter { it.isVisibleToUser && it.isEnabled }
        val (insideSnapshots, outsideSnapshots) = visibleSnapshots.partition { s ->
            Rect.intersects(captureRect, s.boundsInScreen) ||
                captureRect.contains(s.boundsInScreen.centerX(), s.boundsInScreen.centerY())
        }

        var priceNode: NodeSnapshot? = null
        var etaNode: NodeSnapshot? = null
        var locationNode: NodeSnapshot? = null
        var acceptNode: NodeSnapshot? = null
        var rejectNode: NodeSnapshot? = null
        var rejectScope = "INSIDE_BOX"

        // 1. Prioritize insideSnapshots for price, ETA, location, and buttons
        for (node in insideSnapshots) {
            val rawOrDesc = node.text ?: node.contentDescription ?: ""
            val text = normalize(rawOrDesc).lowercase()
            val resId = node.viewIdResourceName?.lowercase() ?: ""

            val isCarTypeNode = resId.contains("cartype") || resId.contains("vehicle") || resId.contains("car_type") ||
                text.contains("إيكو") || text.contains("لايت") || text.contains("جيني") || text.contains("بزنس") ||
                text.contains("eco") || text.contains("business")

            if (priceNode == null && isPriceMatch(text, resId)) {
                priceNode = node
            } else if (etaNode == null && isEtaMatch(text, resId)) {
                etaNode = node
            } else if (acceptNode == null && isAcceptMatch(text, resId, node.isClickable)) {
                acceptNode = node
            } else if (rejectNode == null && isRejectMatch(text, resId, node.isClickable, node.boundsInScreen)) {
                rejectNode = node
                rejectScope = "INSIDE_BOX"
            } else if (locationNode == null && !isCarTypeNode && isLocationMatch(text, resId)) {
                locationNode = node
            }
        }

        // 2. Fallback to outsideSnapshots if needed
        if (priceNode == null || etaNode == null || acceptNode == null || rejectNode == null) {
            for (node in outsideSnapshots) {
                val rawOrDesc = node.text ?: node.contentDescription ?: ""
                val text = normalize(rawOrDesc).lowercase()
                val resId = node.viewIdResourceName?.lowercase() ?: ""

                if (priceNode == null && isPriceMatch(text, resId)) {
                    priceNode = node
                } else if (etaNode == null && isEtaMatch(text, resId)) {
                    etaNode = node
                } else if (acceptNode == null && isAcceptMatch(text, resId, node.isClickable)) {
                    acceptNode = node
                } else if (rejectNode == null && isRejectMatch(text, resId, node.isClickable, node.boundsInScreen)) {
                    rejectNode = node
                    rejectScope = "EXTERNAL_TO_BOX"
                }
            }
        }

        if (priceNode != null && etaNode != null) {
            val finalAccept = acceptNode ?: NodeSnapshot(
                text = "Accept button found text label",
                contentDescription = null,
                viewIdResourceName = "fallback_accept",
                className = null,
                boundsInScreen = captureRect,
                isClickable = true,
                windowId = -1,
                isVisibleToUser = true,
                isEnabled = true
            )
            val finalReject = rejectNode ?: NodeSnapshot(
                text = "Reject button found text label",
                contentDescription = null,
                viewIdResourceName = "fallback_reject",
                className = null,
                boundsInScreen = captureRect,
                isClickable = true,
                windowId = -1,
                isVisibleToUser = true,
                isEnabled = true
            )
            val finalLocation = locationNode ?: NodeSnapshot(
                text = "N/A",
                contentDescription = null,
                viewIdResourceName = "default_na",
                className = null,
                boundsInScreen = Rect(0, 0, 0, 0),
                isClickable = false,
                windowId = -1,
                isVisibleToUser = true,
                isEnabled = true
            )
            val isJetpackNode = priceNode.isComposeNode ||
                etaNode.isComposeNode ||
                (locationNode?.isComposeNode == true) ||
                (acceptNode?.isComposeNode == true)
            val detectedNodeType = if (isJetpackNode) "JETPACK_NODE" else "TEXT"

            android.util.Log.d(
                "DebugDump",
                "extractTransactionElements: SUCCESS -> type=$detectedNodeType price=${priceNode.text}, eta=${etaNode.text}, accept=${finalAccept.text}, reject=${finalReject.text}"
            )
            return ExtractedElementsResult(
                price = priceNode,
                timeEta = etaNode,
                locationDistance = finalLocation,
                acceptButton = finalAccept,
                rejectButton = finalReject,
                rejectScope = rejectScope,
                nodeType = detectedNodeType
            )
        } else {
            val samples = insideSnapshots.take(15).joinToString { "${it.text ?: it.contentDescription}/${it.viewIdResourceName}" }
            android.util.Log.d(
                "CaptureDiag",
                "extractTransactionElements -> price=${priceNode != null} eta=${etaNode != null} accept=${acceptNode != null} reject=${rejectNode != null} | insideSamples=[$samples]"
            )
        }
        return null
    }

    fun parsePriceAmount(rawText: String?): Double? {
        val cleaned = rawText?.let { normalizeVisibleText(it) }
        if (cleaned.isNullOrBlank()) return null
        val normalizedDigits = buildString(cleaned.length) {
            for (ch in cleaned) {
                when (ch) {
                    in '٠'..'٩' -> append(('0'.code + (ch.code - '٠'.code)).toChar())
                    in '۰'..'۹' -> append(('0'.code + (ch.code - '۰'.code)).toChar())
                    '٫' -> append('.')
                    else -> append(ch)
                }
            }
        }
        val normalizedDecimal = normalizedDigits
            .replace(Regex("""(\d),(\d)"""), "$1.$2")
            .replace(",", "")
        val match = Regex("""\d+(?:\.\d+)?""").find(normalizedDecimal) ?: return null
        return match.value.toDoubleOrNull()
    }

    fun computeHumanTapPoint(
        bounds: BoundingBoxPx,
        screenWidth: Int = 1080,
        screenHeight: Int = 2400,
        redBoundingBoxPx: BoundingBoxPx? = null,
        jitterX: Int = Random.nextInt(-6, 7),
        jitterY: Int = Random.nextInt(-6, 7)
    ): Pair<Float, Float>? {
        if (bounds.right <= bounds.left || bounds.bottom <= bounds.top) return null
        val safeW = maxOf(16, screenWidth)
        val safeH = maxOf(16, screenHeight)
        val safeMinX = 8
        val safeMaxX = maxOf(safeMinX, safeW - 8)
        val safeMinY = 8
        val safeMaxY = maxOf(safeMinY, safeH - 8)

        val redValid = redBoundingBoxPx != null &&
            redBoundingBoxPx.right > redBoundingBoxPx.left &&
            redBoundingBoxPx.bottom > redBoundingBoxPx.top
        val redMinX = if (redValid) redBoundingBoxPx!!.left.coerceIn(safeMinX, safeMaxX) else safeMinX
        val redMaxX = if (redValid) (redBoundingBoxPx!!.right - 1).coerceIn(redMinX, safeMaxX) else safeMaxX
        val redMinY = if (redValid) redBoundingBoxPx!!.top.coerceIn(safeMinY, safeMaxY) else safeMinY
        val redMaxY = if (redValid) (redBoundingBoxPx!!.bottom - 1).coerceIn(redMinY, safeMaxY) else safeMaxY

        val visibleLeft = maxOf(safeMinX, bounds.left)
        val visibleRight = minOf(safeMaxX, bounds.right - 1)
        val visibleTop = maxOf(safeMinY, bounds.top)
        val visibleBottom = minOf(safeMaxY, bounds.bottom - 1)

        val rawCenterX = (bounds.left + bounds.right) / 2
        val rawCenterY = (bounds.top + bounds.bottom) / 2

        val tapXInt = if (bounds.left < 0) {
            if (visibleLeft <= visibleRight) {
                val overlapMinX = maxOf(visibleLeft, redMinX)
                val overlapMaxX = minOf(visibleRight, redMaxX)
                if (overlapMinX <= overlapMaxX) {
                    val visibleCenterX = (overlapMinX + overlapMaxX) / 2
                    (visibleCenterX + jitterX).coerceIn(overlapMinX, overlapMaxX)
                } else {
                    val visibleCenterX = (visibleLeft + visibleRight) / 2
                    (visibleCenterX + jitterX).coerceIn(visibleLeft, visibleRight)
                }
            } else {
                (rawCenterX + jitterX).coerceIn(redMinX, redMaxX)
            }
        } else {
            if (visibleLeft <= visibleRight) {
                (rawCenterX + jitterX).coerceIn(visibleLeft, visibleRight)
            } else {
                (rawCenterX + jitterX).coerceIn(redMinX, redMaxX)
            }
        }

        val tapYInt = if (visibleTop <= visibleBottom) {
            if (bounds.top < 0) {
                val visibleCenterY = (visibleTop + visibleBottom) / 2
                (visibleCenterY + jitterY).coerceIn(visibleTop, visibleBottom)
            } else {
                (rawCenterY + jitterY).coerceIn(visibleTop, visibleBottom)
            }
        } else {
            (rawCenterY + jitterY).coerceIn(redMinY, redMaxY)
        }

        val clampedX = tapXInt.coerceIn(safeMinX, safeMaxX).toFloat()
        val clampedY = tapYInt.coerceIn(safeMinY, safeMaxY).toFloat()
        return clampedX to clampedY
    }

    fun isAcceptCandidate(
        text: String?,
        contentDesc: String?,
        viewId: String?,
        isClickable: Boolean
    ): Boolean {
        val combined = normalize(text ?: contentDesc ?: "").lowercase()
        val lRes = viewId?.lowercase() ?: ""
        return isAcceptMatch(combined, lRes, isClickable)
    }

    fun isRejectCandidate(
        text: String?,
        contentDesc: String?,
        viewId: String?,
        isClickable: Boolean,
        bounds: Rect
    ): Boolean {
        val combined = normalize(text ?: contentDesc ?: "").lowercase()
        val lRes = viewId?.lowercase() ?: ""
        return isRejectMatch(combined, lRes, isClickable, bounds)
    }

    private fun isPriceMatch(text: String, resId: String): Boolean {
        val norm = normalize(text).lowercase()
        if (norm.isBlank()) return false
        val lRes = resId.lowercase()
        return norm.contains("jod") || norm.contains("jd") || norm.contains("د.أ") ||
            norm.contains("دينار") || norm.contains("$") || norm.contains("sar") || norm.contains("aed") ||
            lRes.contains("fare") || lRes.contains("price") || lRes.contains("amount") ||
            lRes.contains("jod") || lRes.contains("jd") ||
            Regex("""\b\d+(\.\d{1,3})?\s*(jd|jod|\$|د\.أ|دينار)\b""", RegexOption.IGNORE_CASE).containsMatchIn(norm) ||
            Regex("""\b(jd|jod|د\.أ|دينار)\s*\d+(\.\d{1,3})?\b""", RegexOption.IGNORE_CASE).containsMatchIn(norm)
    }

    private fun isEtaMatch(text: String, resId: String): Boolean {
        val norm = normalize(text).lowercase()
        if (norm.isBlank()) return false
        val lRes = resId.lowercase()
        return norm.contains("min") || norm.contains("mins") || norm.contains("minute") ||
            norm.contains("دقيقة") || norm.contains("دقائق") || norm.contains("hr") ||
            norm.contains("يبعُد") || norm.contains("يبعد") ||
            lRes.contains("eta") || lRes.contains("time") ||
            Regex("""\b\d+\s*(m|min|د|دقيقة|دقائق)\b""", RegexOption.IGNORE_CASE).containsMatchIn(norm)
    }

    private fun isLocationMatch(text: String, resId: String): Boolean {
        val norm = normalize(text)
        if (norm.isBlank()) return false
        val lRes = resId.lowercase()
        if (norm.contains("إغلاق") || norm.contains("sheet") || norm.contains("close") ||
            norm.contains("dismiss") || norm.contains("backdrop") || norm.contains("إلغاء") ||
            lRes.contains("sheet") || lRes.contains("dismiss") || lRes.contains("close") ||
            lRes.contains("backdrop") || lRes.contains("dialog") ||
            lRes.contains("root") || lRes.contains("screen") || lRes.contains("container") || lRes.contains("layout")
        ) {
            return false
        }
        val hasLocationKeywords = norm.contains("km") || norm.contains("كم") || norm.contains("m") ||
            norm.contains("متر") || lRes.contains("address") || lRes.contains("pickup") ||
            lRes.contains("destination") || lRes.contains("location") || lRes.contains("dropoff") ||
            lRes.contains("origin")
        val isDistancePattern = Regex("""\b\d+(\.\d+)?\s*(km|كم|m|متر)\b""", RegexOption.IGNORE_CASE).containsMatchIn(norm)
        return hasLocationKeywords || isDistancePattern
    }

    private fun isAcceptMatch(text: String, resId: String, isClickable: Boolean): Boolean {
        val norm = normalize(text).lowercase()
        val lRes = resId.lowercase()
        val positiveTerms = listOf("accept", "confirm", "start", "take", "قبول", "موافق", "تأكيد", "ok", "ride_offer_btn_accept")
        val matchesTerm = positiveTerms.any { (norm.isNotBlank() && norm.contains(it)) || lRes.contains(it) }
        return matchesTerm && (isClickable || lRes.contains("btn") || lRes.contains("button") || lRes.contains("accept") || norm.contains("قبول"))
    }

    private fun isRejectMatch(text: String, resId: String, isClickable: Boolean, bounds: Rect): Boolean {
        val lRes = resId.lowercase()
        val norm = normalize(text).lowercase()
        if (norm.isBlank() && (lRes.contains("backdrop") || lRes.contains("dim") || lRes.contains("overlay") || lRes.contains("container") || lRes.contains("layout"))) {
            return false
        }
        if (!isClickable &&
            !lRes.contains("close") &&
            !lRes.contains("dismiss") &&
            !lRes.contains("cancel") &&
            !lRes.contains("ignore") &&
            !lRes.contains("btn") &&
            !lRes.contains("button") &&
            !lRes.contains("reject") &&
            !lRes.contains("ride_offer_btn_reject")
        ) {
            return false
        }
        if (bounds.height() > 550) {
            return false
        }
        if (lRes.contains("cartype") || lRes.contains("vehicle") || lRes.contains("car_type")) {
            return false
        }
        val negativeTerms = listOf(
            "reject", "decline", "cancel", "skip", "close", "ignore",
            "رفض", "إلغاء", "الغاء", "تخطي", "إغلاق", "اغلاق", "تجاهل", "عدم القبول",
            "✕", "✖", "×", "ride_offer_btn_reject", "btn_cancel", "cancel_btn"
        )
        return negativeTerms.any { (norm.isNotBlank() && (norm == it || norm.contains(it))) || lRes.contains(it) } ||
            norm == "x"
    }
}

data class ExtractedElementsResult(
    val price: NodeSnapshot,
    val timeEta: NodeSnapshot,
    val locationDistance: NodeSnapshot,
    val acceptButton: NodeSnapshot,
    val rejectButton: NodeSnapshot,
    val rejectScope: String,
    val nodeType: String = "TEXT"
)

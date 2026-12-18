package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.petra.PetraOrderParser
import kotlin.math.roundToInt
import kotlin.random.Random

internal data class JeenyRedBoxExtraction(
    val priceNode: AccessibilityNodeInfo?,
    val priceMinorUnits: Int?,
    val etaNode: AccessibilityNodeInfo?,
    val etaMinutes: Int?,
    val acceptNode: AccessibilityNodeInfo?,
    val rejectNode: AccessibilityNodeInfo?
)

internal object JeenyRedBoxExtractor {

    private val INVISIBLE_MARKS_REGEX = Regex("[\u200e\u200f\u202a-\u202e]")
    private val PRICE_UNIT_BEFORE_REGEX = Regex("""\b\d+(\.\d{1,3})?\s*(jd|jod|\$|د\.أ|دينار)\b""", RegexOption.IGNORE_CASE)
    private val PRICE_UNIT_AFTER_REGEX = Regex("""\b(jd|jod|د\.أ|دينار)\s*\d+(\.\d{1,3})?\b""", RegexOption.IGNORE_CASE)
    private val ETA_UNIT_REGEX = Regex("""\b\d+\s*(m|min|mins|minute|minutes|hr|hrs|د|دقيقة|دقائق)\b""", RegexOption.IGNORE_CASE)
    private val COMMA_DECIMAL_REGEX = Regex("""(\d),(\d)""")
    private val NUMERIC_TOKEN_REGEX = Regex("""\d+(?:\.\d+)?""")
    private val POSITIVE_TERMS = listOf("accept", "confirm", "start", "take", "قبول", "موافق", "تأكيد", "ok", "ride_offer_btn_accept")
    private val NEGATIVE_TERMS = listOf(
        "reject", "decline", "cancel", "skip", "close", "ignore",
        "رفض", "إلغاء", "الغاء", "تخطي", "إغلاق", "اغلاق", "تجاهل", "عدم القبول",
        "✕", "✖", "×", "ride_offer_btn_reject", "btn_cancel", "cancel_btn"
    )

    fun normalizeVisibleText(str: String): String =
        str.replace(INVISIBLE_MARKS_REGEX, "").replace('\u00a0', ' ').trim()

    fun parsePriceAmount(rawText: String?): Double? {
        val cleaned = rawText?.let(::normalizeVisibleText)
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
        val normalizedDecimal = normalizedDigits.replace(COMMA_DECIMAL_REGEX, "$1.$2").replace(",", "")
        return NUMERIC_TOKEN_REGEX.find(normalizedDecimal)?.value?.toDoubleOrNull()
    }

    private fun rawTextOrDesc(node: AccessibilityNodeInfo): String =
        node.text?.toString()?.takeIf { it.isNotBlank() } ?: node.contentDescription?.toString().orEmpty()

    private fun rectContainsOrIntersects(rect: Rect, bounds: Rect): Boolean =
        Rect.intersects(rect, bounds) || rect.contains(bounds.centerX(), bounds.centerY())

    private fun hasAcceptKeywords(normLower: String, resIdLower: String): Boolean {
        if (ProductShellAccessibilityService.isPastTenseOrNonOfferLabel(normLower) ||
            ProductShellAccessibilityService.isOrderTakenBannerText(normLower)
        ) return false
        return POSITIVE_TERMS.any { (normLower.isNotBlank() && normLower.contains(it)) || resIdLower.contains(it) }
    }

    private fun hasRejectKeywords(normLower: String, resIdLower: String): Boolean {
        if (normLower.isBlank() && (resIdLower.contains("backdrop") || resIdLower.contains("dim") ||
                resIdLower.contains("overlay") || resIdLower.contains("container") || resIdLower.contains("layout"))
        ) return false
        if (resIdLower.contains("cartype") || resIdLower.contains("vehicle") || resIdLower.contains("car_type")) {
            return false
        }
        return NEGATIVE_TERMS.any { (normLower.isNotBlank() && (normLower == it || normLower.contains(it))) || resIdLower.contains(it) } || normLower == "x"
    }

    private inline fun collectValidCandidateNodes(
        approvedNodes: List<AccessibilityNodeInfo>,
        targetPkg: String,
        isRelevantCandidate: (node: AccessibilityNodeInfo, rawOrDesc: String, resIdLower: String) -> Boolean
    ): List<Pair<AccessibilityNodeInfo, Rect>> = approvedNodes.mapNotNull { node ->
        if (TaxiTestIdentity.packageName(node.packageName?.toString()) != targetPkg) return@mapNotNull null
        if (!node.isVisibleToUser || !node.isEnabled) return@mapNotNull null
        val rawOrDesc = rawTextOrDesc(node)
        val resIdLower = node.viewIdResourceName?.lowercase() ?: ""
        if (rawOrDesc.isBlank() && resIdLower.isBlank()) return@mapNotNull null
        if (!isRelevantCandidate(node, rawOrDesc, resIdLower)) return@mapNotNull null
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        if (bounds.isEmpty) null else node to bounds
    }

    private inline fun findNodeInRect(
        validNodes: List<Pair<AccessibilityNodeInfo, Rect>>,
        rect: Rect?,
        predicate: (AccessibilityNodeInfo, Rect) -> Boolean
    ): AccessibilityNodeInfo? {
        if (rect == null || rect.isEmpty) return null
        return validNodes.firstOrNull { (node, bounds) ->
            rectContainsOrIntersects(rect, bounds) && predicate(node, bounds)
        }?.first
    }

    fun extract(
        approvedNodes: List<AccessibilityNodeInfo>,
        captureRect: Rect,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        rejectRect: Rect? = null
    ): JeenyRedBoxExtraction? = extractTransactionElements(approvedNodes, captureRect, getParent, rejectRect)

    fun extractTransactionElements(
        approvedNodes: List<AccessibilityNodeInfo>,
        captureRect: Rect,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        rejectRect: Rect? = null
    ): JeenyRedBoxExtraction? {
        if (captureRect.isEmpty) return null

        val validNodes = collectValidCandidateNodes(approvedNodes, ProductShellAccessibilityService.JEENY_PACKAGE) { _, rawOrDesc, resIdLower ->
            if (ProductShellAccessibilityService.isOrderTakenBannerText(rawOrDesc)) return@collectValidCandidateNodes true
            val normLower = normalizeVisibleText(rawOrDesc).lowercase()
            isPriceMatch(normLower, resIdLower) ||
                isEtaMatch(normLower, resIdLower) ||
                hasAcceptKeywords(normLower, resIdLower) ||
                hasRejectKeywords(normLower, resIdLower)
        }
        val (insideBox, outsideBox) = validNodes.partition { (_, bounds) -> rectContainsOrIntersects(captureRect, bounds) }

        var priceNode: AccessibilityNodeInfo? = null
        var priceMinorUnits: Int? = null
        var etaNode: AccessibilityNodeInfo? = null
        var etaMinutes: Int? = null
        var acceptNode: AccessibilityNodeInfo? = null
        var rejectNode: AccessibilityNodeInfo? = null
        var foundTakenBanner = false

        fun isJeenyRejectCandidate(node: AccessibilityNodeInfo, bounds: Rect): Boolean {
            val text = normalizeVisibleText(rawTextOrDesc(node)).lowercase()
            val resId = node.viewIdResourceName?.lowercase() ?: ""
            if (!hasRejectKeywords(text, resId) || bounds.height() > 550) return false
            val isClickable = node.isClickable || isClickableAncestor(node, getParent)
            return isRejectMatch(text, resId, isClickable, bounds)
        }

        fun scanPartition(partition: List<Pair<AccessibilityNodeInfo, Rect>>, stopWhenAllFound: Boolean) {
            for ((node, bounds) in partition) {
                if (ProductShellAccessibilityService.isInsideJeenyHeaderScope(node, getParent)) continue
                val rawOrDesc = rawTextOrDesc(node)
                if (ProductShellAccessibilityService.isOrderTakenBannerText(rawOrDesc)) {
                    priceNode = null; priceMinorUnits = null
                    etaNode = null; etaMinutes = null
                    acceptNode = null; rejectNode = null
                    foundTakenBanner = true
                    return
                }
                val text = normalizeVisibleText(rawOrDesc).lowercase()
                val resId = node.viewIdResourceName?.lowercase() ?: ""

                if (priceNode == null && isPriceMatch(text, resId) &&
                    !ProductShellAccessibilityService.isJeenyWalletOrBalanceText(rawOrDesc) &&
                    !ProductShellAccessibilityService.isPastTenseOrNonOfferLabel(rawOrDesc)
                ) {
                    parsePriceAmount(rawOrDesc)?.let { amount ->
                        priceNode = node
                        priceMinorUnits = (amount * 100.0).roundToInt()
                    }
                } else if (etaNode == null && isEtaMatch(text, resId)) {
                    ProductShellAccessibilityService.parseEtaMinutes(rawOrDesc)?.let { mins ->
                        etaNode = node
                        etaMinutes = mins
                    }
                } else if (acceptNode == null && hasAcceptKeywords(text, resId)) {
                    val hasDirectHint = node.isClickable || resId.contains("btn") || resId.contains("button") || resId.contains("accept") || text.contains("قبول")
                    val isClickable = hasDirectHint || isClickableAncestor(node, getParent)
                    if (isAcceptMatch(text, resId, isClickable)) acceptNode = node
                } else if (rejectNode == null && hasRejectKeywords(text, resId) && bounds.height() <= 550) {
                    val hasDirectHint = node.isClickable || listOf("close", "dismiss", "cancel", "ignore", "btn", "button", "reject", "ride_offer_btn_reject").any { resId.contains(it) }
                    val isClickable = hasDirectHint || isClickableAncestor(node, getParent)
                    if (isRejectMatch(text, resId, isClickable, bounds)) rejectNode = node
                }

                if (stopWhenAllFound && priceNode != null && etaNode != null && acceptNode != null && rejectNode != null) {
                    return
                }
            }
        }

        scanPartition(insideBox, stopWhenAllFound = false)
        if (foundTakenBanner) return null

        if (rejectNode == null) {
            rejectNode = findNodeInRect(validNodes, rejectRect) { node, bounds -> isJeenyRejectCandidate(node, bounds) }
        }
        if (priceNode == null || etaNode == null || acceptNode == null || rejectNode == null) {
            scanPartition(outsideBox, stopWhenAllFound = true)
            if (foundTakenBanner) return null
        }
        if (priceNode == null && etaNode == null && acceptNode == null && rejectNode == null) return null

        return JeenyRedBoxExtraction(priceNode, priceMinorUnits, etaNode, etaMinutes, acceptNode, rejectNode)
    }

    fun extractPetra(
        approvedNodes: List<AccessibilityNodeInfo>,
        orderRect: Rect,
        rejectRect: Rect?,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): JeenyRedBoxExtraction? {
        if (orderRect.isEmpty) return null

        val validNodes = collectValidCandidateNodes(approvedNodes, ProductShellAccessibilityService.PETRA_PACKAGE) { node, rawOrDesc, resIdLower ->
            if (ProductShellAccessibilityService.isOrderTakenBannerText(rawOrDesc)) return@collectValidCandidateNodes true
            val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
            val normLower = normalizeVisibleText(rawOrDesc).lowercase()
            (rawOrDesc.isNotBlank() && (
                PetraOrderParser.parsePrice(rawOrDesc) != null ||
                    id == ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TRIP_PRICE ||
                    PetraOrderParser.parseTimeDistance(rawOrDesc) != null ||
                    id == ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TIME_TO_PICK_UP
                )) ||
                PetraOrderParser.isExactAccept(rawOrDesc) ||
                id == ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON ||
                resIdLower.endsWith("/accept_button") ||
                PetraOrderParser.isExactReject(rawOrDesc) ||
                id == ProductShellAccessibilityService.ID_PETRA_REJECT_BUTTON ||
                resIdLower.endsWith("/reject_button") ||
                hasRejectKeywords(normLower, resIdLower)
        }
        val (insideOrderBox, outsideOrderBox) = validNodes.partition { (_, bounds) -> rectContainsOrIntersects(orderRect, bounds) }
        if (insideOrderBox.any { (node, _) -> ProductShellAccessibilityService.isOrderTakenBannerText(rawTextOrDesc(node)) }) return null

        var priceNode: AccessibilityNodeInfo? = null
        var priceMinorUnits: Int? = null
        var etaNode: AccessibilityNodeInfo? = null
        var etaMinutes: Int? = null
        var acceptNode: AccessibilityNodeInfo? = null
        var rejectNode: AccessibilityNodeInfo? = null

        fun isPetraRejectCandidate(node: AccessibilityNodeInfo, bounds: Rect, allowGeneric: Boolean): Boolean {
            val rawOrDesc = rawTextOrDesc(node)
            val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
            val resIdLower = node.viewIdResourceName?.lowercase() ?: ""
            if (PetraOrderParser.isExactReject(rawOrDesc) ||
                id == ProductShellAccessibilityService.ID_PETRA_REJECT_BUTTON ||
                resIdLower.endsWith("/reject_button")
            ) return true
            if (!allowGeneric || bounds.height() > 550) return false
            val textLower = normalizeVisibleText(rawOrDesc).lowercase()
            if (!hasRejectKeywords(textLower, resIdLower)) return false
            val isClickable = node.isClickable || isClickableAncestor(node, getParent)
            return isRejectMatch(textLower, resIdLower, isClickable, bounds)
        }

        fun scanOrderFields(partition: List<Pair<AccessibilityNodeInfo, Rect>>) {
            for ((node, _) in partition) {
                val rawOrDesc = rawTextOrDesc(node)
                val id = TaxiTestIdentity.resourceId(node.viewIdResourceName)
                val resIdLower = node.viewIdResourceName?.lowercase() ?: ""

                if (priceNode == null && rawOrDesc.isNotBlank()) {
                    val parsed = PetraOrderParser.parsePrice(rawOrDesc)
                        ?: if (id == ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TRIP_PRICE) parsePriceAmount(rawOrDesc) else null
                    if (parsed != null) {
                        priceNode = node
                        priceMinorUnits = (parsed * 100.0).roundToInt()
                    }
                }
                if (etaNode == null && rawOrDesc.isNotBlank()) {
                    val parsed = PetraOrderParser.parseTimeDistance(rawOrDesc)?.time?.roundToInt()
                        ?: if (id == ProductShellAccessibilityService.ID_PETRA_ESTIMATED_TIME_TO_PICK_UP) {
                            ProductShellAccessibilityService.parseEtaMinutes(rawOrDesc)
                        } else null
                    if (parsed != null) {
                        etaNode = node
                        etaMinutes = parsed
                    }
                }
                if (acceptNode == null && !ProductShellAccessibilityService.isPastTenseOrNonOfferLabel(rawOrDesc)) {
                    if (PetraOrderParser.isExactAccept(rawOrDesc) ||
                        id == ProductShellAccessibilityService.ID_PETRA_ACCEPT_BUTTON ||
                        resIdLower.endsWith("/accept_button")
                    ) acceptNode = node
                }
                if (priceNode != null && etaNode != null && acceptNode != null) return
            }
        }

        scanOrderFields(insideOrderBox)
        rejectNode = findNodeInRect(validNodes, rejectRect) { n, b -> isPetraRejectCandidate(n, b, allowGeneric = true) }
            ?: insideOrderBox.firstOrNull { (n, b) -> isPetraRejectCandidate(n, b, allowGeneric = true) }?.first

        if (priceNode == null || etaNode == null || acceptNode == null) {
            scanOrderFields(outsideOrderBox)
        }
        if (rejectNode == null) {
            rejectNode = outsideOrderBox.firstOrNull { (n, b) -> isPetraRejectCandidate(n, b, allowGeneric = false) }?.first
        }

        if (priceNode == null && etaNode == null && acceptNode == null && rejectNode == null) return null

        return JeenyRedBoxExtraction(priceNode, priceMinorUnits, etaNode, etaMinutes, acceptNode, rejectNode)
    }

    fun computeHumanTapPoint(
        bounds: Rect,
        screenWidth: Int = 1080,
        screenHeight: Int = 2400,
        redBoundingBox: Rect? = null,
        jitterX: Int = Random.nextInt(-6, 7),
        jitterY: Int = Random.nextInt(-6, 7)
    ): Pair<Float, Float>? {
        if (bounds.right <= bounds.left || bounds.bottom <= bounds.top) return null
        val safeMinX = 8; val safeMaxX = maxOf(safeMinX, maxOf(16, screenWidth) - 8)
        val safeMinY = 8; val safeMaxY = maxOf(safeMinY, maxOf(16, screenHeight) - 8)

        val redValid = redBoundingBox != null && redBoundingBox.right > redBoundingBox.left && redBoundingBox.bottom > redBoundingBox.top
        val redMinX = if (redValid) redBoundingBox!!.left.coerceIn(safeMinX, safeMaxX) else safeMinX
        val redMaxX = if (redValid) (redBoundingBox!!.right - 1).coerceIn(redMinX, safeMaxX) else safeMaxX
        val redMinY = if (redValid) redBoundingBox!!.top.coerceIn(safeMinY, safeMaxY) else safeMinY
        val redMaxY = if (redValid) (redBoundingBox!!.bottom - 1).coerceIn(redMinY, safeMaxY) else safeMaxY

        val visibleLeft = maxOf(safeMinX, bounds.left); val visibleRight = minOf(safeMaxX, bounds.right - 1)
        val visibleTop = maxOf(safeMinY, bounds.top); val visibleBottom = minOf(safeMaxY, bounds.bottom - 1)
        val rawCenterX = (bounds.left + bounds.right) / 2
        val rawCenterY = (bounds.top + bounds.bottom) / 2

        val tapXInt = if (visibleLeft <= visibleRight) {
            if (bounds.left < 0) {
                val overlapMin = maxOf(visibleLeft, redMinX); val overlapMax = minOf(visibleRight, redMaxX)
                val (minX, maxX) = if (overlapMin <= overlapMax) overlapMin to overlapMax else visibleLeft to visibleRight
                (((minX + maxX) / 2) + jitterX).coerceIn(minX, maxX)
            } else {
                (rawCenterX + jitterX).coerceIn(visibleLeft, visibleRight)
            }
        } else {
            (rawCenterX + jitterX).coerceIn(redMinX, redMaxX)
        }

        val tapYInt = if (visibleTop <= visibleBottom) {
            val baseY = if (bounds.top < 0) (visibleTop + visibleBottom) / 2 else rawCenterY
            (baseY + jitterY).coerceIn(visibleTop, visibleBottom)
        } else {
            (rawCenterY + jitterY).coerceIn(redMinY, redMaxY)
        }

        return tapXInt.coerceIn(safeMinX, safeMaxX).toFloat() to tapYInt.coerceIn(safeMinY, safeMaxY).toFloat()
    }

    private fun isClickableAncestor(
        node: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): Boolean {
        var current = getParent(node)
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isVisibleToUser && current.isEnabled && current.isClickable) return true
            current = getParent(current)
            depth++
        }
        return false
    }

    internal fun isPriceMatch(text: String, resId: String): Boolean {
        val norm = normalizeVisibleText(text).lowercase()
        if (norm.isBlank()) return false
        val lRes = resId.lowercase()
        return norm.contains("jod") || norm.contains("jd") || norm.contains("د.أ") ||
            norm.contains("دينار") || norm.contains("$") || norm.contains("sar") || norm.contains("aed") ||
            lRes.contains("fare") || lRes.contains("price") || lRes.contains("amount") ||
            lRes.contains("jod") || lRes.contains("jd") ||
            PRICE_UNIT_BEFORE_REGEX.containsMatchIn(norm) || PRICE_UNIT_AFTER_REGEX.containsMatchIn(norm)
    }

    internal fun isEtaMatch(text: String, resId: String): Boolean {
        val norm = normalizeVisibleText(text).lowercase()
        if (norm.isBlank()) return false
        val lRes = resId.lowercase()
        return ETA_UNIT_REGEX.containsMatchIn(norm) ||
            norm.contains("دقيقة") || norm.contains("دقائق") ||
            norm.contains("يبعُد") || norm.contains("يبعد") ||
            lRes.contains("eta") || lRes.contains("time")
    }

    internal fun isAcceptMatch(text: String, resId: String, isClickable: Boolean): Boolean {
        val norm = normalizeVisibleText(text).lowercase()
        if (ProductShellAccessibilityService.isPastTenseOrNonOfferLabel(norm) ||
            ProductShellAccessibilityService.isOrderTakenBannerText(norm)
        ) return false
        val lRes = resId.lowercase()
        val matchesTerm = POSITIVE_TERMS.any { (norm.isNotBlank() && norm.contains(it)) || lRes.contains(it) }
        return matchesTerm && (isClickable || lRes.contains("btn") || lRes.contains("button") || lRes.contains("accept") || norm.contains("قبول"))
    }

    internal fun isRejectMatch(text: String, resId: String, isClickable: Boolean, bounds: Rect): Boolean {
        val lRes = resId.lowercase()
        val norm = normalizeVisibleText(text).lowercase()
        if (norm.isBlank() && (lRes.contains("backdrop") || lRes.contains("dim") || lRes.contains("overlay") || lRes.contains("container") || lRes.contains("layout"))) {
            return false
        }
        val hasRejectIdHint = isClickable || listOf("close", "dismiss", "cancel", "ignore", "btn", "button", "reject", "ride_offer_btn_reject").any { lRes.contains(it) }
        if (!hasRejectIdHint || bounds.height() > 550 || lRes.contains("cartype") || lRes.contains("vehicle") || lRes.contains("car_type")) {
            return false
        }
        return NEGATIVE_TERMS.any { (norm.isNotBlank() && (norm == it || norm.contains(it))) || lRes.contains(it) } || norm == "x"
    }
}

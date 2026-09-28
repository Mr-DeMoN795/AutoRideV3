package com.example.rebuild.automation.jeeny

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.cancel.CancelDetector
import com.example.rebuild.automation.RebuildScannerSupport
import com.example.rebuild.automation.RebuildSemanticNodes
import com.example.rebuild.automation.model.RebuildOrderSnapshot
import com.example.scanner.EtaParser
import com.example.scanner.OrderCardCorrelation
import com.example.service.CurrencyHelper
import com.example.service.ScanConfigSnapshot
import com.example.service.TaxiApp
import com.example.service.TaxiClickTargetSafety

/**
 * Jeeny provider adapter for Auto Ride 2.0.
 *
 * Order of work:
 *  1. exact resource-ID hot path (Accept + fare + ETA)
 *  2. one bounded semantic fallback pass only when the hot path is incomplete
 *
 * No Firebase, preferences, service lifecycle, network, click, or coroutine work lives here.
 */
object JeenyScanner {

    private val currencyKeywords =
        CurrencyHelper.getAllSupportedCurrencyKeywords().map { it.lowercase() }

    fun scan(root: AccessibilityNodeInfo, config: ScanConfigSnapshot): RebuildOrderSnapshot {
        val pkg = root.packageName?.toString().orEmpty()

        if (pkg == JeenyFastPath.PACKAGE_NAME) {
            JeenyFastPath.probe(root)?.let { fast ->
                val evidence = listOf(fast.fareNode, fast.etaNode)
                val scope = runCatching {
                    CancelDetector.findOrderContainer(root, pkg, fast.acceptNode, evidence)
                }.getOrNull()
                if (scope != null) {
                    val location = RebuildScannerSupport.resolveLocation(
                        scope,
                        visibleNodes = null,
                        blockedLocations = config.blockedLocations
                    )
                    val identityPrice = fast.price.toString()
                    val identityTime = fast.etaMinutes.toString()
                    return RebuildOrderSnapshot(
                        provider = TaxiApp.JEENY,
                        packageName = pkg,
                        price = fast.price,
                        etaSeconds = fast.etaSeconds,
                        acceptNode = fast.acceptNode,
                        rejectNode = null,
                        evidenceNodes = evidence,
                        scope = scope,
                        locationState = location.first,
                        matchedBlockedEntry = location.second,
                        identityPriceToken = identityPrice,
                        identityTimeToken = identityTime,
                        fingerprint = RebuildScannerSupport.stableFingerprint(
                            pkg,
                            fast.acceptNode,
                            scope,
                            identityPrice,
                            identityTime
                        ),
                        complete = true,
                        fastPath = true
                    )
                }
            }
        }

        return semanticFallback(root, config)
    }

    private fun semanticFallback(
        root: AccessibilityNodeInfo,
        config: ScanConfigSnapshot
    ): RebuildOrderSnapshot {
        val pkg = root.packageName?.toString().orEmpty()
        val nodes = RebuildSemanticNodes.collect(root, pkg)

        val accept = nodes.firstOrNull { node ->
            node.viewIdResourceName?.toString() == JeenyFastPath.ACCEPT_ID &&
                usable(node, pkg) &&
                !TaxiClickTargetSafety.forbiddenAccept(RebuildSemanticNodes.label(node))
        } ?: nodes.firstOrNull { node ->
            usable(node, pkg) && isAcceptLabel(RebuildSemanticNodes.label(node)) &&
                !TaxiClickTargetSafety.forbiddenAccept(RebuildSemanticNodes.label(node))
        }

        val candidates = if (accept == null) {
            emptyList()
        } else {
            nodes.filter { node ->
                node !== accept &&
                    usable(node, pkg) &&
                    runCatching {
                        OrderCardCorrelation.isInSameOrderCard(root, accept, listOf(node))
                    }.getOrDefault(false)
            }
        }

        val fare = findFare(candidates, pkg)
        val eta = findEta(candidates, pkg, fare?.second)

        val evidence = buildList {
            fare?.second?.let(::add)
            eta?.second?.let { if (!contains(it)) add(it) }
        }

        val scope = if (accept != null && evidence.isNotEmpty()) {
            runCatching {
                CancelDetector.findOrderContainer(root, pkg, accept, evidence)
            }.getOrNull()
        } else {
            null
        }

        val location = RebuildScannerSupport.resolveLocation(
            scope,
            visibleNodes = nodes,
            blockedLocations = config.blockedLocations
        )
        val price = fare?.first
        val etaSeconds = eta?.first?.totalSeconds
        val identityPrice = price?.toString()
        val identityTime = eta?.first?.minutes?.toString()
        val priceReady = !config.isPriceEnabled || price != null
        val complete = accept != null && priceReady && etaSeconds != null && scope != null

        return RebuildOrderSnapshot(
            provider = TaxiApp.JEENY,
            packageName = pkg,
            price = price,
            etaSeconds = etaSeconds,
            acceptNode = accept,
            rejectNode = null,
            evidenceNodes = evidence,
            scope = scope,
            locationState = location.first,
            matchedBlockedEntry = location.second,
            identityPriceToken = identityPrice,
            identityTimeToken = identityTime,
            fingerprint = accept?.let {
                RebuildScannerSupport.stableFingerprint(
                    pkg,
                    it,
                    scope,
                    identityPrice,
                    identityTime
                )
            },
            complete = complete,
            fastPath = false
        )
    }

    fun resolveRejectTarget(fresh: RebuildOrderSnapshot): AccessibilityNodeInfo? =
        JeenyCancel.resolve(fresh)

    private fun findFare(
        nodes: List<AccessibilityNodeInfo>,
        pkg: String
    ): Pair<Float, AccessibilityNodeInfo>? {
        nodes.firstNotNullOfOrNull { node ->
            if (node.viewIdResourceName?.toString() == JeenyFastPath.FARE_ID) {
                parseIdNumber(RebuildSemanticNodes.label(node))?.let { it to node }
            } else {
                null
            }
        }?.let { return it }

        nodes.firstNotNullOfOrNull { node ->
            val label = RebuildSemanticNodes.label(node)
            if (hasCurrencyMarker(label)) parseCurrencyFare(label)?.let { it to node } else null
        }?.let { return it }

        val currencyIndexes = nodes.indices.filter {
            hasCurrencyMarker(RebuildSemanticNodes.label(nodes[it])) &&
                parseCurrencyFare(RebuildSemanticNodes.label(nodes[it])) == null
        }
        for (currencyIndex in currencyIndexes) {
            val currencyNode = nodes[currencyIndex]
            for (offset in intArrayOf(-2, -1, 1, 2)) {
                val candidateIndex = currencyIndex + offset
                if (candidateIndex !in nodes.indices) continue
                val candidate = nodes[candidateIndex]
                if (!sameParent(currencyNode, candidate)) continue
                val value = parseStandaloneFare(RebuildSemanticNodes.label(candidate)) ?: continue
                return value to candidate
            }
        }
        return null
    }

    private fun findEta(
        nodes: List<AccessibilityNodeInfo>,
        pkg: String,
        fareNode: AccessibilityNodeInfo?
    ): Pair<EtaParser.ParsedEta, AccessibilityNodeInfo>? {
        nodes.firstNotNullOfOrNull { node ->
            if (node === fareNode) return@firstNotNullOfOrNull null
            if (node.viewIdResourceName?.toString() == JeenyFastPath.ETA_ID) {
                parseEta(RebuildSemanticNodes.label(node))?.let { it to node }
            } else {
                null
            }
        }?.let { return it }

        nodes.firstNotNullOfOrNull { node ->
            if (node === fareNode) return@firstNotNullOfOrNull null
            parseMinuteLabel(RebuildSemanticNodes.label(node))?.let { it to node }
        }?.let { return it }

        val unitIndexes = nodes.indices.filter { index ->
            val node = nodes[index]
            if (node === fareNode) return@filter false
            val lower = CurrencyHelper.toEnglishDigits(RebuildSemanticNodes.label(node)).lowercase()
            isMinuteUnit(lower) && parseMinuteLabel(lower) == null
        }
        for (unitIndex in unitIndexes) {
            val unitNode = nodes[unitIndex]
            for (offset in intArrayOf(-2, -1, 1, 2)) {
                val candidateIndex = unitIndex + offset
                if (candidateIndex !in nodes.indices) continue
                val candidate = nodes[candidateIndex]
                if (candidate === fareNode || !sameParent(unitNode, candidate)) continue
                val label = RebuildSemanticNodes.label(candidate)
                if (hasCurrencyMarker(label) || isDistanceLike(label) || isSurgeMultiplier(label)) continue
                val parsed = EtaParser.parseInEtaContext(label) ?: continue
                return parsed to candidate
            }
        }
        return null
    }

    private fun usable(node: AccessibilityNodeInfo, pkg: String): Boolean {
        if (node.packageName?.toString() != pkg || !node.isEnabled || !node.isVisibleToUser) {
            return false
        }
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return !bounds.isEmpty
    }

    private fun isAcceptLabel(raw: String): Boolean {
        val label = raw.trim().lowercase()
        return label == "قبول" ||
            label == "accept" ||
            label == "تأكيد" ||
            label == "confirm" ||
            label == "أقبل" ||
            label == "وافق" ||
            label == "موافق" ||
            label == "أوافق" ||
            label == "agree" ||
            label == "take" ||
            (label.contains("عرض") && label.contains("قبول"))
    }

    private fun parseIdNumber(raw: String): Float? {
        val normalized = CurrencyHelper.toEnglishDigits(raw)
            .replace('٫', '.')
            .replace(',', '.')
            .trim()
        if (isDistanceLike(normalized) || isSurgeMultiplier(normalized)) return null
        return NUMBER.find(normalized)?.value?.toFloatOrNull()?.takeIf { it > 0f }
    }

    private fun parseCurrencyFare(raw: String): Float? {
        val normalized = CurrencyHelper.toEnglishDigits(raw)
            .replace('٫', '.')
            .replace(',', '.')
        if (isDistanceLike(normalized) || parseMinuteLabel(normalized) != null) return null
        return CARD_PRICE.find(normalized)?.value?.toFloatOrNull()?.takeIf { it > 0f }
    }

    private fun parseStandaloneFare(raw: String): Float? {
        val normalized = CurrencyHelper.toEnglishDigits(raw)
            .replace('٫', '.')
            .replace(',', '.')
            .trim()
        if (!STANDALONE_PRICE.matches(normalized) ||
            isDistanceLike(normalized) ||
            isSurgeMultiplier(normalized)
        ) {
            return null
        }
        return normalized.toFloatOrNull()?.takeIf { it > 0f }
    }

    private fun parseEta(raw: String): EtaParser.ParsedEta? {
        val normalized = CurrencyHelper.toEnglishDigits(raw).lowercase().trim()
        if (isDistanceLike(normalized) || isSurgeMultiplier(normalized)) return null
        return EtaParser.parseInEtaContext(normalized)
    }

    private fun parseMinuteLabel(raw: String): EtaParser.ParsedEta? {
        val normalized = CurrencyHelper.toEnglishDigits(raw).lowercase().trim()
        EtaParser.parseColonTime(normalized)?.let { return it }
        if (!isMinuteUnit(normalized)) return null
        return EtaParser.parseTimeWithUnit(normalized)
    }

    private fun isMinuteUnit(text: String): Boolean =
        text.contains("دقيقة") ||
            text.contains("دقائق") ||
            text.contains("min") ||
            text.contains("mins") ||
            text.contains("minute") ||
            text.contains("minutes") ||
            text == "د" ||
            text.endsWith(" د") ||
            text.contains(" د ")

    private fun hasCurrencyMarker(raw: String): Boolean {
        val lower = CurrencyHelper.toEnglishDigits(raw).lowercase()
        return currencyKeywords.any(lower::contains) ||
            lower.contains('$') ||
            lower.contains('€') ||
            lower.contains('£')
    }

    private fun isDistanceLike(raw: String): Boolean {
        val lower = CurrencyHelper.toEnglishDigits(raw).lowercase()
        return lower.contains("متر") ||
            lower.contains("كيلو") ||
            lower.contains("كم") ||
            lower.contains("km") ||
            lower.contains("kilometer") ||
            lower.contains("kilometre") ||
            lower.contains("meter") ||
            lower.contains("metre")
    }

    private fun isSurgeMultiplier(raw: String): Boolean {
        val normalized = CurrencyHelper.toEnglishDigits(raw)
            .replace('٫', '.')
            .replace(',', '.')
            .trim()
            .lowercase()
        return SURGE.matches(normalized)
    }

    private fun sameParent(
        first: AccessibilityNodeInfo,
        second: AccessibilityNodeInfo
    ): Boolean {
        val firstParent = first.parent ?: return false
        val secondParent = second.parent ?: return false
        return firstParent == secondParent
    }

    private val NUMBER = Regex("""\d+(?:\.\d+)?""")
    private val CARD_PRICE = Regex("""(?<![\d.])\d{1,3}(?:\.\d{1,2})?(?![\d.])""")
    private val STANDALONE_PRICE = Regex("""\d{1,3}(?:\.\d{1,2})?""")
    private val SURGE = Regex("""^\d+(?:\.\d+)?x$""", RegexOption.IGNORE_CASE)
}

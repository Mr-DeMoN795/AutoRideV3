package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

internal const val MAX_JEENY_PRICE_FRAGMENTS = 64

internal data class JeenyPriceFragment(
    val node: AccessibilityNodeInfo,
    val text: String,
    val resourceId: String?,
    val bounds: Rect
)

internal data class JeenyPriceResult(
    val minorUnits: Int,
    val node: AccessibilityNodeInfo,
    val source: PriceSourceDiagnostic
)

/** Resolves Jeeny fare evidence from nodes already visited by scanJeeny. */
internal object JeenyPriceCandidateResolver {
    private data class SmallSharedGroup(
        val distance: Int
    )

    private val fareKeywordRegex = Regex(
        "(?:estimated\\s+fare|fare|price|السعر|الأجرة|الاجرة)",
        RegexOption.IGNORE_CASE
    )
    private val splitMeasurementUnitRegex = Regex(
        "^(?:km|kilometer|kilometre|min|mins|minute|minutes|كم|كيلومتر|دقيقة|دقائق)$",
        RegexOption.IGNORE_CASE
    )

    fun resolve(
        scanRoot: AccessibilityNodeInfo,
        approvedNodes: List<AccessibilityNodeInfo>,
        acceptNode: AccessibilityNodeInfo,
        etaNode: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): JeenyPriceResult? {
        val fragments = collectFragments(approvedNodes, getParent)

        // Level 1: an exact fare resource is authoritative even when its value is a naked amount.
        for (node in approvedNodes) {
            if (!isApprovedCandidateNode(node, getParent) || !isExactFareId(node.viewIdResourceName)) continue
            parseNode(node)?.let { amount ->
                if (sharesOfferScope(node, acceptNode, etaNode, scanRoot, getParent, allowBroadRoot = true)) {
                    return JeenyPriceResult(amount, node, PriceSourceDiagnostic.EXACT_FARE_ID)
                }
            }
        }

        // Level 2: currency/fare evidence inside the known fare-distance area is strongly scoped.
        for (fragment in fragments) {
            if (!isInsideKnownFareArea(fragment.node, getParent)) continue
            if (isCurrencyBackedAmount(fragment.text) || hasFareKeyword(fragment.text)) {
                parse(fragment.text)?.let { amount ->
                    if (sharesOfferScope(fragment.node, acceptNode, etaNode, scanRoot, getParent, allowBroadRoot = true)) {
                        return JeenyPriceResult(amount, fragment.node, PriceSourceDiagnostic.FARE_CONTAINER)
                    }
                }
            }
        }
        findSplitCandidate(
            fragments = fragments.filter { isInsideKnownFareArea(it.node, getParent) },
            acceptNode = acceptNode,
            etaNode = etaNode,
            scanRoot = scanRoot,
            getParent = getParent,
            source = PriceSourceDiagnostic.FARE_CONTAINER,
            allowBroadRoot = true
        )?.let { return it }

        // Level 3A: complete currency + amount on one node, correlated to the same offer card.
        for (fragment in fragments) {
            if (!isCurrencyBackedAmount(fragment.text)) continue
            parse(fragment.text)?.let { amount ->
                if (sharesOfferScope(fragment.node, acceptNode, etaNode, scanRoot, getParent, allowBroadRoot = false)) {
                    return JeenyPriceResult(amount, fragment.node, PriceSourceDiagnostic.FRAGMENT_SAME_NODE)
                }
            }
        }

        // Level 3B: a nearby currency fragment and naked amount under one small structural group.
        findSplitCandidate(
            fragments = fragments,
            acceptNode = acceptNode,
            etaNode = etaNode,
            scanRoot = scanRoot,
            getParent = getParent,
            source = PriceSourceDiagnostic.FRAGMENT_SIBLING,
            allowBroadRoot = false
        )?.let { return it }

        // Level 3C: explicit fare semantics may carry or locally label a naked amount.
        for (fragment in fragments) {
            if (!hasFareKeyword(fragment.text)) continue
            parse(fragment.text)?.let { amount ->
                if (sharesOfferScope(fragment.node, acceptNode, etaNode, scanRoot, getParent, allowBroadRoot = false)) {
                    return JeenyPriceResult(amount, fragment.node, PriceSourceDiagnostic.FARE_KEYWORD)
                }
            }
            val nearbyAmount = fragments.firstOrNull { candidate ->
                isStandaloneAmount(candidate.text) &&
                    smallSharedGroup(fragment.node, candidate.node, scanRoot, getParent) != null
            } ?: continue
            parse(nearbyAmount.text)?.let { amount ->
                if (sharesOfferScope(nearbyAmount.node, acceptNode, etaNode, scanRoot, getParent, allowBroadRoot = false)) {
                    return JeenyPriceResult(amount, nearbyAmount.node, PriceSourceDiagnostic.FARE_KEYWORD)
                }
            }
        }
        return null
    }

    internal fun collectFragments(
        approvedNodes: List<AccessibilityNodeInfo>,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): List<JeenyPriceFragment> {
        val fragments = ArrayList<JeenyPriceFragment>(MAX_JEENY_PRICE_FRAGMENTS)
        for (node in approvedNodes) {
            if (fragments.size >= MAX_JEENY_PRICE_FRAGMENTS) break
            if (!isApprovedCandidateNode(node, getParent)) continue
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            for (raw in listOf(node.text?.toString(), node.contentDescription?.toString())) {
                if (fragments.size >= MAX_JEENY_PRICE_FRAGMENTS) break
                if (!raw.isNullOrEmpty()) {
                    fragments += JeenyPriceFragment(node, raw, node.viewIdResourceName, Rect(bounds))
                }
            }
        }
        return fragments
    }

    private fun findSplitCandidate(
        fragments: List<JeenyPriceFragment>,
        acceptNode: AccessibilityNodeInfo,
        etaNode: AccessibilityNodeInfo,
        scanRoot: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        source: PriceSourceDiagnostic,
        allowBroadRoot: Boolean
    ): JeenyPriceResult? {
        val currencies = fragments.filter { OfferSignalResolver.isCurrencyLabel(it.text) }
        val amounts = fragments.filter { isStandaloneAmount(it.text) }
        for (amount in amounts) {
            val currencyMatch = currencies.asSequence()
                .filter { it.node != amount.node }
                .mapNotNull { currency ->
                    smallSharedGroup(currency.node, amount.node, scanRoot, getParent)
                        ?.let { group -> currency to group }
                }
                .minByOrNull { (_, group) -> group.distance }
                ?: continue
            val (closeCurrency, currencyGroup) = currencyMatch
            if (hasNearbySplitMeasurementUnit(
                    amount = amount,
                    fragments = fragments,
                    scanRoot = scanRoot,
                    getParent = getParent,
                    maximumDistance = currencyGroup.distance
                )
            ) continue
            val reconstructed = "${closeCurrency.text} ${amount.text}"
            val minorUnits = parse(reconstructed) ?: continue
            if (sharesOfferScope(amount.node, acceptNode, etaNode, scanRoot, getParent, allowBroadRoot)) {
                return JeenyPriceResult(minorUnits, amount.node, source)
            }
        }
        return null
    }

    private fun hasNearbySplitMeasurementUnit(
        amount: JeenyPriceFragment,
        fragments: List<JeenyPriceFragment>,
        scanRoot: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        maximumDistance: Int
    ): Boolean = fragments.any { fragment ->
        fragment !== amount &&
            splitMeasurementUnitRegex.matches(fragment.text.trim()) &&
            smallSharedGroup(amount.node, fragment.node, scanRoot, getParent)
                ?.let { it.distance <= maximumDistance } == true
    }

    internal fun isSafelyCorrelated(
        candidate: AccessibilityNodeInfo,
        acceptNode: AccessibilityNodeInfo,
        etaNode: AccessibilityNodeInfo,
        scanRoot: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        allowBroadRoot: Boolean = false
    ): Boolean = sharesOfferScope(
        candidate = candidate,
        acceptNode = acceptNode,
        etaNode = etaNode,
        scanRoot = scanRoot,
        getParent = getParent,
        allowBroadRoot = allowBroadRoot
    )

    private fun sharesOfferScope(
        candidate: AccessibilityNodeInfo,
        acceptNode: AccessibilityNodeInfo,
        etaNode: AccessibilityNodeInfo,
        scanRoot: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        allowBroadRoot: Boolean
    ): Boolean {
        var scope = smallestSharedAncestor(acceptNode, etaNode, getParent) ?: return false
        var expansions = 0
        while (expansions <= ProductShellAccessibilityService.MAX_JEENY_FARE_SCOPE_EXPANSIONS) {
            if (isDescendantOf(candidate, scope, getParent)) {
                return allowBroadRoot || scope != scanRoot
            }
            scope = getParent(scope) ?: return false
            expansions++
        }
        return false
    }

    private fun smallestSharedAncestor(
        first: AccessibilityNodeInfo,
        second: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = first
        var depth = 0
        while (current != null && depth <= ProductShellAccessibilityService.MAX_ORDER_ANCESTOR_DEPTH) {
            if (isDescendantOf(second, current, getParent)) return current
            current = getParent(current)
            depth++
        }
        return null
    }

    private fun smallSharedGroup(
        first: AccessibilityNodeInfo,
        second: AccessibilityNodeInfo,
        scanRoot: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): SmallSharedGroup? {
        val firstAncestors = linkedMapOf<AccessibilityNodeInfo, Int>()
        var current: AccessibilityNodeInfo? = first
        for (depth in 0..2) {
            if (current == null) break
            firstAncestors[current] = depth
            current = getParent(current)
        }
        current = second
        for (depth in 0..2) {
            if (current == null) break
            val firstDepth = firstAncestors[current]
            if (firstDepth != null && current != scanRoot && firstDepth + depth <= 3) {
                return SmallSharedGroup(firstDepth + depth)
            }
            current = getParent(current)
        }
        return null
    }

    private fun isInsideKnownFareArea(
        node: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth <= ProductShellAccessibilityService.MAX_ORDER_ANCESTOR_DEPTH) {
            if (OfferSignalResolver.resourceSuffix(current.viewIdResourceName) == "cv_estimated_fare_distance_ride_offer") {
                return true
            }
            current = getParent(current)
            depth++
        }
        return false
    }

    private fun isApprovedCandidateNode(
        node: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): Boolean {
        if (TaxiTestIdentity.packageName(node.packageName?.toString()) != ProductShellAccessibilityService.JEENY_PACKAGE ||
            !node.isVisibleToUser || !node.isEnabled ||
            ProductShellAccessibilityService.isInsideJeenyHeaderScope(node, getParent)
        ) return false
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return !bounds.isEmpty
    }

    private fun isExactFareId(resourceId: String?): Boolean {
        return OfferSignalResolver.resourceSuffix(resourceId) in setOf("tv_estimated_fare", "estimated_fare")
    }

    private fun parseNode(node: AccessibilityNodeInfo): Int? {
        parse(node.text?.toString())?.let { return it }
        return parse(node.contentDescription?.toString())
    }

    private fun parse(raw: String?): Int? = ProductShellAccessibilityService.parsePriceMinorUnits(raw)
    private fun isCurrencyBackedAmount(raw: String): Boolean = OfferSignalResolver.isCurrencyBackedAmount(raw)
    private fun isStandaloneAmount(raw: String): Boolean = OfferSignalResolver.isStandaloneAmount(raw)
    private fun hasFareKeyword(raw: String): Boolean = fareKeywordRegex.containsMatchIn(raw)

    private fun isDescendantOf(
        node: AccessibilityNodeInfo,
        ancestor: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth <= ProductShellAccessibilityService.MAX_ORDER_ANCESTOR_DEPTH) {
            if (current == ancestor) return true
            current = getParent(current)
            depth++
        }
        return false
    }
}

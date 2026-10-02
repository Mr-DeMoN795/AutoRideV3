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

    private val splitMeasurementUnitRegex = Regex(
        "^(?:km|kilometer|kilometre|min|mins|minute|minutes|كم|كيلومتر|دقيقة|دقائق)$",
        RegexOption.IGNORE_CASE
    )
    private val currencyTokenRegex = Regex("\\b(?:JOD|JD)\\b|د\\.أ|د\\.ا|دينار(?:\\s+أردني)?", RegexOption.IGNORE_CASE)

    fun resolveNearestToAccept(
        scanRoot: AccessibilityNodeInfo,
        approvedNodes: List<AccessibilityNodeInfo>,
        acceptNode: AccessibilityNodeInfo,
        etaNode: AccessibilityNodeInfo? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): JeenyPriceResult? {
        val acceptBounds = Rect()
        acceptNode.getBoundsInScreen(acceptBounds)
        if (acceptBounds.isEmpty) return null

        // Price candidates come only from the existing bounded Jeeny scan, never a second tree search.
        val currencyNodes = approvedNodes.filter { node ->
            rawValues(node).any { raw ->
                OfferSignalResolver.isCurrencyLabel(raw) || isCurrencyBackedFare(raw)
            }
        }

        val fragments = collectFragments(approvedNodes, getParent)
        var best: JeenyPriceResult? = null
        var bestDistance = Long.MAX_VALUE

        for (currencyNode in currencyNodes) {
            if (!isApprovedCandidateNode(currencyNode, getParent)) continue
            val currencyValues = rawValues(currencyNode)
            for (raw in currencyValues) {
                if (!isCurrencyBackedFare(raw)) continue
                val amount = parse(raw) ?: continue
                if (!sharesAcceptScope(currencyNode, acceptNode, scanRoot, getParent, etaNode)) continue
                val distance = screenDistanceFromAccept(currencyNode, acceptBounds) ?: continue
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = JeenyPriceResult(amount, currencyNode, PriceSourceDiagnostic.SPATIAL_CURRENCY_DISTANCE)
                }
            }

            if (currencyValues.none { OfferSignalResolver.isCurrencyLabel(it) }) continue
            for (amountFragment in fragments) {
                if (!isStandaloneAmount(amountFragment.text) || amountFragment.node == currencyNode) continue
                val currencyGroup = smallSharedGroup(currencyNode, amountFragment.node, scanRoot, getParent) ?: continue
                val currency = currencyValues.firstOrNull { OfferSignalResolver.isCurrencyLabel(it) } ?: continue
                if (hasNearbySplitMeasurementUnit(
                        amount = amountFragment,
                        fragments = fragments,
                        scanRoot = scanRoot,
                        getParent = getParent,
                        maximumDistance = currencyGroup.distance
                    )
                ) continue
                val reconstructed = "$currency ${amountFragment.text}"
                if (!OfferSignalResolver.isCurrencyBackedAmount(reconstructed)) continue
                val amount = parse(reconstructed) ?: continue
                if (!isApprovedCandidateNode(amountFragment.node, getParent) ||
                    !sharesAcceptScope(amountFragment.node, acceptNode, scanRoot, getParent, etaNode)
                ) continue
                val distance = screenDistanceFromAccept(amountFragment.node, acceptBounds) ?: continue
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = JeenyPriceResult(amount, amountFragment.node, PriceSourceDiagnostic.SPATIAL_CURRENCY_DISTANCE)
                }
            }
        }
        return best
    }

    private fun rawValues(node: AccessibilityNodeInfo): List<String> =
        listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).filter { it.isNotBlank() }

    private fun isCurrencyBackedFare(raw: String): Boolean {
        if (ProductShellAccessibilityService.isJeenyWalletOrBalanceText(raw)) return false
        if (OfferSignalResolver.isCurrencyBackedAmount(raw)) return true
        val normalized = CurrencyHelper.toEnglishDigits(raw)
        return currencyTokenRegex.containsMatchIn(normalized) && parse(normalized) != null
    }

    private fun screenDistanceFromAccept(node: AccessibilityNodeInfo, acceptBounds: Rect): Long? {
        val priceBounds = Rect()
        node.getBoundsInScreen(priceBounds)
        if (priceBounds.isEmpty || priceBounds.width() <= 0 || priceBounds.height() <= 0) {
            return 500L
        }
        return kotlin.math.abs(acceptBounds.top.toLong() - priceBounds.bottom.toLong())
    }

    fun resolve(
        scanRoot: AccessibilityNodeInfo,
        approvedNodes: List<AccessibilityNodeInfo>,
        acceptNode: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): JeenyPriceResult? = resolveNearestToAccept(
        scanRoot = scanRoot,
        approvedNodes = approvedNodes,
        acceptNode = acceptNode,
        getParent = getParent
    )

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
                if (!raw.isNullOrBlank()) {
                    fragments += JeenyPriceFragment(node, raw.trim(), node.viewIdResourceName, Rect(bounds))
                }
            }
        }
        return fragments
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

    private fun sharesAcceptScope(
        candidate: AccessibilityNodeInfo,
        acceptNode: AccessibilityNodeInfo,
        scanRoot: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        etaNode: AccessibilityNodeInfo? = null
    ): Boolean {
        if (ProductShellAccessibilityService.isInsideJeenyHeaderScope(candidate, getParent)) {
            return false
        }

        val scope = smallestSharedAncestor(candidate, acceptNode, getParent) ?: return false
        if (scope == scanRoot) {
            if (etaNode != null) {
                val etaAcceptContainer = smallestSharedAncestor(acceptNode, etaNode, getParent)
                if (etaAcceptContainer != null && etaAcceptContainer != scanRoot) {
                    if (!isDescendantOf(candidate, etaAcceptContainer, getParent)) {
                        return false
                    }
                }
            } else if (!isOrderCardContainer(scanRoot)) {
                val acceptParent = getParent(acceptNode)
                if (acceptParent != null && acceptParent != scanRoot) {
                    val grandParent = getParent(acceptParent)
                    if (grandParent == scanRoot && !isDescendantOf(candidate, acceptParent, getParent)) {
                        return false
                    }
                }
            }
        }
        val acceptDistance = ancestorDistance(acceptNode, scope, getParent) ?: return false
        return acceptDistance <= ProductShellAccessibilityService.MAX_ORDER_ANCESTOR_DEPTH
    }

    private fun isOrderCardContainer(node: AccessibilityNodeInfo): Boolean {
        val suffix = OfferSignalResolver.resourceSuffix(node.viewIdResourceName) ?: return false
        return suffix in setOf("ride_offer", "order_container", "offer_container", "ride_offer_container", "cv_estimated_fare_distance_ride_offer")
    }

    private fun ancestorDistance(
        node: AccessibilityNodeInfo,
        ancestor: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): Int? {
        var current: AccessibilityNodeInfo? = node
        var distance = 0
        while (current != null && distance <= ProductShellAccessibilityService.MAX_ORDER_ANCESTOR_DEPTH) {
            if (current == ancestor) return distance
            current = getParent(current)
            distance++
        }
        return null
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

    private fun isApprovedCandidateNode(
        node: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): Boolean {
        val pkg = node.packageName?.toString()
        if (pkg != null && TaxiTestIdentity.packageName(pkg) != ProductShellAccessibilityService.JEENY_PACKAGE) {
            return false
        }
        if (!node.isVisibleToUser ||
            ProductShellAccessibilityService.isInsideJeenyHeaderScope(node, getParent)
        ) return false
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.isEmpty) {
            getParent(node)?.getBoundsInScreen(bounds)
        }
        return !bounds.isEmpty
    }

    private fun parse(raw: String?): Int? = ProductShellAccessibilityService.parsePriceMinorUnits(raw)
    private fun isStandaloneAmount(raw: String): Boolean = OfferSignalResolver.isStandaloneAmount(raw)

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

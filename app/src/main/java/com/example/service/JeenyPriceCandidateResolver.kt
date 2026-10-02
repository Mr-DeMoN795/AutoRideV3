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
    private val currencySearchLabels = listOf("JOD", "JD", "د.أ", "د.ا", "دينار", "دينار أردني")
    private val currencyTokenRegex = Regex("\\b(?:JOD|JD)\\b|د\\.أ|د\\.ا|دينار(?:\\s+أردني)?", RegexOption.IGNORE_CASE)

    fun resolveNearestToAccept(
        scanRoot: AccessibilityNodeInfo,
        approvedNodes: List<AccessibilityNodeInfo>,
        acceptNode: AccessibilityNodeInfo,
        etaNode: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        findByText: (AccessibilityNodeInfo, String) -> List<AccessibilityNodeInfo> = { root, label ->
            try {
                root.findAccessibilityNodeInfosByText(label)?.toList().orEmpty()
            } catch (_: Throwable) {
                emptyList()
            }
        }
    ): JeenyPriceResult? {
        val acceptBounds = Rect()
        acceptNode.getBoundsInScreen(acceptBounds)
        if (acceptBounds.isEmpty) return null

        val currencyNodes = linkedSetOf<AccessibilityNodeInfo>()
        for (label in currencySearchLabels) {
            currencyNodes += findByText(scanRoot, label)
        }
        // Robolectric and some providers omit text-search results; approved nodes are still the bounded
        // set collected by the existing scan and provide a safe fallback candidate pool.
        currencyNodes += approvedNodes.filter { node ->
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
                if (!sharesOfferScope(currencyNode, acceptNode, etaNode, scanRoot, getParent, allowBroadRoot = false)) continue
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
                    !sharesOfferScope(amountFragment.node, acceptNode, etaNode, scanRoot, getParent, allowBroadRoot = false)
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

    private fun isCurrencyBackedFare(raw: String): Boolean =
        OfferSignalResolver.isCurrencyBackedAmount(raw) ||
            (ProductShellAccessibilityService.isJeenyPriceLabel(raw) && currencyTokenRegex.containsMatchIn(raw))

    private fun screenDistanceFromAccept(node: AccessibilityNodeInfo, acceptBounds: Rect): Long? {
        val priceBounds = Rect()
        node.getBoundsInScreen(priceBounds)
        if (priceBounds.isEmpty || priceBounds.width() <= 0 || priceBounds.height() <= 0) return null
        return kotlin.math.abs(acceptBounds.top.toLong() - priceBounds.bottom.toLong())
    }

    fun resolve(
        scanRoot: AccessibilityNodeInfo,
        approvedNodes: List<AccessibilityNodeInfo>,
        acceptNode: AccessibilityNodeInfo,
        etaNode: AccessibilityNodeInfo,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): JeenyPriceResult? = resolveNearestToAccept(
        scanRoot = scanRoot,
        approvedNodes = approvedNodes,
        acceptNode = acceptNode,
        etaNode = etaNode,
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
                if (!raw.isNullOrEmpty()) {
                    fragments += JeenyPriceFragment(node, raw, node.viewIdResourceName, Rect(bounds))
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

package com.example.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

internal data class JeenyRejectResult(
    val node: AccessibilityNodeInfo,
    val container: AccessibilityNodeInfo,
    val isStructuralClose: Boolean
)

/** Resolves Jeeny reject/close ("X") targets from nodes already visited by scanJeeny. */
internal object JeenyRejectCandidateResolver {
    private const val MAX_COMPOSE_ANCESTOR_DEPTH = 24

    private val explicitCloseIds = setOf(
        "reject_button", "btn_reject", "reject_btn", "button_reject",
        "reject_offer", "reject_ride", "decline_button", "btn_decline",
        "btn_reject_offer", "reject_icon",
        "close", "close_button", "btn_close", "close_btn", "button_close",
        "iv_close", "ic_close", "img_close", "close_icon", "icon_close",
        "close_btn_icon", "close_card", "close_sheet", "close_offer",
        "dismiss", "dismiss_button", "btn_dismiss", "dismiss_offer", "dismiss_icon",
        "skip", "skip_button", "btn_skip",
        "cancel", "cancel_button", "btn_cancel", "cancel_btn",
        "cancel_offer", "cancel_order", "btn_cancel_offer",
        "iv_cancel", "ic_cancel", "img_cancel",
        "ic_x", "x_button", "btn_x", "ic_cross", "cross",
        "iv_back", "ic_back", "btn_back", "back_button"
    )

    private val explicitCloseLabels = setOf(
        "reject", "reject button", "reject offer", "decline", "decline offer",
        "رفض", "رفض العرض", "رفض الطلب",
        "close", "close button", "close offer", "close dialog", "close sheet",
        "dismiss", "dismiss offer", "skip", "skip offer",
        "cancel", "cancel offer", "navigate up", "back",
        "إغلاق", "اغلاق", "غلق", "إخفاء", "تجاهل", "تخطي",
        "إلغاء", "الغاء", "إلغاء العرض", "رجوع", "عودة",
        "x", "×", "✕", "✖", "✗", "✘"
    )

    private val digitsOnlyRegex = Regex("^\\d+$")
    private val sanitizedPiiTokens = setOf(
        "passenger", "phone", "pickup", "destination", "street",
        "coordinate", "firebase", "token", "secret", "شارع"
    )

    fun hasExplicitCloseSignal(node: AccessibilityNodeInfo): Boolean {
        val suffix = OfferSignalResolver.resourceSuffix(node.viewIdResourceName)
        if (suffix != null && suffix in explicitCloseIds) return true
        val text = normalize(node.text?.toString())
        if (text != null && (text in explicitCloseLabels || ProductShellAccessibilityService.isJeenyRejectLabel(text))) {
            return true
        }
        val desc = normalize(node.contentDescription?.toString())
        if (desc != null && (desc in explicitCloseLabels || ProductShellAccessibilityService.isJeenyRejectLabel(desc))) {
            return true
        }
        return false
    }

    fun isForbiddenNonCloseLabel(raw: String?): Boolean {
        val normalized = normalize(raw) ?: return false
        if (ProductShellAccessibilityService.isJeenyAcceptLabel(normalized)) return true
        if (ProductShellAccessibilityService.isJeenyEtaLabel(normalized)) return true
        if (ProductShellAccessibilityService.isJeenyPriceLabel(normalized)) return true
        if (ProductShellAccessibilityService.isJeenyDirectionsLabel(normalized)) return true
        if (ProductShellAccessibilityService.isJeenyPickupAnchor(normalized)) return true
        if (ProductShellAccessibilityService.isJeenyDestinationAnchor(normalized)) return true
        if (ProductShellAccessibilityService.isJeenyWalletOrBalanceText(normalized)) return true
        if (OfferSignalResolver.isCurrencyBackedAmount(normalized)) return true
        if (OfferSignalResolver.isCurrencyLabel(normalized)) return true
        val resolved = OfferSignalResolver.resolve(null, normalized, null)
        if (resolved == OfferSignal.ACCEPT || resolved == OfferSignal.ETA ||
            resolved == OfferSignal.PRICE || resolved == OfferSignal.CURRENCY ||
            resolved == OfferSignal.PICKUP || resolved == OfferSignal.DESTINATION
        ) {
            return true
        }
        if (digitsOnlyRegex.matches(normalized)) return true
        if (normalized.length > 42) return true
        if (normalized.split(' ').size >= 7) return true
        return false
    }

    fun isCompactUnlabeledCloseNode(node: AccessibilityNodeInfo, boundsOut: Rect? = null): Boolean {
        if (TaxiTestIdentity.packageName(node.packageName?.toString()) != ProductShellAccessibilityService.JEENY_PACKAGE) {
            return false
        }
        if (!node.isEnabled || !node.isVisibleToUser) return false
        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        if (!text.isNullOrEmpty() && !hasExplicitCloseSignal(node)) return false
        if (!desc.isNullOrEmpty() && !hasExplicitCloseSignal(node) && isForbiddenNonCloseLabel(desc)) return false

        val bounds = boundsOut ?: Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.isEmpty || bounds.width() < 16 || bounds.height() < 16) return false
        val maxSide = maxOf(bounds.width(), bounds.height())
        val minSide = minOf(bounds.width(), bounds.height())
        return maxSide <= minSide * 2.5f && maxSide <= 420
    }

    fun resolveForOrderCard(
        scanRoot: AccessibilityNodeInfo,
        approvedNodes: List<AccessibilityNodeInfo>,
        orderContainer: AccessibilityNodeInfo,
        acceptNode: AccessibilityNodeInfo,
        etaNode: AccessibilityNodeInfo,
        priceNode: AccessibilityNodeInfo? = null,
        pickupAnchor: AccessibilityNodeInfo? = null,
        destinationAnchor: AccessibilityNodeInfo? = null,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent }
    ): JeenyRejectResult? {
        val acceptBounds = Rect().also { acceptNode.getBoundsInScreen(it) }
        val etaBounds = Rect().also { etaNode.getBoundsInScreen(it) }
        if (acceptBounds.isEmpty) return null

        val priceBounds = Rect()
        priceNode?.getBoundsInScreen(priceBounds)

        var headerMaxBottom: Int? = null
        for (node in approvedNodes) {
            if (ProductShellAccessibilityService.isInsideJeenyHeaderScope(node, getParent)) {
                val b = Rect().also { node.getBoundsInScreen(it) }
                if (!b.isEmpty) {
                    headerMaxBottom = if (headerMaxBottom == null) b.bottom else maxOf(headerMaxBottom, b.bottom)
                }
            }
        }

        val allowedContainers = mutableListOf<AccessibilityNodeInfo>()
        var currentContainer: AccessibilityNodeInfo? = orderContainer
        var depth = 0
        while (currentContainer != null && depth <= 8) {
            if (TaxiTestIdentity.packageName(currentContainer.packageName?.toString()) != ProductShellAccessibilityService.JEENY_PACKAGE) {
                break
            }
            if (currentContainer != orderContainer && subtreeContainsHeader(currentContainer, approvedNodes, getParent)) {
                break
            }
            allowedContainers.add(currentContainer)
            if (currentContainer == scanRoot) break
            currentContainer = getParent(currentContainer)
            depth++
        }

        fun isProtectedOrderNode(node: AccessibilityNodeInfo): Boolean {
            if (node == acceptNode || node == etaNode || node == priceNode ||
                node == pickupAnchor || node == destinationAnchor
            ) return true
            if (isDescendantWithin(acceptNode, node, getParent) ||
                isDescendantWithin(etaNode, node, getParent)
            ) return true
            if (priceNode != null && isDescendantWithin(priceNode, node, getParent)) return true
            if (pickupAnchor != null && isDescendantWithin(pickupAnchor, node, getParent)) return true
            if (destinationAnchor != null && isDescendantWithin(destinationAnchor, node, getParent)) return true
            return false
        }

        fun matchingContainer(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            for (c in allowedContainers) {
                if (isDescendantWithin(node, c, getParent)) {
                    return c
                }
            }
            return null
        }

        val maxCompactWidth = (acceptBounds.width() * 0.45f).coerceAtLeast(180f)
        val maxCompactHeight = (acceptBounds.height() * 2.5f).coerceAtLeast(220f)
        val estimatedCardSpan = maxOf((acceptBounds.bottom - etaBounds.top) * 2, acceptBounds.height() * 6, 480)
        val cardTopCeiling = acceptBounds.bottom - estimatedCardSpan

        // Tier 1: Explicit Reject / Close / Dismiss / Cancel / Back / X label or ID scoped to the order card
        var bestTier1: JeenyRejectResult? = null
        var bestTier1Depth = Int.MAX_VALUE
        for (node in approvedNodes) {
            if (!node.isEnabled || !node.isVisibleToUser) continue
            if (ProductShellAccessibilityService.isInsideJeenyHeaderScope(node, getParent)) continue
            if (isProtectedOrderNode(node)) continue
            val b = Rect().also { node.getBoundsInScreen(it) }
            if (b.isEmpty || b.width() <= 0 || b.height() <= 0) continue
            if (!hasExplicitCloseSignal(node)) continue

            var container = matchingContainer(node)
            var cDepth = if (container != null) allowedContainers.indexOf(container) else Int.MAX_VALUE
            if (container == null &&
                isDescendantWithin(node, scanRoot, getParent) &&
                b.bottom <= acceptBounds.top &&
                b.top >= cardTopCeiling &&
                (headerMaxBottom == null || b.top >= headerMaxBottom)
            ) {
                container = scanRoot
                cDepth = allowedContainers.size + 1
            }
            if (container == null) continue

            val targetNode = promoteToCompactClickableParentIfAppropriate(
                node = node,
                container = container,
                maxCompactWidth = maxCompactWidth,
                maxCompactHeight = maxCompactHeight,
                getParent = getParent
            )
            val isExplicitRejectSignal =
                ProductShellAccessibilityService.isJeenyRejectLabel(node.text?.toString() ?: "") ||
                    ProductShellAccessibilityService.isJeenyRejectLabel(node.contentDescription?.toString() ?: "") ||
                    OfferSignalResolver.resolve(node.viewIdResourceName, node.text?.toString(), node.contentDescription?.toString()) == OfferSignal.REJECT
            val targetHasExplicitReject =
                isExplicitRejectSignal && targetNode == node

            if (cDepth < bestTier1Depth) {
                bestTier1Depth = cDepth
                bestTier1 = JeenyRejectResult(targetNode, container, isStructuralClose = !targetHasExplicitReject)
            }
        }
        if (bestTier1 != null) return bestTier1

        // Tier 2: Compact icon/button in upper region of Jeeny order card (Compose X button)
        val outerContainer = allowedContainers.lastOrNull() ?: orderContainer
        val outerBounds = Rect().also { outerContainer.getBoundsInScreen(it) }
        val cardLeft = if (!outerBounds.isEmpty) outerBounds.left else acceptBounds.left
        val cardRight = if (!outerBounds.isEmpty) outerBounds.right else acceptBounds.right
        val cardWidth = (cardRight - cardLeft).coerceAtLeast(1)

        var bestTier2: ScoredTier2Candidate? = null

        for (node in approvedNodes) {
            if (!node.isEnabled || !node.isVisibleToUser) continue
            if (ProductShellAccessibilityService.isInsideJeenyHeaderScope(node, getParent)) continue
            if (isProtectedOrderNode(node)) continue

            val text = node.text?.toString()?.trim()
            val desc = node.contentDescription?.toString()?.trim()
            if (!text.isNullOrEmpty() && !hasExplicitCloseSignal(node)) continue
            if (!desc.isNullOrEmpty() && !hasExplicitCloseSignal(node) && isForbiddenNonCloseLabel(desc)) continue
            if (hasBlockingDescendantText(node, approvedNodes, getParent)) continue

            val b = Rect().also { node.getBoundsInScreen(it) }
            if (b.isEmpty || b.width() < 16 || b.height() < 16) continue
            if (b.width() > maxCompactWidth || b.height() > maxCompactHeight) continue
            val maxSide = maxOf(b.width(), b.height())
            val minSide = minOf(b.width(), b.height())
            if (maxSide > minSide * 2.5f) continue

            if (b.bottom > acceptBounds.top) continue
            if (!etaBounds.isEmpty && etaBounds.bottom <= acceptBounds.top && b.top > etaBounds.bottom + 80) continue
            if (!priceBounds.isEmpty && priceBounds.top > etaBounds.bottom && priceBounds.bottom <= acceptBounds.top && b.bottom > priceBounds.top + 40) continue
            if (headerMaxBottom != null && b.top < headerMaxBottom) continue
            if (b.right < cardLeft - 48 || b.left > cardRight + 48) continue

            var container = matchingContainer(node)
            var cDepth = if (container != null) allowedContainers.indexOf(container) else Int.MAX_VALUE
            if (container == null &&
                isDescendantWithin(node, scanRoot, getParent) &&
                b.top >= cardTopCeiling &&
                (headerMaxBottom == null || b.top >= headerMaxBottom)
            ) {
                container = scanRoot
                cDepth = allowedContainers.size + 1
            }
            if (container == null) continue

            val resolvedTarget = promoteToCompactClickableParentIfAppropriate(
                node = node,
                container = container,
                maxCompactWidth = maxCompactWidth,
                maxCompactHeight = maxCompactHeight,
                getParent = getParent
            )
            val resolvedClickable = isNodeClickable(resolvedTarget)

            val clickTier = if (resolvedClickable) {
                0
            } else {
                // Non-clickable fallback is strictly restricted to square-ish compact corner icons
                val isSquareCornerIcon = b.width() in 24..220 &&
                    b.height() in 24..220 &&
                    maxSide <= minSide * 1.6f &&
                    (b.left <= cardLeft + cardWidth * 0.35f || b.right >= cardRight - cardWidth * 0.35f)
                if (!isSquareCornerIcon) continue
                1
            }

            val labelTier = if (desc.isNullOrEmpty()) 0 else 1
            val distLeft = kotlin.math.abs(b.left - cardLeft)
            val distRight = kotlin.math.abs(cardRight - b.right)
            val edgeDist = minOf(distLeft, distRight)

            val candidate = ScoredTier2Candidate(resolvedTarget, container, clickTier, labelTier, cDepth, b.top, edgeDist)
            if (bestTier2 == null || isBetterTier2Candidate(candidate, bestTier2)) {
                bestTier2 = candidate
            }
        }

        return bestTier2?.let { JeenyRejectResult(it.node, it.container, isStructuralClose = true) }
    }

    fun collectTopCardDiagnosticCandidates(
        approvedNodes: List<AccessibilityNodeInfo>,
        acceptNode: AccessibilityNodeInfo?,
        etaNode: AccessibilityNodeInfo?,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        limit: Int = 6
    ): List<String> {
        if (acceptNode == null) return emptyList()
        val acceptBounds = Rect().also { acceptNode.getBoundsInScreen(it) }
        if (acceptBounds.isEmpty) return emptyList()
        val etaBounds = Rect()
        etaNode?.getBoundsInScreen(etaBounds)
        val topCeiling = if (!etaBounds.isEmpty) {
            etaBounds.top - maxOf(220, acceptBounds.height() * 2)
        } else {
            acceptBounds.top - maxOf(480, acceptBounds.height() * 4)
        }

        data class DiagRow(val top: Int, val left: Int, val line: String)
        val rows = mutableListOf<DiagRow>()
        val bounds = Rect()
        for (node in approvedNodes) {
            if (!node.isVisibleToUser || !node.isEnabled) continue
            if (node == acceptNode) continue
            if (ProductShellAccessibilityService.isInsideJeenyHeaderScope(node, getParent)) continue
            node.getBoundsInScreen(bounds)
            if (bounds.isEmpty || bounds.bottom > acceptBounds.top || bounds.top < topCeiling) continue
            if (bounds.width() < 16 || bounds.height() < 16) continue
            val isCompact = bounds.width() <= (acceptBounds.width() * 0.6f).coerceAtLeast(240f) &&
                bounds.height() <= (acceptBounds.height() * 2.5f).coerceAtLeast(240f)
            if (!isCompact && !isNodeClickable(node)) continue

            val suffix = OfferSignalResolver.resourceSuffix(node.viewIdResourceName) ?: "-"
            val clickableFlag = if (isNodeClickable(node)) "Y" else "N"
            val label = sanitizeDiagnosticLabel(node.contentDescription?.toString() ?: node.text?.toString())
            val labelPart = if (label != null) " lbl=$label" else ""
            rows.add(
                DiagRow(
                    top = bounds.top,
                    left = bounds.left,
                    line = "id=$suffix click=$clickableFlag b=[${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}]$labelPart"
                )
            )
        }

        return rows
            .sortedWith(compareBy<DiagRow> { it.top }.thenBy { it.left })
            .distinctBy { it.line }
            .take(limit)
            .map { it.line }
    }

    private fun sanitizeDiagnosticLabel(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim().replace(Regex("\\s+"), " ")
        if (trimmed.length > 22) return null
        val lower = trimmed.lowercase()
        if (sanitizedPiiTokens.any { lower.contains(it) }) return null
        if (lower.split(' ').size >= 4) return null
        return "\"$trimmed\""
    }

    private data class ScoredTier2Candidate(
        val node: AccessibilityNodeInfo,
        val container: AccessibilityNodeInfo,
        val clickTier: Int,
        val labelTier: Int,
        val containerDepth: Int,
        val top: Int,
        val cornerDistance: Int
    )

    private fun isBetterTier2Candidate(
        candidate: ScoredTier2Candidate,
        currentBest: ScoredTier2Candidate
    ): Boolean {
        if (candidate.clickTier != currentBest.clickTier) return candidate.clickTier < currentBest.clickTier
        if (candidate.labelTier != currentBest.labelTier) return candidate.labelTier < currentBest.labelTier
        if (candidate.containerDepth != currentBest.containerDepth) return candidate.containerDepth < currentBest.containerDepth
        if (candidate.top != currentBest.top) return candidate.top < currentBest.top
        return candidate.cornerDistance < currentBest.cornerDistance
    }

    private fun promoteToCompactClickableParentIfAppropriate(
        node: AccessibilityNodeInfo,
        container: AccessibilityNodeInfo,
        maxCompactWidth: Float,
        maxCompactHeight: Float,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): AccessibilityNodeInfo {
        if (isNodeClickable(node)) return node
        var current = getParent(node)
        var depth = 0
        val bounds = Rect()
        while (current != null && depth < 3 && current != container) {
            if (TaxiTestIdentity.packageName(current.packageName?.toString()) != ProductShellAccessibilityService.JEENY_PACKAGE) {
                break
            }
            if (current.isEnabled && current.isVisibleToUser && isNodeClickable(current) &&
                !ProductShellAccessibilityService.isInsideJeenyHeaderScope(current, getParent) &&
                isDescendantWithin(current, container, getParent)
            ) {
                current.getBoundsInScreen(bounds)
                if (!bounds.isEmpty && bounds.width() <= maxCompactWidth && bounds.height() <= maxCompactHeight) {
                    return current
                }
            }
            current = getParent(current)
            depth++
        }
        return node
    }

    private fun subtreeContainsHeader(
        container: AccessibilityNodeInfo,
        approvedNodes: List<AccessibilityNodeInfo>,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): Boolean {
        return approvedNodes.any { node ->
            ProductShellAccessibilityService.isInsideJeenyHeaderScope(node, getParent) &&
                isDescendantWithin(node, container, getParent)
        }
    }

    private fun hasBlockingDescendantText(
        node: AccessibilityNodeInfo,
        approvedNodes: List<AccessibilityNodeInfo>,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): Boolean {
        for (other in approvedNodes) {
            if (other == node) continue
            if (!isDescendantWithin(other, node, getParent)) continue
            val t = other.text?.toString()?.trim()
            if (!t.isNullOrEmpty() && !hasExplicitCloseSignal(other)) {
                return true
            }
            val d = other.contentDescription?.toString()?.trim()
            if (!d.isNullOrEmpty() && !hasExplicitCloseSignal(other) && isForbiddenNonCloseLabel(d)) {
                return true
            }
        }
        return false
    }

    private fun isDescendantWithin(
        node: AccessibilityNodeInfo?,
        ancestor: AccessibilityNodeInfo?,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
        maxDepth: Int = MAX_COMPOSE_ANCESTOR_DEPTH
    ): Boolean {
        if (node == null || ancestor == null) return false
        if (node == ancestor) return true
        var current: AccessibilityNodeInfo? = getParent(node)
        var depth = 0
        while (current != null && depth < maxDepth) {
            if (current == ancestor) return true
            current = getParent(current)
            depth++
        }
        return false
    }

    private fun isNodeClickable(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable) return true
        return try {
            node.actionList?.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun normalize(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return raw.trim().lowercase().replace(Regex("\\s+"), " ")
    }
}

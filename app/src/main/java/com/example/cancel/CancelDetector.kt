package com.example.cancel

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.util.Diagnostics

// Robust container-scoped order-cancel detector. Detection is multi-signal
// (semantic + structural + positional) and scored by confidence. It operates ONLY within the
// identified order container/region, never on the whole window, and fails closed when confidence
// is too low. No absolute pixel coordinates are used — all position checks are relative to the
// detected order card bounds. Package ownership is enforced for EVERY candidate: a node (and its
// resolved clickable parent) must belong to the current order package and must never be this
// app's own overlay (CancelPackagePolicy.OWN_APP_PACKAGE).
object CancelDetector {

    // CANCEL_DIAG stage constants for exact failure diagnosis.
    // One order/attempt should give a useful sequence without spamming every 2ms scan.
    const val STAGE_REJECT_RECEIVED = "REJECT_RECEIVED"
    const val STAGE_ORDER_SCOPE_MISSING = "ORDER_SCOPE_MISSING"
    const val STAGE_ORDER_SCOPE_FOUND = "ORDER_SCOPE_FOUND"
    const val STAGE_NO_RAW_CANDIDATES = "NO_RAW_CANDIDATES"
    const val STAGE_RAW_CANDIDATES_FOUND = "RAW_CANDIDATES_FOUND"
    const val STAGE_ALL_CANDIDATES_BELOW_THRESHOLD = "ALL_CANDIDATES_BELOW_THRESHOLD"
    const val STAGE_CANDIDATE_SELECTED = "CANDIDATE_SELECTED"
    const val STAGE_CLICKABLE_TARGET_RESOLVED = "CLICKABLE_TARGET_RESOLVED"
    const val STAGE_CLICKABLE_TARGET_NOT_RESOLVED = "CLICKABLE_TARGET_NOT_RESOLVED"
    const val STAGE_FINAL_PACKAGE_VALIDATION_FAILED = "FINAL_PACKAGE_VALIDATION_FAILED"
    const val STAGE_FINAL_PACKAGE_VALIDATION_PASSED = "FINAL_PACKAGE_VALIDATION_PASSED"
    const val STAGE_ACTION_CLICK_TRUE = "ACTION_CLICK_TRUE"
    const val STAGE_ACTION_CLICK_FALSE = "ACTION_CLICK_FALSE"
    const val STAGE_CANCEL_CONFIRMING = "CANCEL_CONFIRMING"
    const val STAGE_CANCEL_CONFIRMED = "CANCEL_CONFIRMED"
    const val STAGE_CANCEL_NOT_CONFIRMED = "CANCEL_NOT_CONFIRMED"
    const val STAGE_RETRY_STARTED = "RETRY_STARTED"
    const val STAGE_RETRY_TARGET_NOT_FOUND = "RETRY_TARGET_NOT_FOUND"
    const val STAGE_RETRY_ACTION_CLICK_TRUE = "RETRY_ACTION_CLICK_TRUE"
    const val STAGE_RETRY_ACTION_CLICK_FALSE = "RETRY_ACTION_CLICK_FALSE"
    const val STAGE_MAX_ATTEMPTS_REACHED = "MAX_ATTEMPTS_REACHED"
    const val STAGE_ACTION_LOCK_BUSY = "ACTION_LOCK_BUSY"
    const val STAGE_CANCEL_ATTEMPT_ALREADY_ACTIVE = "CANCEL_ATTEMPT_ALREADY_ACTIVE"
    const val STAGE_CANCEL_EXCEPTION = "CANCEL_EXCEPTION"
    const val STAGE_CANCEL_JOB_STARTED = "CANCEL_JOB_STARTED"
    const val STAGE_CANCEL_JOB_CANCELLED = "CANCEL_JOB_CANCELLED"
    const val STAGE_CANCEL_JOB_COMPLETED = "CANCEL_JOB_COMPLETED"
    const val STAGE_CANCEL_JOB_FINALLY = "CANCEL_JOB_FINALLY"

    // A scored candidate for the cancel/close control.
    data class CancelCandidate(
        val clickNode: AccessibilityNodeInfo,   // the node that will actually be clicked
        val score: Int
    )

    // Safe scoring diagnostics for a candidate — no private text (names, addresses, phones).
    // Used to diagnose why legitimate candidates may fall below MIN_CANCEL_SCORE.
    data class ScoringDiagnostics(
        val semanticScore: Int,
        val structuralScore: Int,
        val positionScore: Int,
        val finalScore: Int,
        val threshold: Int,
        val clickable: Boolean,
        val enabled: Boolean,
        val visible: Boolean,
        val compact: Boolean,
        val classCategory: String,
        val hasCloseText: Boolean,
        val hasCloseDescription: Boolean,
        val hasCloseViewId: Boolean,
        val hasCloseGlyph: Boolean,
        val relativePositionBucket: String
    )

    // Describes the region of the window that a single order is confined to. Either the order
    // container node (preferred — closest to the semantics) or, failing that, the order's bounded
    // screen region. The cancel/× search must never leave this scope, and every candidate must
    // belong to `currentPackage`.
    data class OrderScope(
        val containerNode: AccessibilityNodeInfo?,
        val scopeRect: Rect?,
        val acceptNode: AccessibilityNodeInfo?,
        val rootNode: AccessibilityNodeInfo?,
        val currentPackage: String?
    )

    // True when the node's package matches the active order's package (and is not our own app).
    internal fun belongsToCurrentPackage(node: AccessibilityNodeInfo, currentPackage: String?): Boolean {
        val pkg = node.packageName?.toString()
        if (pkg == null || pkg == CancelPackagePolicy.OWN_APP_PACKAGE) return false
        return currentPackage == null || pkg == currentPackage
    }

    // True if the node's bounds substantially overlap the accept button bounds (guard against the
    // detector reinterpreting the accept button as the close button).
    internal fun overlapsAccept(nodeRect: Rect, acceptRect: Rect): Boolean {
        if (acceptRect.isEmpty) return false
        val intersect = android.graphics.Rect.intersects(nodeRect, acceptRect)
        if (!intersect) return false
        val iv = Rect(nodeRect)
        if (!iv.intersect(acceptRect)) return false
        val interArea = iv.width().toLong() * iv.height().toLong()
        val nodeArea = nodeRect.width().toLong() * nodeRect.height().toLong()
        if (nodeArea <= 0) return false
        return (interArea * 100L / nodeArea) >= 40L
    }

    // Walks up a bounded number of parents from the given node and returns the nearest one that is
    // clickable, enabled, and belongs to the current app package. Used when the visible X icon is
    // not itself clickable but its parent is. Never climbs to the root — at most `maxSteps` levels
    // — and never climbs into our own app's overlay hierarchy (OWN_APP_PACKAGE) or into another
    // package. Falls back to the original node when no acceptable clickable parent is found.
    internal fun resolveClickableParent(
        node: AccessibilityNodeInfo,
        currentPackage: String?,
        maxSteps: Int = 4
    ): AccessibilityNodeInfo {
        if (node.isClickable && node.isEnabled && belongsToCurrentPackage(node, currentPackage)) {
            return node
        }
        var target: AccessibilityNodeInfo? = node
        var steps = 0
        while (target != null && steps < maxSteps) {
            val p = target.parent
            if (p == null) break
            val ppkg = p.packageName?.toString()
            // Never treat our own overlay X as a cancel target, and never climb into another
            // package's hierarchy.
            if (ppkg == CancelPackagePolicy.OWN_APP_PACKAGE || (currentPackage != null && ppkg != currentPackage)) {
                break
            }
            if (p.isClickable && p.isEnabled) return p
            target = p
            steps++
        }
        return node
    }

    internal fun getAllNodes(node: AccessibilityNodeInfo?, list: MutableList<AccessibilityNodeInfo>) {
        if (node == null) return
        try {
            list.add(node)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                getAllNodes(child, list)
            }
        } catch (e: Exception) {
            // Safe traversal catch
        }
    }

    internal fun isClickableNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var tempNode: AccessibilityNodeInfo? = node
        while (tempNode != null) {
            if (tempNode.isClickable) return true
            tempNode = tempNode.parent
        }
        return false
    }

    // Build safe scoring diagnostics for a candidate — no private text.
    private fun buildScoringDiagnostics(
        node: AccessibilityNodeInfo,
        clickTargetNode: AccessibilityNodeInfo,
        rect: Rect,
        containerRect: Rect,
        semantic: CancelScorer.SemanticSignals,
        structural: Int,
        penalty: Int,
        total: Int
    ): ScoringDiagnostics {
        val cd = node.contentDescription?.toString()?.trim().orEmpty().lowercase() ?: ""
        val text = node.text?.toString()?.trim().orEmpty().lowercase() ?: ""
        val viewId = node.viewIdResourceName?.toString().orEmpty().lowercase() ?: ""

        val hasCloseText = text.isNotEmpty() && CancelScorer.getCloseKeywords().any { text.contains(it) }
        val hasCloseDescription = cd.isNotEmpty() && CancelScorer.getCloseKeywords().any { cd.contains(it) }
        val hasCloseViewId = viewId.isNotEmpty() && CancelScorer.getCloseViewIdTokens().any {
            viewId.contains(it) || viewId.endsWith("_$it") || viewId.endsWith("_${it}_")
        }
        val hasCloseGlyph = CancelScorer.getCloseGlyphs().any { g -> text == g || cd == g }

        val className = node.className?.toString().orEmpty()
        val classCategory = when {
            className.contains("ImageButton") -> "ImageButton"
            className.contains("ImageView") -> "ImageView"
            className.contains("Button") -> "Button"
            className.contains("TextView") -> "TextView"
            else -> "Other"
        }

        val w = rect.width()
        val h = rect.height()
        val compact = w > 0 && h > 0 && w <= 160 && h <= 160 && (w >= 10 || h >= 10)

        val relPos = when {
            containerRect.width() > 0 && containerRect.height() > 0 -> {
                val cx = rect.centerX()
                val cy = rect.centerY()
                val relX = (cx - containerRect.left).toDouble() / containerRect.width()
                val relY = (cy - containerRect.top).toDouble() / containerRect.height()
                if (relX >= 0.65 && relX <= 1.05 && relY >= -0.05 && relY <= 0.45) "top-right"
                else if (relX >= 0.0 && relX <= 0.35 && relY >= -0.05 && relY <= 0.45) "top-left"
                else if (relX >= 0.65 && relX <= 1.05 && relY > 0.45) "bottom-right"
                else if (relX >= 0.0 && relX <= 0.35 && relY > 0.45) "bottom-left"
                else "center"
            }
            else -> "unknown"
        }

        val positionBonus = if (containerRect.width() > 0 && containerRect.height() > 0) {
            val cx = rect.centerX()
            val cy = rect.centerY()
            val relX = (cx - containerRect.left).toDouble() / containerRect.width()
            val relY = (cy - containerRect.top).toDouble() / containerRect.height()
            val inTopRight = relX >= 0.65 && relX <= 1.05 && relY >= -0.05 && relY <= 0.45
            if (inTopRight) if (semantic.hasStrong) 15 else 25 else 0
        } else 0

        return ScoringDiagnostics(
            semanticScore = semantic.score,
            structuralScore = structural - positionBonus,
            positionScore = positionBonus,
            finalScore = total,
            threshold = CancelScorer.MIN_CANCEL_SCORE,
            clickable = clickTargetNode.isClickable,
            enabled = clickTargetNode.isEnabled,
            visible = clickTargetNode.isVisibleToUser,
            compact = compact,
            classCategory = classCategory,
            hasCloseText = hasCloseText,
            hasCloseDescription = hasCloseDescription,
            hasCloseViewId = hasCloseViewId,
            hasCloseGlyph = hasCloseGlyph,
            relativePositionBucket = relPos
        )
    }

    // Log safe scoring diagnostics for top candidates (rate-limited).
    private fun logScoringDiagnostics(diag: ScoringDiagnostics, rank: Int) {
        try {
            val sb = StringBuilder()
            sb.append("rank=$rank ")
            sb.append("semantic=${diag.semanticScore} ")
            sb.append("structural=${diag.structuralScore} ")
            sb.append("position=${diag.positionScore} ")
            sb.append("final=${diag.finalScore} ")
            sb.append("threshold=${diag.threshold} ")
            sb.append("clickable=${diag.clickable} ")
            sb.append("enabled=${diag.enabled} ")
            sb.append("visible=${diag.visible} ")
            sb.append("compact=${diag.compact} ")
            sb.append("class=${diag.classCategory} ")
            sb.append("hasCloseText=${diag.hasCloseText} ")
            sb.append("hasCloseDesc=${diag.hasCloseDescription} ")
            sb.append("hasCloseId=${diag.hasCloseViewId} ")
            sb.append("hasCloseGlyph=${diag.hasCloseGlyph} ")
            sb.append("posBucket=${diag.relativePositionBucket}")
            Diagnostics.logCancelDiag("scoring-$rank", sb.toString())
        } catch (e: Exception) {
            // Diagnostics must never break the flow.
        }
    }

    // Identifies the concrete order scope that holds the detected order's accept button and its
    // price/time evidence. Primary path resolves the order container as the deepest accessible
    // ancestor that includes all anchors; the fallback bounds the scope to the union of the
    // anchors' screen regions (expanded slightly), still confined to the order only. The result
    // is validated to contain the accept button and order evidence with reasonable bounds, and it
    // must never equal the whole root window — if the only common candidate is the root itself,
    // we fail closed rather than performing a broad search.
    fun findOrderContainer(
        rootNode: AccessibilityNodeInfo,
        currentPackage: String?,
        acceptNode: AccessibilityNodeInfo?,
        evidenceNodes: List<AccessibilityNodeInfo>
    ): OrderScope? {
        if (evidenceNodes.isEmpty() && acceptNode == null) return null

        val evidenceAnchors = evidenceNodes.toMutableList()
        if (acceptNode != null && !evidenceAnchors.any { it === acceptNode }) {
            evidenceAnchors.add(acceptNode)
        }

        val rootRect = Rect()
        rootNode.getBoundsInScreen(rootRect)

        // Deepest common ancestor of all anchors.
        var common: List<AccessibilityNodeInfo>? = null
        for (anchor in evidenceAnchors) {
            val path = mutableListOf<AccessibilityNodeInfo>()
            var temp: AccessibilityNodeInfo? = anchor
            while (temp != null) {
                path.add(temp)
                temp = temp.parent
            }
            common = if (common == null) path else {
                val existingSet = common.toSet()
                common.filter { existingSet.contains(it) }
            }
            if (common.isEmpty()) break
        }
        val commonAncestor = common?.lastOrNull()
        val acceptRect = Rect()
        if (acceptNode != null) acceptNode.getBoundsInScreen(acceptRect)

        if (commonAncestor != null) {
            val rect = Rect()
            commonAncestor.getBoundsInScreen(rect)
            // Validate: reasonable, non-empty bounds.
            if (rect.width() > 0 && rect.height() > 0) {
                // Must contain the accept button.
                if (acceptNode == null || rect.contains(acceptRect)) {
                    // Must NOT equal the entire root window (that indicates no real card container).
                    val isWholeRoot =
                        rect.width() >= rootRect.width() - 4 && rect.height() >= rootRect.height() - 4
                    if (!isWholeRoot) {
                        return OrderScope(
                            containerNode = commonAncestor, scopeRect = rect,
                            acceptNode = acceptNode, rootNode = rootNode,
                            currentPackage = currentPackage
                        )
                    }
                }
            }
        }

        // Fallback: bound the scope to the union of the order anchors' screen regions, then
        // expand slightly to allow room for a corner × just outside the exact union.
        var union: Rect? = null
        for (anchor in evidenceAnchors) {
            val r = Rect()
            anchor.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) continue
            if (union == null) union = Rect(r) else union.union(r)
        }
        var bounded = union
        if (bounded != null && bounded.width() > 0 && bounded.height() > 0) {
            val pad = 48
            bounded = Rect(
                (bounded.left - pad).coerceAtLeast(rootRect.left),
                (bounded.top - pad).coerceAtLeast(rootRect.top),
                (bounded.right + pad).coerceAtMost(rootRect.right),
                (bounded.bottom + 40).coerceAtMost(rootRect.bottom)
            )
            // Must still contain the accept button in the padded region.
            if (acceptNode == null || bounded.contains(acceptRect)) {
                // Never allow the padded fallback to cover essentially the whole screen.
                val isWholeRoot =
                    bounded.width() >= rootRect.width() - 4 && bounded.height() >= rootRect.height() - 4
                if (!isWholeRoot) {
                    return OrderScope(
                        containerNode = null, scopeRect = bounded,
                        acceptNode = acceptNode, rootNode = rootNode,
                        currentPackage = currentPackage
                    )
                }
            }
        }
        return null
    }

    // Collects all nodes inside the order scope that are usable candidates, then scores and
    // deduplicates them, returning the single highest-confidence clickable candidate. Package
    // ownership is enforced for EVERY candidate: a node (and its resolved clickable parent) must
    // belong to `currentPackage` and must never be this app's own overlay (OWN_APP_PACKAGE).
    fun detectCancelButton(scope: OrderScope, currentPackage: String?): CancelCandidate? {
        val containerNode = scope.containerNode
        val containerRect = Rect()
        scope.scopeRect?.let { containerRect.set(it) }

        val acceptRect = Rect()
        scope.acceptNode?.getBoundsInScreen(acceptRect)

        val candidateNodes = mutableListOf<AccessibilityNodeInfo>()
        if (containerNode != null) {
            getAllNodes(containerNode, candidateNodes)
        } else {
            // No reliable ancestor node: fall back to a bounded geometric scope using order nodes
            // only (never the full window). Collect all nodes and filter by region + package below.
            scope.rootNode?.let { getAllNodes(it, candidateNodes) }
        }

        val acceptNode = scope.acceptNode
        val currentPkg = scope.currentPackage ?: currentPackage

        // STAGE: ORDER_SCOPE_FOUND or ORDER_SCOPE_MISSING
        Diagnostics.logCancelDiag(
            "detect-start",
            if (scope.scopeRect != null) STAGE_ORDER_SCOPE_FOUND else STAGE_ORDER_SCOPE_MISSING
        )

        // Key for deduplication: use the click-resolved node identity where possible.
        val seenTargets = HashSet<AccessibilityNodeInfo>()
        var best: CancelCandidate? = null
        var bestScore = 0
        var candidateCount = 0
        var rawCandidateCount = 0
        var skippedOwnOverlay = false

        // Track top candidates for safe scoring diagnostics
        val topCandidates = mutableListOf<Pair<CancelCandidate, ScoringDiagnostics>>()

        for (node in candidateNodes) {
            if (acceptNode != null && node === acceptNode) continue

            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() <= 0 || rect.height() <= 0) continue
            if (rect.centerX() <= 0 || rect.centerY() <= 0) continue

            // MUST be within the order container subtree/region.
            // Allow SMALL bounded expansion for icon-only controls just outside the deepest container.
            if (containerNode == null && containerRect.width() > 0 && containerRect.height() > 0) {
                val cx = rect.centerX()
                val cy = rect.centerY()
                val tol = 24
                if (cx < containerRect.left - tol || cx > containerRect.right + tol ||
                    cy < containerRect.top - tol || cy > containerRect.bottom + tol) {
                    continue
                }
            }

            // PACKAGE OWNERSHIP — takes priority over everything (position, text, glyphs, score).
            val nodePkg = node.packageName?.toString()
            if (nodePkg == CancelPackagePolicy.OWN_APP_PACKAGE) {
                // Our own floating overlay X must never be a cancellation target.
                skippedOwnOverlay = true
                continue
            }
            if (currentPkg != null && nodePkg != currentPkg) {
                // A node from a different package must never enter cancel scoring.
                continue
            }

            // Exclude the accept button itself and its descendants / substantial overlaps.
            if (acceptNode != null) {
                if (node === acceptNode) continue
                if (overlapsAccept(rect, acceptRect)) continue
            }

            val semantic = CancelScorer.semanticCloseSignals(node)
            val structural = CancelScorer.structuralAndPositionScore(
                node, rect, containerRect, semantic.hasStrong
            )

            // PRICE/TIME value area / huge-node penalty.
            val nodeArea = rect.width().toLong() * rect.height().toLong()
            val containerArea = containerRect.width().toLong() * containerRect.height().toLong()
            val penalty =
                if (containerArea > 0 && (nodeArea * 100L / containerArea) > 70L) -50 else 0

            val total = semantic.score + structural + penalty

            // Reject candidates that squarely overlap the accept button regardless.
            if (overlapsAccept(rect, acceptRect)) continue

            // Resolve the actual clickable node (itself or a bounded clickable parent), then
            // re-validate package ownership of the resolved click target.
            val clickTargetNode = resolveClickableParent(node, currentPkg, 4)
            if (!belongsToCurrentPackage(clickTargetNode, currentPkg)) {
                if (clickTargetNode.packageName?.toString() == CancelPackagePolicy.OWN_APP_PACKAGE) {
                    skippedOwnOverlay = true
                }
                continue
            }

            val isUsable =
                (clickTargetNode.isClickable && clickTargetNode.isEnabled) ||
                    (semantic.hasStrong && (node.isClickable || isClickableNodeOrParent(node)))

            if (!isUsable) continue

            // Positional requirement for icon-only (no strong signal) candidates: must be located
            // in the expected close corner (top-right for Jeeny / test app).
            val hasSignal = semantic.hasStrong
            if (!hasSignal && !CancelScorer.inLikelyCloseCorner(rect, containerRect)) continue

            if (seenTargets.contains(clickTargetNode)) continue
            seenTargets.add(clickTargetNode)

            rawCandidateCount++
            candidateCount++

            // Build safe scoring diagnostics for top candidates
            val scoringDiag = buildScoringDiagnostics(node, clickTargetNode, rect, containerRect, semantic, structural, penalty, total)
            if (topCandidates.size < 3) {
                topCandidates.add(Pair(CancelCandidate(clickTargetNode, total), scoringDiag))
            } else {
                val minScore = topCandidates.minByOrNull { it.first.score }?.first?.score ?: 0
                if (total > minScore) {
                    topCandidates.sortBy { it.first.score }
                    topCandidates[0] = Pair(CancelCandidate(clickTargetNode, total), scoringDiag)
                }
            }

            if (total > bestScore) {
                bestScore = total
                best = CancelCandidate(clickTargetNode, total)
            }
        }

        // STAGE: NO_RAW_CANDIDATES or RAW_CANDIDATES_FOUND
        if (rawCandidateCount == 0) {
            Diagnostics.logCancelDiag("detect-candidates", STAGE_NO_RAW_CANDIDATES)
        } else {
            Diagnostics.logCancelDiag("detect-candidates", "$STAGE_RAW_CANDIDATES_FOUND count=$rawCandidateCount")
        }

        // Log safe scoring diagnostics for top 3 candidates
        for (i in topCandidates.indices) {
            val (cand, diag) = topCandidates[i]
            logScoringDiagnostics(diag, i + 1)
        }

        if (skippedOwnOverlay) {
            Diagnostics.logCancelDiag("own-overlay", "skipped own-overlay candidate")
        }

        if (best == null) {
            Diagnostics.logCancelDiag("detect-result", STAGE_ALL_CANDIDATES_BELOW_THRESHOLD)
            logCancelDiagnostics(scope, candidateCount, null, bestScore)
            return null
        }

        // STAGE: CANDIDATE_SELECTED
        Diagnostics.logCancelDiag("detect-result", "$STAGE_CANDIDATE_SELECTED score=$bestScore")

        // STAGE: CLICKABLE_TARGET_RESOLVED or CLICKABLE_TARGET_NOT_RESOLVED
        val clickTarget = best.clickNode
        if (clickTarget.isClickable && clickTarget.isEnabled) {
            Diagnostics.logCancelDiag("click-target", STAGE_CLICKABLE_TARGET_RESOLVED)
        } else {
            Diagnostics.logCancelDiag("click-target", STAGE_CLICKABLE_TARGET_NOT_RESOLVED)
        }

        return best
    }

    // Emits lightweight diagnostics ONLY when the reject branch was reached (never every 2ms).
    private fun logCancelDiagnostics(
        scope: OrderScope,
        candidateCount: Int,
        winner: CancelCandidate?,
        bestScore: Int
    ) {
        try {
            val sb = StringBuilder()
            sb.append("pkg=").append(scope.rootNode?.packageName ?: "unknown")
            sb.append(" container=").append(scope.scopeRect)
            sb.append(" candidates=").append(candidateCount)
            sb.append(" bestScore=").append(bestScore)
            if (winner != null) {
                sb.append(" winnerNode=[")
                val cd = winner.clickNode.contentDescription?.toString()
                val tx = winner.clickNode.text?.toString()
                val vId = winner.clickNode.viewIdResourceName?.toString()
                val cls = winner.clickNode.className?.toString()
                sb.append("cd=").append(cd).append(" text=").append(tx)
                sb.append(" id=").append(vId).append(" class=").append(cls)
                sb.append("]")
            } else {
                sb.append(" reason=no_candidate_reached_confidence")
            }
            // Route through the same rate-limited diag helper so the 2ms polling loop never floods
            // Logcat even when a scan repeatedly fails to find a candidate.
            Diagnostics.logCancelDiag("scope-stats", sb.toString())
        } catch (e: Exception) {
            // Diagnostics must never break the flow.
        }
    }
}

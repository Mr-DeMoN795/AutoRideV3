package com.example.rebuild.automation.petra

import android.view.accessibility.AccessibilityNodeInfo
import com.example.cancel.CancelDetector
import com.example.petra.PetraOrderParser
import com.example.rebuild.automation.RebuildScannerSupport
import com.example.rebuild.automation.RebuildSemanticNodes
import com.example.rebuild.automation.model.RebuildOrderSnapshot
import com.example.service.ScanConfigSnapshot
import com.example.service.TaxiApp
import kotlin.math.roundToInt

/**
 * Petra provider adapter.
 *
 * The strict bounded Petra hot path runs first. If the provider tree is still rendering or a
 * relevant field landed beyond that hot-path budget, one bounded semantic fallback pass reuses the
 * same exact Petra parsing rules. No generic Jeeny scanner is involved.
 */
object PetraScanner {

    fun scan(root: AccessibilityNodeInfo, config: ScanConfigSnapshot): RebuildOrderSnapshot {
        val pkg = root.packageName?.toString().orEmpty()

        PetraFastPath.probe(root)?.let { fast ->
            val evidence = listOf(fast.priceNode, fast.etaNode)
            val scope = runCatching {
                CancelDetector.findOrderContainer(root, pkg, fast.acceptNode, evidence)
            }.getOrNull()
            if (scope != null) {
                val location = RebuildScannerSupport.resolveLocation(
                    scope,
                    visibleNodes = null,
                    blockedLocations = config.blockedLocations
                )
                val etaSeconds = (fast.etaMinutes * 60.0).roundToInt()
                val identityPrice = fast.price.toString()
                val identityTime = fast.etaMinutes.toString()
                return RebuildOrderSnapshot(
                    provider = TaxiApp.PETRA_RIDE,
                    packageName = pkg,
                    price = fast.price.toFloat(),
                    etaSeconds = etaSeconds,
                    acceptNode = fast.acceptNode,
                    rejectNode = fast.rejectNode,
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

        return semanticFallback(root, config)
    }

    private fun semanticFallback(
        root: AccessibilityNodeInfo,
        config: ScanConfigSnapshot
    ): RebuildOrderSnapshot {
        val pkg = root.packageName?.toString().orEmpty()
        val nodes = RebuildSemanticNodes.collect(
            root,
            expectedPackage = pkg,
            maxVisited = FALLBACK_MAX_VISITED
        )

        var accept: AccessibilityNodeInfo? = null
        var reject: AccessibilityNodeInfo? = null
        var priceNode: AccessibilityNodeInfo? = null
        var etaNode: AccessibilityNodeInfo? = null
        var price: Double? = null
        var etaMinutes: Double? = null

        for (node in nodes) {
            val label = RebuildSemanticNodes.label(node)
            if (label.isEmpty()) continue

            if (accept == null && PetraOrderParser.isExactAccept(label)) {
                accept = node
            }
            if (reject == null && PetraOrderParser.isExactReject(label)) {
                reject = node
            }
            if (price == null) {
                PetraOrderParser.parsePrice(label)?.let {
                    price = it
                    priceNode = node
                }
            }
            if (etaMinutes == null) {
                PetraOrderParser.parseTimeDistance(label)?.let {
                    etaMinutes = it.time
                    etaNode = node
                }
            }
        }

        val evidence = buildList {
            priceNode?.let(::add)
            etaNode?.let { if (!contains(it)) add(it) }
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
        val etaSeconds = etaMinutes?.times(60.0)?.roundToInt()
        val identityPrice = price?.toString()
        val identityTime = etaMinutes?.toString()
        val priceReady = !config.isPriceEnabled || price != null

        return RebuildOrderSnapshot(
            provider = TaxiApp.PETRA_RIDE,
            packageName = pkg,
            price = price?.toFloat(),
            etaSeconds = etaSeconds,
            acceptNode = accept,
            rejectNode = reject,
            evidenceNodes = evidence,
            scope = scope,
            locationState = location.first,
            matchedBlockedEntry = location.second,
            identityPriceToken = identityPrice,
            identityTimeToken = identityTime,
            fingerprint = (accept ?: reject)?.let {
                RebuildScannerSupport.stableFingerprint(
                    pkg,
                    it,
                    scope,
                    identityPrice,
                    identityTime
                )
            },
            complete = accept != null && priceReady && etaSeconds != null && scope != null,
            fastPath = false
        )
    }

    fun resolveRejectTarget(
        root: AccessibilityNodeInfo,
        fresh: RebuildOrderSnapshot
    ): AccessibilityNodeInfo? =
        PetraCancel.resolve(fresh) ?: PetraCancel.resolveFallback(root, fresh.packageName, fresh.scope)

    private const val FALLBACK_MAX_VISITED = 384
}

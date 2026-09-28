package com.example.service.scanner.jeeny

import android.view.accessibility.AccessibilityNodeInfo
import com.example.scanner.OrderScanner
import com.example.service.CurrencyHelper
import com.example.service.OrderActionChecks
import com.example.service.ScanConfigSnapshot
import com.example.service.TaxiClickTargetSafety

// R2B + STAGE 3A — Synchronous Jeeny detection child. Receives a supplied root and the observed
// scan config snapshot, calls OrderScanner once, and returns the detection/evidence inputs the
// father needs to run classification, Stage-1 correlation, location gating, timers, and
// accept/reject actions. This object owns NO service state, NO root acquisition, NO logging,
// and NO coroutines — it is a pure, single-call orchestrator over existing helpers.
//
// STAGE 3A resource-IDs — Jeeny layout hints extracted from the Jeeny 23.18.3 APK (STATIC_ONLY:
// they exist in the resource table, but their runtime presence/hierarchy is not yet verified on a
// real device). Each is matched ONLY as a fully-qualified "<root.package>:id/<name>" view-id, so
// a candidate from any other package is ignored (fail-closed). The id fast path is STRONGER than
// text evidence but never exclusive:
//   - a package-validated "ride_offer_accept" becomes the accept target with priority over the
//     cheap text accept (disambiguates multi-offer / menu "قبول" screens);
//   - "estimated_fare" / "ride_offer_eta" fill price/ETA ONLY when the text scan found neither,
//     so the well-tested text extraction stays authoritative whenever both signals exist.
// Matching inspects the ALREADY-collected text nodes (no second accessibility traversal), keeps
// exactly one OrderScanner.scan call, and never touches the Stage-1 correlation or any action.
//
// Known limitations (Stage 3A scope keeps AutoClickerService frozen):
//   - id matching can only see text-bearing nodes (visibleTextNodes), so text-less/icon-only
//     controls are unreachable — the same reach the text scanner already has;
//   - the father's click-time live re-verification re-scans text-only; id-resolved accept/evidence
//     influences classification, Stage-1 correlation, and the order fingerprint, but the final
//     click target is re-resolved from text. Closing that gap is a father-side (Stage 3B) change.
object JeenyDetector {

    // Fully-qualified "<package>:id/<name>" view-ids that identify Jeeny order controls. The lower
    // case is normalized because Android view-id names are conventionally lowercase.
    private const val RESOURCE_ID_HINT_ACCEPT = "ride_offer_accept"
    private const val RESOURCE_ID_HINT_FARE = "estimated_fare"
    private const val RESOURCE_ID_HINT_ETA = "ride_offer_eta"

    data class JeenyDetection(
        val scan: OrderScanner.OrderScanResult,
        val acceptCandidate: AccessibilityNodeInfo?,
        val hasOrderEvidence: Boolean,
        val requiredFieldsReady: Boolean
    )

    fun detect(rootNode: AccessibilityNodeInfo, scanConfig: ScanConfigSnapshot): JeenyDetection {
        val scan = OrderScanner.scan(rootNode)
        val rootPackage = rootNode.packageName?.toString()

        val acceptCandidate = findResourceIdAccept(scan.visibleTextNodes, rootPackage)
            ?: scan.acceptButtonNode

        var effectivePrice = scan.detectedPrice
        var effectiveTime = scan.detectedTime
        var evidenceList: MutableList<AccessibilityNodeInfo>? = null
        if (rootPackage != null) {
            for (node in scan.visibleTextNodes) {
                val viewId = node.viewIdResourceName?.toString()?.lowercase() ?: continue
                if (node.packageName?.toString() != rootPackage) continue
                if (!viewId.startsWith("$rootPackage:id/")) continue
                val text = node.text?.toString() ?: continue
                when {
                    viewId.endsWith("/$RESOURCE_ID_HINT_FARE") && effectivePrice == null &&
                        node.isEnabled && node.isVisibleToUser ->
                        parseIdPrice(text)?.let {
                            effectivePrice = it
                            if (evidenceList == null) evidenceList = scan.orderEvidenceNodes.toMutableList()
                            evidenceList?.add(node)
                        }
                    viewId.endsWith("/$RESOURCE_ID_HINT_ETA") && effectiveTime == null &&
                        node.isEnabled && node.isVisibleToUser ->
                        parseIdTime(text)?.let {
                            effectiveTime = it
                            if (evidenceList == null) evidenceList = scan.orderEvidenceNodes.toMutableList()
                            evidenceList?.add(node)
                        }
                }
            }
        }
        val effectiveEvidence = evidenceList ?: scan.orderEvidenceNodes

        val effectiveScan = if (evidenceList == null) scan
            else scan.copy(detectedPrice = effectivePrice, detectedTime = effectiveTime,
                orderEvidenceNodes = effectiveEvidence)

        val detectedPrice = effectiveScan.detectedPrice
        val detectedTime = effectiveScan.detectedTime
        return JeenyDetection(
            scan = effectiveScan,
            acceptCandidate = acceptCandidate,
            hasOrderEvidence = detectedPrice != null || detectedTime != null,
            requiredFieldsReady = OrderActionChecks.fieldsReady(scanConfig, detectedPrice, detectedTime)
        )
    }

    private fun findResourceIdAccept(
        textNodes: List<AccessibilityNodeInfo>,
        rootPackage: String?
    ): AccessibilityNodeInfo? {
        if (rootPackage == null) return null
        val acceptHint = "/$RESOURCE_ID_HINT_ACCEPT"
        for (node in textNodes) {
            val viewId = node.viewIdResourceName?.toString()?.lowercase() ?: continue
            if (node.packageName?.toString() != rootPackage) continue
            if (!viewId.startsWith("$rootPackage:id/")) continue
            if (!viewId.endsWith(acceptHint)) continue
            if (!node.isEnabled || !node.isVisibleToUser) continue
            val label = "${node.text?.toString().orEmpty()} ${node.contentDescription?.toString().orEmpty()}"
            if (TaxiClickTargetSafety.forbiddenAccept(label)) continue
            return node
        }
        return null
    }

    private fun parseIdPrice(text: String): Float? {
        val normalized = CurrencyHelper.toEnglishDigits(text).replace(',', '.')
        val trimmed = normalized.trim()
        // A pure surge multiplier ("1.3x", "2x") is never a fare — check the FULL text, not the
        // digit-only substring, or the trailing "x" is erased before the check can fire.
        if (OrderScanner.isSurgeMultiplier(trimmed.lowercase())) return null
        // Distance text ("2 كم") must never become a price.
        if (isDistanceLike(trimmed)) return null
        val match = ID_PRICE_PATTERN.find(normalized) ?: return null
        val parsed = match.value.toFloatOrNull()
        return if (parsed != null && parsed > 0) parsed else null
    }

    private fun parseIdTime(text: String): Int? {
        val normalized = CurrencyHelper.toEnglishDigits(text).lowercase()
        val trimmed = normalized.trim()
        // A pure surge multiplier ("1.3x", "2x") is never an ETA (symmetric with the fare parser).
        if (OrderScanner.isSurgeMultiplier(trimmed)) return null
        // Distance text must never become an ETA (same guard as the text scanner, plus the
        // English spellings that the text scanner's Arabic-only keyword set does not cover).
        if (isDistanceLike(normalized)) return null
        return ID_TIME_PATTERN.find(normalized)?.value?.toIntOrNull()
    }

    private fun isDistanceLike(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("متر") || lower.contains("كيلو") || lower.contains("كم") ||
            lower.contains("km") || lower.contains("kilometer") || lower.contains("kilometers") ||
            lower.contains("kilometre") || lower.contains("kilometres") ||
            lower.contains("meter") || lower.contains("meters") ||
            lower.contains("metre") || lower.contains("metres")
    }

    private val ID_PRICE_PATTERN = """\d+(\.\d+)?""".toRegex()
    private val ID_TIME_PATTERN = """\d+""".toRegex()
}
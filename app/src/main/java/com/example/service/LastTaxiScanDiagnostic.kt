package com.example.service

import com.example.automation.OrderMatcher
import com.example.automation.OrderSnapshot
import com.example.automation.PriceComparison
import com.example.automation.SettingsSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class TaxiDiagnosticProvider { JEENY, PETRA }
enum class DiagnosticStatus { COMPLETE, PARTIAL, FAILED }
enum class EvidenceStatus { FOUND, NOT_FOUND, NOT_REQUIRED }
enum class RuleDiagnosticResult { PASS, FAIL, NOT_EVALUATED, NOT_REQUIRED }
enum class ClickDiagnosticResult { SUCCESS, FAILED, NOT_TRIED }
enum class PaymentMethodDiagnostic { CASH, CARD, NOT_FOUND }
enum class FinalTaxiActionDiagnostic { ACCEPT, REJECT, NONE }
enum class PriceSourceDiagnostic {
    EXACT_FARE_ID,
    FARE_CONTAINER,
    FRAGMENT_SAME_NODE,
    FRAGMENT_SIBLING,
    FARE_KEYWORD,
    SPATIAL_CURRENCY_DISTANCE,
    SCOPED_FALLBACK,
    NOT_FOUND
}

enum class TaxiScanFailureReason {
    NONE,
    PACKAGE_NOT_APPROVED,
    NO_USABLE_SOURCE,
    NO_USABLE_ROOT,
    ACCEPT_NOT_FOUND,
    REJECT_NOT_FOUND,
    PRICE_NOT_FOUND,
    ETA_NOT_FOUND,
    ORDER_CONTAINER_NOT_FOUND,
    CANNOT_EVALUATE,
    CONDITIONS_NOT_MATCHED,
    BLOCKED_LOCATION,
    ACCEPT_TARGET_NOT_VISIBLE,
    ACCEPT_TARGET_DISABLED,
    ACCEPT_TARGET_INVALID_BOUNDS,
    DIRECT_CLICK_FAILED,
    ANCESTOR_CLICK_FAILED,
    GESTURE_CLICK_FAILED,
    WAITING_MODE_ACTIVE,
    AUTORIDE_NOT_RUNNING,
    UNKNOWN
}

data class LastTaxiScanDiagnostic(
    val provider: TaxiDiagnosticProvider?,
    val packageName: String?,
    val scanStatus: DiagnosticStatus,
    val acceptStatus: EvidenceStatus,
    val rejectStatus: EvidenceStatus,
    val priceFound: Boolean,
    val priceMinorUnits: Int?,
    val priceSource: PriceSourceDiagnostic? = null,
    val etaFound: Boolean,
    val etaMinutes: Int?,
    val paymentMethod: PaymentMethodDiagnostic,
    val orderContainerStatus: EvidenceStatus,
    val packageGate: RuleDiagnosticResult,
    val priceCondition: RuleDiagnosticResult,
    val etaCondition: RuleDiagnosticResult,
    val blockedLocationCheck: RuleDiagnosticResult,
    val matcherResult: RuleDiagnosticResult,
    val targetVisible: Boolean? = null,
    val targetEnabled: Boolean? = null,
    val targetBoundsValid: Boolean? = null,
    val directClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED,
    val ancestorClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED,
    val gestureClick: ClickDiagnosticResult = ClickDiagnosticResult.NOT_TRIED,
    val finalAction: FinalTaxiActionDiagnostic = FinalTaxiActionDiagnostic.NONE,
    val failureReason: TaxiScanFailureReason,
    val topCardCandidates: List<String> = emptyList(),
    val readDurationMs: Long? = null,
    val nodeType: String? = null,
    val rejectScope: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

/** Thread-safe, in-memory, latest-value-only scan diagnostics. */
object LastTaxiScanDiagnostics {
    private val lock = Any()
    private val mutableState = MutableStateFlow<LastTaxiScanDiagnostic?>(null)
    val state: StateFlow<LastTaxiScanDiagnostic?> = mutableState.asStateFlow()

    val current: LastTaxiScanDiagnostic?
        get() = mutableState.value

    fun record(diagnostic: LastTaxiScanDiagnostic) = synchronized(lock) {
        mutableState.value = diagnostic
    }

    fun recordIfMeaningful(diagnostic: LastTaxiScanDiagnostic) = synchronized(lock) {
        if (
            diagnostic.acceptStatus == EvidenceStatus.FOUND ||
            diagnostic.priceFound ||
            diagnostic.etaFound
        ) {
            val prev = mutableState.value
            if (
                prev != null &&
                prev.scanStatus == DiagnosticStatus.COMPLETE &&
                diagnostic.scanStatus != DiagnosticStatus.COMPLETE &&
                (diagnostic.timestampMs - prev.timestampMs) in 0L..10_000L
            ) {
                return@synchronized
            }
            mutableState.value = diagnostic
        }
    }

    fun update(transform: (LastTaxiScanDiagnostic) -> LastTaxiScanDiagnostic) = synchronized(lock) {
        mutableState.value?.let { mutableState.value = transform(it) }
    }

    fun clear() = synchronized(lock) {
        mutableState.value = null
    }

    fun generateReport(diagnostic: LastTaxiScanDiagnostic? = current): String {
        if (diagnostic == null) return "AUTO RIDE — LAST TAXI SCAN\n\nNo taxi scan recorded yet."
        fun yesNo(value: Boolean?) = when (value) { true -> "YES"; false -> "NO"; null -> "NOT CHECKED" }
        fun bounds(value: Boolean?) = when (value) { true -> "VALID"; false -> "INVALID"; null -> "NOT CHECKED" }
        fun evidence(value: EvidenceStatus) = value.name.replace('_', ' ')
        fun rule(value: RuleDiagnosticResult) = value.name.replace('_', ' ')
        fun click(value: ClickDiagnosticResult) = value.name.replace('_', ' ')
        val price = diagnostic.priceMinorUnits?.let { String.format(Locale.US, "%.2f JOD", it / 100.0) } ?: "NOT FOUND"
        val eta = diagnostic.etaMinutes?.let { "$it min" } ?: "NOT FOUND"
        val timeFormat = java.text.SimpleDateFormat("HH:mm:ss Z", Locale.getDefault())
        val formattedTime = timeFormat.format(java.util.Date(diagnostic.timestampMs))
        return buildString {
            appendLine("AUTO RIDE — LAST TAXI SCAN")
            appendLine()
            appendLine("Provider: ${diagnostic.provider?.name?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Unknown"}")
            appendLine("Package: ${diagnostic.packageName ?: "Unknown"}")
            appendLine("Time: $formattedTime")
            appendLine("Scan: ${diagnostic.scanStatus}")
            appendLine()
            appendLine("Accept: ${evidence(diagnostic.acceptStatus)}")
            appendLine("Reject: ${evidence(diagnostic.rejectStatus)}")
            appendLine("Price: $price")
            appendLine("Price Minor Units: ${diagnostic.priceMinorUnits ?: "NOT FOUND"}")
            appendLine("Price Source: ${diagnostic.priceSource ?: "NOT APPLICABLE"}")
            appendLine("ETA: $eta")
            appendLine("Payment: ${diagnostic.paymentMethod}")
            appendLine("Order Container: ${evidence(diagnostic.orderContainerStatus)}")
            appendLine()
            appendLine("Package Gate: ${rule(diagnostic.packageGate)}")
            appendLine("Price Rule: ${rule(diagnostic.priceCondition)}")
            appendLine("ETA Rule: ${rule(diagnostic.etaCondition)}")
            appendLine("Blocked Location: ${rule(diagnostic.blockedLocationCheck)}")
            appendLine("Matcher: ${rule(diagnostic.matcherResult)}")
            appendLine()
            appendLine("Target Visible: ${yesNo(diagnostic.targetVisible)}")
            appendLine("Target Enabled: ${yesNo(diagnostic.targetEnabled)}")
            appendLine("Target Bounds: ${bounds(diagnostic.targetBoundsValid)}")
            appendLine()
            appendLine("Direct Click: ${click(diagnostic.directClick)}")
            appendLine("Ancestor Click: ${click(diagnostic.ancestorClick)}")
            appendLine("Gesture Click: ${click(diagnostic.gestureClick)}")
            appendLine()
            appendLine("Final Action: ${diagnostic.finalAction}")
            appendLine("Failure Reason: ${diagnostic.failureReason}")
            if (diagnostic.readDurationMs != null) {
                appendLine("Read Speed: ${diagnostic.readDurationMs} ms")
            }
            if (diagnostic.nodeType != null) {
                appendLine("Node Type: ${diagnostic.nodeType}")
            }
            if (diagnostic.rejectScope != null) {
                appendLine("Reject Scope: ${diagnostic.rejectScope}")
            }
            if (diagnostic.topCardCandidates.isNotEmpty()) {
                appendLine()
                appendLine("Top Card Candidates:")
                diagnostic.topCardCandidates.forEach { candidate ->
                    appendLine("- $candidate")
                }
            }
        }.trimEnd()
    }
}

/** Exact-label recognition only; callers pass data from nodes already visited by a taxi scan. */
object PaymentMethodDiagnostics {
    private val cashLabels = setOf("cash", "cash payment", "pay cash", "نقدي", "نقداً", "نقدا", "كاش")
    private val cardLabels = setOf(
        "card", "card payment", "credit card", "debit card", "visa", "mastercard",
        "بطاقة", "بطاقة ائتمان", "فيزا", "ماستركارد", "ماستر كارد"
    )
    private val cashIds = setOf("cash", "cash_payment")
    private val cardIds = setOf("card", "card_payment")

    fun detect(resourceId: String?, text: String?, contentDescription: String?): PaymentMethodDiagnostic {
        val id = resourceId?.substringAfterLast('/')?.trim()?.lowercase(Locale.ROOT)
        val values = listOfNotNull(text, contentDescription).map { normalize(it) }.filter { it.isNotEmpty() }
        val cash = id in cashIds || values.any { it in cashLabels }
        val card = id in cardIds || values.any { it in cardLabels }
        return when {
            cash && !card -> PaymentMethodDiagnostic.CASH
            card && !cash -> PaymentMethodDiagnostic.CARD
            else -> PaymentMethodDiagnostic.NOT_FOUND
        }
    }

    fun merge(current: PaymentMethodDiagnostic, candidate: PaymentMethodDiagnostic): PaymentMethodDiagnostic = when {
        candidate == PaymentMethodDiagnostic.NOT_FOUND -> current
        current == PaymentMethodDiagnostic.NOT_FOUND -> candidate
        current == candidate -> current
        else -> PaymentMethodDiagnostic.NOT_FOUND
    }

    private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
}

internal class PaymentMethodAccumulator {
    private var cashSeen = false
    private var cardSeen = false

    fun observe(candidate: PaymentMethodDiagnostic) {
        if (candidate == PaymentMethodDiagnostic.CASH) cashSeen = true
        if (candidate == PaymentMethodDiagnostic.CARD) cardSeen = true
    }

    val value: PaymentMethodDiagnostic
        get() = when {
            cashSeen && !cardSeen -> PaymentMethodDiagnostic.CASH
            cardSeen && !cashSeen -> PaymentMethodDiagnostic.CARD
            else -> PaymentMethodDiagnostic.NOT_FOUND
        }
}

object TaxiScanDiagnosticFactory {
    fun fromOrder(
        provider: TaxiDiagnosticProvider,
        packageName: String?,
        order: OrderSnapshot,
        settings: SettingsSnapshot,
        acceptFound: Boolean,
        rejectFound: Boolean,
        containerFound: Boolean,
        blocked: Boolean,
        paymentMethod: PaymentMethodDiagnostic,
        priceSource: PriceSourceDiagnostic? = null,
        topCardCandidates: List<String> = emptyList(),
        readDurationMs: Long? = null,
        nodeType: String? = null,
        rejectScope: String? = null
    ): LastTaxiScanDiagnostic {
        val canEvaluate = OrderMatcher.canEvaluate(order, settings)
        val matches = canEvaluate && OrderMatcher.matches(order, settings)
        return LastTaxiScanDiagnostic(
            provider = provider,
            packageName = packageName,
            scanStatus = DiagnosticStatus.COMPLETE,
            acceptStatus = if (acceptFound) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
            rejectStatus = if (rejectFound) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
            priceFound = order.priceMinorUnits != null,
            priceMinorUnits = order.priceMinorUnits,
            priceSource = priceSource,
            etaFound = order.etaMinutes != null,
            etaMinutes = order.etaMinutes,
            paymentMethod = paymentMethod,
            orderContainerStatus = if (containerFound) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
            packageGate = RuleDiagnosticResult.PASS,
            priceCondition = priceRule(order, settings),
            etaCondition = etaRule(order, settings),
            blockedLocationCheck = if (blocked) RuleDiagnosticResult.FAIL else RuleDiagnosticResult.PASS,
            matcherResult = when { !canEvaluate -> RuleDiagnosticResult.NOT_EVALUATED; matches -> RuleDiagnosticResult.PASS; else -> RuleDiagnosticResult.FAIL },
            failureReason = when { blocked -> TaxiScanFailureReason.BLOCKED_LOCATION; !canEvaluate -> TaxiScanFailureReason.CANNOT_EVALUATE; !matches -> TaxiScanFailureReason.CONDITIONS_NOT_MATCHED; else -> TaxiScanFailureReason.NONE },
            topCardCandidates = topCardCandidates,
            readDurationMs = readDurationMs,
            nodeType = nodeType,
            rejectScope = rejectScope
        )
    }

    fun failedScan(
        provider: TaxiDiagnosticProvider,
        packageName: String?,
        settings: SettingsSnapshot,
        acceptFound: Boolean,
        rejectFound: Boolean,
        priceMinorUnits: Int?,
        etaMinutes: Int?,
        containerFound: Boolean,
        paymentMethod: PaymentMethodDiagnostic,
        priceSource: PriceSourceDiagnostic? = null,
        topCardCandidates: List<String> = emptyList(),
        readDurationMs: Long? = null,
        nodeType: String? = null,
        rejectScope: String? = null
    ): LastTaxiScanDiagnostic {
        val priceRequired = settings.priceCondition.isEnabled && settings.priceCondition.thresholdMinorUnits != null
        val reason = when {
            !acceptFound -> TaxiScanFailureReason.ACCEPT_NOT_FOUND
            etaMinutes == null -> TaxiScanFailureReason.ETA_NOT_FOUND
            priceRequired && priceMinorUnits == null -> TaxiScanFailureReason.PRICE_NOT_FOUND
            !containerFound -> TaxiScanFailureReason.ORDER_CONTAINER_NOT_FOUND
            else -> TaxiScanFailureReason.CANNOT_EVALUATE
        }
        return LastTaxiScanDiagnostic(
            provider = provider,
            packageName = packageName,
            scanStatus = DiagnosticStatus.FAILED,
            acceptStatus = if (acceptFound) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
            rejectStatus = if (rejectFound) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
            priceFound = priceMinorUnits != null,
            priceMinorUnits = priceMinorUnits,
            priceSource = priceSource,
            etaFound = etaMinutes != null,
            etaMinutes = etaMinutes,
            paymentMethod = paymentMethod,
            orderContainerStatus = if (containerFound) EvidenceStatus.FOUND else EvidenceStatus.NOT_FOUND,
            packageGate = RuleDiagnosticResult.PASS,
            priceCondition = if (!priceRequired) RuleDiagnosticResult.NOT_REQUIRED else RuleDiagnosticResult.NOT_EVALUATED,
            etaCondition = if (settings.timeCondition.thresholdMinutes == null) RuleDiagnosticResult.NOT_REQUIRED else RuleDiagnosticResult.NOT_EVALUATED,
            blockedLocationCheck = RuleDiagnosticResult.NOT_EVALUATED,
            matcherResult = RuleDiagnosticResult.NOT_EVALUATED,
            failureReason = reason,
            topCardCandidates = topCardCandidates,
            readDurationMs = readDurationMs,
            nodeType = nodeType,
            rejectScope = rejectScope
        )
    }

    private fun priceRule(order: OrderSnapshot, settings: SettingsSnapshot): RuleDiagnosticResult {
        val condition = settings.priceCondition
        if (!condition.isEnabled || condition.thresholdMinorUnits == null) return RuleDiagnosticResult.NOT_REQUIRED
        val price = order.priceMinorUnits ?: return RuleDiagnosticResult.NOT_EVALUATED
        val pass = when (condition.comparison) {
            PriceComparison.LESS_OR_EQUAL -> price <= condition.thresholdMinorUnits
            PriceComparison.GREATER_OR_EQUAL -> price >= condition.thresholdMinorUnits
        }
        return if (pass) RuleDiagnosticResult.PASS else RuleDiagnosticResult.FAIL
    }

    private fun etaRule(order: OrderSnapshot, settings: SettingsSnapshot): RuleDiagnosticResult {
        val threshold = settings.timeCondition.thresholdMinutes ?: return RuleDiagnosticResult.NOT_REQUIRED
        val eta = order.etaMinutes ?: return RuleDiagnosticResult.NOT_EVALUATED
        return if (eta <= threshold) RuleDiagnosticResult.PASS else RuleDiagnosticResult.FAIL
    }
}

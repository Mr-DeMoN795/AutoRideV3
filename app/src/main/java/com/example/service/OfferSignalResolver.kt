package com.example.service

import android.view.accessibility.AccessibilityNodeInfo

internal enum class OfferSignal {
    ACCEPT,
    REJECT,
    PRICE,
    CURRENCY,
    ETA,
    PICKUP,
    DESTINATION,
    ORDER_CONTAINER,
    UNKNOWN
}

/** Interprets fields only after the caller has enforced the taxi package/provider gate. */
internal object OfferSignalResolver {
    private val acceptIds = setOf(
        "accept_button", "btn_accept", "accept_btn", "button_accept",
        "accept_offer", "accept_ride", "accept_order"
    )
    private val rejectIds = setOf(
        "reject_button", "btn_reject", "reject_btn", "button_reject",
        "reject_offer", "reject_ride", "decline_button", "btn_decline"
    )
    private val priceIds = setOf(
        "price", "fare", "estimated_price", "estimated_fare", "trip_price",
        "order_price", "estimated_trip_price", "tv_fare", "tv_price", "tv_estimated_fare",
        "ride_fare", "trip_fare", "fare_amount", "trip_cost", "ride_cost"
    )
    private val etaIds = setOf(
        "eta", "estimated_time", "pickup_time", "time_to_pickup",
        "estimated_time_to_pick_up", "arrival_time"
    )
    private val pickupIds = setOf(
        "pickup", "pick_up", "pickup_location", "pick_up_location",
        "pickup_address", "from_location", "origin"
    )
    private val destinationIds = setOf(
        "destination", "destination_location", "dropoff", "drop_off",
        "dropoff_location", "drop_off_location", "to_location"
    )
    private val containerIds = setOf(
        "accept_reject_layout", "order_container", "offer_container", "ride_offer_container"
    )

    private val acceptLabels = setOf("accept", "accept offer", "accept ride", "accept order", "قبول", "قبول العرض")
    private val rejectLabels = setOf("reject", "reject offer", "decline", "رفض")
    private val priceLabels = setOf(
        "estimated fare", "fare", "price", "trip price", "ride fare", "trip fare", "estimated price", "cost", "trip cost",
        "السعر", "الأجرة", "أجرة الرحلة", "سعر الرحلة", "الأجرة المقدرة", "السعر المقدر", "المبلغ", "قيمة الرحلة", "التكلفة"
    )
    private val pickupLabels = setOf(
        "pickup", "pick up", "pickup location", "pick up location", "pickup address",
        "from location", "origin"
    )
    private val destinationLabels = setOf(
        "destination", "destination location", "dropoff", "drop off", "dropoff location",
        "drop off location", "to location"
    )
    private val currencyLabels = setOf(
        "jod", "j.o.d", "jd", "د.أ", "د.ا", "دينار", "دينار أردني", "jordanian dinar"
    )
    private const val AMOUNT_PATTERN = "\\d+(?:[.,]\\d{1,3})?"
    private val currencyPattern = currencyLabels
        .sortedByDescending(String::length)
        .joinToString("|") { Regex.escape(it) }
    private val standaloneAmountRegex = Regex("^$AMOUNT_PATTERN$")
    private val currencyBackedAmountRegex = Regex(
        "^(?:$AMOUNT_PATTERN\\s*(?:$currencyPattern)|(?:$currencyPattern)\\s*$AMOUNT_PATTERN)$",
        RegexOption.IGNORE_CASE
    )

    fun isPriceResourceId(resourceId: String?): Boolean {
        val suffix = resourceSuffix(resourceId) ?: return false
        val clean = suffix.removePrefix("tv_").removePrefix("txt_").removePrefix("text_").removePrefix("item_")
        if (clean in priceIds || suffix in priceIds) return true
        return clean.contains("price") || clean.contains("fare") || clean.contains("cost") || clean.contains("amount")
    }

    fun resolve(
        resourceId: String?,
        text: String?,
        contentDescription: String?
    ): OfferSignal {
        val suffix = resourceSuffix(resourceId)
        if (isPriceResourceId(resourceId)) return OfferSignal.PRICE
        when (suffix) {
            in acceptIds -> return OfferSignal.ACCEPT
            in rejectIds -> return OfferSignal.REJECT
            in etaIds -> return OfferSignal.ETA
            in pickupIds -> return OfferSignal.PICKUP
            in destinationIds -> return OfferSignal.DESTINATION
            in containerIds -> return OfferSignal.ORDER_CONTAINER
        }

        for (raw in listOf(text, contentDescription)) {
            val label = normalizeLabel(raw) ?: continue
            when {
                label in acceptLabels -> return OfferSignal.ACCEPT
                label in rejectLabels -> return OfferSignal.REJECT
                label in priceLabels -> return OfferSignal.PRICE
                isCurrencyBackedAmount(label) -> return OfferSignal.PRICE
                isCurrencyLabel(label) -> return OfferSignal.CURRENCY
                label in pickupLabels -> return OfferSignal.PICKUP
                label in destinationLabels -> return OfferSignal.DESTINATION
                isEtaValue(label) -> return OfferSignal.ETA
            }
        }
        return OfferSignal.UNKNOWN
    }

    fun isCurrencyLabel(raw: String?): Boolean {
        val normalized = normalizeLabel(raw) ?: return false
        return normalized in currencyLabels
    }

    fun isStandaloneAmount(raw: String?): Boolean {
        val normalized = normalizeDigitsAndDecimal(raw) ?: return false
        return standaloneAmountRegex.matches(normalized)
    }

    fun isCurrencyBackedAmount(raw: String?): Boolean {
        val normalized = normalizeDigitsAndDecimal(raw) ?: return false
        return currencyBackedAmountRegex.matches(normalized)
    }

    fun isCurrencyBackedPriceCandidate(
        valueNode: AccessibilityNodeInfo,
        orderContainer: AccessibilityNodeInfo,
        expectedProvider: TaxiProviderIdentity,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo? = { it.parent },
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)? = null
    ): Boolean {
        if (!isApprovedNode(valueNode, expectedProvider) || !valueNode.isVisibleToUser || !valueNode.isEnabled) return false
        if (!isWithinOrderContainer(valueNode, orderContainer, expectedProvider, getParent)) return false

        val rawValue = valueNode.text?.toString() ?: valueNode.contentDescription?.toString()
        if (isCurrencyBackedAmount(rawValue)) {
            return ProductShellAccessibilityService.parsePriceMinorUnits(rawValue) != null
        }
        if (!isStandaloneAmount(rawValue) || ProductShellAccessibilityService.parsePriceMinorUnits(rawValue) == null) {
            return false
        }

        val directParent = getParent(valueNode) ?: return false
        if (!isWithinOrderContainer(directParent, orderContainer, expectedProvider, getParent)) return false
        val directScopeDepth = if (directParent == orderContainer) 1 else 2
        if (scopeHasCurrency(directParent, expectedProvider, getChildren, maxDepth = directScopeDepth)) return true

        val fieldParent = getParent(directParent) ?: return false
        if (fieldParent == orderContainer ||
            !isWithinOrderContainer(fieldParent, orderContainer, expectedProvider, getParent)
        ) return false
        return scopeHasExplicitPriceLabel(fieldParent, expectedProvider, getChildren) &&
            scopeHasCurrency(fieldParent, expectedProvider, getChildren, maxDepth = 2)
    }

    fun resourceSuffix(resourceId: String?): String? {
        val rawSuffix = resourceId?.substringAfterLast('/')?.trim()?.lowercase()
        if (rawSuffix.isNullOrEmpty()) return null
        return rawSuffix.replace(Regex("[_-]+"), "_").trim('_')
    }

    private val BIDI_AND_SPACE_REGEX = Regex("[\\u200E\\u200F\\u200B\\u202A-\\u202E\\u2066-\\u2069\\uFEFF\\u00A0]")

    private fun normalizeLabel(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.replace(BIDI_AND_SPACE_REGEX, " ")
        return cleaned.trim().lowercase().replace(Regex("\\s+"), " ")
    }

    private fun normalizeDigitsAndDecimal(raw: String?): String? {
        val normalized = normalizeLabel(raw) ?: return null
        return CurrencyHelper.toEnglishDigits(normalized).replace('٫', '.').replace(',', '.')
    }

    private fun isApprovedNode(node: AccessibilityNodeInfo, provider: TaxiProviderIdentity): Boolean {
        return TaxiTestIdentity.resolveProvider(node.packageName?.toString()) == provider
    }

    private fun isWithinOrderContainer(
        node: AccessibilityNodeInfo,
        orderContainer: AccessibilityNodeInfo,
        provider: TaxiProviderIdentity,
        getParent: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?
    ): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth <= 12) {
            if (!isApprovedNode(current, provider)) return false
            if (current == orderContainer) return true
            current = getParent(current)
            depth++
        }
        return false
    }

    private fun scopeHasCurrency(
        root: AccessibilityNodeInfo,
        provider: TaxiProviderIdentity,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)?,
        maxDepth: Int
    ): Boolean = boundedScopeAny(root, provider, getChildren, maxDepth) { node ->
        isCurrencyLabel(node.text?.toString()) || isCurrencyLabel(node.contentDescription?.toString())
    }

    private fun scopeHasExplicitPriceLabel(
        root: AccessibilityNodeInfo,
        provider: TaxiProviderIdentity,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)?
    ): Boolean = boundedScopeAny(root, provider, getChildren, maxDepth = 2) { node ->
        val signal = resolve(node.viewIdResourceName, node.text?.toString(), node.contentDescription?.toString())
        signal == OfferSignal.PRICE &&
            !isCurrencyBackedAmount(node.text?.toString()) &&
            !isCurrencyBackedAmount(node.contentDescription?.toString())
    }

    private fun boundedScopeAny(
        root: AccessibilityNodeInfo,
        provider: TaxiProviderIdentity,
        getChildren: ((AccessibilityNodeInfo) -> List<AccessibilityNodeInfo>)?,
        maxDepth: Int,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): Boolean {
        val pending = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        pending.add(root to 0)
        var visited = 0
        while (pending.isNotEmpty() && visited < 16) {
            val (node, depth) = pending.removeFirst()
            visited++
            if (!isApprovedNode(node, provider)) continue
            if (predicate(node)) return true
            if (depth >= maxDepth) continue
            val children = getChildren?.invoke(node) ?: (0 until node.childCount).mapNotNull { node.getChild(it) }
            for (child in children) pending.add(child to depth + 1)
        }
        return false
    }

    private fun isEtaValue(raw: String): Boolean {
        val hasMinuteUnit = Regex("(^|\\s)(min|mins|minute|minutes)(\\s|$)").containsMatchIn(raw) ||
            raw.contains("دقيقة") || raw.contains("دقائق")
        return hasMinuteUnit && ProductShellAccessibilityService.parseEtaMinutes(raw) != null
    }
}

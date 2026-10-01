package com.example.service

import com.example.BuildConfig

internal enum class TaxiProviderIdentity {
    JEENY,
    PETRA
}

/** Exact package allow-list and debug-only simulator aliases. */
internal object TaxiTestIdentity {
    const val JEENY_TEST = "com.example.mocktaxi"
    const val PETRA_TEST = "com.aistudio.petraride.kapzmv"

    fun resolveProvider(raw: String?, debug: Boolean = BuildConfig.DEBUG): TaxiProviderIdentity? = when (raw) {
        ProductShellAccessibilityService.JEENY_PACKAGE -> TaxiProviderIdentity.JEENY
        ProductShellAccessibilityService.PETRA_PACKAGE -> TaxiProviderIdentity.PETRA
        JEENY_TEST -> if (debug) TaxiProviderIdentity.JEENY else null
        PETRA_TEST -> if (debug) TaxiProviderIdentity.PETRA else null
        else -> null
    }

    fun packageName(raw: String?, debug: Boolean = BuildConfig.DEBUG): String? {
        return when (resolveProvider(raw, debug)) {
            TaxiProviderIdentity.JEENY -> ProductShellAccessibilityService.JEENY_PACKAGE
            TaxiProviderIdentity.PETRA -> ProductShellAccessibilityService.PETRA_PACKAGE
            null -> null
        }
    }

    fun resourceId(raw: String?, debug: Boolean = BuildConfig.DEBUG): String? {
        if (!debug || raw == null) return raw
        return when {
            raw.startsWith("$PETRA_TEST:id/") ->
                ProductShellAccessibilityService.PETRA_PACKAGE + raw.removePrefix(PETRA_TEST)
            else -> raw
        }
    }
}

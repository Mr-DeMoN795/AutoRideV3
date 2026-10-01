package com.example.service

import com.example.BuildConfig

/** Only debug builds recognize simulator identities; real package checks retain their semantics. */
internal object TaxiTestIdentity {
    const val JEENY_TEST = "com.example.mocktaxi"
    const val PETRA_TEST = "com.aistudio.petraride.kapzmv"

    fun packageName(raw: String?, debug: Boolean = BuildConfig.DEBUG): String? {
        if (!debug) return raw
        return when (raw) {
            JEENY_TEST -> ProductShellAccessibilityService.JEENY_PACKAGE
            PETRA_TEST -> ProductShellAccessibilityService.PETRA_PACKAGE
            else -> raw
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

package com.example.rebuild.automation

import android.view.accessibility.AccessibilityNodeInfo
import com.example.rebuild.automation.jeeny.JeenyScanner
import com.example.rebuild.automation.petra.PetraScanner
import com.example.rebuild.automation.model.RebuildOrderSnapshot
import com.example.service.ScanConfigSnapshot
import com.example.service.TaxiApp
import com.example.service.TaxiAppPolicy

/**
 * Thin provider router for the rebuilt scanner.
 *
 * Provider-specific parsing lives in jeeny/ and petra/. This facade only enforces package policy,
 * selects the provider adapter, and resolves reject targets from an already fresh snapshot.
 */
object RebuildProviderScanner {

    fun scan(
        root: AccessibilityNodeInfo,
        config: ScanConfigSnapshot,
        isDebug: Boolean
    ): RebuildOrderSnapshot? {
        val pkg = root.packageName?.toString() ?: return null
        if (!TaxiAppPolicy.mayReachScanner(config.selectedMode, pkg, isDebug)) return null

        return when (TaxiAppPolicy.sourceTaxiForPackage(pkg)) {
            TaxiApp.JEENY -> JeenyScanner.scan(root, config)
            TaxiApp.PETRA_RIDE -> PetraScanner.scan(root, config)
            TaxiApp.ALL_SUPPORTED, null -> null
        }
    }

    fun resolveRejectTarget(
        root: AccessibilityNodeInfo,
        fresh: RebuildOrderSnapshot
    ): AccessibilityNodeInfo? =
        when (fresh.provider) {
            TaxiApp.JEENY -> JeenyScanner.resolveRejectTarget(fresh)
            TaxiApp.PETRA_RIDE -> PetraScanner.resolveRejectTarget(root, fresh)
            TaxiApp.ALL_SUPPORTED -> null
        }
}

package com.example.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo

class AccessibilityRootResolver(
    private val service: AccessibilityService
) {
    fun findPackageRoot(expectedPackage: String): AccessibilityNodeInfo? {
        service.rootInActiveWindow?.takeIf {
            it.packageName?.toString() == expectedPackage
        }?.let { return it }

        return service.windows.asSequence()
            .filter { it.isActive || it.isFocused }
            .mapNotNull { it.root }
            .firstOrNull { it.packageName?.toString() == expectedPackage }
    }

    fun findSupportedRoot(selectedMode: TaxiApp, isDebug: Boolean): AccessibilityNodeInfo? {
        service.rootInActiveWindow?.takeIf {
            TaxiAppPolicy.mayReachScanner(
                selectedMode,
                it.packageName?.toString(),
                isDebug
            )
        }?.let { return it }

        return service.windows.asSequence()
            .filter { it.isActive || it.isFocused }
            .mapNotNull { it.root }
            .firstOrNull {
                TaxiAppPolicy.mayReachScanner(
                    selectedMode,
                    it.packageName?.toString(),
                    isDebug
                )
            }
    }

    fun isPackageActive(expectedPackage: String): Boolean =
        service.rootInActiveWindow?.packageName?.toString() == expectedPackage ||
            service.windows.any { window ->
                (window.isActive || window.isFocused) &&
                    window.root?.packageName?.toString() == expectedPackage
            }
}

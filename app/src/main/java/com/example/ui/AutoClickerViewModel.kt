package com.example.ui

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.lifecycle.ViewModel
import com.example.service.ProductShellAccessibilityService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight UI state holder for permissions.
 *
 * Product settings remain in SharedPreferences. V3 automation is intentionally not implemented.
 */
class AutoClickerViewModel : ViewModel() {

    private val _isAccessibilityEnabled = MutableStateFlow(false)
    val isAccessibilityEnabled = _isAccessibilityEnabled.asStateFlow()

    private val _isOverlayEnabled = MutableStateFlow(false)
    val isOverlayEnabled = _isOverlayEnabled.asStateFlow()

    private val _isBatteryIgnoring = MutableStateFlow(false)
    val isBatteryIgnoring = _isBatteryIgnoring.asStateFlow()

    private val _areNotificationsEnabled = MutableStateFlow(false)
    val areNotificationsEnabled = _areNotificationsEnabled.asStateFlow()

    fun checkPermissions(context: Context) {
        _isAccessibilityEnabled.value = isAccessibilityServiceEnabled(context)
        _isOverlayEnabled.value = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

        val powerManager =
            context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        _isBatteryIgnoring.value =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M &&
                powerManager != null
            ) {
                runCatching { powerManager.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
            } else {
                true
            }

        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
        _areNotificationsEnabled.value =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N &&
                notificationManager != null
            ) {
                runCatching { notificationManager.areNotificationsEnabled() }.getOrDefault(false)
            } else {
                true
            }
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        return runCatching {
            val component = ComponentName(context, ProductShellAccessibilityService::class.java)
            val fullName = component.flattenToString()
            val shortName = component.flattenToShortString()
            val settingValue = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return@runCatching false

            settingValue.split(':')
                .map { it.trim() }
                .any { entry ->
                    entry.equals(fullName, ignoreCase = true) ||
                        entry.equals(shortName, ignoreCase = true)
                }
        }.getOrDefault(false)
    }
}

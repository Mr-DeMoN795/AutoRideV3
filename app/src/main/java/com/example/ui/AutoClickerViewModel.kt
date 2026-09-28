package com.example.ui

import android.content.Context
import android.provider.Settings
import androidx.lifecycle.ViewModel
import com.example.service.AutoClickerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight UI state holder for permissions.
 *
 * Scanner conditions/provider choices live in SharedPreferences snapshots consumed by the rebuilt
 * accessibility engine. The old Room-backed generic click-profile model is intentionally gone.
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
        _isOverlayEnabled.value = Settings.canDrawOverlays(context)

        val powerManager =
            context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        _isBatteryIgnoring.value =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M &&
                powerManager != null
            ) {
                powerManager.isIgnoringBatteryOptimizations(context.packageName)
            } else {
                true
            }

        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
        _areNotificationsEnabled.value =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N &&
                notificationManager != null
            ) {
                notificationManager.areNotificationsEnabled()
            } else {
                true
            }
    }

    private fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val serviceName = "${context.packageName}/${AutoClickerService::class.java.name}"
        val settingValue = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        return settingValue?.contains(serviceName) == true
    }
}

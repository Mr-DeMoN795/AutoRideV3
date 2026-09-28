package com.example.ui

import android.content.Context
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ClickConfig
import com.example.data.ClickTarget
import com.example.data.ConfigRepository
import com.example.service.AutoClickerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class AutoClickerViewModel(private val repository: ConfigRepository) : ViewModel() {

    // Permission States
    private val _isAccessibilityEnabled = MutableStateFlow(false)
    val isAccessibilityEnabled = _isAccessibilityEnabled.asStateFlow()

    private val _isOverlayEnabled = MutableStateFlow(false)
    val isOverlayEnabled = _isOverlayEnabled.asStateFlow()

    private val _isBatteryIgnoring = MutableStateFlow(false)
    val isBatteryIgnoring = _isBatteryIgnoring.asStateFlow()

    private val _areNotificationsEnabled = MutableStateFlow(false)
    val areNotificationsEnabled = _areNotificationsEnabled.asStateFlow()

    // Configurations list
    val allConfigs: StateFlow<List<ClickConfig>> = repository.allConfigs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Active Configuration
    val activeConfig: StateFlow<ClickConfig?> = repository.activeConfigFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // Targets for the active config (for live viewing/editing)
    val activeTargets: StateFlow<List<ClickTarget>> = activeConfig
        .flatMapLatest { config ->
            if (config != null) repository.getTargetsForConfigFlow(config.id)
            else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun checkPermissions(context: Context) {
        _isAccessibilityEnabled.value = isAccessibilityServiceEnabled(context)
        _isOverlayEnabled.value = Settings.canDrawOverlays(context)

        // Check Battery Optimization
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        _isBatteryIgnoring.value = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M && powerManager != null) {
            powerManager.isIgnoringBatteryOptimizations(context.packageName)
        } else {
            true
        }

        // Check Notifications Status
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
        _areNotificationsEnabled.value = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N && notificationManager != null) {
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

    fun selectConfig(configId: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.selectActiveConfig(configId)
        }
    }

    fun createNewConfig(name: String, isMultiTarget: Boolean, interval: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            val newConfig = ClickConfig(
                name = name,
                isMultiTarget = isMultiTarget,
                clickInterval = interval,
                isActive = false
            )
            val newId = repository.insertConfig(newConfig)
            
            // For multi target, add two initial target points
            if (isMultiTarget) {
                val targets = listOf(
                    ClickTarget(configId = newId.toInt(), x = 300, y = 600, orderIndex = 1),
                    ClickTarget(configId = newId.toInt(), x = 500, y = 800, orderIndex = 2)
                )
                repository.saveTargets(newId.toInt(), targets)
            } else {
                val targets = listOf(
                    ClickTarget(configId = newId.toInt(), x = 400, y = 800, orderIndex = 1)
                )
                repository.saveTargets(newId.toInt(), targets)
            }
            
            // Automatically make the newly created config active
            repository.selectActiveConfig(newId.toInt())
        }
    }

    fun deleteConfig(config: ClickConfig) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteConfig(config)
            
            // If the deleted config was active, select another one if available
            if (config.isActive) {
                val list = allConfigs.value
                val nextConfig = list.firstOrNull { it.id != config.id }
                if (nextConfig != null) {
                    repository.selectActiveConfig(nextConfig.id)
                }
            }
        }
    }

    fun updateConfig(config: ClickConfig) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.insertConfig(config)
        }
    }
}

@Suppress("UNCHECKED_CAST")
class AutoClickerViewModelFactory(private val repository: ConfigRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(AutoClickerViewModel::class.java)) {
            return AutoClickerViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

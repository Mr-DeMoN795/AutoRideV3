package com.example.extractor.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import android.text.TextUtils
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.extractor.data.CaptureRepository
import com.example.extractor.data.PreferencesManager
import com.example.extractor.model.AutoClickMode
import com.example.extractor.model.CaptureRecord
import com.example.extractor.service.ExtractorAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppInfo(
    val appName: String,
    val packageName: String,
    val icon: Drawable
)

data class MainUiState(
    val masterSwitch: Boolean = false,
    val autoRejectBelowTwo: Boolean = true,
    val autoClickMode: AutoClickMode = AutoClickMode.NONE,
    val targetPackage: String = "",
    val isBoxLocked: Boolean = false,
    val boxRect: Rect? = null,
    val accessibilityEnabled: Boolean = false,
    val overlayEnabled: Boolean = false,
    val captures: List<CaptureRecord> = emptyList(),
    val installedApps: List<AppInfo> = emptyList(),
    val isLoadingApps: Boolean = false,
    val searchQuery: String = "",
    val expandedRecordId: String? = null
) {
    val permissionsReady: Boolean
        get() = accessibilityEnabled && overlayEnabled

    val isEffectivelyActive: Boolean
        get() = masterSwitch && permissionsReady

    val filteredApps: List<AppInfo>
        get() = if (searchQuery.isBlank()) {
            installedApps
        } else {
            installedApps.filter {
                it.appName.contains(searchQuery, ignoreCase = true) ||
                    it.packageName.contains(searchQuery, ignoreCase = true)
            }
        }
}

class MainViewModel(
    application: Application,
    private val preferencesManager: PreferencesManager,
    private val captureRepository: CaptureRepository
) : AndroidViewModel(application) {

    private data class LocalUiState(
        val accessibilityEnabled: Boolean = false,
        val overlayEnabled: Boolean = false,
        val installedApps: List<AppInfo> = emptyList(),
        val isLoadingApps: Boolean = false,
        val searchQuery: String = "",
        val expandedRecordId: String? = null
    )

    private val localState = MutableStateFlow(
        LocalUiState(
            accessibilityEnabled = isAccessibilityServiceEnabled(application),
            overlayEnabled = Settings.canDrawOverlays(application)
        )
    )

    private val prefsCombined = combine(
        combine(
            preferencesManager.masterSwitchFlow,
            preferencesManager.autoRejectBelowTwoFlow,
            preferencesManager.autoClickModeFlow
        ) { master, autoReject, autoClickMode ->
            Triple(master, autoReject, autoClickMode)
        },
        combine(
            preferencesManager.targetPackageFlow,
            preferencesManager.isBoxLockedFlow,
            preferencesManager.boxRectFlow
        ) { targetPkg, locked, rect ->
            Triple(targetPkg, locked, rect)
        }
    ) { (master, autoReject, autoClickMode), (targetPkg, locked, rect) ->
        PrefsSnapshot(master, autoReject, autoClickMode, targetPkg, locked, rect)
    }

    val uiState: StateFlow<MainUiState> = combine(
        prefsCombined,
        captureRepository.allCapturesFlow,
        localState
    ) { prefs, captures, local ->
        MainUiState(
            masterSwitch = prefs.masterSwitch,
            autoRejectBelowTwo = prefs.autoRejectBelowTwo,
            autoClickMode = prefs.autoClickMode,
            targetPackage = prefs.targetPackage,
            isBoxLocked = prefs.isBoxLocked,
            boxRect = prefs.boxRect,
            accessibilityEnabled = local.accessibilityEnabled,
            overlayEnabled = local.overlayEnabled,
            captures = captures,
            installedApps = local.installedApps,
            isLoadingApps = local.isLoadingApps,
            searchQuery = local.searchQuery,
            expandedRecordId = local.expandedRecordId
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(
            accessibilityEnabled = localState.value.accessibilityEnabled,
            overlayEnabled = localState.value.overlayEnabled
        )
    )

    fun refreshPermissions() {
        val ctx = getApplication<Application>()
        val acc = isAccessibilityServiceEnabled(ctx)
        val ovl = Settings.canDrawOverlays(ctx)
        localState.update {
            it.copy(accessibilityEnabled = acc, overlayEnabled = ovl)
        }
        if ((!acc || !ovl) && uiState.value.masterSwitch) {
            viewModelScope.launch {
                preferencesManager.setMasterSwitch(false)
            }
        }
    }

    fun loadInstalledAppsIfNeeded() {
        if (localState.value.installedApps.isNotEmpty() || localState.value.isLoadingApps) return
        viewModelScope.launch {
            localState.update { it.copy(isLoadingApps = true) }
            val apps = withContext(Dispatchers.IO) {
                val ctx = getApplication<Application>()
                val pm = ctx.packageManager
                val intent = Intent(Intent.ACTION_MAIN, null).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                }
                pm.queryIntentActivities(intent, 0)
                    .mapNotNull { info ->
                        val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                        if (pkg == ctx.packageName) return@mapNotNull null
                        AppInfo(
                            appName = info.loadLabel(pm).toString(),
                            packageName = pkg,
                            icon = info.loadIcon(pm)
                        )
                    }
                    .distinctBy { it.packageName }
                    .sortedBy { it.appName.lowercase() }
            }
            localState.update { it.copy(installedApps = apps, isLoadingApps = false) }
        }
    }

    fun setMasterSwitch(enabled: Boolean) {
        viewModelScope.launch {
            preferencesManager.setMasterSwitch(enabled)
        }
    }

    fun setAutoRejectBelowTwo(enabled: Boolean) {
        viewModelScope.launch {
            preferencesManager.setAutoRejectBelowTwo(enabled)
        }
    }

    fun setAutoClickMode(mode: AutoClickMode) {
        viewModelScope.launch {
            preferencesManager.setAutoClickMode(mode)
        }
    }

    fun setTargetPackage(packageName: String) {
        viewModelScope.launch {
            preferencesManager.setTargetPackage(packageName)
        }
    }

    fun toggleBoxLocked() {
        viewModelScope.launch {
            preferencesManager.setBoxLocked(!uiState.value.isBoxLocked)
        }
    }

    fun resetCaptureZone() {
        viewModelScope.launch {
            preferencesManager.clearBoxRect()
        }
    }

    fun deleteCapture(captureId: String) {
        viewModelScope.launch {
            captureRepository.deleteCapture(captureId)
            if (localState.value.expandedRecordId == captureId) {
                localState.update { it.copy(expandedRecordId = null) }
            }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            captureRepository.clearHistory()
            localState.update { it.copy(expandedRecordId = null) }
        }
    }

    fun exportJson(uri: Uri, onComplete: (Result<Int>) -> Unit) {
        viewModelScope.launch {
            val result = captureRepository.exportToJsonFile(uri)
            onComplete(result)
        }
    }

    fun formatRecordJson(record: CaptureRecord): String {
        return captureRepository.formatRecordJson(record)
    }

    fun updateSearchQuery(query: String) {
        localState.update { it.copy(searchQuery = query) }
    }

    fun toggleRecordExpanded(captureId: String) {
        localState.update { state ->
            state.copy(
                expandedRecordId = if (state.expandedRecordId == captureId) null else captureId
            )
        }
    }

    private data class PrefsSnapshot(
        val masterSwitch: Boolean,
        val autoRejectBelowTwo: Boolean,
        val autoClickMode: AutoClickMode,
        val targetPackage: String,
        val isBoxLocked: Boolean,
        val boxRect: Rect?
    )

    companion object {
        fun isAccessibilityServiceEnabled(context: Context): Boolean {
            val service = "${context.packageName}/${ExtractorAccessibilityService::class.java.name}"
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val colonSplitter = TextUtils.SimpleStringSplitter(':')
            colonSplitter.setString(enabledServices)
            while (colonSplitter.hasNext()) {
                val componentName = colonSplitter.next()
                if (componentName.equals(service, ignoreCase = true)) return true
            }
            return false
        }

        fun provideFactory(
            application: Application,
            preferencesManager: PreferencesManager,
            captureRepository: CaptureRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return MainViewModel(application, preferencesManager, captureRepository) as T
            }
        }
    }
}

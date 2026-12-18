package com.example.extractor.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var showAppPicker by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }

    val msgEnablePerms = stringResource(R.string.toast_enable_permissions_first)
    val msgZoneReset = stringResource(R.string.toast_zone_reset)
    val msgExportEmpty = stringResource(R.string.toast_export_empty)
    val msgExportFailed = stringResource(R.string.toast_export_failed)
    val msgCopied = stringResource(R.string.toast_copied_json)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.exportJson(uri) { result ->
                scope.launch {
                    result.onSuccess { count ->
                        val msg = if (count > 0) {
                            context.getString(R.string.toast_exported_count, count)
                        } else {
                            msgExportEmpty
                        }
                        snackbarHostState.showSnackbar(msg)
                    }.onFailure {
                        snackbarHostState.showSnackbar(msgExportFailed)
                    }
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Terminal,
                                contentDescription = stringResource(R.string.cd_hud_icon),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.hud_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.hud_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.35f),
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
                .padding(padding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    MasterSwitchCard(
                        uiState = uiState,
                        onToggleMaster = { enabled ->
                            if (enabled && !uiState.permissionsReady) {
                                scope.launch {
                                    snackbarHostState.showSnackbar(msgEnablePerms)
                                }
                            } else {
                                viewModel.setMasterSwitch(enabled)
                            }
                        },
                        onToggleAutoReject = { enabled ->
                            viewModel.setAutoRejectBelowTwo(enabled)
                        },
                        onSelectAutoClickMode = { mode ->
                            viewModel.setAutoClickMode(mode)
                        }
                    )
                }

                if (!uiState.permissionsReady) {
                    item {
                        PermissionsSetupCard(
                            accessibilityEnabled = uiState.accessibilityEnabled,
                            overlayEnabled = uiState.overlayEnabled,
                            onOpenAccessibilitySettings = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            },
                            onOpenOverlaySettings = {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            }
                        )
                    }
                }

                item {
                    TargetAppCard(
                        targetPackage = uiState.targetPackage,
                        onOpenPicker = {
                            viewModel.loadInstalledAppsIfNeeded()
                            showAppPicker = true
                        },
                        onClearTarget = { viewModel.setTargetPackage("") }
                    )
                }

                item {
                    CaptureZoneCard(
                        isBoxLocked = uiState.isBoxLocked,
                        boxRect = uiState.boxRect,
                        onToggleLock = { viewModel.toggleBoxLocked() },
                        onResetZone = {
                            viewModel.resetCaptureZone()
                            scope.launch { snackbarHostState.showSnackbar(msgZoneReset) }
                        }
                    )
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.logs_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(
                                onClick = {
                                    if (uiState.captures.isEmpty()) {
                                        scope.launch { snackbarHostState.showSnackbar(msgExportEmpty) }
                                    } else {
                                        exportLauncher.launch("captures_export.json")
                                    }
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("export_json_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = stringResource(R.string.cd_export_json),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = {
                                    if (uiState.captures.isNotEmpty()) {
                                        showClearDialog = true
                                    }
                                },
                                enabled = uiState.captures.isNotEmpty(),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("clear_history_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.cd_clear_history),
                                    tint = if (uiState.captures.isNotEmpty()) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                    }
                                )
                            }
                        }
                    }
                }

                if (uiState.captures.isEmpty()) {
                    item {
                        EmptyCapturesState()
                    }
                } else {
                    items(uiState.captures, key = { it.captureId }) { record ->
                        val formattedJson = remember(record.captureId) {
                            viewModel.formatRecordJson(record)
                        }
                        CaptureRecordCard(
                            record = record,
                            formattedJson = formattedJson,
                            isExpanded = uiState.expandedRecordId == record.captureId,
                            onToggleExpand = { viewModel.toggleRecordExpanded(record.captureId) },
                            onCopyJson = { jsonText ->
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Capture JSON", jsonText))
                                scope.launch { snackbarHostState.showSnackbar(msgCopied) }
                            },
                            onDeleteRecord = { viewModel.deleteCapture(record.captureId) }
                        )
                    }
                }
            }
        }
    }

    if (showAppPicker) {
        AppPickerDialog(
            apps = uiState.filteredApps,
            isLoading = uiState.isLoadingApps,
            searchQuery = uiState.searchQuery,
            onSearchQueryChange = viewModel::updateSearchQuery,
            onSelectApp = { pkg ->
                viewModel.setTargetPackage(pkg)
                showAppPicker = false
            },
            onDismiss = { showAppPicker = false }
        )
    }

    if (showClearDialog) {
        ClearHistoryDialog(
            captureCount = uiState.captures.size,
            onConfirm = {
                viewModel.clearHistory()
                showClearDialog = false
            },
            onDismiss = { showClearDialog = false }
        )
    }
}

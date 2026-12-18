package com.hassoneli.wearosinstaller.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Launch
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.PhonelinkSetup
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hassoneli.wearosinstaller.adb.ConnectedWatchInfo
import com.hassoneli.wearosinstaller.adb.InstallProgress
import com.hassoneli.wearosinstaller.data.ApkEntry
import com.hassoneli.wearosinstaller.data.RememberedWatch
import com.hassoneli.wearosinstaller.data.StoreJsonCodec
import com.hassoneli.wearosinstaller.discovery.DiscoveredWatch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    state: MainUiState,
    onPickApk: () -> Unit,
    onDownloadUrl: (String) -> Unit,
    onSelectRecentApk: (ApkEntry) -> Unit,
    onRemoveRecentApk: (String) -> Unit,
    onRescanWatches: () -> Unit,
    onConnectDiscovered: (DiscoveredWatch) -> Unit,
    onDisconnect: () -> Unit,
    onPairingCodeChange: (String) -> Unit,
    onManualPairHostPortChange: (String) -> Unit,
    onManualConnectChange: (String) -> Unit,
    onPairWatch: (String?, Int?) -> Unit,
    onConnectManual: () -> Unit,
    onToggleManualSection: (Boolean?) -> Unit,
    onInstall: (Boolean) -> Unit,
    onCancelOperation: () -> Unit,
    onLaunchApp: (String) -> Unit,
    onToastShown: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var showUrlDialog by rememberSaveable { mutableStateOf(false) }
    var showHelpDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.statusToast) {
        val msg = state.statusToast
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onToastShown()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Watch,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "WearOS Installer",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onRescanWatches) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Rescan Wi-Fi for watches",
                        )
                    }
                    IconButton(onClick = { showHelpDialog = true }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                            contentDescription = "Watch setup guide",
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ApkSelectionCard(
                state = state,
                onPickApk = onPickApk,
                onOpenUrlDialog = { showUrlDialog = true },
                onSelectRecent = onSelectRecentApk,
                onRemoveRecent = onRemoveRecentApk,
                onRedownloadUrl = onDownloadUrl,
            )

            WatchConnectionCard(
                state = state,
                onRescan = onRescanWatches,
                onConnectDiscovered = onConnectDiscovered,
                onDisconnect = onDisconnect,
                onPairingCodeChange = onPairingCodeChange,
                onManualPairHostPortChange = onManualPairHostPortChange,
                onManualConnectChange = onManualConnectChange,
                onPairWatch = onPairWatch,
                onConnectManual = onConnectManual,
                onToggleManualSection = onToggleManualSection,
            )

            InstallActionCard(
                state = state,
                onInstall = onInstall,
                onCancelOperation = onCancelOperation,
                onLaunchApp = onLaunchApp,
                onOpenPairing = { onToggleManualSection(true) },
            )

            Spacer(Modifier.height(12.dp))
        }
    }

    if (showUrlDialog) {
        UrlDownloadDialog(
            initialUrl = state.lastDownloadUrl,
            onDismiss = { showUrlDialog = false },
            onDownload = { url ->
                showUrlDialog = false
                onDownloadUrl(url)
            },
        )
    }

    if (showHelpDialog) {
        WatchSetupHelpDialog(onDismiss = { showHelpDialog = false })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApkSelectionCard(
    state: MainUiState,
    onPickApk: () -> Unit,
    onOpenUrlDialog: () -> Unit,
    onSelectRecent: (ApkEntry) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onRedownloadUrl: (String) -> Unit,
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Android,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "1. Watch APK",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (state.selectedApk != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Text(
                            text = "Saved",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            if (state.isImportingApk) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Loading APK metadata…", style = MaterialTheme.typography.bodyMedium)
                }
            } else if (state.urlDownloadProgress != null) {
                val p = state.urlDownloadProgress
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val label = if (p.totalBytes > 0L) {
                        "Downloading APK (${StoreJsonCodec.formatByteSize(p.downloadedBytes)} / ${StoreJsonCodec.formatByteSize(p.totalBytes)})"
                    } else {
                        "Downloading APK (${StoreJsonCodec.formatByteSize(p.downloadedBytes)})…"
                    }
                    Text(label, style = MaterialTheme.typography.bodyMedium)
                    val frac = p.fraction
                    if (frac != null) {
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            } else if (state.selectedApk != null) {
                val apk = state.selectedApk
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = apk.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subtitleParts = buildList {
                            apk.versionSubtitle?.let { add(it) }
                            add(StoreJsonCodec.formatByteSize(apk.sizeBytes))
                        }
                        Text(
                            text = subtitleParts.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!apk.packageName.isNullOrBlank()) {
                            Text(
                                text = apk.packageName,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = apk.fileName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Text(
                    text = "Pick an APK once — it stays selected across retries, reconnections, and restarts.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!state.apkError.isNullOrBlank()) {
                Text(
                    text = state.apkError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onPickApk,
                    modifier = Modifier.weight(1f),
                    enabled = !state.isImportingApk && state.urlDownloadProgress == null,
                ) {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (state.selectedApk == null) "Pick APK" else "Change APK")
                }
                OutlinedButton(
                    onClick = onOpenUrlDialog,
                    modifier = Modifier.weight(1f),
                    enabled = !state.isImportingApk && state.urlDownloadProgress == null,
                ) {
                    Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("From URL")
                }
            }

            val sourceUrl = state.selectedApk?.sourceUrl
            if (!sourceUrl.isNullOrBlank() && state.urlDownloadProgress == null) {
                TextButton(
                    onClick = { onRedownloadUrl(sourceUrl) },
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Re-download latest from URL")
                }
            }

            if (state.recentApks.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Recent APKs",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        state.recentApks.forEach { entry ->
                            val isSelected = entry.id == state.selectedApk?.id
                            InputChip(
                                selected = isSelected,
                                onClick = { onSelectRecent(entry) },
                                label = {
                                    Text(
                                        text = entry.title,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                trailingIcon = {
                                    IconButton(
                                        onClick = { onRemoveRecent(entry.id) },
                                        modifier = Modifier.size(18.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = "Remove",
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchConnectionCard(
    state: MainUiState,
    onRescan: () -> Unit,
    onConnectDiscovered: (DiscoveredWatch) -> Unit,
    onDisconnect: () -> Unit,
    onPairingCodeChange: (String) -> Unit,
    onManualPairHostPortChange: (String) -> Unit,
    onManualConnectChange: (String) -> Unit,
    onPairWatch: (String?, Int?) -> Unit,
    onConnectManual: () -> Unit,
    onToggleManualSection: (Boolean?) -> Unit,
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.WifiFind,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "2. Wear OS Watch",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (state.isScanning && state.connectedWatch == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Auto-scanning",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Connected Watch Banner
            if (state.connectedWatch != null) {
                ConnectedWatchBanner(
                    info = state.connectedWatch,
                    onDisconnect = onDisconnect,
                )
            }

            // Live Auto-Detected Pairing Prompt (appears immediately when user opens "Pair new device")
            val pairingWatch = state.activePairingWatch
            if (pairingWatch != null && pairingWatch.pairingPort != null) {
                LivePairingCard(
                    watch = pairingWatch,
                    pairingCode = state.pairingCodeInput,
                    isPairing = state.isPairing,
                    onCodeChange = onPairingCodeChange,
                    onPair = { onPairWatch(pairingWatch.host, pairingWatch.pairingPort) },
                )
            }

            if (!state.pairingStatusMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = state.pairingStatusMessage,
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }

            // Discovered Watches List
            val connectableWatches = state.discoveredWatches.filter { it.connectPort != null }
            if (connectableWatches.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Discovered on Wi-Fi (live random ports)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val rememberedByHost = state.rememberedWatches.associateBy { it.host }
                    connectableWatches.forEach { watch ->
                        val remembered = rememberedByHost[watch.host]
                        val isThisConnected = state.connectedWatch?.host == watch.host &&
                            state.connectedWatch.port == watch.connectPort
                        DiscoveredWatchRow(
                            watch = watch,
                            remembered = remembered,
                            isConnected = isThisConnected,
                            isBusy = state.isConnecting || state.isPairing,
                            onConnect = { onConnectDiscovered(watch) },
                        )
                    }
                }
            } else if (state.connectedWatch == null && pairingWatch == null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Waiting for your watch on Wi-Fi…",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "On your watch, open Settings → Developer options → Wireless debugging (and tap \"Pair new device\" if this is your first time). Its random port will appear here automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Connection / Pairing Error Card
            if (state.connectionError != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = state.connectionError.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Text(
                                text = state.connectionError.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
            }

            // Collapsible Manual Pair / Connect Section
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { onToggleManualSection(null) },
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    Text(
                        text = "Manual Pair / IP:Port",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = if (state.showManualSection) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                    )
                }
                TextButton(onClick = onRescan) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Rescan",
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            AnimatedVisibility(visible = state.showManualSection) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider()
                    Text(
                        text = "Manual Pairing (first-time setup)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    OutlinedTextField(
                        value = state.manualPairHostPortInput,
                        onValueChange = onManualPairHostPortChange,
                        label = { Text("Watch IP:Pairing Port") },
                        placeholder = { Text("192.168.1.42:41293") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = state.pairingCodeInput,
                            onValueChange = onPairingCodeChange,
                            label = { Text("6-digit code") },
                            placeholder = { Text("123456") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { onPairWatch(null, null) }),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { onPairWatch(null, null) },
                            enabled = !state.isPairing && state.pairingCodeInput.length == 6,
                        ) {
                            if (state.isPairing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Text("Pair")
                            }
                        }
                    }

                    HorizontalDivider()
                    Text(
                        text = "Manual Connect (already paired or legacy port 5555)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = state.manualConnectInput,
                            onValueChange = onManualConnectChange,
                            label = { Text("Watch IP:Port") },
                            placeholder = { Text("192.168.1.42:37845") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { onConnectManual() }),
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = onConnectManual,
                            enabled = !state.isConnecting && state.manualConnectInput.isNotBlank(),
                        ) {
                            if (state.isConnecting) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Connect")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectedWatchBanner(
    info: ConnectedWatchInfo,
    onDisconnect: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = info.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    val meta = buildList {
                        add("${info.host}:${info.port}")
                        if (info.androidVersion.isNotBlank()) add("Android ${info.androidVersion}")
                        if (info.abi.isNotBlank()) add(info.abi)
                    }.joinToString(" · ")
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            IconButton(onClick = onDisconnect) {
                Icon(
                    imageVector = Icons.Filled.LinkOff,
                    contentDescription = "Disconnect",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun LivePairingCard(
    watch: DiscoveredWatch,
    pairingCode: String,
    isPairing: Boolean,
    onCodeChange: (String) -> Unit,
    onPair: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.PhonelinkSetup,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Watch ready to pair!",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Text(
                        text = "Auto-detected ${watch.host}:${watch.pairingPort}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = pairingCode,
                    onValueChange = onCodeChange,
                    label = { Text("6-digit code on watch") },
                    placeholder = { Text("123456") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onPair() }),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = onPair,
                    enabled = !isPairing && pairingCode.length == 6,
                ) {
                    if (isPairing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text("Pair")
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoveredWatchRow(
    watch: DiscoveredWatch,
    remembered: RememberedWatch?,
    isConnected: Boolean,
    isBusy: Boolean,
    onConnect: () -> Unit,
) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                val rememberedName = remembered?.displayName
                    ?.takeIf { it.isNotBlank() && it != watch.host && !it.startsWith("${watch.host}:") }
                val title = rememberedName ?: watch.serviceLabel
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (remembered?.paired == true) {
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                text = "Paired",
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
                Text(
                    text = "${watch.host}:${watch.connectPort} · ${if (watch.connectIsTls) "TLS Wireless" else "TCP"}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (isConnected) {
                AssistChip(
                    onClick = {},
                    label = { Text("Connected") },
                    leadingIcon = {
                        Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                )
            } else {
                FilledTonalButton(
                    onClick = onConnect,
                    enabled = !isBusy,
                ) {
                    Text("Connect")
                }
            }
        }
    }
}

@Composable
private fun InstallActionCard(
    state: MainUiState,
    onInstall: (Boolean) -> Unit,
    onCancelOperation: () -> Unit,
    onLaunchApp: (String) -> Unit,
    onOpenPairing: () -> Unit,
) {
    val isInstalling = state.installState is InstallUiState.Working
    val hasApk = state.selectedApk != null
    val hasWatchTarget = state.connectedWatch != null ||
        state.primaryConnectCandidate?.connectPort != null ||
        state.manualConnectInput.isNotBlank()

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = { onInstall(false) },
                enabled = hasApk && hasWatchTarget && !isInstalling && !state.isPairing && !state.isImportingApk,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                if (isInstalling) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Installing on Watch…", style = MaterialTheme.typography.titleMedium)
                } else {
                    Icon(Icons.Filled.SystemUpdateAlt, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    val buttonText = when {
                        !hasApk -> "Select an APK Above"
                        state.connectedWatch != null -> "Install on ${state.connectedWatch.displayName}"
                        state.primaryConnectCandidate != null -> "Connect & Install on Watch"
                        else -> "Install on Watch"
                    }
                    Text(
                        text = buttonText,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            when (val status = state.installState) {
                InstallUiState.Idle -> Unit

                is InstallUiState.Working -> {
                    val p = status.progress
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (p.phase) {
                            InstallProgress.Phase.CONNECTING -> {
                                Text("Connecting to watch…", style = MaterialTheme.typography.bodyMedium)
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }

                            InstallProgress.Phase.UPLOADING -> {
                                val pct = (p.fraction * 100f).toInt()
                                val speed = if (p.bytesPerSecond > 0L) {
                                    " · ${StoreJsonCodec.formatByteSize(p.bytesPerSecond)}/s"
                                } else {
                                    ""
                                }
                                Text(
                                    text = "Uploading $pct% (${StoreJsonCodec.formatByteSize(p.bytesSent)} / ${StoreJsonCodec.formatByteSize(p.totalBytes)}$speed)",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                )
                                LinearProgressIndicator(
                                    progress = { p.fraction },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            InstallProgress.Phase.INSTALLING -> {
                                var elapsedSec by remember { mutableIntStateOf(0) }
                                LaunchedEffect(Unit) {
                                    while (true) {
                                        delay(1_000L)
                                        elapsedSec++
                                    }
                                }
                                Text(
                                    text = if (elapsedSec > 0) {
                                        "Verifying and installing on watch… (${elapsedSec}s)"
                                    } else {
                                        "Verifying and installing on watch…"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = "Keep your watch awake — large APKs can take 30–60s on a watch CPU.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }

                            InstallProgress.Phase.VERIFYING_AFTER_DROP -> {
                                Text(
                                    text = "Watch Wi-Fi paused during verify — reconnecting to confirm install…",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                        OutlinedButton(
                            onClick = onCancelOperation,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel")
                        }
                    }
                }

                is InstallUiState.Succeeded -> {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "${status.apkTitle} installed on your watch!",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                            if (!status.packageName.isNullOrBlank()) {
                                FilledTonalButton(
                                    onClick = { onLaunchApp(status.packageName) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Launch,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Launch on Watch")
                                }
                            }
                        }
                    }
                }

                is InstallUiState.Failed -> {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(
                                    imageVector = Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = status.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                    Text(
                                        text = status.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                            }
                            if (status.canFixByUninstalling) {
                                Button(
                                    onClick = { onInstall(true) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.Filled.DeleteForever, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Uninstall Existing & Reinstall")
                                }
                            }
                            if (status.needsPairing) {
                                OutlinedButton(
                                    onClick = onOpenPairing,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Open Pairing Section")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UrlDownloadDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onDownload: (String) -> Unit,
) {
    var url by rememberSaveable { mutableStateOf(initialUrl) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Download APK from URL") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Paste a direct .apk link (e.g. from GitHub Releases). It will be saved and kept selected.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("APK URL") },
                    placeholder = { Text("https://github.com/.../app.apk") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onDownload(url) },
                enabled = url.trim().startsWith("http", ignoreCase = true),
            ) {
                Text("Download")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun WatchSetupHelpDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Watch Setup Guide") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "1. Connect your phone and watch to the same Wi-Fi network.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "2. On your watch, open Settings → About watch → Software info (Pixel Watch: System → About → Versions) and tap Build number / Software version 7 times.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "3. Go back to Settings → Developer options, turn on ADB debugging and Wireless debugging.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "4. First time only: tap Wireless debugging → Pair new device. This app auto-detects the random pairing port — just type the 6-digit code and tap Pair!",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "5. Afterward, whenever Wireless debugging is on, your watch's new random port is discovered automatically — no re-typing ports and no re-selecting your APK.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Got it")
            }
        },
    )
}

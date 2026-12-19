package com.hassoneli.wearosinstaller.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hassoneli.wearosinstaller.adb.AdbParsers
import com.hassoneli.wearosinstaller.adb.ConnectedWatchInfo
import com.hassoneli.wearosinstaller.adb.FriendlyAdbError
import com.hassoneli.wearosinstaller.adb.InstallProgress
import com.hassoneli.wearosinstaller.adb.InstallResult
import com.hassoneli.wearosinstaller.adb.WatchAdbClient
import com.hassoneli.wearosinstaller.data.ApkEntry
import com.hassoneli.wearosinstaller.data.ApkRepository
import com.hassoneli.wearosinstaller.data.DownloadProgress
import com.hassoneli.wearosinstaller.data.RememberedWatch
import com.hassoneli.wearosinstaller.data.WatchPreferences
import com.hassoneli.wearosinstaller.discovery.DiscoveredWatch
import com.hassoneli.wearosinstaller.discovery.WatchMdnsDiscovery
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface InstallUiState {
    data object Idle : InstallUiState
    data class Working(val progress: InstallProgress) : InstallUiState
    data class Succeeded(val apkTitle: String, val packageName: String?) : InstallUiState
    data class Failed(
        val title: String,
        val detail: String,
        val canFixByUninstalling: Boolean = false,
        val needsPairing: Boolean = false,
    ) : InstallUiState
}

data class MainUiState(
    val selectedApk: ApkEntry? = null,
    val recentApks: List<ApkEntry> = emptyList(),
    val isImportingApk: Boolean = false,
    val urlDownloadProgress: DownloadProgress? = null,
    val lastDownloadUrl: String = "",
    val apkError: String? = null,

    val isScanning: Boolean = false,
    val discoveredWatches: List<DiscoveredWatch> = emptyList(),
    val rememberedWatches: List<RememberedWatch> = emptyList(),
    val connectedWatch: ConnectedWatchInfo? = null,
    val isConnecting: Boolean = false,
    val isPairing: Boolean = false,
    val pairingStatusMessage: String? = null,
    val connectionError: FriendlyAdbError? = null,

    val manualConnectInput: String = "",
    val manualPairHostPortInput: String = "",
    val pairingCodeInput: String = "",
    val showManualSection: Boolean = false,

    val installState: InstallUiState = InstallUiState.Idle,
    val statusToast: String? = null,
) {
    val activePairingWatch: DiscoveredWatch?
        get() = discoveredWatches.firstOrNull { it.pairingPort != null }

    val primaryConnectCandidate: DiscoveredWatch?
        get() {
            val pairedHosts = rememberedWatches.filter { it.paired }.map { it.host }.toSet()
            return discoveredWatches.firstOrNull { it.connectPort != null && it.host in pairedHosts }
                ?: discoveredWatches.firstOrNull { it.connectPort != null }
        }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val apkRepository = ApkRepository(application)
    private val watchPrefs = WatchPreferences(application)
    private val adbClient = WatchAdbClient(application)
    private val mdnsDiscovery = WatchMdnsDiscovery(application)

    private val _uiState = MutableStateFlow(
        MainUiState(
            selectedApk = apkRepository.loadSelectedApk(),
            recentApks = apkRepository.loadRecentApks(),
            lastDownloadUrl = apkRepository.getLastDownloadUrl(),
            rememberedWatches = watchPrefs.loadRememberedWatches(),
            manualConnectInput = watchPrefs.getLastManualConnect(),
        ),
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var autoConnectWaitJob: Job? = null
    private var autoConnectedOnceHosts = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            mdnsDiscovery.isScanning.collect { scanning ->
                _uiState.update { it.copy(isScanning = scanning) }
            }
        }
        viewModelScope.launch {
            mdnsDiscovery.watches.collect { watches ->
                _uiState.update { state ->
                    // Auto-populate pairing host:port field whenever a watch opens "Pair new device"
                    val pairingWatch = watches.firstOrNull { it.pairingPort != null }
                    val updatedPairInput = if (pairingWatch != null) {
                        "${pairingWatch.host}:${pairingWatch.pairingPort}"
                    } else {
                        state.manualPairHostPortInput
                    }
                    state.copy(
                        discoveredWatches = watches,
                        manualPairHostPortInput = updatedPairInput,
                    )
                }
                maybeAutoConnectToPairedWatch(watches)
            }
        }
    }

    fun startDiscovery() {
        mdnsDiscovery.start()
    }

    fun stopDiscovery() {
        mdnsDiscovery.stop()
    }

    fun rescanWatches() {
        autoConnectedOnceHosts.clear()
        mdnsDiscovery.restart()
        _uiState.update { it.copy(connectionError = null, statusToast = "Scanning Wi-Fi for Wear OS watches…") }
    }

    fun importApkUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isImportingApk = true,
                    apkError = null,
                    installState = InstallUiState.Idle,
                )
            }
            apkRepository.importFromUri(uri)
                .onSuccess { entry ->
                    _uiState.update {
                        it.copy(
                            isImportingApk = false,
                            selectedApk = entry,
                            recentApks = apkRepository.loadRecentApks(),
                            statusToast = "Saved ${entry.title} — it stays selected automatically",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isImportingApk = false,
                            apkError = err.message ?: "Failed to read APK file.",
                        )
                    }
                }
        }
    }

    fun downloadApkFromUrl(url: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    urlDownloadProgress = DownloadProgress(0L, -1L),
                    apkError = null,
                    lastDownloadUrl = url.trim(),
                    installState = InstallUiState.Idle,
                )
            }
            apkRepository.downloadFromUrl(url) { progress ->
                _uiState.update { it.copy(urlDownloadProgress = progress) }
            }.onSuccess { entry ->
                _uiState.update {
                    it.copy(
                        urlDownloadProgress = null,
                        selectedApk = entry,
                        recentApks = apkRepository.loadRecentApks(),
                        statusToast = "Downloaded ${entry.title}",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        urlDownloadProgress = null,
                        apkError = err.message ?: "Failed to download APK.",
                    )
                }
            }
        }
    }

    fun selectRecentApk(entry: ApkEntry) {
        val updated = apkRepository.selectApk(entry)
        _uiState.update {
            it.copy(
                selectedApk = entry,
                recentApks = updated,
                apkError = null,
                installState = InstallUiState.Idle,
            )
        }
    }

    fun removeRecentApk(entryId: String) {
        val (remaining, nextSelected) = apkRepository.removeApk(entryId)
        _uiState.update {
            it.copy(
                recentApks = remaining,
                selectedApk = nextSelected,
                installState = InstallUiState.Idle,
            )
        }
    }

    fun updatePairingCode(raw: String) {
        _uiState.update {
            it.copy(
                pairingCodeInput = AdbParsers.normalizePairingCode(raw),
                connectionError = null,
            )
        }
    }

    fun updateManualPairHostPort(value: String) {
        _uiState.update { it.copy(manualPairHostPortInput = value, connectionError = null) }
    }

    fun updateManualConnectInput(value: String) {
        _uiState.update { it.copy(manualConnectInput = value, connectionError = null) }
    }

    fun toggleManualSection(forceOpen: Boolean? = null) {
        _uiState.update {
            it.copy(showManualSection = forceOpen ?: !it.showManualSection)
        }
    }

    fun clearToast() {
        _uiState.update { it.copy(statusToast = null) }
    }

    fun pairWatch(explicitHost: String? = null, explicitPort: Int? = null) {
        val state = _uiState.value
        val code = AdbParsers.normalizePairingCode(state.pairingCodeInput)
        if (code.length != 6) {
            _uiState.update {
                it.copy(
                    connectionError = FriendlyAdbError(
                        title = "Enter 6-digit pairing code",
                        detail = "Open Settings → Developer options → Wireless debugging → Pair new device on your watch to see the 6-digit code.",
                    ),
                )
            }
            return
        }

        val target = if (explicitHost != null && explicitPort != null) {
            explicitHost to explicitPort
        } else {
            val auto = state.activePairingWatch
            if (auto != null && auto.pairingPort != null && state.manualPairHostPortInput.isBlank()) {
                auto.host to auto.pairingPort
            } else {
                val parsed = AdbParsers.parseHostPort(state.manualPairHostPortInput)
                if (parsed != null) parsed.host to parsed.port else null
            }
        }

        if (target == null) {
            _uiState.update {
                it.copy(
                    showManualSection = true,
                    connectionError = FriendlyAdbError(
                        title = "Missing pairing IP & port",
                        detail = "Open \"Pair new device\" on your watch so it appears automatically, or enter IP:Port manually (e.g. 192.168.1.42:41293).",
                    ),
                )
            }
            return
        }

        val (host, port) = target
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isPairing = true,
                    connectionError = null,
                    pairingStatusMessage = "Pairing with $host:$port…",
                )
            }

            adbClient.pair(host, port, code)
                .onSuccess {
                    watchPrefs.markPaired(host)
                    _uiState.update {
                        it.copy(
                            isPairing = false,
                            pairingCodeInput = "",
                            rememberedWatches = watchPrefs.loadRememberedWatches(),
                            pairingStatusMessage = "Paired with $host! Looking for its random connect port…",
                        )
                    }
                    waitAndConnectAfterPairing(host)
                }
                .onFailure { err ->
                    val friendly = AdbParsers.formatHumanError(err, isPairing = true)
                    _uiState.update {
                        it.copy(
                            isPairing = false,
                            pairingStatusMessage = null,
                            connectionError = friendly,
                        )
                    }
                }
        }
    }

    fun connectToDiscoveredWatch(watch: DiscoveredWatch) {
        val port = watch.connectPort ?: return
        connectToHostPort(watch.host, port)
    }

    fun connectManual() {
        val raw = _uiState.value.manualConnectInput
        val parsed = AdbParsers.parseHostPort(raw, defaultPort = 5555)
        if (parsed == null) {
            _uiState.update {
                it.copy(
                    connectionError = FriendlyAdbError(
                        title = "Invalid IP & port",
                        detail = "Enter the IP and random port shown under Wireless debugging on your watch (e.g. 192.168.1.42:37845).",
                    ),
                )
            }
            return
        }
        watchPrefs.saveLastManualConnect(parsed.toString())
        connectToHostPort(parsed.host, parsed.port)
    }

    fun disconnectWatch() {
        activeJob?.cancel()
        activeJob = null
        autoConnectWaitJob?.cancel()
        autoConnectWaitJob = null
        adbClient.forceDisconnect()
        _uiState.update {
            it.copy(
                connectedWatch = null,
                isConnecting = false,
                isPairing = false,
                pairingStatusMessage = null,
                connectionError = null,
                installState = InstallUiState.Idle,
                statusToast = "Disconnected from watch",
            )
        }
    }

    fun cancelActiveOperation() {
        activeJob?.cancel()
        activeJob = null
        autoConnectWaitJob?.cancel()
        autoConnectWaitJob = null
        adbClient.forceDisconnect()
        _uiState.update {
            it.copy(
                connectedWatch = if (adbClient.isConnected()) it.connectedWatch else null,
                isConnecting = false,
                isPairing = false,
                pairingStatusMessage = null,
                installState = InstallUiState.Idle,
                statusToast = "Cancelled",
            )
        }
    }

    fun installSelectedApk(uninstallFirst: Boolean = false) {
        val apk = _uiState.value.selectedApk ?: return
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            // Auto-connect if not yet connected and a watch endpoint is available
            if (_uiState.value.connectedWatch == null || !adbClient.isConnected()) {
                val candidate = _uiState.value.primaryConnectCandidate
                val target = when {
                    candidate?.connectPort != null -> candidate.host to candidate.connectPort
                    else -> AdbParsers.parseHostPort(_uiState.value.manualConnectInput, defaultPort = 5555)
                        ?.let { it.host to it.port }
                }

                if (target == null) {
                    _uiState.update {
                        it.copy(
                            connectedWatch = null,
                            installState = InstallUiState.Failed(
                                title = "No watch connected",
                                detail = "Turn on Wireless debugging on your watch so it appears above, or enter its IP:Port manually.",
                            ),
                        )
                    }
                    return@launch
                }

                _uiState.update {
                    it.copy(
                        connectedWatch = null,
                        isConnecting = true,
                        connectionError = null,
                        installState = InstallUiState.Working(
                            InstallProgress(InstallProgress.Phase.CONNECTING),
                        ),
                    )
                }

                val connectResult = adbClient.connect(target.first, target.second)
                if (connectResult.isFailure) {
                    val err = connectResult.exceptionOrNull()!!
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    val friendly = AdbParsers.formatHumanError(err, isPairing = false)
                    _uiState.update {
                        it.copy(
                            isConnecting = false,
                            connectedWatch = null,
                            connectionError = friendly,
                            showManualSection = if (friendly.needsPairing) true else it.showManualSection,
                            installState = InstallUiState.Failed(
                                title = friendly.title,
                                detail = friendly.detail,
                                needsPairing = friendly.needsPairing,
                            ),
                        )
                    }
                    return@launch
                }

                val info = connectResult.getOrThrow()
                watchPrefs.rememberConnected(
                    host = info.host,
                    port = info.port,
                    displayName = if (info.model.isNotBlank()) info.displayName else "",
                    abi = info.abi,
                    androidVersion = info.androidVersion,
                )
                _uiState.update {
                    it.copy(
                        isConnecting = false,
                        connectedWatch = info,
                        rememberedWatches = watchPrefs.loadRememberedWatches(),
                        manualConnectInput = "${info.host}:${info.port}",
                    )
                }
            }

            if (uninstallFirst && !apk.packageName.isNullOrBlank()) {
                _uiState.update {
                    it.copy(
                        installState = InstallUiState.Working(
                            InstallProgress(InstallProgress.Phase.CONNECTING),
                        ),
                        statusToast = "Uninstalling existing ${apk.packageName}…",
                    )
                }
                adbClient.uninstallPackage(apk.packageName)
            }

            val streamAndSize = runCatching { apkRepository.openApkForInstall(apk) }
            if (streamAndSize.isFailure) {
                _uiState.update {
                    it.copy(
                        installState = InstallUiState.Failed(
                            title = "Cannot read APK",
                            detail = streamAndSize.exceptionOrNull()?.message
                                ?: "Please select the APK again.",
                        ),
                    )
                }
                return@launch
            }

            val (streamProvider, totalBytes) = streamAndSize.getOrThrow()
            val targetHost = _uiState.value.connectedWatch?.host
            val targetPort = _uiState.value.connectedWatch?.port
            var reachedInstallingPhase = false

            adbClient.installApk(
                apkStreamProvider = streamProvider,
                totalBytes = totalBytes,
            ) { progress ->
                if (progress.phase == InstallProgress.Phase.INSTALLING) {
                    reachedInstallingPhase = true
                }
                _uiState.update { it.copy(installState = InstallUiState.Working(progress)) }
            }.onSuccess { result ->
                when (result) {
                    InstallResult.Success -> {
                        _uiState.update {
                            it.copy(
                                installState = InstallUiState.Succeeded(
                                    apkTitle = apk.title,
                                    packageName = apk.packageName,
                                ),
                            )
                        }
                    }

                    is InstallResult.Failure -> {
                        // If the watch closed without returning an explicit INSTALL_FAILED_* code,
                        // check whether the package/version actually installed before reporting failure.
                        val confirmedOnWatch = if (result.errorCode == null && !apk.packageName.isNullOrBlank()) {
                            if (adbClient.isConnected()) {
                                adbClient.verifyPackageInstalled(apk.packageName, apk.versionCode)
                                    .getOrDefault(false)
                            } else if (targetHost != null) {
                                tryConfirmInstallAfterDrop(
                                    host = targetHost,
                                    lastPort = targetPort,
                                    packageName = apk.packageName,
                                    expectedVersionCode = apk.versionCode,
                                )
                            } else {
                                false
                            }
                        } else {
                            false
                        }

                        if (confirmedOnWatch) {
                            _uiState.update {
                                it.copy(
                                    installState = InstallUiState.Succeeded(
                                        apkTitle = apk.title,
                                        packageName = apk.packageName,
                                    ),
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    installState = InstallUiState.Failed(
                                        title = result.errorCode ?: "Install failed",
                                        detail = result.userMessage,
                                        canFixByUninstalling = result.canFixByUninstalling &&
                                            !apk.packageName.isNullOrBlank(),
                                    ),
                                )
                            }
                        }
                    }
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err

                // If 100% of the APK was already sent and the watch only dropped Wi-Fi while
                // verifying/dexopting, try briefly reconnecting to confirm whether install succeeded.
                if (reachedInstallingPhase && !apk.packageName.isNullOrBlank() && targetHost != null) {
                    _uiState.update {
                        it.copy(
                            connectedWatch = null,
                            installState = InstallUiState.Working(
                                InstallProgress(
                                    phase = InstallProgress.Phase.VERIFYING_AFTER_DROP,
                                    bytesSent = totalBytes,
                                    totalBytes = totalBytes,
                                ),
                            ),
                        )
                    }
                    val confirmed = tryConfirmInstallAfterDrop(
                        host = targetHost,
                        lastPort = targetPort,
                        packageName = apk.packageName,
                        expectedVersionCode = apk.versionCode,
                    )
                    if (confirmed) {
                        _uiState.update {
                            it.copy(
                                installState = InstallUiState.Succeeded(
                                    apkTitle = apk.title,
                                    packageName = apk.packageName,
                                ),
                                statusToast = "Watch Wi-Fi briefly dropped, but install succeeded!",
                            )
                        }
                        return@launch
                    } else {
                        _uiState.update {
                            it.copy(
                                connectedWatch = null,
                                installState = InstallUiState.Failed(
                                    title = "Watch disconnected during verification",
                                    detail = "100% of ${apk.title} finished uploading before the watch's Wi-Fi slept. Check your watch app drawer — it likely finished installing.",
                                ),
                            )
                        }
                        return@launch
                    }
                }

                val friendly = AdbParsers.formatHumanError(err, isPairing = false)
                _uiState.update {
                    it.copy(
                        connectedWatch = if (adbClient.isConnected()) it.connectedWatch else null,
                        installState = InstallUiState.Failed(
                            title = friendly.title,
                            detail = friendly.detail,
                            needsPairing = friendly.needsPairing,
                        ),
                    )
                }
            }
        }
    }

    fun launchInstalledApp(packageName: String) {
        viewModelScope.launch {
            adbClient.launchPackage(packageName)
                .onSuccess {
                    _uiState.update { it.copy(statusToast = "Launched on watch!") }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(statusToast = "Could not launch: ${err.message}")
                    }
                }
        }
    }

    private fun connectToHostPort(host: String, port: Int) {
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isConnecting = true,
                    connectionError = null,
                    pairingStatusMessage = null,
                )
            }
            adbClient.connect(host, port)
                .onSuccess { info ->
                    watchPrefs.rememberConnected(
                        host = info.host,
                        port = info.port,
                        displayName = if (info.model.isNotBlank()) info.displayName else "",
                        abi = info.abi,
                        androidVersion = info.androidVersion,
                    )
                    _uiState.update {
                        it.copy(
                            isConnecting = false,
                            connectedWatch = info,
                            rememberedWatches = watchPrefs.loadRememberedWatches(),
                            manualConnectInput = "${info.host}:${info.port}",
                            statusToast = "Connected to ${info.displayName}",
                        )
                    }
                }
                .onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    val friendly = AdbParsers.formatHumanError(err, isPairing = false)
                    _uiState.update {
                        it.copy(
                            isConnecting = false,
                            connectedWatch = null,
                            connectionError = friendly,
                            showManualSection = if (friendly.needsPairing) true else it.showManualSection,
                        )
                    }
                }
        }
    }

    private fun waitAndConnectAfterPairing(pairedHost: String) {
        autoConnectWaitJob?.cancel()
        autoConnectWaitJob = viewModelScope.launch {
            // Give the watch up to 15 seconds to advertise its live _adb-tls-connect._tcp. port
            repeat(30) {
                val match = _uiState.value.discoveredWatches.firstOrNull {
                    it.host == pairedHost && it.connectPort != null
                }
                if (match != null && match.connectPort != null) {
                    _uiState.update {
                        it.copy(
                            pairingStatusMessage = "Found watch port ${match.connectPort} — connecting…",
                        )
                    }
                    connectToHostPort(match.host, match.connectPort)
                    return@launch
                }
                delay(500L)
            }
            _uiState.update {
                it.copy(
                    pairingStatusMessage = "Paired with $pairedHost! Tap your watch when it appears below (or enter its Wireless debugging port).",
                )
            }
        }
    }

    private fun maybeAutoConnectToPairedWatch(watches: List<DiscoveredWatch>) {
        val state = _uiState.value
        if (state.connectedWatch != null || state.isConnecting || state.isPairing) return
        val pairedHosts = state.rememberedWatches.filter { it.paired }.map { it.host }.toSet()
        val match = watches.firstOrNull {
            it.host in pairedHosts &&
                it.connectPort != null &&
                it.host !in autoConnectedOnceHosts
        } ?: return

        autoConnectedOnceHosts.add(match.host)
        connectToHostPort(match.host, match.connectPort!!)
    }

    private suspend fun tryConfirmInstallAfterDrop(
        host: String,
        lastPort: Int?,
        packageName: String,
        expectedVersionCode: Long?,
    ): Boolean {
        repeat(6) { attempt ->
            delay(if (attempt == 0) 2_000L else 3_000L)
            val livePort = _uiState.value.discoveredWatches
                .firstOrNull { it.host == host && it.connectPort != null }
                ?.connectPort
                ?: lastPort
                ?: return@repeat

            val reconnected = if (adbClient.isConnected()) {
                Result.success(_uiState.value.connectedWatch)
            } else {
                adbClient.connect(host, livePort).map { info ->
                    _uiState.update {
                        it.copy(
                            connectedWatch = info,
                            manualConnectInput = "${info.host}:${info.port}",
                        )
                    }
                    info
                }
            }
            if (reconnected.isSuccess) {
                val verified = adbClient.verifyPackageInstalled(packageName, expectedVersionCode)
                if (verified.getOrDefault(false)) {
                    return true
                }
            }
        }
        return false
    }

    override fun onCleared() {
        mdnsDiscovery.stop()
        adbClient.forceDisconnect()
        super.onCleared()
    }
}

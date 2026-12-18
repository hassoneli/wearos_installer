package com.hassoneli.wearosinstaller

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hassoneli.wearosinstaller.ui.MainScreen
import com.hassoneli.wearosinstaller.ui.MainViewModel
import com.hassoneli.wearosinstaller.ui.theme.WearOsInstallerTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val pickApkLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importApkUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            WearOsInstallerTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                MainScreen(
                    state = state,
                    onPickApk = {
                        pickApkLauncher.launch(
                            arrayOf(
                                "application/vnd.android.package-archive",
                                "application/octet-stream",
                            ),
                        )
                    },
                    onDownloadUrl = viewModel::downloadApkFromUrl,
                    onSelectRecentApk = viewModel::selectRecentApk,
                    onRemoveRecentApk = viewModel::removeRecentApk,
                    onRescanWatches = viewModel::rescanWatches,
                    onConnectDiscovered = viewModel::connectToDiscoveredWatch,
                    onDisconnect = viewModel::disconnectWatch,
                    onPairingCodeChange = viewModel::updatePairingCode,
                    onManualPairHostPortChange = viewModel::updateManualPairHostPort,
                    onManualConnectChange = viewModel::updateManualConnectInput,
                    onPairWatch = viewModel::pairWatch,
                    onConnectManual = viewModel::connectManual,
                    onToggleManualSection = viewModel::toggleManualSection,
                    onInstall = viewModel::installSelectedApk,
                    onCancelOperation = viewModel::cancelActiveOperation,
                    onLaunchApp = viewModel::launchInstalledApp,
                    onToastShown = viewModel::clearToast,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.startDiscovery()
    }

    override fun onStop() {
        viewModel.stopDiscovery()
        super.onStop()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            else -> null
        }
        if (uri != null) {
            viewModel.importApkUri(uri)
        }
    }
}

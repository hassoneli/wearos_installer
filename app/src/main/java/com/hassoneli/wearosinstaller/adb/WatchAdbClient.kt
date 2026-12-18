package com.hassoneli.wearosinstaller.adb

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets

data class ConnectedWatchInfo(
    val host: String,
    val port: Int,
    val model: String,
    val manufacturer: String,
    val androidVersion: String,
    val sdkInt: Int?,
    val abi: String,
    val isWatch: Boolean,
) {
    val displayName: String
        get() {
            val cleanModel = model.trim()
            val cleanManu = manufacturer.trim()
            return when {
                cleanModel.isEmpty() -> "$host:$port"
                cleanManu.isNotEmpty() && !cleanModel.startsWith(cleanManu, ignoreCase = true) ->
                    "$cleanManu $cleanModel"
                else -> cleanModel
            }
        }
}

data class InstallProgress(
    val phase: Phase,
    val bytesSent: Long = 0L,
    val totalBytes: Long = 0L,
    val bytesPerSecond: Long = 0L,
) {
    enum class Phase {
        CONNECTING,
        UPLOADING,
        INSTALLING,
    }

    val fraction: Float
        get() = if (totalBytes > 0L) (bytesSent.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * High-level coroutine wrapper around [WearAdbConnectionManager] for pairing, connecting,
 * inspecting, and streaming APK installs to a Wear OS watch.
 */
class WatchAdbClient(context: Context) {

    private val appContext = context.applicationContext
    private val mutex = Mutex()

    private fun manager(): WearAdbConnectionManager = WearAdbConnectionManager.getInstance(appContext)

    suspend fun pair(host: String, port: Int, pairingCode: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    val cleanCode = AdbParsers.normalizePairingCode(pairingCode)
                    require(cleanCode.length == 6) { "Pairing code must be 6 digits." }
                    require(port in 1..65535) { "Invalid pairing port: $port" }
                    val mgr = manager()
                    val ok = mgr.pair(host.trim(), port, cleanCode)
                    if (!ok) {
                        throw IOException("Watch rejected pairing request.")
                    }
                }
            }
        }

    suspend fun connect(host: String, port: Int): Result<ConnectedWatchInfo> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    val mgr = manager()
                    // Always reset any prior socket cleanly before establishing a new connection
                    runCatching { mgr.disconnect() }
                    val ok = mgr.connect(host.trim(), port)
                    if (!ok && !mgr.isConnected) {
                        throw IOException("Could not establish ADB connection to $host:$port")
                    }
                    queryWatchInfoLocked(mgr, host.trim(), port)
                }
            }
        }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { manager().disconnect() }
        }
    }

    fun isConnected(): Boolean = runCatching { manager().isConnected }.getOrDefault(false)

    suspend fun installApk(
        apkStreamProvider: () -> InputStream,
        totalBytes: Long,
        onProgress: (InstallProgress) -> Unit,
    ): Result<InstallResult> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val mgr = manager()
                val connection = mgr.adbConnection
                    ?: throw IOException("Not connected to a watch.")
                if (!mgr.isConnected) {
                    throw IOException("Watch connection dropped. Please reconnect.")
                }
                if (totalBytes <= 0L) {
                    throw IOException("Selected APK appears to be empty.")
                }

                // Clamp write chunk strictly to <= maxData so each AdbStream.write sends at most
                // one WRTE packet and properly waits for OKAY before the next packet.
                val maxData = runCatching { connection.maxData }.getOrDefault(4096)
                val chunkSize = minOf(32 * 1024, maxOf(1024, maxData))
                val buffer = ByteArray(chunkSize)

                onProgress(InstallProgress(InstallProgress.Phase.UPLOADING, 0L, totalBytes, 0L))

                mgr.openStream("exec:cmd package install -r -S $totalBytes").use { stream ->
                    var sent = 0L
                    val startedAtMs = System.currentTimeMillis()
                    var lastEmitMs = 0L

                    apkStreamProvider().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer, 0, chunkSize)
                            if (read <= 0) break
                            stream.write(buffer, 0, read)
                            stream.flush()
                            sent += read

                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 120L || sent >= totalBytes) {
                                val elapsedSec = maxOf(0.05, (now - startedAtMs) / 1000.0)
                                val bps = (sent / elapsedSec).toLong()
                                onProgress(
                                    InstallProgress(
                                        phase = InstallProgress.Phase.UPLOADING,
                                        bytesSent = sent,
                                        totalBytes = totalBytes,
                                        bytesPerSecond = bps,
                                    ),
                                )
                                lastEmitMs = now
                            }
                        }
                    }

                    onProgress(
                        InstallProgress(
                            phase = InstallProgress.Phase.INSTALLING,
                            bytesSent = totalBytes,
                            totalBytes = totalBytes,
                        ),
                    )

                    val output = readAllFromStream(stream)
                    AdbParsers.parseInstallOutput(output)
                }
            }
        }
    }

    suspend fun uninstallPackage(packageName: String): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val safePkg = packageName.trim()
                require(safePkg.matches(Regex("[a-zA-Z0-9._]+"))) { "Invalid package name." }
                runShellCommandLocked(manager(), "pm uninstall $safePkg")
            }
        }
    }

    suspend fun launchPackage(packageName: String): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val safePkg = packageName.trim()
                require(safePkg.matches(Regex("[a-zA-Z0-9._]+"))) { "Invalid package name." }
                runShellCommandLocked(
                    manager(),
                    "monkey -p $safePkg -c android.intent.category.LAUNCHER 1",
                )
            }
        }
    }

    suspend fun isPackageInstalled(packageName: String): Result<Boolean> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val safePkg = packageName.trim()
                if (!safePkg.matches(Regex("[a-zA-Z0-9._]+"))) return@runCatching false
                val out = runShellCommandLocked(manager(), "pm path $safePkg")
                out.contains("package:", ignoreCase = true)
            }
        }
    }

    private fun queryWatchInfoLocked(
        mgr: WearAdbConnectionManager,
        host: String,
        port: Int,
    ): ConnectedWatchInfo {
        val out = runCatching {
            runShellCommandLocked(
                mgr,
                "getprop ro.product.model; echo '---'; " +
                    "getprop ro.product.manufacturer; echo '---'; " +
                    "getprop ro.build.version.release; echo '---'; " +
                    "getprop ro.build.version.sdk; echo '---'; " +
                    "getprop ro.product.cpu.abi; echo '---'; " +
                    "getprop ro.build.characteristics",
            )
        }.getOrDefault("")

        val parts = out.split("---").map { it.trim() }
        return ConnectedWatchInfo(
            host = host,
            port = port,
            model = parts.getOrNull(0).orEmpty(),
            manufacturer = parts.getOrNull(1).orEmpty(),
            androidVersion = parts.getOrNull(2).orEmpty(),
            sdkInt = parts.getOrNull(3)?.toIntOrNull(),
            abi = parts.getOrNull(4).orEmpty(),
            isWatch = parts.getOrNull(5)?.contains("watch", ignoreCase = true) ?: true,
        )
    }

    private fun runShellCommandLocked(mgr: WearAdbConnectionManager, command: String): String {
        mgr.openStream("exec:$command").use { stream ->
            return readAllFromStream(stream)
        }
    }

    private fun readAllFromStream(stream: io.github.muntashirakon.adb.AdbStream): String {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        stream.openInputStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                if (read > 0) baos.write(buf, 0, read)
            }
        }
        return baos.toString(StandardCharsets.UTF_8.name()).trim()
    }
}

package com.hassoneli.wearosinstaller.adb

import android.content.Context
import io.github.muntashirakon.adb.AdbConnection
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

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
                cleanModel.isEmpty() -> "Wear OS Watch"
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
        VERIFYING_AFTER_DROP,
    }

    val fraction: Float
        get() = if (totalBytes > 0L) (bytesSent.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Non-deadlocking ADB client for Wear OS watches.
 *
 * Key reliability guarantees:
 * - Never blocks [forceDisconnect] behind a mutex or [io.github.muntashirakon.adb.AbsAdbConnectionManager]'s
 *   internal monitor: closing the active socket immediately unblocks any hung I/O call.
 * - Pre-flights TCP reachability with a 4s timeout before invoking [AdbConnection] (whose Socket
 *   constructor has no connect timeout).
 * - Enforces bounded timeouts on stream opening and shell queries so a lost wakeup in
 *   [AdbConnection.open] can never freeze the UI.
 * - Uses `shell:` for watch info/uninstall/launch and streams APK installs via
 *   `exec:cmd package install -r -S <size>` with automatic fallback to `sync:` + `shell:pm install`.
 */
class WatchAdbClient(context: Context) {

    private val appContext = context.applicationContext
    private val activeConnection = AtomicReference<AdbConnection?>(null)
    private val activeStream = AtomicReference<AdbStream?>(null)
    private val ioExecutor = Executors.newCachedThreadPool()

    private fun manager(): WearAdbConnectionManager = WearAdbConnectionManager.getInstance(appContext)

    /**
     * Immediately severs any active stream & socket without waiting on any lock.
     * Safe to call from any thread at any time (even while connect/install is blocked).
     */
    fun forceDisconnect() {
        val stream = activeStream.getAndSet(null)
        val conn = activeConnection.getAndSet(null)
        ioExecutor.execute {
            runCatching { stream?.close() }
            runCatching { conn?.close() }
        }
    }

    fun isConnected(): Boolean {
        val conn = activeConnection.get() ?: return false
        return runCatching { conn.isConnected && conn.isConnectionEstablished }.getOrDefault(false)
    }

    suspend fun pair(host: String, port: Int, pairingCode: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanHost = host.trim()
                val cleanCode = AdbParsers.normalizePairingCode(pairingCode)
                require(cleanCode.length == 6) { "Pairing code must be 6 digits." }
                require(port in 1..65535) { "Invalid pairing port: $port" }

                probeTcpReachable(cleanHost, port, CONNECT_PROBE_TIMEOUT_MS)

                val ok = runWithTimeout(PAIR_TIMEOUT_MS, "Pairing timed out") {
                    manager().pair(cleanHost, port, cleanCode)
                }
                if (!ok) {
                    throw IOException("Watch rejected pairing request.")
                }
            }
        }

    suspend fun connect(host: String, port: Int): Result<ConnectedWatchInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanHost = host.trim()
                require(cleanHost.isNotEmpty()) { "Host cannot be empty." }
                require(port in 1..65535) { "Invalid port: $port" }

                // Close any previous connection immediately
                forceDisconnect()

                // Fast TCP reachability probe so dead/rotated random ports fail in <= 4s instead of 2 min
                probeTcpReachable(cleanHost, port, CONNECT_PROBE_TIMEOUT_MS)

                val conn = manager().createDirectConnection(cleanHost, port)
                activeConnection.set(conn)

                val established = try {
                    runWithTimeout(CONNECT_HANDSHAKE_TIMEOUT_MS, "ADB handshake timed out") {
                        conn.connect(CONNECT_HANDSHAKE_TIMEOUT_MS, TimeUnit.MILLISECONDS, false)
                    }
                } catch (t: Throwable) {
                    if (activeConnection.compareAndSet(conn, null)) {
                        runCatching { conn.close() }
                    }
                    throw t
                }

                if (!established || !conn.isConnectionEstablished) {
                    if (activeConnection.compareAndSet(conn, null)) {
                        runCatching { conn.close() }
                    }
                    throw SocketTimeoutException("Timed out waiting for watch to accept ADB connection.")
                }

                queryWatchInfo(conn, cleanHost, port)
            }
        }

    suspend fun installApk(
        apkStreamProvider: () -> InputStream,
        totalBytes: Long,
        onProgress: (InstallProgress) -> Unit,
    ): Result<InstallResult> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = activeConnection.get()
            if (conn == null || !conn.isConnected || !conn.isConnectionEstablished) {
                throw IOException("Not connected to watch. Please reconnect.")
            }
            if (totalBytes <= 0L) {
                throw IOException("Selected APK appears to be empty.")
            }

            // Primary fast path: direct PackageInstaller streaming over exec: (zero temp disk needed)
            val execAttempt = runCatching {
                installViaExecStreaming(conn, apkStreamProvider, totalBytes, onProgress)
            }
            if (execAttempt.isSuccess) {
                return@runCatching execAttempt.getOrThrow()
            }

            val err = execAttempt.exceptionOrNull()
            if (err is CancellationException) throw err

            // If connection is still alive and exec: was rejected (some older/OEM watches),
            // automatically fall back to ADB sync push + shell pm install.
            if (conn.isConnected && conn.isConnectionEstablished) {
                installViaSyncPush(conn, apkStreamProvider, totalBytes, onProgress)
            } else {
                throw err ?: IOException("Watch connection dropped during installation.")
            }
        }
    }

    suspend fun uninstallPackage(packageName: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = activeConnection.get() ?: throw IOException("Not connected to watch.")
            val safePkg = packageName.trim()
            require(safePkg.matches(Regex("[a-zA-Z0-9._]+"))) { "Invalid package name." }
            runShellCommand(conn, "pm uninstall $safePkg", SHELL_TIMEOUT_MS)
        }
    }

    suspend fun launchPackage(packageName: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = activeConnection.get() ?: throw IOException("Not connected to watch.")
            val safePkg = packageName.trim()
            require(safePkg.matches(Regex("[a-zA-Z0-9._]+"))) { "Invalid package name." }
            runShellCommand(
                conn,
                "monkey -p $safePkg -c android.intent.category.LAUNCHER 1",
                SHELL_TIMEOUT_MS,
            )
        }
    }

    /**
     * Checks whether [packageName] is installed on the watch and matches [expectedVersionCode].
     * Uses the fast 1-line `pm list packages --show-versioncode` command first, with `pm path`
     * + `dumpsys` fallback for older Wear OS builds.
     */
    suspend fun verifyPackageInstalled(
        packageName: String,
        expectedVersionCode: Long?,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = activeConnection.get() ?: throw IOException("Not connected to watch.")
            val safePkg = packageName.trim()
            require(safePkg.matches(Regex("[a-zA-Z0-9._]+"))) { "Invalid package name." }

            val listOut = runCatching {
                runShellCommand(conn, "pm list packages --show-versioncode $safePkg", SHELL_TIMEOUT_MS)
            }.getOrDefault("")

            val parsedFromList = AdbParsers.parseInstalledVersionCode(listOut, safePkg)
            if (parsedFromList != null) {
                return@runCatching expectedVersionCode == null || parsedFromList == expectedVersionCode
            }

            val pathOut = runShellCommand(conn, "pm path $safePkg", SHELL_TIMEOUT_MS)
            if (!pathOut.contains("package:", ignoreCase = true)) {
                return@runCatching false
            }
            if (expectedVersionCode == null) return@runCatching true
            val dumpOut = runCatching {
                runShellCommand(
                    conn,
                    "dumpsys package $safePkg | grep versionCode=",
                    SHELL_TIMEOUT_MS,
                )
            }.getOrDefault("")
            val parsedCode = AdbParsers.parseInstalledVersionCode(dumpOut, safePkg)
            parsedCode == null || parsedCode == expectedVersionCode
        }
    }

    private fun wakeWatchScreenBestEffort(conn: AdbConnection) {
        runCatching {
            // KEYCODE_WAKEUP (224) keeps the watch screen & Wi-Fi radio awake during APK verification
            // without touching activeStream (which may hold the ongoing install stream).
            val wakeStream = openStreamWithTimeout(conn, "shell:input keyevent 224", 2_500L)
            try {
                runWithTimeout(2_500L, "Wake timeout") { readAllFromStream(wakeStream) }
            } finally {
                runCatching { wakeStream.close() }
            }
        }
    }

    private suspend fun installViaExecStreaming(
        conn: AdbConnection,
        apkStreamProvider: () -> InputStream,
        totalBytes: Long,
        onProgress: (InstallProgress) -> Unit,
    ): InstallResult {
        val maxData = runCatching { conn.maxData }.getOrDefault(4096)
        val chunkSize = minOf(32 * 1024, maxOf(1024, maxData))
        val buffer = ByteArray(chunkSize)

        wakeWatchScreenBestEffort(conn)
        onProgress(InstallProgress(InstallProgress.Phase.UPLOADING, 0L, totalBytes, 0L))

        val stream = openStreamWithTimeout(
            conn,
            "exec:cmd package install -r -S $totalBytes",
            STREAM_OPEN_TIMEOUT_MS,
        )
        activeStream.set(stream)
        try {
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

            if (sent != totalBytes) {
                throw IOException("APK size mismatch while uploading ($sent of $totalBytes bytes sent).")
            }

            onProgress(
                InstallProgress(
                    phase = InstallProgress.Phase.INSTALLING,
                    bytesSent = totalBytes,
                    totalBytes = totalBytes,
                ),
            )

            val output = runWithTimeout(INSTALL_FINISH_TIMEOUT_MS, "Timed out waiting for watch installer") {
                readInstallStreamOutput(stream)
            }
            return AdbParsers.parseInstallOutput(output)
        } finally {
            activeStream.compareAndSet(stream, null)
            runCatching { stream.close() }
        }
    }

    private suspend fun installViaSyncPush(
        conn: AdbConnection,
        apkStreamProvider: () -> InputStream,
        totalBytes: Long,
        onProgress: (InstallProgress) -> Unit,
    ): InstallResult {
        val remotePath = "/data/local/tmp/wearos_installer.apk"
        val maxData = runCatching { conn.maxData }.getOrDefault(4096)
        // Each SYNC DATA chunk includes an 8-byte header ("DATA" + uint32 length)
        val payloadChunkSize = minOf(32 * 1024, maxOf(1024, maxData - 8))
        val buffer = ByteArray(payloadChunkSize)

        onProgress(InstallProgress(InstallProgress.Phase.UPLOADING, 0L, totalBytes, 0L))

        val syncStream = openStreamWithTimeout(conn, "sync:", STREAM_OPEN_TIMEOUT_MS)
        activeStream.set(syncStream)
        try {
            // SEND header: "SEND" + le32(len) + "<path>,0644"
            val pathSpec = "$remotePath,33188".toByteArray(StandardCharsets.UTF_8)
            val sendHeader = ByteBuffer.allocate(8 + pathSpec.size).order(ByteOrder.LITTLE_ENDIAN)
                .put("SEND".toByteArray(StandardCharsets.US_ASCII))
                .putInt(pathSpec.size)
                .put(pathSpec)
                .array()
            syncStream.write(sendHeader, 0, sendHeader.size)
            syncStream.flush()

            var sent = 0L
            val startedAtMs = System.currentTimeMillis()
            var lastEmitMs = 0L

            apkStreamProvider().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer, 0, payloadChunkSize)
                    if (read <= 0) break

                    val packet = ByteBuffer.allocate(8 + read).order(ByteOrder.LITTLE_ENDIAN)
                        .put("DATA".toByteArray(StandardCharsets.US_ASCII))
                        .putInt(read)
                        .put(buffer, 0, read)
                        .array()
                    syncStream.write(packet, 0, packet.size)
                    syncStream.flush()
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

            // DONE header: "DONE" + le32(mtime seconds)
            val mtime = (System.currentTimeMillis() / 1000L).toInt()
            val donePacket = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .put("DONE".toByteArray(StandardCharsets.US_ASCII))
                .putInt(mtime)
                .array()
            syncStream.write(donePacket, 0, donePacket.size)
            syncStream.flush()

            // Read 8-byte sync reply ("OKAY" or "FAIL" + le32 msgLen)
            val reply = ByteArray(8)
            val input = syncStream.openInputStream()
            var offset = 0
            while (offset < 8) {
                val r = input.read(reply, offset, 8 - offset)
                if (r <= 0) throw IOException("Watch closed sync stream unexpectedly.")
                offset += r
            }
            val status = String(reply, 0, 4, StandardCharsets.US_ASCII)
            if (status != "OKAY") {
                val msgLen = ByteBuffer.wrap(reply, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    .coerceIn(0, 1024)
                val errBytes = ByteArray(msgLen)
                if (msgLen > 0) input.read(errBytes)
                throw IOException("Watch refused APK upload: ${String(errBytes, StandardCharsets.UTF_8)}")
            }
        } finally {
            activeStream.compareAndSet(syncStream, null)
            runCatching { syncStream.close() }
        }

        onProgress(
            InstallProgress(
                phase = InstallProgress.Phase.INSTALLING,
                bytesSent = totalBytes,
                totalBytes = totalBytes,
            ),
        )

        val output = runShellCommand(
            conn,
            "pm install -r $remotePath; rm -f $remotePath",
            INSTALL_FINISH_TIMEOUT_MS,
        )
        return AdbParsers.parseInstallOutput(output)
    }

    private fun queryWatchInfo(
        conn: AdbConnection,
        host: String,
        port: Int,
    ): ConnectedWatchInfo {
        val out = runCatching {
            runShellCommand(
                conn,
                "getprop ro.product.model; echo '---'; " +
                    "getprop ro.product.manufacturer; echo '---'; " +
                    "getprop ro.build.version.release; echo '---'; " +
                    "getprop ro.build.version.sdk; echo '---'; " +
                    "getprop ro.product.cpu.abi; echo '---'; " +
                    "getprop ro.build.characteristics",
                SHELL_TIMEOUT_MS,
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

    private fun runShellCommand(conn: AdbConnection, command: String, timeoutMs: Long): String {
        val stream = openStreamWithTimeout(conn, "shell:$command", STREAM_OPEN_TIMEOUT_MS)
        activeStream.set(stream)
        return try {
            runWithTimeout(timeoutMs, "Watch command timed out") {
                readAllFromStream(stream)
            }
        } finally {
            activeStream.compareAndSet(stream, null)
            runCatching { stream.close() }
        }
    }

    private fun openStreamWithTimeout(
        conn: AdbConnection,
        destination: String,
        timeoutMs: Long,
    ): AdbStream {
        return runWithTimeout(timeoutMs, "Timed out opening ADB stream to watch") {
            conn.open(destination)
        }
    }

    private fun probeTcpReachable(host: String, port: Int, timeoutMs: Int) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
        }
    }

    private fun <T> runWithTimeout(timeoutMs: Long, timeoutMessage: String, block: () -> T): T {
        val future = ioExecutor.submit(Callable { block() })
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            future.cancel(true)
            throw SocketTimeoutException(timeoutMessage)
        } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        }
    }

    private fun readAllFromStream(stream: AdbStream): String {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        try {
            stream.openInputStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    if (read > 0) baos.write(buf, 0, read)
                }
            }
        } catch (e: IOException) {
            // libadb-android's AdbStream throws "Stream closed." if the peer/socket closes right
            // after sending the final WRTE payload. Preserve already-received output instead of
            // discarding a completed response like "Success\n".
            if (baos.size() == 0) throw e
        }
        return baos.toString(StandardCharsets.UTF_8.name()).trim()
    }

    /**
     * Reads `cmd package install` output and returns immediately once a terminal `Success` or
     * `Failure [...]` line is received, avoiding false failures if the watch closes the socket
     * right after committing the package.
     */
    private fun readInstallStreamOutput(stream: AdbStream): String {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        try {
            stream.openInputStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    if (read > 0) {
                        baos.write(buf, 0, read)
                        val current = baos.toString(StandardCharsets.UTF_8.name())
                        val normalized = current.replace("\r\n", "\n").replace("\r", "\n")
                        val hasTerminalLine = normalized.lines().any { line ->
                            val t = line.trim()
                            t.equals("Success", ignoreCase = true) ||
                                t.startsWith("Failure [", ignoreCase = true)
                        }
                        if (hasTerminalLine) break
                    }
                }
            }
        } catch (e: IOException) {
            if (baos.size() == 0) throw e
        }
        return baos.toString(StandardCharsets.UTF_8.name()).trim()
    }

    companion object {
        private const val CONNECT_PROBE_TIMEOUT_MS = 4_000
        private const val CONNECT_HANDSHAKE_TIMEOUT_MS = 10_000L
        private const val PAIR_TIMEOUT_MS = 12_000L
        private const val STREAM_OPEN_TIMEOUT_MS = 8_000L
        private const val SHELL_TIMEOUT_MS = 8_000L
        private const val INSTALL_FINISH_TIMEOUT_MS = 120_000L
    }
}

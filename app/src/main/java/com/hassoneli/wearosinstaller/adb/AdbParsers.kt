package com.hassoneli.wearosinstaller.adb

import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import io.github.muntashirakon.adb.AdbPairingRequiredException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

data class HostPort(
    val host: String,
    val port: Int,
) {
    override fun toString(): String = "$host:$port"
}

sealed interface InstallResult {
    data object Success : InstallResult
    data class Failure(
        val errorCode: String?,
        val rawOutput: String,
        val userMessage: String,
        val canFixByUninstalling: Boolean = false,
    ) : InstallResult
}

data class FriendlyAdbError(
    val title: String,
    val detail: String,
    val needsPairing: Boolean = false,
)

object AdbParsers {

    fun parseHostPort(raw: String, defaultPort: Int? = null): HostPort? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val host: String
        val port: Int

        if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx <= 1) return null
            host = trimmed.substring(1, closeIdx).trim()
            val rest = trimmed.substring(closeIdx + 1).trim()
            port = when {
                rest.isEmpty() -> defaultPort ?: return null
                rest.startsWith(":") -> rest.substring(1).toIntOrNull() ?: return null
                else -> return null
            }
        } else {
            val colonIdx = trimmed.lastIndexOf(':')
            if (colonIdx > 0 && trimmed.indexOf(':') == colonIdx) {
                host = trimmed.substring(0, colonIdx).trim()
                port = trimmed.substring(colonIdx + 1).trim().toIntOrNull() ?: return null
            } else if (colonIdx == -1) {
                host = trimmed
                port = defaultPort ?: return null
            } else {
                return null
            }
        }

        if (host.isBlank() || port !in 1..65535) return null
        return HostPort(host, port)
    }

    fun normalizePairingCode(raw: String): String =
        raw.filter { it.isDigit() }.take(6)

    fun parseInstallOutput(rawOutput: String): InstallResult {
        val trimmed = rawOutput.replace("\r\n", "\n").replace("\r", "\n").trim()
        val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.any { it.equals("Success", ignoreCase = true) || it.startsWith("Success ", ignoreCase = true) }) {
            return InstallResult.Success
        }

        val failureLine = lines.firstOrNull { it.startsWith("Failure", ignoreCase = true) } ?: trimmed
        val codeRegex = Regex("\\[([A-Z0-9_]+)(?::\\s*(.*))?]")
        val match = codeRegex.find(failureLine)
        val code = match?.groupValues?.getOrNull(1)

        return when (code) {
            "INSTALL_FAILED_UPDATE_INCOMPATIBLE",
            "INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES" -> InstallResult.Failure(
                errorCode = code,
                rawOutput = trimmed,
                userMessage = "An older copy signed with a different key is already on the watch. Uninstall it first and reinstall.",
                canFixByUninstalling = true,
            )

            "INSTALL_FAILED_VERSION_DOWNGRADE" -> InstallResult.Failure(
                errorCode = code,
                rawOutput = trimmed,
                userMessage = "A newer version of this app is already installed on the watch. Uninstall it first to downgrade.",
                canFixByUninstalling = true,
            )

            "INSTALL_FAILED_INSUFFICIENT_STORAGE" -> InstallResult.Failure(
                errorCode = code,
                rawOutput = trimmed,
                userMessage = "Not enough free storage on the watch to install this APK.",
            )

            "INSTALL_FAILED_NO_MATCHING_ABIS" -> InstallResult.Failure(
                errorCode = code,
                rawOutput = trimmed,
                userMessage = "This APK does not match your watch's CPU architecture. Try a universal APK or the ABI shown in watch info.",
            )

            "INSTALL_FAILED_OLDER_SDK",
            "INSTALL_FAILED_NEWER_SDK" -> InstallResult.Failure(
                errorCode = code,
                rawOutput = trimmed,
                userMessage = "This APK requires a different Wear OS / Android SDK version than your watch.",
            )

            "INSTALL_FAILED_INVALID_APK",
            "INSTALL_PARSE_FAILED_NOT_APK" -> InstallResult.Failure(
                errorCode = code,
                rawOutput = trimmed,
                userMessage = "The selected file is not a valid Android APK or is corrupted.",
            )

            else -> InstallResult.Failure(
                errorCode = code,
                rawOutput = trimmed,
                userMessage = if (failureLine.isNotBlank()) {
                    "Install failed: $failureLine"
                } else {
                    "Install failed without output from the watch."
                },
            )
        }
    }

    fun parseInstalledVersionCode(output: String, packageName: String): Long? {
        val escapedPkg = Regex.escape(packageName)
        // Matches `pm list packages --show-versioncode <pkg>`:
        //   package:com.netcompss.walight versionCode:108
        val listMatch = Regex("package:$escapedPkg\\s+versionCode:(\\d+)").find(output)
        if (listMatch != null) {
            return listMatch.groupValues[1].toLongOrNull()
        }
        // Fallback for `dumpsys package <pkg>` output: versionCode=108 minSdk=...
        return Regex("versionCode=(\\d+)").find(output)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    fun formatHumanError(error: Throwable, isPairing: Boolean = false): FriendlyAdbError {
        val cause = unwrapCause(error)
        return when (cause) {
            is AdbPairingRequiredException -> FriendlyAdbError(
                title = "Watch not paired yet",
                detail = "Tap \"Pair new device\" in Wireless debugging on your watch, then enter the 6-digit code above.",
                needsPairing = true,
            )

            is AdbAuthenticationFailedException -> FriendlyAdbError(
                title = "Watch rejected authorization",
                detail = "On your watch, tap \"Allow\" on the debugging prompt (or pair again via Wireless debugging).",
                needsPairing = true,
            )

            is ConnectException -> FriendlyAdbError(
                title = if (isPairing) "Pairing port closed" else "Cannot reach watch port",
                detail = if (isPairing) {
                    "The pairing screen on the watch may have closed or timed out. Re-open \"Pair new device\" on the watch — the new port will appear automatically."
                } else {
                    "Wireless debugging may have turned off or switched to a new random port. Toggle Wireless debugging off/on on the watch and tap the newly discovered watch."
                },
            )

            is NoRouteToHostException,
            is UnknownHostException -> FriendlyAdbError(
                title = "Watch unreachable on Wi-Fi",
                detail = "Make sure both your phone and watch are connected to the same Wi-Fi network (and disable VPNs or AP isolation).",
            )

            is SocketTimeoutException -> FriendlyAdbError(
                title = "Connection timed out",
                detail = "Keep your watch screen awake on the Wireless debugging screen and make sure both devices are on the same Wi-Fi.",
            )

            is SSLException -> FriendlyAdbError(
                title = if (isPairing) "Pairing code didn't match" else "TLS handshake failed",
                detail = if (isPairing) {
                    "Double-check the 6-digit pairing code and make sure the \"Pair new device\" screen is still open on the watch."
                } else {
                    "This watch hasn't trusted this phone's key yet (or pairing was revoked). Pair the watch once using \"Pair new device\"."
                },
                needsPairing = !isPairing,
            )

            else -> {
                val msg = cause.message?.takeIf { it.isNotBlank() } ?: cause.javaClass.simpleName
                val looksLikePairing = msg.contains("pairing", ignoreCase = true) ||
                    msg.contains("spake", ignoreCase = true) ||
                    msg.contains("tls", ignoreCase = true)
                FriendlyAdbError(
                    title = if (isPairing) "Pairing failed" else "Connection failed",
                    detail = msg,
                    needsPairing = !isPairing && looksLikePairing,
                )
            }
        }
    }

    private fun unwrapCause(error: Throwable): Throwable {
        var current: Throwable = error
        var depth = 0
        while (current.cause != null && current.cause !== current && depth < 6) {
            if (current is AdbPairingRequiredException ||
                current is AdbAuthenticationFailedException ||
                current is ConnectException ||
                current is SocketTimeoutException ||
                current is NoRouteToHostException ||
                current is UnknownHostException ||
                current is SSLException
            ) {
                return current
            }
            current = current.cause!!
            depth++
        }
        return current
    }
}

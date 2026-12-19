package com.hassoneli.wearosinstaller.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

class AdbParsersTest {

    @Test
    fun parseHostPort_handlesValidInputs() {
        assertEquals(HostPort("192.168.1.42", 37845), AdbParsers.parseHostPort("192.168.1.42:37845"))
        assertEquals(HostPort("192.168.1.42", 5555), AdbParsers.parseHostPort(" 192.168.1.42 ", defaultPort = 5555))
        assertEquals(HostPort("fe80::1", 41234), AdbParsers.parseHostPort("[fe80::1]:41234"))
    }

    @Test
    fun parseHostPort_rejectsInvalidInputs() {
        assertNull(AdbParsers.parseHostPort(""))
        assertNull(AdbParsers.parseHostPort("192.168.1.42"))
        assertNull(AdbParsers.parseHostPort("192.168.1.42:0"))
        assertNull(AdbParsers.parseHostPort("192.168.1.42:70000"))
        assertNull(AdbParsers.parseHostPort("192.168.1.42:abc"))
        assertNull(AdbParsers.parseHostPort(":5555"))
    }

    @Test
    fun normalizePairingCode_stripsFormattingAndLimitsToSixDigits() {
        assertEquals("123456", AdbParsers.normalizePairingCode("123-456"))
        assertEquals("654321", AdbParsers.normalizePairingCode(" 654 321 99 "))
        assertEquals("123", AdbParsers.normalizePairingCode("12a3"))
    }

    @Test
    fun parseInstallOutput_recognizesSuccessAndActionableFailures() {
        assertEquals(InstallResult.Success, AdbParsers.parseInstallOutput("Success\n"))
        assertEquals(InstallResult.Success, AdbParsers.parseInstallOutput("Performing Streamed Install\r\nSuccess\r\n"))

        val sigMismatch = AdbParsers.parseInstallOutput(
            "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package signatures do not match]",
        ) as InstallResult.Failure
        assertEquals("INSTALL_FAILED_UPDATE_INCOMPATIBLE", sigMismatch.errorCode)
        assertTrue(sigMismatch.canFixByUninstalling)

        val abiErr = AdbParsers.parseInstallOutput(
            "Failure [INSTALL_FAILED_NO_MATCHING_ABIS: Failed to extract native libraries]",
        ) as InstallResult.Failure
        assertEquals("INSTALL_FAILED_NO_MATCHING_ABIS", abiErr.errorCode)
        assertFalse(abiErr.canFixByUninstalling)
        assertTrue(abiErr.userMessage.contains("CPU architecture"))
    }

    @Test
    fun parseInstalledVersionCode_handlesPmListAndDumpsysFormats() {
        assertEquals(
            108L,
            AdbParsers.parseInstalledVersionCode(
                "package:com.netcompss.walight versionCode:108\n",
                "com.netcompss.walight",
            ),
        )
        assertEquals(
            108L,
            AdbParsers.parseInstalledVersionCode(
                "    versionCode=108 minSdk=30 targetSdk=36\n",
                "com.netcompss.walight",
            ),
        )
        assertNull(AdbParsers.parseInstalledVersionCode("package:other.app versionCode:5", "com.netcompss.walight"))
    }

    @Test
    fun formatHumanError_givesActionablePairingAndConnectHints() {
        val sslPair = AdbParsers.formatHumanError(SSLException("bad record mac"), isPairing = true)
        assertTrue(sslPair.title.contains("Pairing code", ignoreCase = true))
        assertFalse(sslPair.needsPairing)

        val sslConnect = AdbParsers.formatHumanError(SSLException("certificate unknown"), isPairing = false)
        assertTrue(sslConnect.needsPairing)

        val connectErr = AdbParsers.formatHumanError(ConnectException("Connection refused"), isPairing = false)
        assertTrue(connectErr.detail.contains("random port", ignoreCase = true))

        val timeoutErr = AdbParsers.formatHumanError(SocketTimeoutException("timed out"), isPairing = false)
        assertTrue(timeoutErr.title.contains("timed out", ignoreCase = true))
    }
}

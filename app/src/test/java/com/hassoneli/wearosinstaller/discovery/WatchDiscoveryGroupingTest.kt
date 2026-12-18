package com.hassoneli.wearosinstaller.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchDiscoveryGroupingTest {

    @Test
    fun groupByHost_mergesPairingAndConnectPortsAndPrefersTls() {
        val services = listOf(
            DiscoveredService(
                serviceName = "adb-R5CW123456-abc",
                kind = AdbServiceKind.TCP_LEGACY,
                host = "192.168.1.50",
                port = 5555,
                discoveredAtMs = 100L,
            ),
            DiscoveredService(
                serviceName = "adb-R5CW123456-def",
                kind = AdbServiceKind.TLS_CONNECT,
                host = "192.168.1.50",
                port = 39821,
                discoveredAtMs = 200L,
            ),
            DiscoveredService(
                serviceName = "adb-R5CW123456-pair",
                kind = AdbServiceKind.PAIRING,
                host = "192.168.1.50",
                port = 44102,
                discoveredAtMs = 250L,
            ),
            DiscoveredService(
                serviceName = "adb-OTHERWATCH-xyz",
                kind = AdbServiceKind.TLS_CONNECT,
                host = "192.168.1.60",
                port = 37111,
                discoveredAtMs = 300L,
            ),
        )

        val grouped = WatchDiscoveryGrouping.groupByHost(services)
        assertEquals(2, grouped.size)

        // Watch actively advertising pairing port comes first
        val first = grouped[0]
        assertEquals("192.168.1.50", first.host)
        assertEquals(39821, first.connectPort)
        assertTrue(first.connectIsTls)
        assertEquals(44102, first.pairingPort)
        assertEquals("R5CW123456", first.serviceLabel)

        val second = grouped[1]
        assertEquals("192.168.1.60", second.host)
        assertEquals(37111, second.connectPort)
        assertEquals(null, second.pairingPort)
    }
}

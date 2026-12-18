package com.hassoneli.wearosinstaller.discovery

enum class AdbServiceKind(val serviceType: String) {
    TLS_CONNECT("_adb-tls-connect._tcp."),
    PAIRING("_adb-tls-pairing._tcp."),
    TCP_LEGACY("_adb._tcp."),
}

data class DiscoveredService(
    val serviceName: String,
    val kind: AdbServiceKind,
    val host: String,
    val port: Int,
    val discoveredAtMs: Long = System.currentTimeMillis(),
)

/**
 * Watch-centric view grouping all live mDNS ADB endpoints announced by the same host IP.
 */
data class DiscoveredWatch(
    val host: String,
    val connectPort: Int?,
    val connectIsTls: Boolean,
    val pairingPort: Int?,
    val serviceLabel: String,
)

object WatchDiscoveryGrouping {

    fun groupByHost(services: Collection<DiscoveredService>): List<DiscoveredWatch> {
        return services
            .groupBy { it.host }
            .entries
            .map { (host, hostServices) ->
                val tlsConnect = hostServices
                    .filter { it.kind == AdbServiceKind.TLS_CONNECT }
                    .maxByOrNull { it.discoveredAtMs }
                val tcpConnect = hostServices
                    .filter { it.kind == AdbServiceKind.TCP_LEGACY }
                    .maxByOrNull { it.discoveredAtMs }
                val pairing = hostServices
                    .filter { it.kind == AdbServiceKind.PAIRING }
                    .maxByOrNull { it.discoveredAtMs }

                val activeConnect = tlsConnect ?: tcpConnect
                val label = (tlsConnect ?: pairing ?: tcpConnect)?.serviceName.orEmpty()

                DiscoveredWatch(
                    host = host,
                    connectPort = activeConnect?.port,
                    connectIsTls = tlsConnect != null,
                    pairingPort = pairing?.port,
                    serviceLabel = cleanServiceLabel(label),
                )
            }
            .sortedWith(
                compareByDescending<DiscoveredWatch> { it.pairingPort != null }
                    .thenByDescending { it.connectPort != null }
                    .thenBy { it.host },
            )
    }

    fun cleanServiceLabel(rawServiceName: String): String {
        // Android wireless debugging names look like "adb-R5CW123456-abc123" or "studio-..."
        val trimmed = rawServiceName.trim()
        if (trimmed.isEmpty()) return "Wear OS Watch"
        return trimmed
            .removePrefix("adb-")
            .substringBefore('-')
            .takeIf { it.isNotBlank() }
            ?: trimmed
    }
}

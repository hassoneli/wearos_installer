package com.hassoneli.wearosinstaller.data

import android.content.Context

class WatchPreferences(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadRememberedWatches(): List<RememberedWatch> =
        StoreJsonCodec.decodeWatchList(prefs.getString(KEY_WATCHES, null))
            .sortedByDescending { it.lastSeenAtMs }

    fun markPaired(host: String) {
        val existing = loadRememberedWatches().toMutableList()
        val idx = existing.indexOfFirst { it.host == host }
        val now = System.currentTimeMillis()
        if (idx >= 0) {
            existing[idx] = existing[idx].copy(paired = true, lastSeenAtMs = now)
        } else {
            existing.add(
                0,
                RememberedWatch(
                    host = host,
                    displayName = host,
                    abi = "",
                    androidVersion = "",
                    paired = true,
                    lastPort = null,
                    lastSeenAtMs = now,
                ),
            )
        }
        saveWatches(existing)
    }

    fun rememberConnected(
        host: String,
        port: Int,
        displayName: String,
        abi: String,
        androidVersion: String,
    ) {
        val existing = loadRememberedWatches().toMutableList()
        val idx = existing.indexOfFirst { it.host == host }
        val now = System.currentTimeMillis()
        val updated = RememberedWatch(
            host = host,
            displayName = displayName.ifBlank { host },
            abi = abi,
            androidVersion = androidVersion,
            paired = true,
            lastPort = port,
            lastSeenAtMs = now,
        )
        if (idx >= 0) {
            existing[idx] = updated
        } else {
            existing.add(0, updated)
        }
        saveWatches(existing.take(6))
        saveLastManualConnect("$host:$port")
    }

    fun getLastManualConnect(): String = prefs.getString(KEY_LAST_MANUAL_CONNECT, "") ?: ""

    fun saveLastManualConnect(value: String) {
        prefs.edit().putString(KEY_LAST_MANUAL_CONNECT, value.trim()).apply()
    }

    private fun saveWatches(watches: List<RememberedWatch>) {
        prefs.edit().putString(KEY_WATCHES, StoreJsonCodec.encodeWatchList(watches)).apply()
    }

    companion object {
        private const val PREFS_NAME = "wearos_installer_watches"
        private const val KEY_WATCHES = "remembered_watches"
        private const val KEY_LAST_MANUAL_CONNECT = "last_manual_connect"
    }
}

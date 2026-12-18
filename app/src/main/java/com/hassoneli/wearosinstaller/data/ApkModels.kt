package com.hassoneli.wearosinstaller.data

import org.json.JSONArray
import org.json.JSONObject

data class ApkEntry(
    val id: String,
    val fileName: String,
    val sourceUri: String,
    val localCachePath: String?,
    val appLabel: String?,
    val packageName: String?,
    val versionName: String?,
    val versionCode: Long?,
    val sizeBytes: Long,
    val sourceUrl: String?,
    val addedAtMs: Long,
) {
    val title: String
        get() = appLabel?.takeIf { it.isNotBlank() } ?: fileName

    val versionSubtitle: String?
        get() = when {
            !versionName.isNullOrBlank() && versionCode != null -> "v$versionName ($versionCode)"
            !versionName.isNullOrBlank() -> "v$versionName"
            versionCode != null -> "code $versionCode"
            else -> null
        }
}

data class RememberedWatch(
    val host: String,
    val displayName: String,
    val abi: String,
    val androidVersion: String,
    val paired: Boolean,
    val lastPort: Int?,
    val lastSeenAtMs: Long,
)

object StoreJsonCodec {

    fun encodeApkList(entries: List<ApkEntry>): String {
        val arr = JSONArray()
        for (entry in entries) {
            arr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("fileName", entry.fileName)
                    put("sourceUri", entry.sourceUri)
                    put("localCachePath", entry.localCachePath ?: JSONObject.NULL)
                    put("appLabel", entry.appLabel ?: JSONObject.NULL)
                    put("packageName", entry.packageName ?: JSONObject.NULL)
                    put("versionName", entry.versionName ?: JSONObject.NULL)
                    put("versionCode", entry.versionCode ?: JSONObject.NULL)
                    put("sizeBytes", entry.sizeBytes)
                    put("sourceUrl", entry.sourceUrl ?: JSONObject.NULL)
                    put("addedAtMs", entry.addedAtMs)
                },
            )
        }
        return arr.toString()
    }

    fun decodeApkList(raw: String?): List<ApkEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        ApkEntry(
                            id = obj.optString("id"),
                            fileName = obj.optString("fileName"),
                            sourceUri = obj.optString("sourceUri"),
                            localCachePath = obj.optNullableString("localCachePath"),
                            appLabel = obj.optNullableString("appLabel"),
                            packageName = obj.optNullableString("packageName"),
                            versionName = obj.optNullableString("versionName"),
                            versionCode = if (obj.isNull("versionCode")) null else obj.optLong("versionCode"),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            sourceUrl = obj.optNullableString("sourceUrl"),
                            addedAtMs = obj.optLong("addedAtMs", 0L),
                        ),
                    )
                }
            }.filter { it.id.isNotBlank() && it.sourceUri.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun encodeWatchList(watches: List<RememberedWatch>): String {
        val arr = JSONArray()
        for (watch in watches) {
            arr.put(
                JSONObject().apply {
                    put("host", watch.host)
                    put("displayName", watch.displayName)
                    put("abi", watch.abi)
                    put("androidVersion", watch.androidVersion)
                    put("paired", watch.paired)
                    put("lastPort", watch.lastPort ?: JSONObject.NULL)
                    put("lastSeenAtMs", watch.lastSeenAtMs)
                },
            )
        }
        return arr.toString()
    }

    fun decodeWatchList(raw: String?): List<RememberedWatch> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        RememberedWatch(
                            host = obj.optString("host"),
                            displayName = obj.optString("displayName"),
                            abi = obj.optString("abi"),
                            androidVersion = obj.optString("androidVersion"),
                            paired = obj.optBoolean("paired", false),
                            lastPort = if (obj.isNull("lastPort")) null else obj.optInt("lastPort"),
                            lastSeenAtMs = obj.optLong("lastSeenAtMs", 0L),
                        ),
                    )
                }
            }.filter { it.host.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun formatByteSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            bytes >= kb -> String.format("%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
}

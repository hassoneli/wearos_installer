package com.hassoneli.wearosinstaller.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class DownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
) {
    val fraction: Float?
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
}

/**
 * Persists selected APKs and recent history so the user never has to re-browse for their APK
 * across retries, reconnections, or app restarts.
 */
class ApkRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val cacheDir = File(appContext.filesDir, "apks").apply { mkdirs() }

    fun loadRecentApks(): List<ApkEntry> {
        val decoded = StoreJsonCodec.decodeApkList(prefs.getString(KEY_RECENT_APKS, null))
        return decoded.filter { isEntryReadable(it) }
    }

    fun loadSelectedApk(): ApkEntry? {
        val recent = loadRecentApks()
        val selectedId = prefs.getString(KEY_SELECTED_ID, null)
        return recent.firstOrNull { it.id == selectedId } ?: recent.firstOrNull()
    }

    fun selectApk(entry: ApkEntry): List<ApkEntry> {
        val existing = loadRecentApks().filterNot { it.id == entry.id }
        val updated = (listOf(entry) + existing).take(MAX_RECENT)
        saveRecent(updated, entry.id)
        return updated
    }

    fun removeApk(entryId: String): Pair<List<ApkEntry>, ApkEntry?> {
        val current = loadRecentApks()
        val removed = current.firstOrNull { it.id == entryId }
        removed?.localCachePath?.let { path ->
            runCatching { File(path).delete() }
        }
        val remaining = current.filterNot { it.id == entryId }
        val currentSelected = prefs.getString(KEY_SELECTED_ID, null)
        val nextSelected = if (currentSelected == entryId) remaining.firstOrNull() else {
            remaining.firstOrNull { it.id == currentSelected } ?: remaining.firstOrNull()
        }
        saveRecent(remaining, nextSelected?.id)
        return remaining to nextSelected
    }

    fun getLastDownloadUrl(): String = prefs.getString(KEY_LAST_URL, "") ?: ""

    fun saveLastDownloadUrl(url: String) {
        prefs.edit().putString(KEY_LAST_URL, url.trim()).apply()
    }

    suspend fun importFromUri(uri: Uri): Result<ApkEntry> = withContext(Dispatchers.IO) {
        runCatching {
            val contentResolver = appContext.contentResolver
            val persistable = runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
                true
            }.getOrDefault(false)

            val (queriedName, queriedSize) = queryUriNameAndSize(uri)
            val fileName = queriedName
                ?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "selected.apk"

            val stableId = sha256Short("uri:$uri")
            val cachedFile = File(cacheDir, "$stableId.apk")

            // Copy to app-private cache to inspect APK manifest reliably AND keep a guaranteed
            // readable fallback if the document provider revokes temporary URI permissions.
            val copiedBytes = contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(cachedFile).use { output ->
                    copyWithCancel(input, output)
                }
            } ?: throw IOException("Could not open the selected file.")

            val meta = inspectApkFile(cachedFile)
            val finalSize = if (copiedBytes > 0L) copiedBytes else queriedSize

            // If URI permission is persistable, we can still keep the cached copy so installs
            // remain instant and immune to external file-picker permission quirks.
            val entry = ApkEntry(
                id = stableId,
                fileName = fileName,
                sourceUri = if (persistable) uri.toString() else Uri.fromFile(cachedFile).toString(),
                localCachePath = cachedFile.absolutePath,
                appLabel = meta?.appLabel,
                packageName = meta?.packageName,
                versionName = meta?.versionName,
                versionCode = meta?.versionCode,
                sizeBytes = finalSize,
                sourceUrl = null,
                addedAtMs = System.currentTimeMillis(),
            )
            selectApk(entry)
            entry
        }
    }

    suspend fun downloadFromUrl(
        rawUrl: String,
        onProgress: (DownloadProgress) -> Unit,
    ): Result<ApkEntry> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmedUrl = rawUrl.trim()
            require(trimmedUrl.startsWith("https://", ignoreCase = true) ||
                trimmedUrl.startsWith("http://", ignoreCase = true)) {
                "URL must start with https:// or http://"
            }
            saveLastDownloadUrl(trimmedUrl)

            val connection = openFollowingRedirects(trimmedUrl)
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    throw IOException("Download failed with HTTP $code.")
                }

                val totalBytes = connection.contentLengthLong
                val fileName = extractFileName(trimmedUrl, connection.getHeaderField("Content-Disposition"))
                val stableId = sha256Short("url:$trimmedUrl")
                val targetFile = File(cacheDir, "$stableId.apk")
                val tempFile = File(cacheDir, "$stableId.apk.part")

                var downloaded = 0L
                connection.inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buf = ByteArray(32 * 1024)
                        var lastEmit = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 120L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                onProgress(DownloadProgress(downloaded, totalBytes))
                                lastEmit = now
                            }
                        }
                    }
                }

                if (downloaded <= 0L) {
                    tempFile.delete()
                    throw IOException("Downloaded file is empty.")
                }
                if (targetFile.exists()) targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }

                val meta = inspectApkFile(targetFile)
                    ?: throw IOException("Downloaded file is not a valid Android APK.")

                val entry = ApkEntry(
                    id = stableId,
                    fileName = fileName,
                    sourceUri = Uri.fromFile(targetFile).toString(),
                    localCachePath = targetFile.absolutePath,
                    appLabel = meta.appLabel,
                    packageName = meta.packageName,
                    versionName = meta.versionName,
                    versionCode = meta.versionCode,
                    sizeBytes = targetFile.length(),
                    sourceUrl = trimmedUrl,
                    addedAtMs = System.currentTimeMillis(),
                )
                selectApk(entry)
                entry
            } finally {
                connection.disconnect()
            }
        }
    }

    /**
     * Opens the APK stream and exact byte size for installation.
     * Prefers the verified app-private cached copy when present so [File.length] is guaranteed to
     * match the exact number of bytes streamed to `cmd package install -S <size>`.
     */
    fun openApkForInstall(entry: ApkEntry): Pair<() -> InputStream, Long> {
        val cached = entry.localCachePath?.let { File(it) }
        if (cached != null && cached.exists() && cached.length() > 0L) {
            return Pair({ FileInputStream(cached) }, cached.length())
        }

        val uri = Uri.parse(entry.sourceUri)
        if (uri.scheme == "content") {
            val liveSize = queryUriNameAndSize(uri).second
            val canOpenLive = runCatching {
                appContext.contentResolver.openInputStream(uri)?.close()
                true
            }.getOrDefault(false)

            if (canOpenLive && liveSize > 0L) {
                return Pair(
                    {
                        appContext.contentResolver.openInputStream(uri)
                            ?: throw IOException("Unable to read selected APK.")
                    },
                    liveSize,
                )
            }
        }

        throw IOException("The selected APK is no longer accessible. Please select it again.")
    }

    private fun isEntryReadable(entry: ApkEntry): Boolean {
        val cached = entry.localCachePath?.let { File(it) }
        if (cached != null && cached.exists() && cached.length() > 0L) return true
        val uri = Uri.parse(entry.sourceUri)
        if (uri.scheme == "content") {
            return runCatching {
                appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
            }.getOrDefault(false)
        }
        return false
    }

    private fun saveRecent(entries: List<ApkEntry>, selectedId: String?) {
        prefs.edit()
            .putString(KEY_RECENT_APKS, StoreJsonCodec.encodeApkList(entries))
            .putString(KEY_SELECTED_ID, selectedId)
            .apply()
    }

    private fun queryUriNameAndSize(uri: Uri): Pair<String?, Long> {
        var name: String? = null
        var size = -1L
        runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) name = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return name to size
    }

    private data class ApkMeta(
        val appLabel: String?,
        val packageName: String,
        val versionName: String?,
        val versionCode: Long,
    )

    @Suppress("DEPRECATION")
    private fun inspectApkFile(file: File): ApkMeta? {
        return runCatching {
            val pm = appContext.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    file.absolutePath,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                pm.getPackageArchiveInfo(file.absolutePath, 0)
            } ?: return null

            val appInfo = info.applicationInfo?.apply {
                sourceDir = file.absolutePath
                publicSourceDir = file.absolutePath
            }
            val label = appInfo?.loadLabel(pm)?.toString()
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                info.versionCode.toLong()
            }
            ApkMeta(
                appLabel = label,
                packageName = info.packageName,
                versionName = info.versionName,
                versionCode = vCode,
            )
        }.getOrNull()
    }

    private fun openFollowingRedirects(startUrl: String): HttpURLConnection {
        var currentUrl = startUrl
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "WearOSInstaller/1.0")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect without Location header (HTTP $code).")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects while downloading APK.")
    }

    private fun extractFileName(url: String, contentDisposition: String?): String {
        if (!contentDisposition.isNullOrBlank()) {
            val match = Regex("filename=\"?([^\";]+)\"?").find(contentDisposition)
            val cdName = match?.groupValues?.getOrNull(1)?.trim()
            if (!cdName.isNullOrBlank()) return cdName
        }
        val pathSegment = Uri.parse(url).lastPathSegment?.substringAfterLast('/')
        return pathSegment?.takeIf { it.isNotBlank() } ?: "downloaded.apk"
    }

    private suspend fun copyWithCancel(input: InputStream, output: FileOutputStream): Long {
        val buf = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buf)
            if (read <= 0) break
            output.write(buf, 0, read)
            total += read
        }
        return total
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val PREFS_NAME = "wearos_installer_apks"
        private const val KEY_RECENT_APKS = "recent_apks"
        private const val KEY_SELECTED_ID = "selected_apk_id"
        private const val KEY_LAST_URL = "last_download_url"
        private const val MAX_RECENT = 10
    }
}

package com.hassoneli.wearosinstaller.data

import org.junit.Assert.assertEquals
import org.junit.Test

class StoreJsonCodecTest {

    @Test
    fun apkListRoundTripPreservesAllFields() {
        val entries = listOf(
            ApkEntry(
                id = "abc123",
                fileName = "walight-1.0.5-universal.apk",
                sourceUri = "content://downloads/1",
                localCachePath = "/data/user/0/app/files/apks/abc123.apk",
                appLabel = "WaLight",
                packageName = "com.netcompss.walight",
                versionName = "1.0.5",
                versionCode = 105L,
                sizeBytes = 62_810_241L,
                sourceUrl = "https://github.com/hassoneli/walight/releases/download/v1.0.5/walight-1.0.5-universal.apk",
                addedAtMs = 1_700_000_000_000L,
            ),
        )

        val encoded = StoreJsonCodec.encodeApkList(entries)
        val decoded = StoreJsonCodec.decodeApkList(encoded)
        assertEquals(entries, decoded)
    }

    @Test
    fun watchListRoundTripPreservesAllFields() {
        val watches = listOf(
            RememberedWatch(
                host = "192.168.1.42",
                displayName = "Samsung SM-L310",
                abi = "arm64-v8a",
                androidVersion = "14",
                paired = true,
                lastPort = 41923,
                lastSeenAtMs = 1_700_000_000_000L,
            ),
        )

        val encoded = StoreJsonCodec.encodeWatchList(watches)
        val decoded = StoreJsonCodec.decodeWatchList(encoded)
        assertEquals(watches, decoded)
    }

    @Test
    fun formatByteSize_formatsReadableUnits() {
        assertEquals("0 B", StoreJsonCodec.formatByteSize(0L))
        assertEquals("512 B", StoreJsonCodec.formatByteSize(512L))
        assertEquals("2 KB", StoreJsonCodec.formatByteSize(2048L))
        assertEquals("60.0 MB", StoreJsonCodec.formatByteSize(60L * 1024L * 1024L))
    }
}

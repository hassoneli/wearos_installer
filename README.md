# WearOS Installer

A fast, reliable, ad-free Android companion app for sideloading APKs onto **modern Wear OS 4 / 5+ watches** over Wi-Fi — built specifically to fix the two biggest headaches of legacy Wear OS installer apps:

1. **Sticky APK Selection** — Pick an APK once (or paste a direct `.apk` URL, or share an `.apk` from Chrome/Files) and it stays selected across retries, reconnections, and app restarts, with a 1-tap **Recent APKs** switcher.
2. **Modern Wear OS Random-Port Auto-Discovery & TLS Pairing** — Uses live Wi-Fi mDNS discovery (`_adb-tls-pairing._tcp.`, `_adb-tls-connect._tcp.`, and legacy `_adb._tcp.`) with Android 14+ `ServiceInfoCallback` + Wi-Fi multicast lock and a persistent 25-year RSA/X.509 ADB keypair:
   - Open **Pair new device** on your watch → the random pairing port is detected automatically; you only type the **6-digit code**.
   - After pairing, your watch's new random **connect port** is discovered automatically and auto-connected — no re-typing ports every time Wireless debugging toggles!
   - Streams APKs directly into `PackageInstaller` (`exec:cmd package install -r -S <size>`) with live MB/s progress and zero `/data/local/tmp` storage waste.
   - Includes **1-tap Uninstall & Reinstall** on signature mismatch, **Launch on Watch** right after install, and manual `IP:Port` fallback if your router blocks mDNS.

## Download

Get the latest signed Android phone APK from **[Releases](https://github.com/hassoneli/wearos_installer/releases/latest)**:

- **`wearos-installer-1.0.1.apk`** — install on your **Android phone** (Android 8.0+), then use it to push watch APKs to your Wear OS watch.

## How to Use

1. Install **WearOS Installer** on your Android phone and open it.
2. Connect both your **phone and watch to the same Wi-Fi network**.
3. Tap **Pick APK** (or **From URL** to download directly from a GitHub Release link). Your APK stays saved automatically.
4. On your watch:
   - **Settings → About watch → Software info** *(Pixel Watch: System → About → Versions)* → tap **Build number / Software version** 7 times.
   - Go back to **Settings → Developer options** → turn on **ADB debugging** and **Wireless debugging**.
5. **First time only (Pair):** On your watch, tap **Wireless debugging → Pair new device**. WearOS Installer automatically detects the watch's random pairing port — just type the **6-digit code** and tap **Pair**. It will automatically find the watch's live connect port and connect.
6. Tap **Install on Watch**.

## Building from Source

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug

# Build signed release APK
WEAROS_INSTALLER_KEYSTORE_PATH=/path/to/keystore.jks \
WEAROS_INSTALLER_KEYSTORE_PASSWORD=... \
WEAROS_INSTALLER_KEY_ALIAS=... \
WEAROS_INSTALLER_KEY_PASSWORD=... \
./gradlew assembleRelease
```

## License

Apache 2.0 (see dependencies for their respective licenses, including `libadb-android` dual-licensed under Apache-2.0 / GPL-3.0-or-later).

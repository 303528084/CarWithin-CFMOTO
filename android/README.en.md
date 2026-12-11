# CarWithin for Android

**English** · [简体中文](README.md) · [Project home](../README.md)

CarWithin receives the system CarLife interface on the same Android phone and provides local preview, touch input, and projection to compatible dashboards.

> This page covers the Android project only. Current project status, supported dashboards, and verification boundaries live in the [project home](../README.md) (Chinese).

## Download and install

The current public version is **1.1.3 (versionCode 6)**:

- [Download the APK](https://github.com/303528084/CarWithin-CFMOTO62/releases/download/android-v1.1.3/CarWithin-android-1.1.3.apk) · [Release notes](https://github.com/303528084/CarWithin-CFMOTO62/releases/tag/android-v1.1.3)

The minimum installation target is Android 8.0 (API 26). Builds are debug-signed; confirm Android's unknown-source prompt.

> **Upgrading from 1.1.0 / 1.1.1 requires a clean uninstall first.** Those builds use a different
> signing certificate, so an in-place upgrade fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.
> Uninstalling clears local settings (vehicle list, dashboard IP, audio switches).
> Upgrading from 1.1.2 to 1.1.3 can be done in place.

In-app updates: Settings → About → Check for updates. The manifest (`update.json`) is published in the same release as the APK.

## Quick start

1. Enable Wi-Fi on the phone and put the dashboard into its projection or connected navigation mode.
2. Pick **Current output** first (CFMOTO 6.2-inch by default). For the CFMOTO 6.2 the connect mode defaults to dashboard hotspot: Settings → **Vehicle → Scan vehicle QR (experimental)** fills the SSID, password and IP and joins the hotspot; otherwise use manual entry.
3. Return home and tap **Start local CarLife**. Return to CarWithin to view the screen or open the fullscreen preview.
4. If the dashboard stays blank, try the moving test pattern on the Projection page first.

Settings → Connection & display → Frame rate offers 20, 25, or 30 FPS. Actual output stays around 20 fps; negotiating 30 only raises the cap.

## Features (items marked experimental are not vehicle-verified)

| Feature | Where | Status |
| --- | --- | --- |
| CFMOTO 6.2-inch display + touch passthrough | Home / Projection | Verified on vehicle |
| Audio back to the phone | Settings → Audio | Experimental |
| QR code pairing + hotspot auto-join | Settings → Vehicle | Experimental |
| Multiple vehicles (add/switch/rename/delete) | Settings → Vehicle | Experimental |
| Diagnostic report (nine sections, copyable) | Diagnostics | Experimental |
| In-app update | About → Check for updates | Experimental |

## Build from source

Requires JDK 21, Gradle 9.4.1, and Android SDK (compileSdk 37, install `android-37.0`).

1. On a fresh clone, create `android/local.properties` (it is gitignored):

   ```
   sdk.dir=D:/tools/android-sdk
   ```

2. From `android/` (the **Gradle root, not the repo root**):

   ```sh
   JAVA_HOME=/path/to/jdk-21 ./gradlew :app:testDebugUnitTest :app:assembleDebug
   ```

   The debug APK lands in `app/build/outputs/apk/debug/app-debug.apk`.

3. For a distributable build:

   ```sh
   ./gradlew :app:assembleRelease -x lintVitalRelease
   # app-release-unsigned.apk must be signed with apksigner before publishing
   ```

`versionCode` / `versionName` live in `app/build.gradle.kts`; published build numbers are recorded in `version-history.json`, and `checkVersionBump` (wired into `preBuild`) fails the build if a build number is reused or not incremented.

Distributed under the repository's [AGPL-3.0](../LICENSE). Android third-party notices: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md); license texts bundled into the APK live in `app/src/main/assets/licenses/`.
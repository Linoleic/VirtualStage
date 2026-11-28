# Building & Releasing VirtualStage

[English](BUILDING.md) | [简体中文](BUILDING_CN.md) | [← Back to README](README.md)

---

## Requirements

- **JDK**: 21 (Gradle / AGP runtime; compiles targeting Java 17)
- **Android SDK**: Platform 37 (`compileSdk = 37`, `targetSdk = 36`, `minSdk = 30`)

---

## Build & Test Commands

```bash
# Unit tests (JVM only) and Lint
./gradlew :app:testDebugUnitTest :app:lintDebug

# Debug / Release APK
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease

# Release vital Lint check
./gradlew :app:lintVitalRelease
```

Append `--offline` when dependencies are already cached:

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease --offline
```

- **Windows note**: Pass `-Djava.net.preferIPv4Stack=true` if Gradle Daemon IPv6 file-lock communication fails on Windows.
- **Release output & R8**: Output APK is written to `app/build/outputs/apk/release/app-release.apk`. Release builds enable `isMinifyEnabled = true` with keep rules in [`app/proguard-rules.pro`](app/proguard-rules.pro).

---

## Signing

1. Copy [`keystore.properties.example`](keystore.properties.example) to `keystore.properties` (gitignored) and fill in `storePassword`, `keyPassword`, `keyAlias`, and `storeFile`.
2. When `keystore.properties` or the keystore file is missing, `assembleRelease` emits a warning and falls back to debug signing so contributors can build locally without secrets.

> Self-built APKs signed with a different certificate cannot be installed directly over an official release; uninstall the existing package first.

---

## `tools/probe`

[`tools/probe`](tools/probe) is a standalone diagnostic test app (`com.virtualstage.probe` / `ProbeActivity`) used on-device to verify multi-touch coordinates, Back callback dispatch, and dynamic orientation toggles inside VirtualDisplays. It is not part of the LSPosed module.

---

## Versioning & Release Workflow

[`app/build.gradle.kts`](app/build.gradle.kts) derives version metadata from Git state:

- **`versionName`**: Latest reachable Git tag (`git describe --tags --abbrev=0`, falling back to `0.1.0-beta`), appending `-local` when the working tree has uncommitted changes.
- **`versionCode`**: `100` plus the highest commit count among `origin/master`, `origin/main`, and `HEAD`.
- **`HOOK_BUILD_ID` & `HOOK_CONTENT_HASH`**: Embedded into `BuildConfig` using the Git short SHA (`-dirty` when modified) and a SHA-256 digest of `hook/` + `StageModels.kt` so the console can detect when `system_server` needs a reboot to sync.

Override version fields for custom builds:

```bash
./gradlew :app:assembleRelease -PvirtualStageVersionName=0.1.0-beta -PvirtualStageVersionCode=111
```

### Release Checklist

1. Prepend a `## vX.Y.Z - YYYY-MM-DD` section to [`CHANGELOG.md`](CHANGELOG.md) with `**中文**` and `**English**` notes.
2. Update [`xposed_update.json`](xposed_update.json) (`version`, `versionCode`, and `zipUrl`) to match [`app/build.gradle.kts`](app/build.gradle.kts) and the upcoming tag.
3. Commit all changes so the working tree is clean, then run:
   ```bash
   ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
   ```
4. Tag and push (`<versionCode>-<versionName>`), then upload the release-signed `VirtualStage-<versionCode>-<versionName>.apk` to GitHub Releases.

### CI & Automated Release

- **[`.github/workflows/build.yml`](.github/workflows/build.yml)**: Runs on pushes to `main` and pull requests to execute `test_release_notes.py`, `:app:testDebugUnitTest`, `:app:lintDebug`, and `:app:assembleRelease`.
- **[`.github/workflows/release.yml`](.github/workflows/release.yml)**: Triggered by pushing a `<versionCode>-<versionName>` tag. Verifies signing, `xposed_update.json`, R8 size budget, and `CHANGELOG.md` notes, then publishes the GitHub Release.
- **Repository Secrets**:
  - `RELEASE_KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`: Required for CI-signed releases.
  - `LSPOSED_REPO_TOKEN` *(optional)*: Token with write access to `Xposed-Modules-Repo/io.github.linoleic.virtualstage`. When set, stable releases (non-pre-release) are automatically mirrored to the Xposed module repository; pre-releases remain on GitHub Releases only.

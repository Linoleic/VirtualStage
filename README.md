# VirtualStage

[English](README.md) | [简体中文](README_CN.md)<br>
[Architecture](ARCHITECTURE.md) · [Building](BUILDING.md) · [Changelog](CHANGELOG.md)

> Download installation packages from [GitHub Releases](https://github.com/Linoleic/VirtualStage/releases) (update checks are backed by [`xposed_update.json`](xposed_update.json)).

[![Release](https://img.shields.io/github/v/release/Linoleic/VirtualStage?label=release)](https://github.com/Linoleic/VirtualStage/releases)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-11%2B%20%28verified%20on%2016%20%2F%2017%29-green.svg)](https://developer.android.com)
[![LibXposed API](https://img.shields.io/badge/LibXposed-min%20101%20%C2%B7%20target%20102-orange.svg)](https://github.com/libxposed)

**VirtualStage** (`io.github.linoleic.virtualstage`) is an Android background virtual-display tool supporting both **Root + LSPosed full mode** and **rootless Shizuku lite mode**. It moves running tasks onto isolated virtual displays with 60fps live preview, multi-touch/Back injection, AppOps audio muting, and an allowlisted **Virtual ADB Bridge** for background automation (e.g., MAA). In full mode, it injects into **System Framework (`system`)** for true lock-screen keep-alive, physical panel blackout, relaunch guards, and silent background return.

> **Modes**: **Auto** (default) prefers Root + LSPosed when available and falls back to **rootless Shizuku lite mode** (`uid 2000`). No target app hooks are required.

---

## Features

- **Dual Backend Modes (Full / Rootless Lite)**:
  - **Shizuku Lite Mode (Rootless)**: Hosts the daemon in a Shizuku `UserService` and reuses the existing binary stream protocol over `ParcelFileDescriptor.createSocketPair()` (no endpoint files, no extra TCP ports). Supports staging/returning tasks, H.264/JPEG preview, remote touch, floating overlay, AppOps muting, telemetry, and **Virtual ADB Bridge**, with automatic `VIRTUAL_DISPLAY_FLAG_*` fallback when `ADD_TRUSTED_DISPLAY` is unavailable.
  - **Root + LSPosed Full Mode**: Adds true lock-screen keep-alive, physical panel blackout, silent Display #0 bottom return, relaunch guards, AOSP/OEM anti-freeze hooks, audio focus isolation, power-key staging, and boot recovery.
- **Virtual ADB Bridge (Background Automation)**: Exposes an isolated virtual display over an allowlisted Virtual ADB TCP listener (defaults to `127.0.0.1:5556`, optional LAN bind) for tools like MAA / MaaFramework (`shell_v2`, fast `screencap | gzip -1` `RawWithGzip`, in-memory `sync:`, touch/key injection). Arbitrary shell execution is blocked (`su` returns exit code `126`).
- **True Lock-Screen Keep-Alive (Full Mode)**: Keeps isolated virtual displays awake and rendering while Display 0 sleeps behind Keyguard, with automatic Doze and background network exemptions, power-key auto-stage & lock, and `autoStageOnLeave`.
- **Relaunch Guard & Native Resolution Preservation**: Suppresses destructive Activity recreation in full mode; virtual displays default to **matching the main screen's native resolution and DPI**, with 3 presets and custom width/height/DPI.
- **60fps Live Preview & Remote Touch**: Displays live thumbnails and an interactive 60fps hardware H.264 preview dialog (with JPEG fallback), GPU downscaling for high-res displays, dynamic orientation sync, multi-touch passthrough, and a virtual Back key.
- **Quick Tiles & Diagnostics**: Includes **Quick Stage** and **Screen Blackout** Quick Settings tiles, optional touch-on-open floating preview, and one-tap diagnostic report copy/export/share.

---

## Requirements & Compatibility

| Capability / Requirement | Root + LSPosed Full Mode | Rootless Shizuku Lite Mode |
| :--- | :--- | :--- |
| **Prerequisites** | Root (KernelSU / Magisk / APatch) + LSPosed (LibXposed API 101+, `system` scope only) | Shizuku (Wireless Debugging / ADB, `uid 2000`) |
| **Android Version** | Android **11** (`minSdk 30`) or later | Android **11** (`minSdk 30`) or later |
| **VirtualDisplay Stage / Return** | ✅ (includes silent D#0 bottom return) | ✅ (foreground return on stock AOSP) |
| **60fps H.264 / JPEG Preview & Touch** | ✅ | ✅ (HyperOS requires *USB debugging (Security settings)*) |
| **Virtual ADB Bridge (MAA)** | ✅ | ✅ |
| **Audio Mute** | ✅ (AppOps + audio focus isolation) | ⚠️ AppOps only (no audio focus isolation) |
| **Resource Telemetry** | ✅ (CPU / PSS memory / FPS / thermal) | ✅ (falls back to `VmRSS` if `smaps_rollup` denied) |
| **Lock Keep-Alive / Anti-Freeze / Relaunch Guard / Blackout** | ✅ | ❌ (disabled with notice in Settings) |
| **Boot Recovery** | ✅ | ❌ (Shizuku must be restarted after reboot) |

| Verified Environments | Status |
| :--- | :--- |
| **Android 17 / Pixel 7 Pro (AOSP)** | Verified Root+LSPosed full mode (lock-screen keep-alive, `AppCompatRecreateOnConfigChangePolicy` relaunch guard, 60fps H.264 preview, touch/Back injection, Recents return) and rootless Shizuku lite mode (`flags=0x15cc9` VirtualDisplay, H.264 preview, remote touch, AppOps mute, Virtual ADB Bridge) |
| **Android 16 / HyperOS 3 (Tablet)** | Verified Root+LSPosed full mode, Shizuku lite mode, Virtual ADB Bridge (live MAA `v6.23.5` workflow), and GPU-scaled H.264 preview |
| **Android 11–15 / Other OEM ROMs** | ⚠️ Not broadly verified (proprietary freezer, permission, or windowing policies may differ) |
| **Android 7–10** | ❌ Not supported (`minSdk 30`) |

---

## Installation & Getting Started

### Option A: Rootless Shizuku Lite Mode
1. Install and start **Shizuku** (via Wireless Debugging or ADB).
2. Download and install `VirtualStage-<VersionCode>-<VersionName>.apk` from [Releases](https://github.com/Linoleic/VirtualStage/releases).
3. Open VirtualStage, tap **Authorize Shizuku** on the Console or under **Settings → Backend Mode**, and grant access.
4. Confirm the Console reports **Shizuku Lite · Ready** (on HyperOS, also enable *USB debugging (Security settings)* in Developer Options for touch injection).

### Option B: Root + LSPosed Full Mode
1. **Install the APK**: Download `VirtualStage-<VersionCode>-<VersionName>.apk` from [Releases](https://github.com/Linoleic/VirtualStage/releases).
2. **Enable in LSPosed**: Open **LSPosed Manager → Modules → VirtualStage**, enable the module, and check **System Framework (`system`)** (pre-declared in embedded `scope.list`).
3. **Reboot**: Reboot your device so `system_server` loads the module.
4. **Verify Status**: Open VirtualStage, grant Root permission, and confirm the Console card reports **Ready**. Any missing requirement appears as a specific status pill and in the top-right diagnostics sheet.

<details>
<summary>Switching from Debug to Release builds</summary>

1. Uninstall the old `debug`-signed APK (your whitelist and rules in `Settings.Global` are preserved).
2. Install the `release`-signed APK.
3. Re-enable VirtualStage in LSPosed Manager with **System Framework** checked, reboot once, and grant Root access when opening the app.

</details>

<details>
<summary>Uninstalling / Cleaning Up</summary>

1. Return all staged apps to the main screen inside VirtualStage so no VirtualDisplay remains active.
2. Disable VirtualStage in LSPosed Manager.
3. Uninstall the APK and reboot.
- If the app cannot be opened before removal, see [Manual Cleanup and Troubleshooting](ARCHITECTURE.md#manual-cleanup-and-troubleshooting).

</details>

---

## Usage

VirtualStage provides three main tabs (**Console**, **Whitelist**, and **Settings**), adapting between a bottom navigation bar on phones and a navigation rail with dual-column layouts on tablets:

### 1. Console
- **Status & Service Controls**: Keeps the status card minimal when healthy, surfacing specific pills only when Root, System Hook, Background Service, Lock Guards, or Battery thresholds require attention.
- **Staged in Background**: Lists active VirtualDisplay tasks with live thumbnails. Tap a card or **Preview** to interact via touch, rotate, pause/resume, press Back, or **Return** to the main screen.
- **Active Apps on Main Screen**: Lists eligible foreground tasks on Display 0 for one-tap manual staging.
- **Diagnostics & Advanced Controls**: Pre-create or clear idle displays, run a 5s screen-off test, and view/export diagnostic reports.

### 2. Whitelist
- Search installed apps by label or package name, filter by **All / Selected / System & Hidden**, and clear selections in bulk.
- Whitelisted apps participate in power-key auto-stage & lock, `autoStageOnLeave`, and HyperOS anti-freeze exemptions.

### 3. Settings
- **Backend Mode**: Switch between **Auto / Root+Xposed / Shizuku**, inspect Shizuku authorization/connection status, and automatically stop idle unused daemons on mode switch.
- **Lock Screen & Background Keep-Alive**: Configure locked rendering, power-key auto-stage & lock, `autoStageOnLeave`, automatic muting, and persistent notifications (full-mode-only toggles are disabled in lite mode).
- **Screen-Off Only (Compatibility Mode)**: Active when power-key auto-stage & lock is disabled, with blackout timeout, low-battery restore, and a 5-second test action.
- **Virtual Display Size & Density**: Defaults to **Match Main Screen**, with 3 presets, custom width/height/DPI, and floating preview touch-on-open.
- **Automation Bridge (Virtual ADB)**: Toggle the allowlisted listener (`127.0.0.1:5556` by default, optional LAN bind), pick resolution, and copy the endpoint or `adb forward` command.
- **Safety, Appearance & About**: Low-battery/thermal auto-unstage, theme & dynamic color, English/简体中文 language switcher, backup import/export, update checks, and license info.

---

## FAQ & Troubleshooting

<details>
<summary><strong>Status shows "System Hook Not Loaded" or "System module mismatch"</strong></summary>

- **System Hook Not Loaded**: Confirm VirtualStage is enabled in LSPosed Manager with **System Framework (`system`)** checked, then reboot.
- **System module mismatch**: After updating the APK, `system_server` cannot hot-reload framework hooks; reboot once to sync. Changes restricted to the UI or daemon auto-restart the idle `StageDaemon` without a reboot.

</details>

<details>
<summary><strong>A game crashes on stage/return or looks blurry after returning to Display 0</strong></summary>

- **Crash / Relaunch**: `TaskRelaunchGuardHooks` suppresses destructive Activity recreation on Android 16 and Android 17. If a specific app still misbehaves, export a diagnostic report from the Console status button.
- **Blurry after return**: Some Unity games do not rebuild offscreen render buffers mid-battle after shrinking to a smaller display. Keep **Settings → Virtual Display Size & Density** on **Match Main Screen** (default) to preserve native rendering resolution.

</details>

<details>
<summary><strong>Preview shows black frames on certain screens</strong></summary>

- Windows flagged with `FLAG_SECURE` (payment, password, or DRM-protected surfaces) are blocked from capture and encoding by SurfaceFlinger. Regular apps and games are unaffected.

</details>

<details>
<summary><strong>No zoom transition animation when returning from Recents</strong></summary>

- Reparenting a staged task from a secondary VirtualDisplay back to Display 0 when launched from Recents or the launcher currently skips the system's default task-zoom transition animation.

</details>

---

## License & Documentation

- Licensed under [GNU GPL-3.0](LICENSE).
- **Further reading**: [ARCHITECTURE.md](ARCHITECTURE.md) (system architecture, hooks, and streaming/input pipeline) · [BUILDING.md](BUILDING.md) (building, signing, and release workflow) · [CHANGELOG.md](CHANGELOG.md) (release notes).

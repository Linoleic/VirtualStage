# VirtualStage

[English](README.md) | [简体中文](README_CN.md)<br>
[Architecture](ARCHITECTURE.md) · [Building](BUILDING.md) · [Changelog](CHANGELOG.md)

> Download installation packages from [GitHub Releases](https://github.com/Linoleic/VirtualStage/releases) (update checks are backed by [`xposed_update.json`](xposed_update.json)).

[![Release](https://img.shields.io/github/v/release/Linoleic/VirtualStage?label=release)](https://github.com/Linoleic/VirtualStage/releases)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-11%2B%20%28verified%20on%2016%20%2F%2017%29-green.svg)](https://developer.android.com)
[![LibXposed API](https://img.shields.io/badge/LibXposed-min%20101%20%C2%B7%20target%20102-orange.svg)](https://github.com/libxposed)

**VirtualStage** (`io.github.linoleic.virtualstage`) is an Android background virtual-display tool supporting both **Root + LSPosed full mode** and **rootless Shizuku lite mode**. It moves running tasks—or cold-launches apps directly—onto isolated virtual displays with **native lossless Binder Direct Surface preview** (auto-falling back to H.264 / JPEG), immersive fullscreen & floating PiP, multi-touch/text/key injection, AppOps audio muting, and an allowlisted **Virtual ADB Bridge** for background automation (e.g., MAA). In full mode, it injects into **System Framework (`system`)** for true lock-screen keep-alive, physical panel blackout, relaunch guards, and silent background return.

> **Modes**: **Auto** (default) prefers Root + LSPosed when available and falls back to **rootless Shizuku lite mode** (`uid 2000`). No target app hooks are required.

---

## Features

- **Dual Backend Modes & Safe Hot Switching**:
  - **Shizuku Lite Mode (Rootless)**: Hosts the daemon in a Shizuku `UserService` and reuses the existing binary stream protocol over `ParcelFileDescriptor.createSocketPair()` (no endpoint files, no extra TCP ports). Supports staging/returning tasks, cold launching apps onto virtual displays, Binder Direct Surface / H.264 / JPEG preview, remote touch & text/key input, floating overlay, AppOps muting, telemetry, and **Virtual ADB Bridge**, with automatic `VIRTUAL_DISPLAY_FLAG_*` fallback when `ADD_TRUSTED_DISPLAY` is unavailable.
  - **Root + LSPosed Full Mode**: Adds true lock-screen keep-alive, physical panel blackout, silent Display #0 bottom return, relaunch guards, AOSP/OEM anti-freeze hooks, audio focus isolation, power-key staging, and boot recovery.
  - **Runtime Mode Switching**: Automatically stops idle unused backends, prompts to return active staged tasks before switching backends, and auto-starts the newly selected daemon.
- **Native Lossless Preview (Binder Direct Surface)**: Zero-encode native-resolution rendering directly onto `TextureView` in both **Shizuku** (AIDL `Surface` handoff) and **Root** (`ExternalProviderCaller` → single-use nonce `DirectSurfaceProvider`) modes, with automatic `Direct -> H.264 -> JPEG` fallback, GPU downscaling for high-res H.264 fallback, and `IBinder.DeathRecipient` cleanup.
- **Immersive Fullscreen & Floating PiP**:
  - In-app fullscreen preview with auto system-bar hiding, orientation matching, a draggable auto-dimming edge pill handle, and system Back forwarding—without reconnecting the stream.
  - Floating overlay with top-bar fullscreen button, touch-on-open toggle, corner resizing, and **over-drag-to-fullscreen** expansion.
- **Remote Input & Task Recovery**: Multi-touch passthrough, Back, Volume ±, and remote text input (ASCII direct injection + Unicode clipboard paste, Paste/Enter/Backspace). Includes `RESUME_TASK` backgrounded-task detection/relaunch overlay and automatic reaping of exited virtual display slots.
- **Virtual ADB Bridge (Background Automation)**: Exposes isolated virtual displays over an allowlisted Virtual ADB TCP listener (defaults to `127.0.0.1:5556`, optional LAN bind) with **multi-display per-port mapping** and **per-app fixed-port auto-binding** for concurrent automation tools like MAA / MaaFramework (`shell_v2`, fast `screencap | gzip -1` `RawWithGzip`, in-memory `sync:`, touch/key injection). Arbitrary shell execution is blocked (`su` returns exit code `126`).
- **True Lock-Screen Keep-Alive (Full Mode)**: Keeps isolated virtual displays awake and rendering while Display 0 sleeps behind Keyguard, with automatic Doze and background network exemptions, power-key auto-stage & lock, and `autoStageOnLeave`.
- **Relaunch Guard & Native Resolution Preservation**: Suppresses destructive Activity recreation in full mode; virtual displays default to **matching the main screen's native resolution and DPI**, with 3 presets, custom width/height/DPI, and per-app overrides.
- **Quick Tiles & Diagnostics**: Includes **Quick Stage** and **Screen Blackout** Quick Settings tiles (mode-aware) and one-tap diagnostic report copy/export/share.

---

## Requirements & Compatibility

| Capability / Requirement | Root + LSPosed Full Mode | Rootless Shizuku Lite Mode |
| :--- | :--- | :--- |
| **Prerequisites** | Root (KernelSU / Magisk / APatch) + LSPosed (LibXposed API 101+, `system` scope only) | Shizuku (Wireless Debugging / ADB, `uid 2000`) |
| **Android Version** | Android **11** (`minSdk 30`) or later | Android **11** (`minSdk 30`) or later |
| **VirtualDisplay Stage / Cold Launch / Return** | ✅ (includes silent D#0 bottom return) | ✅ (foreground return on stock AOSP) |
| **Direct Surface / H.264 / JPEG Preview & Touch** | ✅ (native lossless Binder handoff) | ✅ (HyperOS requires *USB debugging (Security settings)*) |
| **Virtual ADB Bridge (MAA)** | ✅ | ✅ |
| **Audio Mute** | ✅ (AppOps + audio focus isolation) | ⚠️ AppOps only (no audio focus isolation) |
| **Resource Telemetry** | ✅ (CPU / PSS memory / FPS / thermal) | ✅ (falls back to `VmRSS` if `smaps_rollup` denied) |
| **Lock Keep-Alive / Anti-Freeze / Relaunch Guard / Blackout** | ✅ | ❌ (disabled with notice in Settings) |
| **Boot Recovery** | ✅ | ❌ (Shizuku must be restarted after reboot) |

| Verified Environments | Status |
| :--- | :--- |
| **Android 17 / Pixel 7 Pro (AOSP)** | Verified Root+LSPosed full mode & rootless Shizuku lite mode: native `1440×3120` Binder Direct Surface preview (`Direct -> H.264 -> JPEG`), fullscreen & floating PiP over-drag, remote text/key/touch injection, mode switching, AppOps mute, and Virtual ADB Bridge |
| **Android 16 / HyperOS 3 (Tablet)** | Verified Root+LSPosed (KernelSU `u:r:ksu:s0`) & Shizuku lite mode: native `3048×2032` Binder Direct Surface preview (plus GPU-scaled H.264 fallback), Virtual ADB Bridge (live MAA `v6.23.5` workflow), and runtime mode switching with staged-task confirmation |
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

1. Uninstall the old `debug`-signed APK (your managed list and rules in `Settings.Global` are preserved).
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

VirtualStage provides three main tabs (**Console**, **Apps**, and **Settings**), adapting between a bottom navigation bar on phones and a navigation rail with dual-column layouts on tablets:

### 1. Console
- **Status & Service Controls**: Keeps the status card minimal when healthy, surfacing specific pills only when Root, System Hook, Shizuku, Background Service, Lock Guards, or Battery thresholds require attention.
- **Staged in Background**: Lists active VirtualDisplay tasks with live thumbnails, one-tap batch staging presets with dynamic state, copyable per-display ADB port chips, and *Backgrounded* status badges (one-tap relaunch if dismissed via Back). Tap a card or **Preview** to interact via touch, fullscreen, remote input/volume, rotate, pause/resume, Back, Floating PiP, or **Return** to the main screen.
- **Active Apps on Main Screen**: Lists eligible foreground tasks on Display 0 for one-tap manual staging.
- **Diagnostics & Advanced Controls**: Pre-create or clear idle displays and view/export diagnostic reports; on tablets, recent session history balances the left column.

### 2. Apps
- Search installed apps by label or package name, filter by **All / Managed / System & Hidden**, and clear the Managed List in bulk.
- Tap the **Play** button on any row to cold-launch it directly onto a virtual display (`LAUNCH_PKG`).
- Toggle the right switch to add an app to the Managed List (participating in power-key auto-stage & lock, `autoStageOnLeave`, and HyperOS anti-freeze exemptions), or tap the row to configure per-app resolution/DPI/mute/auto-stage policies and **fixed or auto-assigned Virtual ADB port auto-binding** (full-mode-only toggles are disabled in lite mode).

### 3. Settings
- **Backend Mode**: Switch between **Auto / Root+Xposed / Shizuku**, inspect Shizuku authorization/connection status, automatically restart the target daemon, and confirm returning active staged tasks before switching backends.
- **Lock Screen & Background Keep-Alive**: Configure locked rendering, power-key auto-stage & lock, `autoStageOnLeave`, automatic muting, and persistent notifications (full-mode-only toggles are disabled in lite mode).
- **Screen-Off Only (Compatibility Mode)**: Active when power-key auto-stage & lock is disabled, with blackout timeout, low-battery restore, panel-off toggle, and a 5-second test action.
- **Virtual Display & Floating Preview**: Defaults to **Match Main Screen**, with 3 presets, custom width/height/DPI, and floating preview touch-on-open.
- **Automation Bridge (Virtual ADB)**: Toggle the allowlisted listener (`127.0.0.1:5556` by default, optional LAN bind), pick resolution, copy the endpoint or `adb forward` command, and manage or unbind active multi-display port bindings.
- **Safety, Appearance & About**: Low-battery/thermal auto-unstage, Material 3 Expressive connected selectors for mode/theme/language, backup import/export including automation rules and presets, update checks, and license info.

---

## FAQ & Troubleshooting

<details>
<summary><strong>Status shows "System Hook Not Loaded" or "System module mismatch"</strong></summary>

- **System Hook Not Loaded**: Confirm VirtualStage is enabled in LSPosed Manager with **System Framework (`system`)** checked, then reboot.
- **System module mismatch**: After updating the APK, `system_server` cannot hot-reload framework hooks; reboot once to sync. Changes restricted to the UI or daemon auto-restart the idle `StageDaemon` without a reboot.

</details>

<details>
<summary><strong>Why do thumbnails or Virtual ADB screenshots pause while preview is open?</strong></summary>

- Both Binder Direct Surface and H.264 lease the `VirtualDisplay`'s single output `Surface` while preview is active, temporarily detaching the fallback `ImageReader`. Closing the preview or tapping **Pause** immediately restores `ImageReader` for thumbnails and Virtual ADB screenshots.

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
- **Further reading**: [ARCHITECTURE.md](ARCHITECTURE.md) (system architecture, Direct Surface handoff, hooks, and streaming/input pipeline) · [BUILDING.md](BUILDING.md) (building, signing, and release workflow) · [CHANGELOG.md](CHANGELOG.md) (release notes).

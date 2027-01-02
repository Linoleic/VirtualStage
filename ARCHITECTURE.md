# VirtualStage — Architecture & Technical Reference

[English](ARCHITECTURE.md) | [简体中文](ARCHITECTURE_CN.md) | [← Back to README](README.md)

This document describes VirtualStage's module metadata, multi-backend process model, VirtualDisplay lifecycle, `system_server` hooks, Binder Direct Surface / H.264 / JPEG preview and input-injection pipelines, Virtual ADB Bridge, project layout, and manual cleanup commands.

---

## Module Metadata & Packaging

| Field | Value |
| :--- | :--- |
| Package name | `io.github.linoleic.virtualstage` |
| Module name | VirtualStage |
| Xposed API | `minApiVersion 101`, `targetApiVersion 102` (LibXposed) |
| Scope (`scope.list`) | `system` (System Framework / `system_server`) |
| `staticScope` | `false` |
| `autoHotReload` | `false` (reboot required to reload `hook/` changes in `system_server`) |
| Entry point (`java_init.list`) | `com.virtualstage.hook.VirtualStageModule` |
| Update manifest | [`xposed_update.json`](xposed_update.json) |

The APK bundles `META-INF/xposed/{module.prop, scope.list, java_init.list}`, allowing LSPosed managers to read scope and entry metadata directly from the package.

---

## 1. Dual-Backend Process Architecture

`VirtualStage` separates framework interception, privileged VirtualDisplay management, and user controls into isolated processes. Both **Root + LSPosed full mode** and **rootless Shizuku lite mode** share the same `StageDaemon` core:

```mermaid
flowchart LR
    App["App UI (Compose M3)<br/>io.github.linoleic.virtualstage"]
    RootDaemon["StageDaemon (Root app_process)<br/>@virtualstage_daemon_v1 / Loopback"]
    ShizukuDaemon["StageUserService (Shizuku uid 2000)<br/>IStageUserService.aidl + SocketPair"]
    Sys["system_server Hook<br/>VirtualStageModule"]

    App -- "LocalSocket / Loopback + DirectSurfaceProvider" --> RootDaemon
    App -- "Binder AIDL + SocketPair + Direct Surface" --> ShizukuDaemon
    App -- "Settings.Global (virtualstage_config) + Broadcasts" --> Sys
    Sys -- "Settings.Global (virtualstage_beacon)" --> App
    Sys -- "LocalSocket (STAGE_TASK / REAP)" --> RootDaemon
```

### Process Boundaries & Mode Switching
- **App UI (`MainActivity` / `MainViewModel`)**: Talks to the active backend through `DaemonClient` (backed by `DaemonTransport`, `BackendLifecycleManager`, and `ConfigRepository`). Persists `virtualstage_config` and companion `virtualstage_automation_config` (stored outside `HookContractModels.kt` to preserve `HOOK_CONTENT_HASH`) in `Settings.Global` with serialized `ConflatedConfigWriter` and local-mirror pending-sync recovery; observes `virtualstage_beacon` published by `system_server`.
- **Root Daemon (`StageDaemon`)**: Launched via `su` as `CLASSPATH=<apk> /system/bin/app_process /system/bin com.virtualstage.daemon.StageDaemon`. Delegates transport, display pooling, migration, battery telemetry, Direct Surface handoff, and Virtual ADB management to focused pure-Java collaborators (`DaemonSocketServer`, `TaskMigrationController`, `TaskUnstageCoordinator`, `TaskStagingFilter`, `DirectSurfaceBridge`, `DeviceBatteryReader`, `VirtualAdbBridgeManager`, `VirtualAdbBridgeAdapter`, `AdbAutoBindCoordinator`). Listens on abstract `LocalSocket` `@virtualstage_daemon_v1` (plus authenticated loopback fallback) with peer-UID verification. `PING` reports `apkPath` (`CLASSPATH`) so idle daemons auto-restart after APK upgrades; `SHUTDOWN` responds `{"ok":true}` and calls `System.exit(0)` after a 120ms flush window.
- **Shizuku Lite Daemon (`StageUserService`)**: Runs under `uid 2000` (shell) inside Shizuku's `UserService`. Control commands travel over Binder (`IStageUserService.executeCommand`), and binary streams (`PSV1`, `PSF1`, `INPUT_STREAM`) reuse the exact existing protocol over `ParcelFileDescriptor.createSocketPair()` (no endpoint files, no extra TCP ports).
- **Mode Switching (`BackendSwitchCoordinator` & `BackendModeSwitchPolicy`)**: Coordinates transitions across `AUTO` / `ROOT_LSPOSED` / `SHIZUKU` with staged-task confirmation (`UNSTAGE_ALL`), idle verification, rollback on failure, and automatic startup of the target backend.
- **`system_server` Module (`VirtualStageModule`)**: Injected into System Framework via `libxposed` (API 101–102) without hooking target apps. All hooks use `ExceptionMode.PROTECTIVE` with ART `deoptimize`, and `BuildConfig.HOOK_CONTENT_HASH` detects system/app build mismatches (displayed in the diagnostics sheet when LSPosed/Root mode is active).

---

## 2. Isolated VirtualDisplay Engine (`VirtualDisplayPool`)

- **Display Flags**: Creates `VirtualDisplay` instances with isolation flags and automatic fallback when `ADD_TRUSTED_DISPLAY` or focus flags are unavailable (especially in Shizuku `uid 2000` mode or API 30–32):
  - `VIRTUAL_DISPLAY_FLAG_PUBLIC`, `OWN_CONTENT_ONLY`, `SUPPORTS_TOUCH`, `TRUSTED`, `OWN_DISPLAY_GROUP`, `ALWAYS_UNLOCKED`, `OWN_FOCUS`, `STEAL_TOP_FOCUS_DISABLED`, and `ROTATES_WITH_CONTENT`.
- **Sizing & DPI Policy**:
  - When `StageConfig.matchMainDisplay = true` (default), queries Display 0's live logical width, height, and DPI to preserve native rendering resolution.
  - Otherwise uses the selected preset, custom even-aligned width/height (360–4096) and DPI (120–640), or per-app policy overrides.
- **Lifecycle, Cold Launch & Reaping**:
  - Reparents target Display 0 tasks via `ActivityTaskManager`, or cold-launches directly onto a pending slot (`LAUNCH_PKG` → `allocateSlotForPendingLaunch` / `bindSlotOwner`).
  - Supports `RESUME_TASK` to bring backgrounded virtual-display tasks back on-screen without false `FLAG_SECURE` warnings.
  - Maintains a 3-second migration grace window and per-`displayGroupId` screen WakeLocks / `PARTIAL_WAKE_LOCK`, and automatically reaps exited slots (`!isRunning && !visible`) via `reapDeadSlots`.
  - Exposes `SurfaceLease` (`attachPreviewSurface` / `detachPreviewSurface` / `isLeaseActive`) to swap the VirtualDisplay's output `Surface` between `ImageReader` and active preview sinks (Direct Surface or H.264 encoder).

---

## 3. `system_server` Hooks & Cross-Version Adaptation (Full Mode)

### 3.1 Lock-Screen Keep-Alive (`LockScreenKeepAliveHooks`)
- **`LogicalDisplayMapper.assignDisplayGroupIdLocked`**: Fixes Android 16 QPR display grouping so `VirtualStage-` displays receive dedicated `DisplayGroup` / `PowerGroup` IDs.
- **`PowerManagerService`**: Intercepts `sleepPowerGroupLocked`, `dozePowerGroupLocked`, and `isBeingKeptAwakeLocked` so staged `PowerGroup`s stay awake while Display 0 sleeps.
- **`DisplayContent.shouldSleep` & `KeyguardController.updateKeyguardSleepToken`**: Keeps staged displays active behind Keyguard.
- **`DeviceIdleController` & `NetworkPolicyManagerService`**: Exempts staged tasks (and blackout-mode whitelisted apps) from Doze and background network restrictions.
- **`HookExemptionPolicy` & `CoalescingRefreshScheduler`**: Precomputes whitelist UIDs outside system locks and coalesces task refreshes with a 200ms trailing window.

### 3.2 Activity Relaunch Guard (`TaskRelaunchGuardHooks` & `RelaunchGuardPolicy`)
- **Cross-Version Coverage**:
  - **Android 16 (HyperOS 3)**: Hooks `ActivityRecord.shouldRelaunchLocked`.
  - **Android 17 (AOSP)**: Hooks `com.android.server.wm.AppCompatRecreateOnConfigChangePolicy.shouldRelaunchLocked` (resolving target task/display via `mActivityRecord`).
- **Stability Mechanisms**:
  - **Package-Private Reflection**: Walks superclasses with `getDeclaredMethod` / `getDeclaredField` cached in `ConcurrentHashMap`.
  - **ART Deoptimization**: Deoptimizes `ensureActivityConfiguration` and `updateReportedConfigurationAndSend` so private `shouldRelaunchLocked` is not inlined past the hook.
  - **Race Elimination**: Probes `DisplayManager` synchronously before acquiring `mGlobalLock` in `ATMS.moveRootTaskToDisplay` and falls back to lock-free `ActivityRecord.mDisplayContent.mDisplayInfo.name` inspection.

### 3.3 Task Return & OEM Keep-Alive
- **`TaskReturnHooks`**: Hooks `ActivityTaskManagerService.startActivityFromRecents`, `moveTaskToFront`, and `ActivityStarter.recycleTask` / `computeLaunchParams` to reparent staged tasks back to Display 0 silently and send `REAP` to `StageDaemon`.
- **`HyperOsKeepAliveHooks` / `ColorOsKeepAliveHooks`**: Hooks OEM freezer/killer managers (automatically skipped when absent on AOSP).
- **`DisplayBlackoutController`**: Uses `DisplayControl` and `SurfaceControl.setDisplayPowerMode` for panel-off-only compatibility mode with timeout and low-battery restore.

---

## 4. Preview Streaming, Remote Input & Virtual ADB Pipelines

### 4.1 Cross-Process Binder Direct Surface (Default — Zero Encode/Decode)
- **Server-Side Lease (`DirectSurfaceLeaseManager`)**: Tracks active leases per `displayId` guarded by a caller `IBinder` `deathToken` so stale closes never clobber newer previews and client crashes trigger `IBinder.DeathRecipient` to immediately restore `ImageReader` and release the server-side `Surface`.
- **Shizuku Transport**: Calls `IStageUserService.attachPreviewSurface`, `detachPreviewSurface`, and `queryPreviewSurfaceState` directly over Shizuku Binder.
- **Root Transport (`ExternalProviderCaller` → `DirectSurfaceProvider`)**: Because `LocalSocket`/TCP cannot parcel a `Surface` and `untrusted_app` should not depend on a reverse Binder from `su`, the App registers a single-use `(displayId, Surface, deathToken)` offer behind a 128-bit random `nonce` (5s TTL) in `DirectSurfaceProvider` (protected by `android.permission.INTERACT_ACROSS_USERS_FULL` and UID allowlist `{0, 1000, 2000}`). Root `StageDaemon` initiates `IActivityManager.getContentProviderExternal` + `IContentProvider.call` (API 29/30/31+ signatures, always releasing the holder) via `DIRECT_SURFACE_ATTACH` / `DIRECT_SURFACE_DETACH` / `DIRECT_SURFACE_QUERY`.
- **Client Buffer Sizing (`DirectSurfacePreviewPlayer`)**: Peeks slot geometry before attach and calls `SurfaceTexture.setDefaultBufferSize(slotW, slotH)` before attaching and on every `onSurfaceTextureAvailable` / `onSurfaceTextureSizeChanged` callback, preventing `TextureView` from overriding the BufferQueue size and cropping or distorting portrait/rotated landscape frames. Uses `NonCancellable` cleanup to guarantee `detach` on dismiss or fallback.

### 4.2 Hardware H.264 Fallback & Zero-Copy GPU Scaling (`PSV1`)
- **Encoding & Playback**: When Direct Surface is unavailable (e.g., older daemon during in-place upgrade or ROM restriction), `DirectSurfacePreviewPlayer` seamlessly falls back to `H264PreviewService` + `H264StreamCodec` (`MediaCodec` `video/avc`), streaming SPS/PPS (`0x01`), encoded frames (`0x02`), and orientation packets (`0x03`) over `PSV1` to `H264PreviewPlayer`.
- **High-Resolution Downscaling (`EglSurfaceScaler`)**: Scales high-resolution VirtualDisplays (e.g., `3048×2032` → `1280×848`) via an `EGL14` + `SurfaceTexture` OES shader pass (bilinear or box2x2) before feeding `MediaCodec`.

### 4.3 JPEG Fallback & Thumbnails (`PSF1`)
- **`FrameCaptureService` & `PreviewPacketCodec`**: Streams sequence-deduplicated JPEG frames (`SNAPSHOT_BIN` / `PREVIEW_STREAM`) over `PSF1` when H.264 is unavailable or for console card thumbnails. Note that active Direct Surface or H.264 previews temporarily detach `ImageReader` while leased.

### 4.4 Remote Touch, Text & Key Injection
- **`InputInjectionService` & `PointerTracker`**: Injects pointer, key, and ASCII text (`INPUT_TEXT`) events into the target `VirtualDisplay` via `InputManagerGlobal.injectInputEvent` and `InputEvent.setDisplayId(int)`. `DaemonClient.InputSession` streams `T <action> <pointerId> <x> <y>`, `K <keyCode>`, and `R` over `INPUT_STREAM <displayId>`.
- **`PreviewInputMapper` & `PreviewUi`**: Maps Compose pointer coordinates into rotated VirtualDisplay logical coordinates and drives both card and immersive fullscreen previews (plus Unicode clipboard + `KEYCODE_PASTE` text input).

### 4.5 Virtual ADB Bridge (Multi-Display Multi-Port)
- **`VirtualAdbBridgeManager`, `VirtualAdbServer` & `VirtualAdbCommandRouter`**: Manages a lazy primary listener (default `127.0.0.1:5556`, optional LAN bind) plus up to 4 dedicated per-display TCP listeners (`ADB_BIND <displayId> [port]` / `ADB_UNBIND <displayId>`) backed by shared bounded client/stream executors (`2..16` / `2..32`). Uses `new ServerSocket()` + `setReuseAddress(true)` before `bind(...)` and `retryIfNeeded` from the 5s watchdog, and auto-prunes dead display bindings.
- **`VirtualAdbBridgeAdapter` & `AdbAutoBindCoordinator`**: Isolates fixed-display backends so each port exposes strictly one VirtualDisplay (never hijacking or spawning another slot). `AdbAutoBindCoordinator` reads `AppAutomationConfig` (`virtualstage_automation_config`) to auto-bind fixed or dynamic ports when matching apps enter a VirtualDisplay, while respecting manual `ADB_UNBIND` for that display's lifetime.
- Supports `shell_v2`, zero-Bitmap RGBA `screencap | gzip -1` (`RawWithGzip`), in-memory `sync:`, `MaaTouch` / `input` injection, and rejects arbitrary shell execution (`su` returns exit code `126`).

---

## 5. Project Structure & Tests

```text
VirtualStage/
├── app/
│   ├── build.gradle.kts                 # Build config, Git versioning, and HOOK_CONTENT_HASH
│   ├── proguard-rules.pro               # R8 keep rules for Xposed, Daemon, DirectSurfaceProvider, Shizuku
│   └── src/
│       ├── main/
│       │   ├── aidl/com/virtualstage/daemon/
│       │   │   └── IStageUserService.aidl
│       │   ├── java/com/virtualstage/
│       │   │   ├── MainActivity.kt
│       │   │   ├── daemon/              # StageDaemon, StageUserService, ShizukuBridge, DaemonClient,
│       │   │   │                        # DaemonTransport, Backend{LifecycleManager,SwitchCoordinator}, ConfigRepository,
│       │   │   │                        # DaemonSocketServer, DaemonSettingsBridge, TaskMigrationController,
│       │   │   │                        # Task{StagingFilter,UnstageCoordinator}, DeviceBatteryReader, VirtualDisplayPool,
│       │   │   │                        # DirectSurface{Bridge,LeaseManager,Provider,State}, ExternalProviderCaller,
│       │   │   │                        # EglSurfaceScaler, H264/JPEG, InputInjection, AdbAutoBindCoordinator,
│       │   │   │                        # VirtualAdb{BridgeManager,BridgeAdapter,Server,CommandRouter,ProtocolHelper}
│       │   │   ├── hook/                # LockScreenKeepAliveHooks, TaskRelaunchGuardHooks, TaskReturnHooks,
│       │   │   │                        # HyperOsKeepAliveHooks, ColorOsKeepAliveHooks, DisplayBlackoutController
│       │   │   ├── model/               # StageModels, StageResult, AppAutomationConfig, ConfigBackupCodec,
│       │   │   │                        # DaemonLoopbackAuth, HookContractModels
│       │   │   ├── receiver/            # BootCompletedReceiver, StageNotification{ActionReceiver,Formatter,Helper}
│       │   │   ├── service/             # FloatingPreview{Service,StreamController,Math,Preferences,TouchMode},
│       │   │   │                        # FloatingOverlay{ViewHolder,Gestures}, QS tiles
│       │   │   ├── ui/                  # ConsoleTab (+ ui/console/), AppsTab, RulesTab (+ ui/rules/),
│       │   │   │                        # PreviewUi (+ ui/preview/), ExpressiveControls, DirectSurfacePreviewPlayer,
│       │   │   │                        # H264PreviewPlayer, SingleFlightRefreshRunner, BackendModeSwitchPolicy
│       │   │   └── util/                # RootShellExecutor, SuHelper, AppLocaleHelper, DiagnosticReportCollector, UpdateChecker
│       │   └── resources/META-INF/xposed/
│       └── test/java/com/virtualstage/  # 49 suites / 189 JVM unit tests covering daemon, auto-bind,
│                                        # Direct Surface, multi-port Virtual ADB, hooks, models, and UI policies
└── tools/probe/                         # Standalone test probe app (ProbeActivity)
```

---

## Manual Cleanup and Troubleshooting

If the app cannot be opened or you need to inspect/clean up `StageDaemon` or `system_server` state via ADB:

```bash
# Inspect system_server beacon and global config
adb shell settings get global virtualstage_beacon
adb shell settings get global virtualstage_config
adb shell settings get global virtualstage_automation_config

# Check StageDaemon / Shizuku UserService processes and logs
adb shell "su -c 'ps -ef | grep -i virtualstage | grep -v grep'"
adb logcat -d -s VirtualStage-Daemon:V VirtualStage-Direct:V VirtualStage-H264:V VirtualStage-Shizuku:V

# Check VirtualStage-Hook output in the latest LSPosed module log
adb shell "su -c 'ls -t /data/adb/lspd/log/modules_*.log | head -n 1 | xargs grep VirtualStage-Hook'"

# Stop daemon or delete Settings.Global keys after uninstalling
adb shell "su -c 'pkill -f com.virtualstage.daemon.StageDaemon || true'"
adb shell "su -c 'settings delete global virtualstage_config; settings delete global virtualstage_beacon'"
```

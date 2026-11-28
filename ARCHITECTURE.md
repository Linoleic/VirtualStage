# VirtualStage — Architecture & Technical Reference

[English](ARCHITECTURE.md) | [简体中文](ARCHITECTURE_CN.md) | [← Back to README](README.md)

This document describes VirtualStage's module metadata, three-process coordination model, VirtualDisplay lifecycle, `system_server` hooks, preview and input-injection pipelines, project layout, and manual cleanup commands.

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

## 1. Three-Process Architecture

`VirtualStage` separates framework interception, privileged VirtualDisplay management, and user controls into three isolated processes:

```mermaid
flowchart LR
    App["App UI (Compose M3)<br/>io.github.linoleic.virtualstage"]
    Daemon["StageDaemon (Root app_process)<br/>@virtualstage_daemon_v1"]
    Sys["system_server Hook<br/>VirtualStageModule"]

    App -- "LocalSocket (PSV1 / PSF1 / INPUT_STREAM / Control)" --> Daemon
    App -- "Settings.Global (virtualstage_config) + Broadcasts" --> Sys
    Sys -- "Settings.Global (virtualstage_beacon)" --> App
    Sys -- "LocalSocket (STAGE_TASK / REAP)" --> Daemon
```

### Process Boundaries
- **App UI (`MainActivity` / `MainViewModel`)**: Communicates with the daemon via `DaemonClient`; reads/writes `virtualstage_config` in `Settings.Global` (falling back to `RootShellExecutor` when `WRITE_SECURE_SETTINGS` is unavailable); observes `virtualstage_beacon` published by `system_server`.
- **Root Daemon (`StageDaemon`)**: Launched via `su` as `CLASSPATH=<apk> /system/bin/app_process /system/bin com.virtualstage.daemon.StageDaemon`, listening on abstract `LocalSocket` `@virtualstage_daemon_v1` with peer-UID verification (allowing only UID `0`, own UID, and target App UID). `PING` reports `apkPath` (`CLASSPATH`), and `DaemonClient.ensureDaemonRunning` automatically shuts down and relaunches a stale idle daemon after APK updates.
- **`system_server` Module (`VirtualStageModule`)**: Injected into System Framework via `libxposed` (API 101–102) without hooking target apps. All hooks use `ExceptionMode.PROTECTIVE` with ART `deoptimize`, and `BuildConfig.HOOK_CONTENT_HASH` (12-char SHA-256 of `hook/` and `StageModels.kt`) detects system/app build mismatches.

---

## 2. Isolated VirtualDisplay Engine (`VirtualDisplayPool`)

- **Display Flags**: Creates `VirtualDisplay` instances with isolation flags (with API 30–33 compatibility fallback):
  - `VIRTUAL_DISPLAY_FLAG_PUBLIC`, `OWN_CONTENT_ONLY`, `SUPPORTS_TOUCH`, `TRUSTED`, `OWN_DISPLAY_GROUP`, `ALWAYS_UNLOCKED`, `OWN_FOCUS`, `STEAL_TOP_FOCUS_DISABLED`, and `ROTATES_WITH_CONTENT`.
- **Sizing & DPI Policy**:
  - When `StageConfig.matchMainDisplay = true` (default), queries Display 0's live logical width, height, and DPI to preserve native rendering resolution.
  - Otherwise uses the selected preset or custom even-aligned width/height (360–4096) and DPI (120–640).
- **Lifecycle & Reaping**:
  - Reparents target Display 0 tasks via `ActivityTaskManager`.
  - Maintains a 3-second migration grace window and per-`displayGroupId` screen WakeLocks / `PARTIAL_WAKE_LOCK`.
  - Releases idle `VirtualDisplay` slots and preview/codec resources via `REAP` commands and periodic `reapDeadSlots`.

---

## 3. `system_server` Hooks & Cross-Version Adaptation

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
  - **Package-Private Reflection**: Walks superclasses with `getDeclaredMethod` / `getDeclaredField` cached in `ConcurrentHashMap` to access package-private `ActivityRecord.getDisplayId()` / `getTask()` on Android 16.
  - **ART Deoptimization**: Deoptimizes `ensureActivityConfiguration` and `updateReportedConfigurationAndSend` so private `shouldRelaunchLocked` is not inlined past the hook.
  - **Race Elimination**: Probes `DisplayManager` synchronously before acquiring `mGlobalLock` in `ATMS.moveRootTaskToDisplay` and falls back to lock-free `ActivityRecord.mDisplayContent.mDisplayInfo.name` inspection inside `shouldRelaunchLocked` to eliminate the async `DisplayListener` race.

### 3.3 Task Return & OEM Keep-Alive
- **`TaskReturnHooks`**: Hooks `ActivityTaskManagerService.startActivityFromRecents`, `moveTaskToFront`, and `ActivityStarter.recycleTask` / `computeLaunchParams` to reparent staged tasks back to Display 0 and send `REAP` to `StageDaemon`.
- **`HyperOsKeepAliveHooks`**: Hooks `GreezeManagerService`, `PowerFrozenManager`, `AppPowerResourceManager`, and `ProcessKiller` (automatically skipped when absent on AOSP).
- **`DisplayBlackoutController`**: Uses `DisplayControl` and `SurfaceControl.setDisplayPowerMode` for panel-off-only compatibility mode with timeout and low-battery restore.

---

## 4. Preview Streaming & Remote Input Pipeline

### 4.1 Hardware H.264 & Zero-Copy GPU Scaling (`PSV1`)
- **Encoding & Playback**: `H264PreviewService` + `H264StreamCodec` feeds a `MediaCodec` (`video/avc`) input `Surface`, streaming SPS/PPS (`0x01`), encoded frames (`0x02`), and orientation packets (`0x03`) over `PSV1` to `H264PreviewPlayer` (`TextureView`).
- **High-Resolution Downscaling (`EglSurfaceScaler`)**: When a VirtualDisplay exceeds encoder limits (e.g., `3048×2032` scaled to `1280×848`), `EglSurfaceScaler` runs on a dedicated `HandlerThread` using `EGL14` (`EGL_RECORDABLE_ANDROID`) and an OES `SurfaceTexture` bilinear pass instead of attaching a smaller `MediaCodec` `Surface` directly (which would crop only the top-left region). Teardown strictly follows `detachPreviewSurface` → `scaler.release()` → `codec.stop()/release()` → `inputSurface.release()`.

### 4.2 JPEG Fallback & Thumbnails (`PSF1`)
- **`FrameCaptureService` & `PreviewPacketCodec`**: Streams sequence-deduplicated JPEG frames (`SNAPSHOT_BIN` / `PREVIEW_STREAM`) over `PSF1` when H.264 is unavailable or for console card thumbnails, with zero encoding overhead when preview is closed.

### 4.3 Remote Touch & Back Injection
- **`InputInjectionService` & `PointerTracker`**: Injects pointer and key events into the target `VirtualDisplay` via `InputManagerGlobal.injectInputEvent` and `InputEvent.setDisplayId(int)`. `DaemonClient.InputSession` streams `T <action> <pointerId> <x> <y>`, `K <keyCode>`, and `R` over `INPUT_STREAM <displayId>`.
- **`PreviewInputMapper`**: Maps Compose pointer coordinates into rotated VirtualDisplay logical coordinates.

---

## 5. Project Structure & Tests

```text
VirtualStage/
├── app/
│   ├── build.gradle.kts                 # Build config, Git versioning, and HOOK_CONTENT_HASH
│   ├── proguard-rules.pro               # R8 keep rules for Xposed, Daemon, Receiver, and ViewModel
│   └── src/
│       ├── main/
│       │   ├── java/com/virtualstage/
│       │   │   ├── MainActivity.kt
│       │   │   ├── daemon/              # StageDaemon, VirtualDisplayPool, EglSurfaceScaler, H264/JPEG, InputInjection
│       │   │   ├── hook/                # LockScreenKeepAliveHooks, TaskRelaunchGuardHooks, TaskReturnHooks, HyperOsKeepAliveHooks, etc.
│       │   │   ├── model/StageModels.kt
│       │   │   ├── receiver/BootCompletedReceiver.kt
│       │   │   ├── service/             # QuickStageTileService, StageTileService
│       │   │   ├── ui/                  # ConsoleTab, AppsTab, RulesTab, PreviewUi, H264PreviewPlayer, DiagnosticLogsDialog, etc.
│       │   │   └── util/                # RootShellExecutor, SuHelper, AppLocaleHelper, DiagnosticReportCollector
│       │   └── resources/META-INF/xposed/
│       └── test/java/com/virtualstage/  # JVM unit tests (DaemonCommandParserTest, H264StreamCodecTest, PointerTrackerTest,
│                                        # VirtualDisplayPoolTest, CoalescingRefreshSchedulerTest, HookExemptionPolicyTest,
│                                        # RelaunchGuardPolicyTest, StageModelsTest, ModuleStatusIndicatorTest, PreviewInputMapperTest)
└── tools/probe/                         # Standalone test probe app (ProbeActivity: touch, Back callback, orientation toggle)
```

---

## Manual Cleanup and Troubleshooting

If the app cannot be opened or you need to inspect/clean up `StageDaemon` or `system_server` state via ADB:

```bash
# Inspect system_server beacon and global config
adb shell settings get global virtualstage_beacon
adb shell settings get global virtualstage_config

# Check StageDaemon process and logs
adb shell "su -c 'ps -ef | grep StageDaemon | grep -v grep'"
adb logcat -d -s VirtualStage-Daemon:V

# Check VirtualStage-Hook output in the latest LSPosed module log
adb shell "su -c 'ls -t /data/adb/lspd/log/modules_*.log | head -n 1 | xargs grep VirtualStage-Hook'"

# Stop daemon or delete Settings.Global keys after uninstalling
adb shell "su -c 'pkill -f com.virtualstage.daemon.StageDaemon || true'"
adb shell "su -c 'settings delete global virtualstage_config; settings delete global virtualstage_beacon'"
```

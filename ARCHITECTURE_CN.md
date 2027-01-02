# VirtualStage — 架构与技术参考

[English](ARCHITECTURE.md) | [简体中文](ARCHITECTURE_CN.md) | [← 返回 README](README_CN.md)

本文档面向开发者与贡献者，说明 `VirtualStage` 的模块元数据、双后端进程协同模型、虚拟屏调度、`system_server` Hook 实现、Binder 直传 / H.264 / JPEG 预览与输入链路、Virtual ADB 桥接、目录结构以及手动清理排障命令。

---

## 模块元数据与打包信息

| 字段 | 值 |
| :--- | :--- |
| 包名（Package ID） | `io.github.linoleic.virtualstage` |
| 模块名 | VirtualStage |
| Xposed API | `minApiVersion 101`、`targetApiVersion 102`（LibXposed） |
| 作用域（`scope.list`） | `system`（系统框架 / `system_server`） |
| `staticScope` | `false` |
| `autoHotReload` | `false`（修改 `hook/` 后需重启设备同步 `system_server`） |
| 入口类（`java_init.list`） | `com.virtualstage.hook.VirtualStageModule` |
| 更新清单 | [`xposed_update.json`](xposed_update.json) |

APK 内打包了 `META-INF/xposed/{module.prop, scope.list, java_init.list}`，LSPosed 管理器可直接从安装包元数据读取作用域与入口配置。

---

## 1. 双后端进程协同架构

`VirtualStage` 将系统级窗口/电源拦截、特权虚拟屏管理与用户界面拆分为职责隔离的进程，**Root + LSPosed 完整模式**与 **Shizuku 免 Root 轻量模式**共用同一套 `StageDaemon` 核心：

```mermaid
flowchart LR
    App["App UI (Compose M3)<br/>io.github.linoleic.virtualstage"]
    RootDaemon["StageDaemon (Root app_process)<br/>@virtualstage_daemon_v1 / Loopback"]
    ShizukuDaemon["StageUserService (Shizuku uid 2000)<br/>IStageUserService.aidl + SocketPair"]
    Sys["system_server Hook<br/>VirtualStageModule"]

    App -- "LocalSocket / Loopback + DirectSurfaceProvider" --> RootDaemon
    App -- "Binder AIDL + SocketPair + 直传 Surface" --> ShizukuDaemon
    App -- "Settings.Global (virtualstage_config) + 广播" --> Sys
    Sys -- "Settings.Global (virtualstage_beacon)" --> App
    Sys -- "LocalSocket (STAGE_TASK / REAP)" --> RootDaemon
```

### 各进程职责边界与模式切换
- **App UI（`MainActivity` / `MainViewModel`）**：通过 `DaemonClient`（底层由 `DaemonTransport`、`BackendLifecycleManager` 与 `ConfigRepository` 协作）与当前活跃后端交互；通过 `ConflatedConfigWriter` 串行写入 `Settings.Global` 中的 `virtualstage_config` 与独立的 `virtualstage_automation_config`（置于 `HookContractModels.kt` 之外，保持 `HOOK_CONTENT_HASH` 不变），支持本地镜像待同步恢复；监听并读取 `system_server` 写入的 `virtualstage_beacon` 状态信标。
- **Root 守护进程（`StageDaemon`）**：由 App 通过 `su` 以 `CLASSPATH=<apk> /system/bin/app_process /system/bin com.virtualstage.daemon.StageDaemon` 拉起，将通信、虚拟屏池、任务迁移、电量采集、Binder 直传与 Virtual ADB 管理拆分至纯 Java 协作者（`DaemonSocketServer`、`TaskMigrationController`、`TaskUnstageCoordinator`、`TaskStagingFilter`、`DirectSurfaceBridge`、`DeviceBatteryReader`、`VirtualAdbBridgeManager`、`VirtualAdbBridgeAdapter`、`AdbAutoBindCoordinator`）。监听抽象命名空间 `LocalSocket` `@virtualstage_daemon_v1`（受限 SELinux 自动回退至带 Token 鉴权的 Loopback TCP）并按对端 UID 鉴权；`PING` 返回当前 `apkPath` 以便升级后热重启，`SHUTDOWN` 在返回 `{"ok":true}` 后延时 120ms 调用 `System.exit(0)`。
- **Shizuku 轻量守护进程（`StageUserService`）**：运行在 Shizuku `UserService`（`uid 2000`）进程中。控制命令走 Binder（`IStageUserService.executeCommand`），二进制流（`PSV1`、`PSF1`、`INPUT_STREAM`）通过 `ParcelFileDescriptor.createSocketPair()` 直接复用现有协议（零文件落盘、零额外端口）。
- **模式切换策略（`BackendSwitchCoordinator` & `BackendModeSwitchPolicy`）**：在 `AUTO` / `ROOT_LSPOSED` / `SHIZUKU` 之间执行带事务确认与失败回滚的切换（含挂机应用确认 `UNSTAGE_ALL`、旧后端空闲校验与目标后端自动拉起）。
- **`system_server` 模块（`VirtualStageModule`）**：通过 `libxposed`（API 101–102）注入系统框架，不加载到第三方目标应用。所有 Hook 均启用 `ExceptionMode.PROTECTIVE` 并配合 ART `deoptimize`，并通过 `BuildConfig.HOOK_CONTENT_HASH` 检测系统侧代码是否需要重启同步（仅在 LSPosed/Root 模式下于右上角诊断面板提示）。

---

## 2. 隔离虚拟屏引擎（`VirtualDisplayPool`）

- **虚拟屏标志位**：按需创建带有以下隔离属性的 `VirtualDisplay`，并在 Shizuku `uid 2000` 无 `ADD_TRUSTED_DISPLAY` 或 API 30–32 上自动逐级降级：
  - `VIRTUAL_DISPLAY_FLAG_PUBLIC`、`OWN_CONTENT_ONLY`、`SUPPORTS_TOUCH`、`TRUSTED`、`OWN_DISPLAY_GROUP`、`ALWAYS_UNLOCKED`、`OWN_FOCUS`、`STEAL_TOP_FOCUS_DISABLED`、`ROTATES_WITH_CONTENT`。
- **尺寸与 DPI 策略**：
  - `StageConfig.matchMainDisplay = true`（默认）时，实时查询主屏 `Display #0` 的逻辑宽高与 DPI，确保挂起前后渲染分辨率一致。
  - 关闭原生跟随后，支持 3 组预设、自定义宽高（360–4096，偶数对齐）与 DPI（120–640）以及单应用独立覆盖策略。
- **生命周期、冷启动与回收**：
  - 通过 `ActivityTaskManager` 将 `Display #0` 目标任务迁移到虚拟屏，或通过 `LAUNCH_PKG`（`allocateSlotForPendingLaunch` / `bindSlotOwner`）直接冷启动至新分配的虚拟屏槽位。
  - 支持 `RESUME_TASK` 一键重新唤起在虚拟屏内退后台的应用，避免误报 `FLAG_SECURE` 黑屏。
  - 维护 3 秒迁移宽限期与独立 `displayGroupId` 屏幕级 WakeLock / `PARTIAL_WAKE_LOCK`，并通过 `reapDeadSlots` 自动回收已彻底退出（`!isRunning && !visible`）的槽位。
  - 通过 `SurfaceLease`（`attachPreviewSurface` / `detachPreviewSurface` / `isLeaseActive`）在 `ImageReader` 与预览消费端（Direct Surface / H.264 编码器）之间安全切换输出 `Surface`。

---

## 3. `system_server` Hook 清单与跨版本适配（完整模式）

### 3.1 锁屏保活（`LockScreenKeepAliveHooks`）
- **`LogicalDisplayMapper.assignDisplayGroupIdLocked`**：修正 Android 16 QPR 下虚拟屏分组逻辑，确保 `VirtualStage-` 虚拟屏分配到独立 `DisplayGroup` / `PowerGroup`。
- **`PowerManagerService`**：拦截 `sleepPowerGroupLocked`、`dozePowerGroupLocked` 与 `isBeingKeptAwakeLocked`，阻止虚拟屏所属 `PowerGroup` 随主屏休眠。
- **`DisplayContent.shouldSleep` & `KeyguardController.updateKeyguardSleepToken`**：主屏锁屏期间保持虚拟屏处于唤醒与可渲染状态。
- **`DeviceIdleController` & `NetworkPolicyManagerService`**：为已挂起任务（及熄屏模式白名单）豁免 Doze 休眠与后台网络限制。
- **`HookExemptionPolicy` & `CoalescingRefreshScheduler`**：在系统锁外预计算白名单 UID，并对任务变更事件进行 200ms 尾沿合并刷新。

### 3.2 防切屏重建保护（`TaskRelaunchGuardHooks` & `RelaunchGuardPolicy`）
- **跨版本兼容**：
  - **Android 16（HyperOS 3）**：Hook `ActivityRecord.shouldRelaunchLocked`。
  - **Android 17（AOSP）**：Hook `com.android.server.wm.AppCompatRecreateOnConfigChangePolicy.shouldRelaunchLocked`（通过 `mActivityRecord` 解析目标任务与显示信息）。
- **关键稳定性处理**：
  - **包级私有反射**：沿父类链遍历 `getDeclaredMethod` / `getDeclaredField` 并缓存 `ConcurrentHashMap`。
  - **ART 去优化**：对 `ensureActivityConfiguration` 与 `updateReportedConfigurationAndSend` 执行 `deoptimize`，防止私有 `shouldRelaunchLocked` 被 ART 内联绕过。
  - **消除异步竞争**：在 `ATMS.moveRootTaskToDisplay` 持有 `mGlobalLock` 前同步探测 `DisplayManager`，并在 `shouldRelaunchLocked` 内通过内存直读 `ActivityRecord.mDisplayContent.mDisplayInfo.name` 兜底。

### 3.3 主动归还与 OEM 防冻结
- **`TaskReturnHooks`**：Hook `ActivityTaskManagerService.startActivityFromRecents`、`moveTaskToFront` 及 `ActivityStarter.recycleTask` / `computeLaunchParams`，从最近任务或桌面拉起已挂起应用时自动静默迁回 `Display #0` 并向 `StageDaemon` 发送 `REAP`。
- **`HyperOsKeepAliveHooks` / `ColorOsKeepAliveHooks`**：拦截 OEM 私有冻结与进程查杀管理类；在 AOSP 上相关类不存在时自动跳过。
- **`DisplayBlackoutController`**：通过 `DisplayControl` 与 `SurfaceControl.setDisplayPowerMode` 实现仅关闭主屏物理供电的兼容模式，带超时与低电量保护。

---

## 4. 预览流、远程输入与 Virtual ADB 链路

### 4.1 跨进程 Binder 直传 `Surface`（默认主力，零编解码）
- **服务端租约管理（`DirectSurfaceLeaseManager`）**：按 `displayId` 维护活跃租约并绑定调用方 `IBinder` `deathToken`，防止旧预览关闭误伤新预览；客户端异常退出时由 `IBinder.DeathRecipient` 自动归还 `ImageReader` 并释放服务端 `Surface`。
- **Shizuku 通道**：直接通过 `IStageUserService` 的 `attachPreviewSurface` / `detachPreviewSurface` / `queryPreviewSurfaceState` 传递 `Surface`。
- **Root 通道（`ExternalProviderCaller` → `DirectSurfaceProvider`）**：由于 `LocalSocket`/TCP 无法传递 `Surface`，App 先将单次 `(displayId, Surface, deathToken)` 存入 `DirectSurfaceProvider`（128-bit 随机 `nonce`、5s TTL、`INTERACT_ACROSS_USERS_FULL` 权限与 `{0, 1000, 2000}` UID 白名单），再经 `DIRECT_SURFACE_ATTACH` / `DIRECT_SURFACE_DETACH` / `DIRECT_SURFACE_QUERY` 通知 Root `StageDaemon` 主动调用 `IActivityManager.getContentProviderExternal` + `IContentProvider.call`（兼容 API 29/30/31+，`finally` 释放 holder）取回 `Surface`。
- **缓冲区尺寸保持（`DirectSurfacePreviewPlayer`）**：attach 前预查槽位分辨率并调用 `SurfaceTexture.setDefaultBufferSize(slotW, slotH)`，且在 `onSurfaceTextureAvailable` 与 `onSurfaceTextureSizeChanged` 中持续恢复，避免 `TextureView` 按视图尺寸覆盖 BufferQueue 导致竖屏裁剪或横屏异常；退出与 fallback 前通过 `NonCancellable` 确保完成 `detach`。

### 4.2 硬件 H.264 回退与 GPU 零拷贝缩放（`PSV1`）
- **编码与传输**：当直传不可用（如覆盖升级后旧版 Daemon 尚未重启或 ROM 限制）时，自动无感降级至 `H264PreviewService` + `H264StreamCodec`（`MediaCodec` `video/avc`），通过 `PSV1` 协议输出 SPS/PPS（`0x01`）、编码帧（`0x02`）与方向变更包（`0x03`）至 `H264PreviewPlayer`。
- **高分辨率缩放（`EglSurfaceScaler`）**：在独立 `HandlerThread` 上通过 `EGL14` + `SurfaceTexture` OES 纹理（双线性 / box2x2）将高分辨率虚拟屏（如 `3048×2032`）缩放到编码器上限（`1280×848`）。

### 4.3 JPEG 降级与缩略图（`PSF1`）
- **`FrameCaptureService` & `PreviewPacketCodec`**：当 H.264 不可用或拉取卡片缩略图时，通过 `PSF1` 协议按帧序去重发送 JPEG（`SNAPSHOT_BIN` / `PREVIEW_STREAM`）。注：Direct Surface 或 H.264 预览打开期间会接管唯一输出 `Surface`，暂时卸下 `ImageReader`。

### 4.4 远程触控、文字与按键注入
- **`InputInjectionService` & `PointerTracker`**：通过 `InputManagerGlobal.injectInputEvent` 与 `InputEvent.setDisplayId(int)` 将触控、按键和 ASCII 文字（`INPUT_TEXT`）注入目标 `VirtualDisplay`。`DaemonClient.InputSession` 通过 `INPUT_STREAM <displayId>` 发送 `T` / `K` / `R` 指令。
- **`PreviewInputMapper` & `PreviewUi`**：完成 Compose 指针坐标与虚拟屏逻辑坐标映射，支撑卡片弹窗与沉浸式全屏预览（Unicode 文本通过剪贴板 + `KEYCODE_PASTE` 注入）。

### 4.5 后台自动化桥接（Virtual ADB Bridge，多屏多端口）
- **`VirtualAdbBridgeManager`、`VirtualAdbServer` & `VirtualAdbCommandRouter`**：管理 1 个按需主监听（默认 `127.0.0.1:5556`，可选局域网）与最多 4 个独立虚拟屏端口监听（`ADB_BIND <displayId> [port]` / `ADB_UNBIND <displayId>`），共用有界线程池（client `2..16` / stream `2..32`）。在 `bind(...)` 前使用 `new ServerSocket()` + `setReuseAddress(true)`，配合 5s 看门狗 `retryIfNeeded` 自动重试并在虚拟屏销毁时回收绑定。
- **`VirtualAdbBridgeAdapter` & `AdbAutoBindCoordinator`**：为独立端口隔离固定 `displayId` 后端（不抢占或新建其他槽位）；`AdbAutoBindCoordinator` 读取 `AppAutomationConfig`（`virtualstage_automation_config`），在应用挂起时自动绑定固定或动态端口，同时在当前虚拟屏存活期内尊重用户的手动 `ADB_UNBIND`。
- 支持 `shell_v2`、零 Bitmap 拷贝 `screencap | gzip -1`（`RawWithGzip`）、内存 `sync:` 与 `MaaTouch` / `input` 注入，拦截任意系统 Shell 执行（`su` 返回退出码 `126`）。

---

## 5. 目录结构与测试覆盖

```text
VirtualStage/
├── app/
│   ├── build.gradle.kts                 # 构建配置、Git 版本与 HOOK_CONTENT_HASH 计算
│   ├── proguard-rules.pro               # R8 规则（保留 Xposed / Daemon / DirectSurfaceProvider / Shizuku 入口）
│   └── src/
│       ├── main/
│       │   ├── aidl/com/virtualstage/daemon/
│       │   │   └── IStageUserService.aidl
│       │   ├── java/com/virtualstage/
│       │   │   ├── MainActivity.kt
│       │   │   ├── daemon/              # StageDaemon、StageUserService、ShizukuBridge、DaemonClient、
│       │   │   │                        # DaemonTransport、Backend{LifecycleManager,SwitchCoordinator}、ConfigRepository、
│       │   │   │                        # DaemonSocketServer、DaemonSettingsBridge、TaskMigrationController、
│       │   │   │                        # Task{StagingFilter,UnstageCoordinator}、DeviceBatteryReader、VirtualDisplayPool、
│       │   │   │                        # DirectSurface{Bridge,LeaseManager,Provider,State}、ExternalProviderCaller、
│       │   │   │                        # EglSurfaceScaler、H264/JPEG、InputInjection、AdbAutoBindCoordinator、
│       │   │   │                        # VirtualAdb{BridgeManager,BridgeAdapter,Server,CommandRouter,ProtocolHelper}
│       │   │   ├── hook/                # LockScreenKeepAliveHooks、TaskRelaunchGuardHooks、TaskReturnHooks、
│       │   │   │                        # HyperOsKeepAliveHooks、ColorOsKeepAliveHooks、DisplayBlackoutController
│       │   │   ├── model/               # StageModels、StageResult、AppAutomationConfig、ConfigBackupCodec、
│       │   │   │                        # DaemonLoopbackAuth、HookContractModels
│       │   │   ├── receiver/            # BootCompletedReceiver、StageNotification{ActionReceiver,Formatter,Helper}
│       │   │   ├── service/             # FloatingPreview{Service,StreamController,Math,Preferences,TouchMode}、
│       │   │   │                        # FloatingOverlay{ViewHolder,Gestures}、快捷磁贴
│       │   │   ├── ui/                  # ConsoleTab（+ ui/console/）、AppsTab、RulesTab（+ ui/rules/）、
│       │   │   │                        # PreviewUi（+ ui/preview/）、ExpressiveControls、DirectSurfacePreviewPlayer、
│       │   │   │                        # H264PreviewPlayer、SingleFlightRefreshRunner、BackendModeSwitchPolicy
│       │   │   └── util/                # RootShellExecutor、SuHelper、AppLocaleHelper、DiagnosticReportCollector、UpdateChecker
│       │   └── resources/META-INF/xposed/
│       └── test/java/com/virtualstage/  # 49 组 / 189 项 JVM 单测（覆盖守护进程、自动绑定、Binder 直传、
│                                        # 多屏 Virtual ADB、Hook、模型与 UI 策略）
└── tools/probe/                         # 辅助测试探针应用（ProbeActivity）
```

---

## 手动清理与排障命令

若无法打开应用或需要手动排查 `StageDaemon` / `system_server` 状态，可通过 ADB 执行以下只读检查或清理命令：

```bash
# 查看当前 system_server 信标与全局配置
adb shell settings get global virtualstage_beacon
adb shell settings get global virtualstage_config
adb shell settings get global virtualstage_automation_config

# 查看 StageDaemon / Shizuku UserService 进程与日志
adb shell "su -c 'ps -ef | grep -i virtualstage | grep -v grep'"
adb logcat -d -s VirtualStage-Daemon:V VirtualStage-Direct:V VirtualStage-H264:V VirtualStage-Shizuku:V

# 查看最新 LSPosed 模块日志中的 VirtualStage-Hook 输出
adb shell "su -c 'ls -t /data/adb/lspd/log/modules_*.log | head -n 1 | xargs grep VirtualStage-Hook'"

# 若已卸载应用但需手动终止守护进程或清理 Settings.Global 键值
adb shell "su -c 'pkill -f com.virtualstage.daemon.StageDaemon || true'"
adb shell "su -c 'settings delete global virtualstage_config; settings delete global virtualstage_beacon'"
```

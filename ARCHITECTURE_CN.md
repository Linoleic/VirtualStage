# VirtualStage — 架构与技术参考

[English](ARCHITECTURE.md) | [简体中文](ARCHITECTURE_CN.md) | [← 返回 README](README_CN.md)

本文档面向开发者与贡献者，说明 `VirtualStage` 的模块元数据、三进程协同模型、虚拟屏调度、`system_server` Hook 实现、预览/输入链路、目录结构以及手动清理排障命令。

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

## 1. 三进程协同架构

`VirtualStage` 将系统级窗口/电源拦截、特权虚拟屏管理与用户界面拆分为三个职责隔离的进程：

```mermaid
flowchart LR
    App["App UI (Compose M3)<br/>io.github.linoleic.virtualstage"]
    Daemon["StageDaemon (Root app_process)<br/>@virtualstage_daemon_v1"]
    Sys["system_server Hook<br/>VirtualStageModule"]

    App -- "LocalSocket (PSV1 / PSF1 / INPUT_STREAM / 控制命令)" --> Daemon
    App -- "Settings.Global (virtualstage_config) + 广播" --> Sys
    Sys -- "Settings.Global (virtualstage_beacon)" --> App
    Sys -- "LocalSocket (STAGE_TASK / REAP)" --> Daemon
```

### 各进程职责边界
- **App UI（`MainActivity` / `MainViewModel`）**：通过 `DaemonClient` 与守护进程交互；读写 `Settings.Global` 中的 `virtualstage_config`（无 `WRITE_SECURE_SETTINGS` 时通过 `RootShellExecutor` 兜底）；监听并读取 `system_server` 写入的 `virtualstage_beacon` 状态信标。
- **Root 守护进程（`StageDaemon`）**：由 App 通过 `su` 以 `CLASSPATH=<apk> /system/bin/app_process /system/bin com.virtualstage.daemon.StageDaemon` 拉起，监听抽象命名空间 `LocalSocket` `@virtualstage_daemon_v1`，按连接对端 UID 鉴权（仅允许 `0`、自身 UID 与目标 App UID）。`PING` 返回当前 `apkPath`（`CLASSPATH`），当 `DaemonClient.ensureDaemonRunning` 检测到版本路径不一致且无活跃挂起任务时，自动触发 `SHUTDOWN` 并热启动新版守护进程。
- **`system_server` 模块（`VirtualStageModule`）**：通过 `libxposed`（API 101–102）注入系统框架，不加载到第三方目标应用。所有 Hook 均启用 `ExceptionMode.PROTECTIVE` 并配合 ART `deoptimize`，并通过 `BuildConfig.HOOK_CONTENT_HASH`（对 `hook/` 目录与 `StageModels.kt` 计算 SHA-256 前 12 位）在控制台检测系统侧代码是否需要重启同步。

---

## 2. 隔离虚拟屏引擎（`VirtualDisplayPool`）

- **虚拟屏标志位**：按需创建带有以下隔离属性的 `VirtualDisplay`（并在 API 30–33 上提供兼容降级）：
  - `VIRTUAL_DISPLAY_FLAG_PUBLIC`、`OWN_CONTENT_ONLY`、`SUPPORTS_TOUCH`、`TRUSTED`、`OWN_DISPLAY_GROUP`、`ALWAYS_UNLOCKED`、`OWN_FOCUS`、`STEAL_TOP_FOCUS_DISABLED`、`ROTATES_WITH_CONTENT`。
- **尺寸与 DPI 策略**：
  - `StageConfig.matchMainDisplay = true`（默认）时，实时查询主屏 `Display #0` 的逻辑宽高与 DPI，确保挂起前后渲染分辨率一致。
  - 关闭原生跟随后，支持 3 组预设或自定义宽高（360–4096，偶数对齐）与 DPI（120–640）。
- **生命周期与回收**：
  - 通过 `ActivityTaskManager` 将 `Display #0` 目标任务迁移到目标 `VirtualDisplay`。
  - 维护 3 秒迁移宽限期与独立 `displayGroupId` 屏幕级 WakeLock / `PARTIAL_WAKE_LOCK`。
  - 当任务返回主屏或进程结束时，通过 `REAP` 命令与周期性 `reapDeadSlots` 释放空闲 `VirtualDisplay` 与解码/采集资源。

---

## 3. `system_server` Hook 清单与跨版本适配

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
  - **包级私有反射**：沿父类链遍历 `getDeclaredMethod` / `getDeclaredField` 并缓存 `ConcurrentHashMap`，解决 Android 16 上 `ActivityRecord.getDisplayId()` / `getTask()` 等包级私有成员无法通过 `getMethod` 获取的问题。
  - **ART 去优化**：对 `ensureActivityConfiguration` 与 `updateReportedConfigurationAndSend` 执行 `deoptimize`，防止私有 `shouldRelaunchLocked` 被 ART 内联绕过。
  - **消除异步竞争**：在 `ATMS.moveRootTaskToDisplay` 持有 `mGlobalLock` 前同步探测 `DisplayManager`（避免在锁内做跨服务 IPC），并在 `shouldRelaunchLocked` 内通过内存直读 `ActivityRecord.mDisplayContent.mDisplayInfo.name` 兜底，消除 `DisplayListener` 异步回调晚于窗口迁移窗口的问题。

### 3.3 主动归还与 OEM 防冻结
- **`TaskReturnHooks`**：Hook `ActivityTaskManagerService.startActivityFromRecents`、`moveTaskToFront` 及 `ActivityStarter.recycleTask` / `computeLaunchParams`，从最近任务或桌面拉起已挂起应用时自动将其迁回 `Display #0` 并向 `StageDaemon` 发送 `REAP`。
- **`HyperOsKeepAliveHooks`**：拦截 `GreezeManagerService`、`PowerFrozenManager`、`AppPowerResourceManager` 与 `ProcessKiller`；在 AOSP 上相关类不存在时自动跳过。
- **`DisplayBlackoutController`**：通过 `DisplayControl` 与 `SurfaceControl.setDisplayPowerMode` 实现仅关闭主屏物理供电的兼容模式，带超时与低电量保护。

---

## 4. 预览流与远程输入链路

### 4.1 硬件 H.264 与 GPU 零拷贝缩放（`PSV1`）
- **编码与传输**：`H264PreviewService` + `H264StreamCodec` 创建 `MediaCodec`（`video/avc`）输入 `Surface`，通过自定义 `PSV1` 二进制协议输出 SPS/PPS（`0x01`）、编码帧（`0x02`）与方向变更包（`0x03`），客户端 `H264PreviewPlayer` 绑定 `TextureView` 硬解渲染。
- **高分辨率缩放（`EglSurfaceScaler`）**：当虚拟屏原生尺寸高于编码输出上限（例如 `3048×2032` 缩放到 `1280×848`）时，不再直接将小尺寸 `MediaCodec` `Surface` 绑定到 `VirtualDisplay`（否则 SurfaceFlinger 1:1 投影会导致只截取左上角）。而是由独立 `HandlerThread` 上的 `EGL14`（`EGL_RECORDABLE_ANDROID`）+ `SurfaceTexture` OES 纹理做双线性缩放后再送入编码器；退出时严格按 `detachPreviewSurface` → `scaler.release()` → `codec.stop()/release()` → `inputSurface.release()` 顺序释放。

### 4.2 JPEG 降级与缩略图（`PSF1`）
- **`FrameCaptureService` & `PreviewPacketCodec`**：当 H.264 编码器不可用或拉取卡片缩略图时，使用共享 `PSF1` 协议按帧序去重发送 JPEG（`SNAPSHOT_BIN` / `PREVIEW_STREAM`）。未打开预览时零编码功耗。

### 4.3 远程触控与返回键注入
- **`InputInjectionService` & `PointerTracker`**：通过 `InputManagerGlobal.injectInputEvent` 与 `InputEvent.setDisplayId(int)` 将触控和按键精准注入目标 `VirtualDisplay`。`DaemonClient.InputSession` 通过 `INPUT_STREAM <displayId>` 长连接发送 `T <action> <pointerId> <x> <y>`、`K <keyCode>` 与 `R` 重置指令。
- **`PreviewInputMapper`**：在 Compose 预览区域内将 `PointerInputChange` 的显示坐标按当前逻辑宽高与旋转方向映射到虚拟屏坐标系。

---

## 5. 目录结构与测试覆盖

```text
VirtualStage/
├── app/
│   ├── build.gradle.kts                 # 构建配置、Git 版本与 HOOK_CONTENT_HASH 计算
│   ├── proguard-rules.pro               # R8 规则（保留 Xposed / Daemon / Receiver / ViewModel 入口）
│   └── src/
│       ├── main/
│       │   ├── java/com/virtualstage/
│       │   │   ├── MainActivity.kt
│       │   │   ├── daemon/              # StageDaemon、VirtualDisplayPool、EglSurfaceScaler、H264/JPEG、InputInjection
│       │   │   ├── hook/                # LockScreenKeepAliveHooks、TaskRelaunchGuardHooks、TaskReturnHooks、HyperOsKeepAliveHooks 等
│       │   │   ├── model/StageModels.kt
│       │   │   ├── receiver/BootCompletedReceiver.kt
│       │   │   ├── service/             # QuickStageTileService、StageTileService
│       │   │   ├── ui/                  # ConsoleTab、AppsTab、RulesTab、PreviewUi、H264PreviewPlayer、DiagnosticLogsDialog 等
│       │   │   └── util/                # RootShellExecutor、SuHelper、AppLocaleHelper、DiagnosticReportCollector
│       │   └── resources/META-INF/xposed/
│       └── test/java/com/virtualstage/  # JVM 单测：DaemonCommandParserTest、H264StreamCodecTest、PointerTrackerTest、
│                                        # VirtualDisplayPoolTest、CoalescingRefreshSchedulerTest、HookExemptionPolicyTest、
│                                        # RelaunchGuardPolicyTest、StageModelsTest、ModuleStatusIndicatorTest、PreviewInputMapperTest
└── tools/probe/                         # 辅助测试探针应用（ProbeActivity：触控、返回回调、横竖屏切换诊断）
```

---

## 手动清理与排障命令

若无法打开应用或需要手动排查 `StageDaemon` / `system_server` 状态，可通过 ADB 执行以下只读检查或清理命令：

```bash
# 查看当前 system_server 信标与全局配置
adb shell settings get global virtualstage_beacon
adb shell settings get global virtualstage_config

# 查看 StageDaemon 进程与日志
adb shell "su -c 'ps -ef | grep StageDaemon | grep -v grep'"
adb logcat -d -s VirtualStage-Daemon:V

# 查看最新 LSPosed 模块日志中的 VirtualStage-Hook 输出
adb shell "su -c 'ls -t /data/adb/lspd/log/modules_*.log | head -n 1 | xargs grep VirtualStage-Hook'"

# 若已卸载应用但需手动终止守护进程或清理 Settings.Global 键值
adb shell "su -c 'pkill -f com.virtualstage.daemon.StageDaemon || true'"
adb shell "su -c 'settings delete global virtualstage_config; settings delete global virtualstage_beacon'"
```

# PhantomStage

**PhantomStage**（`0.1.0-alpha` · `io.github.linoleic.phantomstage`）是一款基于 **Root + LSPosed（Modern Xposed API / libxposed）** 的 Android 后台虚拟屏挂机工具。  
无需 Hook 目标应用，只需将模块作用于**系统框架（`android`）**，即可将运行中的任务转移到隔离虚拟屏（`VirtualDisplay`）继续渲染与运行，同时支持主屏正常锁屏、仅熄灭物理屏以及虚拟屏画面实时预览。

---

## 核心功能

### 1. 多路隔离虚拟屏引擎（`StageDaemon`）
- 以 Root `app_process` 常驻运行，通过校验对端 UID 的 `@phantomstage_daemon_v1` `LocalSocket` 与 App 和系统框架通信。
- 按需创建带有独立 `DisplayGroup`、独立焦点与防窃取焦点的隔离 `VirtualDisplay`（`PUBLIC` / `OWN_CONTENT_ONLY` / `SUPPORTS_TOUCH` / `TRUSTED` / `OWN_DISPLAY_GROUP` / `ALWAYS_UNLOCKED` / `OWN_FOCUS` / `STEAL_TOP_FOCUS_DISABLED`）。
- 支持多任务独立虚拟屏分配、空槽位与归还后的自动回收（`REAP` / `reapDeadSlots`），并按需持有 `PARTIAL_WAKE_LOCK` 与虚拟屏屏幕级 WakeLock。

### 2. 真实锁屏持续挂机（主模式）
通过 `LockScreenKeepAliveHooks` 在 `system_server` 内提供真实锁屏保活能力：
- 修正 Android 16 QPR 下 `LogicalDisplayMapper.assignDisplayGroupIdLocked` 分组逻辑，确保虚拟屏分配到非默认的独立 `DisplayGroup` / `PowerGroup`。
- 拦截 `PowerManagerService.sleepPowerGroupLocked`、`dozePowerGroupLocked` 与 `isBeingKeptAwakeLocked`，避免虚拟屏随主屏进入休眠或 Doze。
- 拦截 `DisplayContent.shouldSleep` 与 `KeyguardController.updateKeyguardSleepToken`，使主屏锁屏时虚拟屏上的应用依然保持激活与渲染。
- 在 `DeviceIdleController` 与 `NetworkPolicyManagerService` 中自动豁免已挂起 UID / 包名的 Doze 休眠与后台网络限制。
- 支持「白名单应用在前台时按电源键自动转入虚拟屏并锁屏」及「切离白名单应用时自动挂起（`autoStageOnLeave`）」。

### 3. 最近任务与桌面图标主动返回
通过 `TaskReturnHooks`（Hook `ActivityTaskManagerService.startActivityFromRecents`、`moveTaskToFront` 及 `ActivityStarter.recycleTask`），当你从系统**最近任务**或**桌面图标**主动拉起已挂起的应用时，自动将该任务迁回主屏 `Display #0` 并通知 Daemon 立即回收空闲虚拟屏槽位。

### 4. HyperOS / MIUI 专项防冻结保护
通过 `HyperOsKeepAliveHooks` 拦截 `GreezeManagerService`（Millet）、`PowerFrozenManager`、`AppPowerResourceManager` 与 `ProcessKiller` 对已挂起及熄屏白名单应用的冻结、电源资源释放和后台查杀；在 AOSP / Pixel 设备上相关类不存在时会自动跳过。

### 5. 仅熄灭物理屏（兼容模式）
通过 `DisplayBlackoutController` 在 `system_server` 内调用 `DisplayControl` 与 `SurfaceControl.setDisplayPowerMode`，在不让 `PowerManagerService` 进入深度休眠的情况下单独关闭主物理屏显示供电，并提供超时自动亮屏、低电量自动亮屏与 5 秒息屏安全测试。（开启「按电源键自动挂起并锁屏」时优先走锁屏持续挂机路径。）

### 6. 指定虚拟屏画面捕获与实时预览
- `StageDaemon` 通过 4 缓冲 `ImageReader` + `FrameHolder` 仅保留最新帧引用，未打开预览时零编码功耗，且支持静止画面首帧即时抓取。
- 基于共享 `PSF1` 二进制帧协议（`PreviewPacketCodec`），提供带帧序去重的增量缩略图（`SNAPSHOT_BIN`）与流式实时预览（`PREVIEW_STREAM`）。
- 控制台挂起卡片内嵌可点击的实时缩略图，点开可查看实时画面、分辨率/实测 FPS/帧序号遥测，支持暂停/继续与一键归还主屏。

### 7. 控制面板与快捷设置磁贴
- 基于 Jetpack Compose Material 3 的响应式界面，支持平板双栏（`NavigationRail`）与手机单栏（`NavigationBar`），内置中英文资源。
- 提供**控制台**（状态信标、服务启停、挂起任务预览/归还、主屏任务手动挂起、5 秒息屏测试与高级诊断）、**白名单**（搜索、过滤与系统应用切换）及**规则设置**（策略开关、安全阈值、4 套虚拟屏分辨率/DPI 预设）。
- 内置「一键挂机（`QuickStageTileService`）」与「物理息屏（`StageTileService`）」系统快捷设置磁贴，以及开机自启接收器（`BootCompletedReceiver`）。

---

## 环境要求

- **系统版本**：Android 11 及以上（`minSdk 30`，`compileSdk` / `targetSdk 36`）
- **Root 权限**：用于拉起 `StageDaemon` 守护进程及全局配置写入兜底
- **LSPosed 环境**：支持 Modern Xposed API（`libxposed` 101+），模块作用域仅需勾选 **系统框架（`android`）**

---

## 快速使用

1. 安装 `PhantomStage` APK，在 LSPosed 中启用模块并勾选 **系统框架** 作用域。
2. **重启设备**使 `system_server` Hook 加载生效。
3. 打开应用授予 Root 权限，确认控制台显示「框架已注入」与「后台服务正常」。
4. 在 **白名单** 中勾选需要后台挂机的应用，在 **规则设置** 中按需调整挂机策略与虚拟屏尺寸。
5. 当白名单应用位于前台时按下电源键即可转入虚拟屏并锁屏，或通过主屏列表 / 快捷磁贴手动挂起；点击卡片缩略图或「预览」按钮可随时查看虚拟屏画面，点击「归还主屏」或从最近任务/桌面点回即可恢复到主屏。

---

## 项目结构

```text
PhantomStage/
├── app/
│   ├── build.gradle.kts                 # 主模块配置与 Git HOOK_BUILD_ID 生成
│   └── src/
│       ├── main/
│       │   ├── java/com/phantomstage/
│       │   │   ├── MainActivity.kt      # Compose 主界面与状态刷新调度
│       │   │   ├── daemon/              # StageDaemon（Root 守护进程）与 DaemonClient
│       │   │   ├── hook/                # system_server Hook 与息屏控制器
│       │   │   ├── model/               # StageConfig / StageBeacon / PreviewPacketCodec
│       │   │   ├── receiver/            # BootCompletedReceiver 开机唤醒
│       │   │   ├── service/             # QuickStageTileService / StageTileService 磁贴
│       │   │   ├── ui/                  # 控制台、白名单、规则设置、预览弹窗与主题
│       │   │   └── util/                # RootShellExecutor / SuHelper
│       │   ├── res/                     # 中英双语字符串、矢量图标与主题资源
│       │   └── resources/META-INF/xposed/
│       └── test/                        # JVM 单元测试（StageModelsTest）
└── tools/probe/                         # 辅助测试探针应用（com.phantomstage.probe / ProbeActivity）
```

---

## 从源码构建

- **环境**：JDK 17、Android SDK（API 36）
- **构建与单测**：
  ```bash
  ./gradlew :app:testDebugUnitTest :app:assembleDebug
  ```
- **Windows 提示**：若在本机遇到 Gradle Daemon IPv6 锁通信异常，可附加 `-Djava.net.preferIPv4Stack=true` 执行构建。
- **签名与开源协议**：`release` 构建优先读取根目录 `keystore.properties`（模板见 [keystore.properties.example](keystore.properties.example)），未配置时自动回退到 `debug` 签名；项目采用 [GPL-3.0](LICENSE) 开源协议。

---

## 注意事项

- 只要修改了 `hook/` 包下的 `system_server` 代码并重新安装 APK，就必须**重启设备**才能加载最新 Hook（控制台若检测到 `buildId` 与系统端不一致也会主动提示）；若只改动了 `StageDaemon` 或 App UI，重启后台服务即可生效。
- 从系统最近任务直接拉起处于虚拟屏中的任务时，由于涉及跨 `Display` 重挂载，当前可能不会触发系统默认的缩放过渡动画。

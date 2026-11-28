# Changelog

<!--
Release notes are generated from the matching `## vX.Y.Z` section, verbatim.
-->

## v0.1.0-beta - 2026-11-28

**中文**

### 新增

- 防切屏重建保护（`TaskRelaunchGuardHooks`）：在 Android 16（`ActivityRecord.shouldRelaunchLocked`）与 Android 17（`AppCompatRecreateOnConfigChangePolicy.shouldRelaunchLocked`）上拦截任务跨虚拟屏迁移时的 Activity 重建，避免 Unity 等游戏挂起或归还时崩溃重启。
- 60fps 硬件 H.264 实时预览与 GPU 零拷贝缩放（`H264PreviewService`、`H264PreviewPlayer`、`EglSurfaceScaler`）：基于 `PSV1` 协议输出高帧率低延迟画面，高分辨率虚拟屏自动走 OpenGL ES 双线性缩放，编码器不可用时自动回退 `PSF1` JPEG。
- 预览多点触控与返回键注入（`InputInjectionService`、`PointerTracker`、`PreviewInputMapper`）：支持在预览弹窗内直接点击、滑动与发送返回键，并支持横竖屏动态旋转同步。
- 虚拟屏尺寸策略升级：默认跟随主屏原生分辨率与 DPI（解决明日方舟等游戏归还主屏后战斗画面分辨率不恢复的问题），精简 3 组常用预设，并新增自定义宽高/DPI 弹窗（含一键 50% 主屏尺寸辅助）。
- Material 3 Expressive 主题升级、平板双栏自适应导航与诊断报告一键导出（`DiagnosticReportCollector`）。
- `StageDaemon` 版本自检与自动热升级：在无挂起任务时自动重启替换与当前 APK 路径不一致的旧守护进程。

### 修复与改进

- 修复 Android 16 HyperOS 3 上 `ActivityRecord.getDisplayId` / `getTask` 等包级私有方法反射失败，以及 `ensureActivityConfiguration` / `updateReportedConfigurationAndSend` ART 内联导致拦截失效的问题，并消除 `DisplayListener` 异步延迟引起的竞争窗口。
- 修复高分辨率虚拟屏直接绑定低分辨率编码 `Surface` 时仅截取左上角画面的显示异常。
- 将 `module.prop` 与 `xposed_update.json` 的更新检查地址迁移至 `main` 分支，补充 Release 签名与 R8 规则加固。

**English**

### Added

- Activity relaunch guard (`TaskRelaunchGuardHooks`): suppresses unwanted Activity recreation during VirtualDisplay staging/unstaging on Android 16 (`ActivityRecord.shouldRelaunchLocked`) and Android 17 (`AppCompatRecreateOnConfigChangePolicy.shouldRelaunchLocked`), preventing Unity/game crashes and restarts.
- 60fps hardware H.264 live preview with zero-copy GPU downscaling (`H264PreviewService`, `H264PreviewPlayer`, `EglSurfaceScaler`) over `PSV1`, with automatic fallback to `PSF1` JPEG streaming.
- Multi-touch and Back key injection (`InputInjectionService`, `PointerTracker`, `PreviewInputMapper`) with dynamic orientation sync inside the preview dialog.
- Native-first VirtualDisplay sizing: defaults to matching Display 0 native resolution & DPI (preventing mid-battle resolution loss when returning to the main screen), plus 3 presets and a custom W×H×DPI dialog with a 50% main-screen shortcut.
- Material 3 Expressive UI refresh, adaptive rail/bar navigation, and one-tap diagnostic report export (`DiagnosticReportCollector`).
- Automatic idle `StageDaemon` hot-upgrade when the running daemon's `CLASSPATH` differs from the installed APK.

### Fixed & Improved

- Fixed package-private reflection (`getDisplayId` / `getTask`), ART inlining (`ensureActivityConfiguration` / `updateReportedConfigurationAndSend`), and the async `DisplayListener` race in `TaskRelaunchGuardHooks` / `TaskReturnHooks`.
- Fixed top-left cropping in H.264 preview on high-resolution VirtualDisplays via OpenGL ES OES bilinear scaling.
- Migrated `module.prop` and `xposed_update.json` update URLs to the `main` branch and hardened release signing / R8 rules.

## v0.1.0-alpha - 2026-11-25

**中文**

### 新增

- 多路隔离虚拟屏引擎（`StageDaemon` / `VirtualDisplayPool`）：支持按需创建独立 `DisplayGroup` 与独立焦点的 `VirtualDisplay`，并支持基于 `PSF1` 协议的缩略图抓取与实时流式预览。
- 真实锁屏持续挂机（`LockScreenKeepAliveHooks`）：主屏熄屏锁屏时保持虚拟屏 `PowerGroup` 与 `DisplayContent` 唤醒，并豁免已托管应用的 Doze 与后台网络限制。
- 最近任务与桌面图标主动返回（`TaskReturnHooks`）：从最近任务或桌面图标重新打开已托管应用时，自动将任务迁回主屏并回收空闲虚拟屏槽位。
- HyperOS / MIUI 专项防冻结保护（`HyperOsKeepAliveHooks`）：拦截 `GreezeManagerService`、`PowerFrozenManager`、`AppPowerResourceManager` 与 `ProcessKiller`。
- 物理屏假熄屏兼容模式（`DisplayBlackoutController`）：支持单独关闭主物理屏显示供电、超时自动恢复与低电量保护。
- 控制台、白名单与规则设置界面（Jetpack Compose Material 3）以及双快捷设置磁贴。

### 修复与改进

- 修复 Android 11–13（API 30–33）`VirtualDisplay` 创建兼容性与全量 Lint 错误。
- 修复外接显示器 / 投屏等非 PhantomStage 副屏被误判为已托管屏幕的问题。
- 优化冻结 Hook 豁免逻辑，预先计算白名单 UID 并按目标方法返回类型动态返回安全默认值。
- 修复 `ActivityStarter.computeLaunchParams` 与 `recycleTask` 在归还任务时的显示区域竞争，以及任务状态合并刷新的丢尾问题。
- 为所有 `system_server` Hook 启用 `ExceptionMode.PROTECTIVE` 并增加 `hook/` 源码 SHA-256 指纹校验。

**English**

### Added

- Multi-slot isolated VirtualDisplay engine (`StageDaemon` / `VirtualDisplayPool`) with per-display `DisplayGroup`, focus isolation, and `PSF1` binary thumbnail/live preview streaming.
- True lock-screen keep-alive (`LockScreenKeepAliveHooks`): keeps staged `PowerGroup` and `DisplayContent` awake while Display 0 sleeps behind Keyguard, and exempts staged apps from Doze and background network restrictions.
- Task return hooks (`TaskReturnHooks`): automatically reparents staged tasks back to Display 0 when resumed from Recents or the launcher.
- HyperOS / MIUI keep-alive hooks (`HyperOsKeepAliveHooks`) for `GreezeManagerService`, `PowerFrozenManager`, `AppPowerResourceManager`, and `ProcessKiller`.
- Physical display blackout mode (`DisplayBlackoutController`) with safety timeout and low-battery guard.
- Compose Material 3 console, whitelist, rules UI, and Quick Settings tiles.

### Fixed & Improved

- Added API 30–33 `VirtualDisplay` compatibility fallback and resolved all Android Lint errors.
- Scoped staged-display detection strictly to `PhantomStage-` virtual displays so external/cast displays are never misclassified.
- Precomputed whitelist UIDs outside system locks and matched HyperOS hook return values to target method return types.
- Fixed `ActivityStarter.computeLaunchParams` / `recycleTask` display-area reparenting race and added trailing-edge coalescing refresh.
- Enabled `ExceptionMode.PROTECTIVE` across `system_server` hooks and added `HOOK_CONTENT_HASH` SHA-256 verification.

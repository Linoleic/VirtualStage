# Changelog

<!--
Release notes are generated from the matching `## vX.Y.Z` section, verbatim.
-->

## v0.2.0 - 2026-12-01

**中文**

- **实时资源监控、挂机历史与独立静音**：挂起任务卡片实时展示 CPU、内存（PSS）、网络流量、FPS 与持续时长；支持一键记录与查看历史挂机统计摘要；支持按任务或全局独立静音（挂起时自动静音，归还主屏后自动恢复）。
- **过热 / 低电量安全保护与单应用独立预设**：新增电池过热阈值（35–60°C，连续两次超限触发）与非充电低电量自动归还保护及系统通知提醒；支持为任意应用配置独立的静音、切出自动挂起与虚拟屏分辨率/DPI 预设，应用列表采用两段式分栏卡片并直接展示预设摘要。
- **全局悬浮小窗预览（PiP）**：支持从控制台或通知栏一键弹出全局悬浮窗预览（1280p / 5500kbps H.264 硬件编码，带 JPEG 自动回退）；`EglSurfaceScaler` 新增 2×2 GPU 超采样缩放提升文字清晰度；支持拖动、3 档尺寸切换、双击归还主屏、触控穿透开关及贴边折叠悬浮球。
- **分组常驻通知栏快捷控制**：有应用挂起时在通知栏展示实时资源汇总（收起显示汇总与熄屏/全部静音/全部归还，展开显示各应用独立的悬浮小窗/静音/归还按钮）；新增 Android 13+ 首次自动请求通知权限与设置页权限引导。
- **更多实用功能与体验优化**：新增 `FLAG_SECURE` 防截屏黑屏提示、JSON 配置导出与导入恢复、应用内检查更新；拆分 Hook 内容哈希契约减少无 Hook 变动时的重启提示；优化横竖屏自适应缩略图、可折叠兼容模式卡片，并在恢复默认规则时保留已选应用与独立预设。

**English**

- **Live Resource Telemetry, Session History & Per-App Muting**: Staged task cards display live CPU, RAM (PSS), network traffic, FPS, and session duration; adds persisted session history summaries; supports per-task and global audio muting while staged with automatic restore on return.
- **Thermal / Low-Battery Safety Guards & Per-App Presets**: Adds battery thermal protection (35–60°C, 2-tick hysteresis) and non-charging low-battery auto-unstage with safety alert notifications; adds per-app mute, auto-stage-on-leave, and VirtualDisplay resolution/DPI overrides using a two-target split row with inline preset summaries.
- **Global Floating PiP Preview**: Launch a system-wide floating preview window from the Console or ongoing notification (1280p / 5500 kbps H.264 with JPEG fallback); `EglSurfaceScaler` adds 2×2 GPU box-filter downscaling for sharper text; supports drag, 3 size presets, double-tap return, optional touch-through toggle, and edge-snapped bubble collapse.
- **Grouped Ongoing Notification Quick Controls**: Shows a grouped ongoing notification while apps are staged (collapsed summary with Blackout / Mute All / Return All, expanded per-app Floating PiP / Mute / Return actions); adds automatic Android 13+ notification permission request and in-app guidance.
- **Additional Utilities & UX Polish**: Adds `FLAG_SECURE` protected-content preview hints, JSON config backup/restore, and in-app update checking; splits the hook-content-hash contract to avoid unnecessary reboot prompts; adds aspect-aware thumbnails, a collapsible compatibility card, and preset preservation when resetting rules.

## v0.1.0-beta - 2026-11-28

**中文**

首个公开测试版本，作为 `VirtualStage` 的功能基线发布：

- **多路隔离虚拟屏引擎（`StageDaemon` / `VirtualDisplayPool`）**：以 Root `app_process` 常驻并通过校验对端 UID 的 `@virtualstage_daemon_v1` `LocalSocket` 通信；支持独立 `DisplayGroup` / 焦点与防窃取焦点、`ROTATES_WITH_CONTENT` 动态旋转、3 秒迁移宽限、空闲槽位自动回收（`REAP`），以及应用升级且无挂起任务时的守护进程自动热替换。
- **虚拟屏分辨率与 DPI 策略**：默认跟随主屏原生分辨率与 DPI（避免游戏挂起后渲染分辨率退化），同时提供 3 组常用预设与自定义宽高/DPI 弹窗（内置一键填充主屏 50% 尺寸）。
- **真实锁屏持续挂机（`LockScreenKeepAliveHooks`）**：修复 Android 16 QPR `LogicalDisplayMapper.assignDisplayGroupIdLocked` 分组，拦截 `PowerGroup`、`DisplayContent` 与 `Keyguard` 休眠状态，自动豁免已挂起应用的 Doze 与后台网络限制；支持「白名单应用在前台时按电源键自动转入虚拟屏并锁屏」与 `autoStageOnLeave`。
- **防切屏重建保护（`TaskRelaunchGuardHooks`）**：兼容 Android 16（`ActivityRecord.shouldRelaunchLocked`）与 Android 17（`AppCompatRecreateOnConfigChangePolicy.shouldRelaunchLocked`），抑制任务迁入或归还虚拟屏时的破坏性 Activity 重建，避免 Unity 等游戏跨屏切换崩溃或重启。
- **最近任务返回、HyperOS 防冻结与物理熄屏**：通过 `TaskReturnHooks` 实现从最近任务或桌面图标主动拉起时自动归还主屏；通过 `HyperOsKeepAliveHooks` 豁免 `GreezeManagerService`、`PowerFrozenManager`、`AppPowerResourceManager` 与 `ProcessKiller`；保留 `DisplayBlackoutController` 仅熄灭物理屏兼容模式及超时/低电量保护。
- **60fps 实时预览与远程触控注入**：支持 `PSV1` 硬件 H.264 流与 `EglSurfaceScaler` OpenGL ES 零拷贝等比缩放（编码器不可用时自动降级为 `PSF1` JPEG 流），并支持多点触控与返回键注入（`InputInjectionService` / `PointerTracker` / `PreviewInputMapper`）。
- **控制台与快捷体验**：基于 Jetpack Compose Material 3 Expressive 的响应式界面（控制台、白名单、设置与关于卡片）、中英文切换、一键诊断报告导出与双系统快捷设置磁贴；已在 AOSP（Pixel，Android 17）与 HyperOS 3（平板，Android 16）实机验证。

**English**

Initial public beta baseline of `VirtualStage`:

- **Multi-slot isolated VirtualDisplay engine (`StageDaemon` / `VirtualDisplayPool`)**: Root `app_process` daemon communicating over UID-authenticated `@virtualstage_daemon_v1` `LocalSocket`; supports isolated `DisplayGroup` and focus flags, `ROTATES_WITH_CONTENT`, 3s migration grace period, automatic slot reaping (`REAP`), and idle stale-APK daemon hot-upgrade.
- **VirtualDisplay resolution & DPI policy**: Defaults to matching main display native resolution and DPI (preventing mid-battle resolution degradation in games), with 3 presets and a custom W×H×DPI dialog (including a 50% main-screen shortcut).
- **True lock-screen keep-alive (`LockScreenKeepAliveHooks`)**: Includes the Android 16 QPR `LogicalDisplayMapper.assignDisplayGroupIdLocked` group fix, `PowerGroup` / `DisplayContent` / `Keyguard` sleep guards, Doze & background network exemptions, power-key auto-stage & lock, and `autoStageOnLeave`.
- **Activity relaunch guard (`TaskRelaunchGuardHooks`)**: Supports both Android 16 (`ActivityRecord.shouldRelaunchLocked`) and Android 17 (`AppCompatRecreateOnConfigChangePolicy.shouldRelaunchLocked`) to suppress destructive Activity recreation during VirtualDisplay staging and return.
- **Automatic task return, HyperOS anti-freeze & display blackout**: `TaskReturnHooks` automatically reparents staged tasks back to Display 0 from Recents or the launcher; `HyperOsKeepAliveHooks` exempts staged/whitelisted apps from `GreezeManagerService`, `PowerFrozenManager`, `AppPowerResourceManager`, and `ProcessKiller`; `DisplayBlackoutController` provides physical-panel-off compatibility mode with safety timeout and low-battery restore.
- **60fps live preview & remote input injection**: Hardware H.264 streaming (`PSV1`) with zero-copy OpenGL ES bilinear downscaling (`EglSurfaceScaler`), automatic JPEG fallback (`PSF1`), dynamic orientation sync, and multi-touch + Back key injection (`InputInjectionService` / `PointerTracker` / `PreviewInputMapper`).
- **Console & Quick Settings**: Jetpack Compose Material 3 Expressive adaptive UI (Console, Whitelist, Settings, and About card), English/Chinese localization, one-tap diagnostic report export, and two Quick Settings tiles; verified on AOSP (Pixel, Android 17) and HyperOS 3 (Tablet, Android 16).

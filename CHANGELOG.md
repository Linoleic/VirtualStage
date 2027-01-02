# Changelog

<!--
Release notes are generated from the matching `## vX.Y.Z` section, verbatim. Keep every section
bilingual, Chinese first, grouped under ### 新增 / ### 变更 / ### 修复 and ### Added / ### Changed / ### Fixed.
-->

## v0.5.0 - 2027-01-02

**中文**

### 新增

- 支持多屏多端口 Virtual ADB 映射，可为多个后台虚拟屏同时绑定彼此隔离的独立端口并在任务退出后自动回收。
- 支持按应用配置自动绑定固定或动态 Virtual ADB 端口，并提供主端口与跨应用端口冲突实时校验。
- 新增批量挂起弹窗与「一键挂起预设」按钮，支持记住常用组合、跳过已挂起应用并按剩余数量动态更新按钮状态。

### 变更

- 将设置页与应用策略弹窗中的并列单选控件统一升级为 Material 3 Expressive 连接式按钮组。
- 优化诊断底栏与控制台排版：操作按钮自动换行避免截断，顶部 ADB 桥接条改为两行并支持点击复制，强化端口芯片与状态图标对比度，并平衡平板双栏视觉高度。
- 完成守护进程、控制台、设置页、预览界面与悬浮小窗的内部模块化拆分，清理全部编译废弃警告且无需重启设备。

### 修复

- 修复竖屏布局下设置页多屏端口映射列表的解绑按钮无响应的问题。
- 修复主端口处于按需模式时顶部徽章少计 1 个额外独立端口的问题。

**English**

### Added

- Added multi-display per-port Virtual ADB mapping so multiple staged virtual displays can bind isolated dedicated ports that are automatically reclaimed when tasks exit.
- Added per-app auto-binding for fixed or dynamic Virtual ADB ports with live conflict checks against the primary port and other apps.
- Added a batch staging dialog and one-tap preset button that remembers favorite app sets, skips already-staged apps, and updates its label and enabled state dynamically.

### Changed

- Upgraded parallel single-choice selectors across Settings and per-app policy dialogs to Material 3 Expressive connected button groups.
- Polished Diagnostics and Console layouts with wrapping action buttons, a two-line tappable ADB bridge badge, clearer port-copy and active-state contrast, and a balanced tablet dual-column layout.
- Modularized daemon, console, settings, preview, and floating overlay internals while clearing all Kotlin deprecation warnings without requiring a reboot.

### Fixed

- Fixed the ADB port unbind action in Settings doing nothing in portrait layouts.
- Fixed the Console header badge undercounting extra dedicated ports by one when the primary port is unbound or on-demand.

## v0.4.1 - 2027-01-02

**中文**

### 修复

- 修复配置保存失败时仍提示成功以及连续修改设置可能互相覆盖的问题，本地未同步的配置将在权限或后台服务就绪后自动补齐。
- 优化运行模式切换的可靠性：旧模式归还任务失败或状态异常时自动保留原模式，目标服务尚未授权或启动时给出准确提示而非误报完成。
- 修复挂机历史记录达到 50 条上限后列表不再自动刷新，以及偶发读取失败时清空已有记录的问题。
- 修复应用归还失败时提前释放虚拟屏及部分操作失败仍提示成功的问题，确保各控制按钮反馈真实执行结果。
- 合并高频并发的状态刷新请求，避免页面偶发被较旧状态回写闪烁。
- 过滤系统气泡、分屏与画中画等特殊窗口，避免将其误列为可挂起应用或强行迁移至虚拟屏。

**English**

### Fixed

- Fixed failed setting saves reporting success and rapid consecutive edits overwriting each other; unsynced local changes now sync automatically once permission or the background service is ready.
- Hardened runtime mode switching to safely keep the previous mode if returning staged apps fails or the current service is unresponsive, and to clearly indicate when the target mode still needs authorization or startup.
- Fixed the session history list stopping auto-updates after reaching the 50-item cap and clearing existing entries on transient read failures.
- Fixed virtual displays being released prematurely when returning an app fails, and ensured console actions report actual success or failure instead of always showing success.
- Coalesced overlapping status refresh requests to prevent older snapshots from briefly overwriting newer UI state.
- Excluded system bubbles, split-screen, and picture-in-picture windows from staging candidates so system-managed windows are not accidentally migrated to virtual displays.

## v0.4.0 - 2026-12-27

**中文**

### 新增

- **跨进程 Binder 直传 `Surface`（原生无损零编解码预览）**：Shizuku（AIDL 直传）与 Root（`ExternalProviderCaller` → 单次 128-bit `nonce` `DirectSurfaceProvider`）双端均优先以虚拟屏原生分辨率零编解码直出至 `TextureView`，自动按 `Direct -> H.264 -> JPEG` 无感降级；服务端通过 `DirectSurfaceLeaseManager` 与 `IBinder.DeathRecipient` 防止旧预览误关新租约并在断连时自动归还 `ImageReader`，客户端在 `onSurfaceTextureAvailable` / `onSurfaceTextureSizeChanged` 持续保持 `SurfaceTexture.setDefaultBufferSize(slotW, slotH)` 避免裁剪与旋转异常。
- **「应用」页一键虚拟屏冷启动**：新增守护进程 `LAUNCH_PKG` 指令与应用列表播放按钮，可直接将未运行的应用冷启动至新虚拟屏；同步在轻量模式下分级置灰仅完整模式可用的单应用自动挂起项。
- **预览远程文字输入与音量控制**：支持 ASCII 直注（`INPUT_TEXT`）、Unicode 剪贴板粘贴、回车/退格与音量 ±，预览弹窗更多菜单与全屏控制面板均可一键调用。
- **悬浮小窗拉满进全屏与顶栏全屏按钮**：底角拖拽超过上限并松手直接切换至全屏预览（带触觉反馈、绿框与「松手进入全屏预览」胶囊，保留原始小窗尺寸），并在悬浮小窗顶栏新增全屏按钮。

### 变更

- **完善文案与双语文档**：精简轻量模式置灰提示文案，更新关于页、应用页引导及权限错误提示，并同步更新双语 `README` 与 `ARCHITECTURE` 文档（补齐双端 Binder 直传、Shizuku `SocketPair`、悬浮小窗与运行模式热切换说明）。

### 修复

- **运行模式热切换保护**：切换「自动 / Root+Xposed / Shizuku」时如仍有挂机应用先弹窗确认「全部归还并切换」，关停旧 Root 守护进程后立即 `System.exit(0)` 防双后端并存，并自动拉起目标后端，无需手动重启。
- **Shizuku 轻量模式体验完善**：修复快捷磁贴实时状态与轻量模式不可用态、免 Root 引导卡入口（直达打开 Shizuku / 启动服务）、通知栏隐藏物理熄屏按钮及事件重绑。
- **Virtual ADB 端口恢复与 `FLAG_SECURE` 误报修复**：`VirtualAdbServer` 在 `bind(...)` 前正确启用 `SO_REUSEADDR` 并由 5s 看门狗自动重试；暗屏检测增加透明像素过滤（`alpha >= 128`）、600ms 延迟与连续 2 次采样防抖。

**English**

### Added

- **Cross-Process Binder Direct Surface Preview (Native Lossless, Zero Encode/Decode)**: Both Shizuku (direct AIDL handoff) and Root (`ExternalProviderCaller` → single-use 128-bit `nonce` `DirectSurfaceProvider`) modes now render the VirtualDisplay's native resolution straight onto `TextureView` with automatic `Direct -> H.264 -> JPEG` fallback. Server-side `DirectSurfaceLeaseManager` and `IBinder.DeathRecipient` guard active leases and restore `ImageReader` on crash/disconnect, while the client preserves `SurfaceTexture.setDefaultBufferSize(slotW, slotH)` across layout and rotation changes.
- **One-Tap Cold Launch from Apps Tab**: Added daemon `LAUNCH_PKG` command and Play button on each app row to cold-launch apps directly onto a new virtual display, alongside lite-mode gating for full-mode-only per-app auto-stage policies.
- **Remote Text Input & Volume Controls**: Added ASCII direct injection (`INPUT_TEXT`), Unicode clipboard paste, Paste/Enter/Backspace shortcuts, and Volume ± controls in both the preview overflow menu and fullscreen action panel.
- **Floating PiP Over-Drag-to-Fullscreen & Top-Bar Button**: Dragging a bottom resize corner past the maximum threshold and releasing smoothly expands into fullscreen preview (with haptic feedback, green border, and release pill while preserving the pre-drag window size), plus a dedicated fullscreen button on the floating top bar.

### Changed

- **Refined Copy & Bilingual Documentation**: Simplified lite-mode disabled-control hints, updated About/Apps/permission error strings, and synced bilingual `README` and `ARCHITECTURE` docs with Binder Direct Surface, Shizuku `SocketPair`, Floating PiP, and runtime mode-switching flows.

### Fixed

- **Safe Runtime Backend Mode Switching**: Prompts *Return all & switch* before changing away from a backend with active staged tasks, exits the old Root `StageDaemon` promptly via `System.exit(0)` on `SHUTDOWN` to avoid dual-daemon overlap, and automatically starts the newly selected backend.
- **Shizuku Lite Mode Polish**: Fixed Quick Settings tile live status and unavailable state, rootless onboarding card actions, notification blackout-action filtering, and receiver rebinding.
- **Virtual ADB Bind Recovery & `FLAG_SECURE` False Positives**: Enabled `SO_REUSEADDR` before `ServerSocket.bind(...)` with 5s watchdog retry in `VirtualAdbServer`, and fixed dark-frame detection with an alpha filter (`alpha >= 128`), 600ms delay, and 2-sample debounce.

## v0.3.1 - 2026-12-25

**中文**

### 新增

- **应用内沉浸式全屏预览（#8）**：支持在预览弹窗顶栏一键进入全屏浏览与触控操作，全屏期间自动隐藏系统状态栏/导航栏并匹配虚拟屏横竖屏方向，切换全屏/弹窗保持流连接零重连；新增可拖动、左右吸附且闲置半透明的贴边控制胶囊，展开面板支持返回、旋转、暂停、悬浮小窗、退出全屏、默认全屏打开与归还主屏；全屏下系统返回手势优先收起面板或直接转发给虚拟屏应用。
- **虚拟屏退后台识别与一键重新唤起**：新增守护进程 `RESUME_TASK` 指令及预览退后台遮罩，当虚拟屏内应用因返回键退到后台时不再误报防截屏黑屏，支持直接「重新唤起」或静默「结束挂起」，控制台卡片同步标记「已退至后台」。

### 变更

- **精简预览顶栏与二级选项**：将「默认全屏打开」「旋转画面」「全局悬浮小窗」收纳至预览弹窗顶栏 `⋮` 更多菜单（全屏展开面板内亦支持切换「默认全屏打开」），不再占用全局设置页。

### 修复

- **自动回收已退出的空虚拟屏槽位**：当虚拟屏内的应用彻底退出（`!isRunning && !visible`）超过宽限期后自动释放虚拟屏并结算挂机记录，避免残留无效挂机卡片与空白预览。

**English**

### Added

- **Immersive Fullscreen In-App Preview (#8)**: Enter edge-to-edge fullscreen browsing and touch control from the preview dialog top bar without reconnecting the H.264 stream. Automatically hides system bars and matches host orientation to the virtual display, restoring both on exit. Includes a draggable, edge-snapped auto-dimming pill handle with an expandable action panel (Back, Rotate, Pause, Floating PiP, Exit Fullscreen, Default Fullscreen toggle, Return to Main), and forwards system Back gestures directly to the virtual display when controls are collapsed.
- **Backgrounded Task Detection & One-Tap Relaunch**: Added daemon `RESUME_TASK` command and a dedicated backgrounded-task overlay so apps sent off-screen by Back on a virtual display show *Relaunch* and *End staging* actions instead of a misleading `FLAG_SECURE` warning, with a *Backgrounded* badge on the Console card.

### Changed

- **Streamlined Preview Top Bar & Secondary Options**: Consolidated *Open fullscreen by default*, *Rotate*, and *Floating PiP* into the preview dialog overflow (`⋮`) menu (and exposed *Open fullscreen by default* inside the fullscreen control panel) instead of adding another global Settings toggle.

### Fixed

- **Auto-Reap Exited Virtual Display Slots**: Automatically release virtual displays and finalize sessions after a short grace window when staged tasks exit completely (`!isRunning && !visible`), preventing stale cards and blank previews.

## v0.3.0 - 2026-12-21

**中文**

### 新增

- **Shizuku 免 Root 轻量模式**：支持通过 Shizuku `UserService`（`uid 2000`）免 Root 运行虚拟屏挂起/归还、H.264/JPEG 实时预览、远程触控、悬浮小窗、AppOps 静音、资源监控与 Virtual ADB 自动化桥接。通过 `ParcelFileDescriptor.createSocketPair()` 直接复用现有二进制流协议（零文件落盘、零额外端口），遇不支持 `ADD_TRUSTED_DISPLAY` 的 ROM 自动逐级降级 `VIRTUAL_DISPLAY_FLAG_*`。
- **双模式切换与能力分级**：新增「自动 / Root+Xposed / Shizuku」运行模式选择（默认「自动」），自动清理空闲旧后端；Shizuku 模式下自动置灰仅完整模式可用的系统级开关，控制台支持直达「授权 Shizuku」。
- **后台自动化桥接（Virtual ADB Bridge）**：为 MAA / MaaFramework 等工具提供白名单虚拟 ADB 监听（默认 `127.0.0.1:5556`，可选局域网），支持隔离虚拟屏绑定、`shell_v2`、`screencap | gzip -1`（`RawWithGzip`）、内存 `sync:` 与触控/按键注入，拦截任意系统 Shell 执行（`su` 返回退出码 `126`）。

### 变更

- **优化版本不一致提示范围**：移除控制台主卡片的红框提示，仅在 LSPosed/Root 模式下于右上角诊断面板展示系统侧模块版本对比。
- **更新关于页文案与双语 README**：补充 Shizuku 免 Root 模式、能力对照表与 Virtual ADB Bridge 说明。

### 修复

- **修复 `RawWithGzip` 截帧与 `MaaTouch` 点击偏移**：修复占位帧 Alpha 校验导致 `RawWithGzip` 被拒的问题并启用零 Bitmap 拷贝与 `gzip -1` 提速；修复 `MaaTouch` 抬起命令（`u <contact>`）错误归零坐标及短按时长不足的问题。
- **修复桌面拉起闪回与自动挂起手势卡顿（#7）**：合并 `0.2.8-beta.1` 修复，优化转场期间的静默预迁移与后台可见性二次校验。

**English**

### Added

- **Rootless Shizuku Lite Mode**: Host the daemon in a Shizuku `UserService` (`uid 2000`) for VirtualDisplay staging/return, H.264/JPEG preview, remote touch, floating overlay, AppOps muting, telemetry, and Virtual ADB Bridge without Root. Reuses the existing binary stream protocol over `ParcelFileDescriptor.createSocketPair()` (no endpoint files, no extra ports) with automatic `VIRTUAL_DISPLAY_FLAG_*` fallback when `ADD_TRUSTED_DISPLAY` is unavailable.
- **Backend Mode Selector & Capability Gating**: Added *Auto / Root+Xposed / Shizuku* switching (default *Auto*) with automatic idle-backend cleanup. Disables full-mode-only toggles in lite mode and exposes a direct *Authorize Shizuku* button on the Console.
- **Virtual ADB Bridge**: Expose an isolated VirtualDisplay to MAA / MaaFramework via an allowlisted Virtual ADB listener (defaults to `127.0.0.1:5556`, optional LAN bind) supporting `shell_v2`, fast `screencap | gzip -1` (`RawWithGzip`), in-memory `sync:`, and touch/key injection while blocking arbitrary shell execution (`su` exits `126`).

### Changed

- **Scoped module mismatch warning**: Removed the red mismatch box from the Console hero card; version diffs are now shown only inside the top-right diagnostics sheet in LSPosed/Root mode.
- **Updated About copy and bilingual READMEs**: Documented dual-mode support, capability matrix, and Virtual ADB Bridge setup.

### Fixed

- **Fix `RawWithGzip` capture and `MaaTouch` tap handling**: Fixed opaque alpha validation, added zero-Bitmap RGBA fast path with `gzip -1`, preserved pointer coordinates on `MaaTouch` up (`u <contact>`), and extended tap hold duration for Unity games.
- **Fix launcher flash-and-bounce and gesture freeze during auto-staging (#7)**: Includes the `0.2.8-beta.1` silent pre-reparent and foreground visibility guard fixes.

## v0.2.8-beta.1 - 2026-12-19

**中文**

### 修复

- **修复桌面点击已挂起应用偶发闪一下又退回桌面的问题（#7）**：
  - 在 `ActivityStarter.executeRequest` 路径允许活跃转场期间直接静默预迁回主屏底层（跳过隐藏 Surface 与延迟布局以避免无关转场滞留），同时放行通知 `PendingIntent` 的静默预迁移。
  - 将 `ActivityStarter.recycleTask` 兜底路径改为优先静默 `reparent` 至主屏底层，并将状态同步移至 `chain.proceed()` 之后，避免启动中途触发原生 `moveRootTaskToDisplay` 与桌面转场冲突导致回弹和误重新挂起。
- **修复自动挂起过程中偶发全面屏手势失效的问题（#7）**：
  - 将挂起前等待活跃转场的上限从 `400 ms` 提升至 `1000 ms`，并移除静默挂起超时后退回原生 `moveRootTaskToDisplay` 的路径，避免在活跃转场期间强行触发跨屏原生迁移。
  - 为自动挂起增加后台可见性二次校验（`STAGE_TASK <id> bg` 及 `system_server` 锁内校验），若用户在挂起途中已切回目标应用则立即放弃并回收虚拟屏，同时在挂起完成时同步刷新任务缓存消除 200 ms 空窗。

**English**

### Fixed

- **Fix intermittent flash-and-bounce back to Home when tapping a staged app icon (#7)**:
  - Allow `ActivityStarter.executeRequest` to silently pre-reparent tasks to Display #0 bottom even while another Shell transition is active (skipping surface hiding and deferred layout during busy transitions), and include notification `PendingIntent` returns.
  - Switch `ActivityStarter.recycleTask` to prefer silent `Task.reparent` to Display #0 bottom and run return state updates after `chain.proceed()`, preventing competing native `moveRootTaskToDisplay` transitions from colliding with launcher animations and triggering immediate re-staging.
- **Fix intermittent full-screen gesture freeze during auto-staging (#7)**:
  - Extend the pre-staging transition wait window from `400 ms` to `1000 ms` and stop falling back from silent staging to native `moveRootTaskToDisplay` when a transition is still active.
  - Add foreground visibility guards (`STAGE_TASK <id> bg` and an in-lock check in `system_server`) to abort stale auto-stage requests if the user already returned to the app, and synchronously update staged task caches on staging to eliminate the ~200 ms cache blind spot.

## v0.2.7 - 2026-12-13

**中文**

### 新增

- **悬浮小窗支持默认开启触摸交互（#6）**：在「设置 → 虚拟屏与悬浮窗」中新增可选开关（默认关闭），开启后弹出悬浮小窗默认即可直接触摸操作，点击按钮仍可随时切换锁定，且同屏重载时保留当前已切换状态。

### 变更

- **重构设置页 UI 并精简控制台入口**：按功能分组为 Material 3 Expressive 卡片，精简说明文案并升级「关于」卡片图标与徽章布局；将控制台底部的「5 秒熄屏测试」与「仅熄灭物理屏」收纳至设置页「仅熄灭屏幕（兼容模式）」折叠区。

### 修复

- **修复部分应用在虚拟屏内通过 `ApplicationContext` 跳转新页面时被误拉回主屏（#4）**：对已挂起应用无来源 Activity 的同包内部跳转保持留在当前虚拟屏，同时保留来自主屏源 Activity 的跨应用正常返回行为。

**English**

### Added

- **Opt-in floating preview touch-on-open (#6)**: Added a toggle under *Settings → Virtual Display & Floating Preview* (off by default) to open floating previews directly in touch mode while still allowing one-tap lock toggling and preserving the toggled state across same-display restarts.

### Changed

- **Redesign Settings UI and streamline Console controls**: Reorganized Settings into Material 3 Expressive cards with tighter copy and an icon/badge About header, and moved the *5s Screen-Off Test* and *Physical Screen Off* actions from the Console into the collapsible *Screen-Off Compatibility* drawer in Settings.

### Fixed

- **Keep in-app `ApplicationContext` self-launches on the virtual display (#4)**: Staged apps launching internal activities without a source Activity now stay on their assigned virtual display, while preserving normal foreground return when launched from a Display #0 source Activity.

## v0.2.6 - 2026-12-09

**中文**

### 新增

- **新增正式应用图标**：采用双屏概念的自适应矢量图标（Adaptive Icon），支持 Android 13+ 单色桌面动态取色（`<monochrome>`）。

### 变更

- **控制台「归还主屏」与「全部归还」改为静默归还至主屏后台**：从控制台解除挂起时直接将任务静默放回主屏底层，不再抢占当前前台界面；预览弹窗、悬浮小窗及通知栏单应用归还保留前台切回动效。

### 修复

- **修复 SELinux `Enforcing` 状态下后台服务连接失败（#5）**：保留抽象 `LocalSocket` 优先并在受限时自动回退至带随机令牌认证的本地 `127.0.0.1` loopback 通道（`0600` 端点文件隔离），使应用端与 `system_server` 在 `Enforcing` 模式下均可正常通信。
- **修复「挂起后台」偶发先呼出目标应用再挂起的问题**：挂起前等待新建虚拟屏与活跃转场就绪，并改为直接静默 `reparent` 迁移任务，消除跨屏过渡导致的前台闪出。

**English**

### Added

- **Official adaptive app icon**: Added a dual-screen Adaptive `VectorDrawable` launcher icon with Android 13+ `<monochrome>` themed icon support.

### Changed

- **Silent background return for Console unstage & Return All**: Console single-task unstage and Return All now silently move tasks back to Display #0 bottom without covering VirtualStage, while Preview Dialog, Floating Preview, and single-app notification returns keep animated foreground return.

### Fixed

- **Fix daemon connection failures under SELinux `Enforcing` (#5)**: Keep abstract `LocalSocket` first and automatically fall back to an authenticated `127.0.0.1` loopback channel (with per-session random tokens in `0600` endpoint files) for both the app and `system_server`.
- **Fix staging briefly popping target apps onto the main screen**: Wait for newly created VirtualDisplays and active Shell transitions to settle, and silently reparent tasks directly onto the VirtualDisplay to eliminate foreground flashes during staging.

## v0.2.5 - 2026-12-08

**中文**

### 修复

- **修复从最近任务切回已挂起应用时偶发全屏闪屏（#3）**：在最近任务返回路径同步延迟窗口布局提交，并在转场开始前临时隐藏预迁移任务图层（无转场或回退时自动恢复），避免转场同步等待期间提前露出一帧全屏画面。
- **优化手机端竖屏与横屏 UI 布局**：修复窄屏下控制台操作按钮、熄屏测试按钮及资源指标被截断的问题；将「应用」页头部纳入列表随内容滚动，筛选标签改为单行横向布局，并针对手机横屏压缩顶栏与搜索区高度以扩大列表可视区域。

**English**

### Fixed

- **Fix intermittent full-screen flash when returning from Recents (#3)**: Defer window layout submission and temporarily hide the pre-reparented task surface across `startActivityFromRecents` (with automatic visibility restore on non-transition or fallback paths), preventing the task from flashing full-screen while the transition syncs.
- **Improve phone portrait and landscape UI layout**: Prevent truncation of Console action buttons, screen-off controls, and resource metrics on narrow screens; make the Apps tab header scroll with the list using a single-row filter bar, and compact the top bar and search header in short-height landscape mode.

## v0.2.4 - 2026-12-08

**中文**

### 变更

- **完整保留返回已挂起应用的原生过渡动效（#1）**：
  - 在 `ATMS.startActivityFromRecents` 与 `ActivityStarter.executeRequest` 启动转场前，先于 `mGlobalLock` 下静默调用 `Task.reparent(defaultTda, false)` 将任务预迁回主屏 `D#0` 底层并同步不可见状态，使桌面与 WMShell 将其识别为标准同屏 `TRANSIT_TO_FRONT`，完整保留最近任务卡片缩放与桌面图标展开动效（并保留 `recents_single_transition` / `launcher_reuse` 多层自动降级兜底）。
  - 桌面图标路径额外合并 `deferWindowLayout()` 并隐藏预迁入任务 `SurfaceControl`（无转场时自动兜底恢复），消除展开动画前的 1 帧画面闪烁。
  - 手动「归还主屏」（`StageDaemon.unstageTask`）改为优先调用 `ATMS.startActivityFromRecents` 触发原生入场转场，失败时自动回退 `moveRootTaskToDisplay`。
- **优化中英文 UI 文案准确性与术语统一**：将「自动挂起名单」更名为更贴合实际作用域的「托管应用名单 / Managed Apps」，统一「独立策略（Per-App Policy）」表述，并修正低电量保护阈值、过热/低电触发边界、锁屏保活客观说明及悬浮小窗底角缩放提示等文案。

### 修复

- **延迟回收回屏后的来源虚拟屏，消除转场中途销毁屏幕引起的闪屏（#1）**：
  - 新增 `DeferredReapPolicy`（`550ms` 初始延迟 + 轮询等待 `!isShellTransitionActive()`，上限 `2000ms`），确保回屏转场动画完全结束后再通过 `REAP` 释放来源虚拟屏；快速退出触发重新自动挂起时自动取消残留 `REAP` 并复用槽位。
  - `VirtualDisplayPool.reapDeadSlots` 新增 `1000ms` 空屏回收宽限（`EMPTY_REAP_GRACE_MS`），防止守护进程后台看门狗在回屏动画期间误释放空虚拟屏。

**English**

### Changed

- **Preserve native transition animations when returning to staged apps (#1)**:
  - Before `ATMS.startActivityFromRecents` or `ActivityStarter.executeRequest` starts its transition, silently pre-reparent the task to Display #0 bottom (`Task.reparent(defaultTda, false)`) under `mGlobalLock` so Launcher and WMShell see a standard same-display `TRANSIT_TO_FRONT` transition with full Recents zoom and Launcher icon expand animations (keeping `recents_single_transition` / `launcher_reuse` fallbacks intact).
  - Keep `deferWindowLayout()` active across `executeRequest` and hide the pre-reparented task `SurfaceControl` (restoring visibility if no Shell transition starts) to eliminate the 1-frame Home screen flicker before the expand animation.
  - Updated manual unstage (`StageDaemon.unstageTask`) to trigger native transition return via `ATMS.startActivityFromRecents`, falling back to `moveRootTaskToDisplay` if needed.
- **Clarify bilingual UI copy and unify terminology**: Renamed "Auto-Stage List" to "Managed Apps" to accurately reflect shared scope across auto-stage rules and front-screen blackout, unified "Per-App Policy", and tightened battery/thermal thresholds, keep-alive wording, and corner-resize hints.

### Fixed

- **Defer source VirtualDisplay reaping until return transitions settle (#1)**:
  - Added `DeferredReapPolicy` (`550ms` initial delay + polling `!isShellTransitionActive()`, capped at `2000ms`) so source virtual displays are only released via `REAP` after the return animation finishes; cancelled pending reaps when fast return-and-exit re-stages the task.
  - Added a `1000ms` empty-slot grace window (`EMPTY_REAP_GRACE_MS`) in `VirtualDisplayPool.reapDeadSlots` to prevent the background watchdog from prematurely destroying slots mid-transition.

## v0.2.3 - 2026-12-07

**中文**

### 变更

- **优化从最近任务切回已挂起应用时的转场表现（#1）**：在 `ActivityTaskManagerService.startActivityFromRecents` 中提前标记任务迁移保护并注入 `android.activity.launchDisplayId = 0`，让系统在一次原生跨屏转场内把任务直接拉回主屏；`after` 阶段通过实时任务所在屏幕检查兜底，若系统未自动迁回则自动回退 `moveRootTaskToDisplay`，尽量减少旧方案二次切屏带来的短暂黑屏闪烁。

### 修复

- **修复切回已挂起应用后短时间内退出不触发自动挂起的问题（#1）**：
  - 将归还主屏的冷却机制从盲目丢弃（原 `2500ms` 内直接忽略离开事件）改为 `450ms` 稳定下限（`WAIT_TRANSITION` 等待期），确保快速切回后立刻离开也能正常调度自动挂起。
  - 将守护进程 Socket IPC（`REAP` / `STAGE_TASK`）移出 `stateExecutor` 至独立 `daemonIpcExecutor`，并在 `onTaskReturnedToDisplay0` 时在 `topTaskLock` 下同步更新主屏当前顶层任务状态，消除极速切回并立刻退出的竞态漏检。

**English**

### Changed

- **Optimize Recents return transition for staged apps (#1)**: Pre-mark task migration protection and inject `android.activity.launchDisplayId = 0` in `ActivityTaskManagerService.startActivityFromRecents` so the system pulls the task back to Display #0 in a single native transition, with a live-display check in `after` that falls back to `moveRootTaskToDisplay` if needed, reducing brief black flicker caused by two-step reparenting.

### Fixed

- **Fix missed auto-stage when exiting shortly after returning to a staged app (#1)**:
  - Replaced the blind `2500ms` return-cooldown drop with a `450ms` settle floor (`WAIT_TRANSITION`) so leaving immediately after returning still schedules auto-stage cleanly.
  - Moved daemon socket IPC (`REAP` / `STAGE_TASK`) off `stateExecutor` onto a dedicated `daemonIpcExecutor` and synchronously updated `topDisplay0TaskId` / `topDisplay0Package` under `topTaskLock` in `onTaskReturnedToDisplay0`, eliminating the race condition during ultra-fast return-and-exit cycles.

## v0.2.2 - 2026-12-07

**中文**

### 新增

- **自由缩放悬浮小窗预览（类小米小窗交互）**：悬浮小窗支持左下/右下底角圆弧手柄自由等比拖拽缩放（带最小/最大安全边界约束及反侧锚定），自动记忆窗口尺寸与位置并在重开时精确恢复；优化触控穿透开启时的边框高亮与浮动提示胶囊，顶栏精简为 4 键布局。
- **ColorOS / Oplus HANS 墓碑保活支持**：新增 `ColorOsKeepAliveHooks`，在 ColorOS / OxygenOS / Realme UI 设备上拦截 `HansCGroup.hansFreezeLocked`、`OplusHansImportance.isImportantPkg`、`OplusHansManager`（核心应用/亮屏免限制/防火墙与 R 态网络限制）及 `OplusHansRestriction.isBlockedForStrictMode`，保护虚拟屏驻留应用不被冻结或断网；同时为其他未知 OEM 补充只读 `OemFreezerProbe` 诊断探测，并在诊断报告中纳入守护进程缓存配置与更长 LSPosed 日志片段。
- **非原生 DPI 兼容性提示**：在全局与单应用虚拟屏分辨率设置中，当虚拟屏 DPI 与主屏不同时提示用户该档位适合游戏省电，QQ/微信等检测到 DPI 变化会主动重启进程的常规应用建议保持「跟随主屏原生」。

### 修复

- **修复侧滑返回桌面触发自动挂起仍导致全屏卡死的问题（#1）**：
  - 修复 `TransitionController` 反射误用 `getMethod` 导致 package-private 方法（`inTransition` / `isCollecting` / `isPlaying`）全部解析失败的缺陷，改为 `getDeclaredMethod` 并在 `mGlobalLock` 下安全读取。
  - 新增顶部 Activity 生命周期门控：等待目标任务顶部 `ActivityRecord` 真正进入 `STOPPED` 且离开 `mStoppingActivities` 后再迁移至虚拟屏，解决 ColorOS 侧滑返回（`moveTaskToBackInner`）在约 `900ms` 才完成 `wm_stop_activity`、导致旧主屏窗口被提前唤醒并截获输入焦点的问题。
- **修复挂起状态下锁屏导致息屏显示（AOD）消失的问题（#1）**：
  - Hook `PowerManagerService.recalculateGlobalWakefulnessLocked()`，在汇总全局唤醒态时排除 `VirtualStage` 虚拟屏所在的 `PowerGroup`，让主屏锁屏后全局正常进入 `DOZING` / `ASLEEP` 以触发息屏显示（AOD），同时虚拟屏独立 `PowerGroup` 仍保持 `AWAKE` 持续后台渲染。

**English**

### Added

- **Freeform corner-drag floating preview window**: Added bottom-left and bottom-right corner arc handles for continuous aspect-locked freeform resizing (with opposite-edge anchoring and safe screen bounds), persisted window size and position across close/reopen, touch-passthrough border highlight with status pill, and a streamlined 4-button top bar.
- **ColorOS / Oplus HANS keep-alive hooks**: Added `ColorOsKeepAliveHooks` targeting `HansCGroup.hansFreezeLocked`, `OplusHansImportance.isImportantPkg`, `OplusHansManager` (`isHansCoreApp`, `isLcdOnNonRestrictPkg`, `nwPowerSetFirewall`, `restrictRStateNonKeyProcsNet`), and `OplusHansRestriction.isBlockedForStrictMode` to keep staged apps unfrozen and connected on ColorOS / OxygenOS / Realme UI; also added a read-only `OemFreezerProbe` fallback and expanded diagnostic reports.
- **Non-native DPI compatibility hints**: Added inline guidance in Rules and per-app Virtual Display settings noting that non-native DPI presets are best for power-saving in games, while apps that self-restart on DPI changes (e.g. QQ / WeChat) should keep "Match Main Screen".

### Fixed

- **Fixed left/right edge-back gesture freeze with `autoStageOnLeave` (#1)**:
  - Fixed `TransitionController` reflection using `getDeclaredMethod` instead of `getMethod` so package-private `inTransition` / `isCollecting` / `isPlaying` methods resolve properly under `mGlobalLock`.
  - Added a top-activity `STOPPED` & `mStoppingActivities` readiness gate so tasks leaving via `moveTaskToBackInner` (such as ColorOS edge-back gestures where `wm_stop_activity` completes ~900ms after leaving) are only reparented once Display #0 has finished stopping the activity.
- **Fixed Always-On Display (AOD) disappearing when locking with staged apps (#1)**:
  - Hooked `PowerManagerService.recalculateGlobalWakefulnessLocked()` to exclude VirtualStage phantom `PowerGroup`s from global wakefulness aggregation, allowing Display #0 to enter `DOZING` / `ASLEEP` and show AOD normally while phantom `PowerGroup`s remain `AWAKE`.

## v0.2.1 - 2026-12-07

**中文**

### 修复

- 修复开启「切换应用时自动挂起（`autoStageOnLeave`）」后，在 Android 16（ColorOS 16 / HyperOS 3 等）通过全面屏返回手势或切换应用离开白名单应用时，因在 Shell 转场动画尚未结束前即调用 `moveRootTaskToDisplay` 迁移任务而导致的屏幕闪回、目标应用全屏滞留及全面屏手势/状态栏失效问题（#1、#2）：
  - 离开目标应用后增加 `650ms` 初始防抖并轮询等待 `TransitionController.inTransition()` 结束且目标任务在主屏变为不可见（`visible == false`），超时或用户切回时自动取消挂起。
  - 为归还主屏的任务增加 `2500ms` 冷却保护（覆盖从最近任务/桌面图标返回及手动归还路径），避免刚归还主屏后立刻被重复挂回虚拟屏。
- 修复 Android 16 上 UID 0 `StageDaemon` 进程直接通过 `ContentResolver` 读取 `Settings.Global` 时触发 `Unable to find app for caller` 异常并静默回退默认配置的问题：
  - 新增 `DaemonSettingsBridge`，在 `ContentResolver` 不可用时自动切换至 `settings get global` + TTL 内存缓存 + `/data/local/tmp/virtualstage_config.json` 持久化兜底，并在保存配置时经 `SYNC_CONFIG <json>` 直接同步给守护进程，恢复固定分辨率、单应用预设、挂起自动静音、安全保护阈值与常驻通知开关在守护进程侧的正常生效，同时消除冷启动 `recoverStaleMutes` 警告。

**English**

### Fixed

- Fixed screen flicker, full-screen task freeze, and unresponsive gesture navigation / status bar when leaving a whitelisted app via gesture back or app switching with `autoStageOnLeave` enabled on Android 16 (ColorOS 16 / HyperOS 3), caused by calling `moveRootTaskToDisplay` before the Shell transition finished (#1, #2):
  - Added a `650ms` initial settle delay and polling gate waiting for `TransitionController.inTransition()` to finish and the left task on Display #0 to become non-visible (`visible == false`), aborting cleanly if the user switches back or the wait times out.
  - Added a `2500ms` return cooldown across all Display #0 return paths (Recents, launcher reuse, and manual unstage) to prevent immediate re-staging bounce-back.
- Fixed `StageDaemon` (UID 0 `app_process`) failing to read `Settings.Global` via `ContentResolver` on Android 16 (`Unable to find app for caller`) and silently falling back to default `StageConfig`:
  - Added `DaemonSettingsBridge` to latch onto `settings get global`, a short-TTL cache, and `/data/local/tmp/virtualstage_config.json` backup fallback, and pushed `SYNC_CONFIG <json>` directly when saving settings—restoring fixed resolution, per-app overrides, auto-mute, safety thresholds, and ongoing notification toggles while eliminating cold-start `recoverStaleMutes` warnings.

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

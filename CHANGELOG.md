# Changelog

<!--
Release notes are generated from the matching `## vX.Y.Z` section, verbatim.
-->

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

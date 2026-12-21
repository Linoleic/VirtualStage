# VirtualStage

[English](README.md) | [简体中文](README_CN.md)<br>
[架构原理](ARCHITECTURE_CN.md) · [构建与发版](BUILDING_CN.md) · [更新日志](CHANGELOG.md)

> 可前往 [GitHub Releases](https://github.com/Linoleic/VirtualStage/releases) 下载安装包（支持通过 [`xposed_update.json`](xposed_update.json) 检查更新）。

[![Release](https://img.shields.io/github/v/release/Linoleic/VirtualStage?label=release)](https://github.com/Linoleic/VirtualStage/releases)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-11%2B%20%28verified%20on%2016%20%2F%2017%29-green.svg)](https://developer.android.com)
[![LibXposed API](https://img.shields.io/badge/LibXposed-min%20101%20%C2%B7%20target%20102-orange.svg)](https://github.com/libxposed)

**VirtualStage**（`io.github.linoleic.virtualstage`）是一款支持 **Root + LSPosed 完整模式**与 **Shizuku 免 Root 轻量模式**的 Android 后台虚拟屏工具。它可将运行中的任务转移到隔离虚拟屏继续渲染与运行，支持 60fps 实时预览、远程触控与返回键注入、AppOps 静音以及 **Virtual ADB 自动化桥接（如后台运行 MAA）**；在完整模式下，还可注入**系统框架（`system`）**实现真实锁屏保活、物理屏熄屏、防重启护栏与静默后台归还。

> **模式说明**：默认 **自动（`AUTO`）** 优先使用 Root + LSPosed（完整模式），无 Root 时自动切换为 **Shizuku 免 Root 轻量模式**（`uid 2000`）。无需 Hook 任何目标应用。

---

## 核心功能

- **双运行模式（完整 / 免 Root 轻量）**：
  - **Shizuku 轻量模式（免 Root）**：通过 Shizuku `UserService` 与 `SocketPair` 复用二进制流协议（零文件落盘、零额外 TCP 端口），完整支持虚拟屏挂起/归还、H.264/JPEG 预览、远程触控、悬浮小窗、AppOps 静音、资源监控与 **Virtual ADB Bridge**；遇不支持 `ADD_TRUSTED_DISPLAY` 的 ROM 自动逐级降级 `VIRTUAL_DISPLAY_FLAG_*`。
  - **Root + LSPosed 完整模式**：在以上能力基础上额外提供真实锁屏持续挂机、仅熄灭物理屏、静默退回主屏底层、防切屏重建护栏、系统/OEM 防冻结、音频焦点隔离、电源键联动与开机自启。
- **后台自动化桥接（Virtual ADB Bridge）**：在守护进程内提供严格白名单制的虚拟 ADB 监听（默认仅 `127.0.0.1:5556`，可选局域网），将隔离虚拟屏暴露给 MAA / MaaFramework 等工具（支持 `shell_v2`、`screencap | gzip -1` `RawWithGzip` 快速截帧、内存 `sync:`、触控与按键），拦截任意系统 Shell 执行（`su` 返回退出码 `126`）。
- **真实锁屏持续挂机（完整模式）**：主屏正常熄屏上锁时，后台隔离虚拟屏仍保持独立唤醒与持续渲染，并自动豁免系统休眠（Doze）与后台断网限制；支持「白名单应用在前台时按电源键自动转入虚拟屏并锁屏」以及「切换离开白名单应用时自动挂起」。
- **防切屏重建与原画质保持**：完整模式下抑制任务迁入/归还时的 Activity 重建；虚拟屏尺寸默认**跟随主屏原生分辨率与 DPI**（避免挂起后渲染分辨率退化），同时提供 3 组常用预设与自定义宽高/DPI。
- **60fps 实时预览与远程触控**：卡片缩略图实时刷新，点开预览弹窗可查看最高 60fps 硬件 H.264 画面（编码器不可用时自动降级为 JPEG 流）；高分辨率虚拟屏自动启用 GPU 等比缩放，支持横竖屏动态同步、多点触控与虚拟返回键注入。
- **快捷入口与诊断导出**：内置「一键挂机」与「物理熄屏」系统快捷设置磁贴、悬浮小窗预览（可选默认直通触摸），以及一键收集/复制/导出/分享完整运行诊断报告。

---

## 环境要求与兼容性

| 能力 / 要求 | Root + LSPosed 完整模式 | Shizuku 免 Root 轻量模式 |
| :--- | :--- | :--- |
| **前置依赖** | Root（KernelSU / Magisk / APatch）+ LSPosed（LibXposed API 101+，仅勾选 `system`） | Shizuku（无线调试 / ADB 启动，`uid 2000`） |
| **Android 版本** | Android **11**（`minSdk 30`）及以上 | Android **11**（`minSdk 30`）及以上 |
| **虚拟屏挂起 / 归还** | ✅（含静默退回 D#0 后台） | ✅（归还时按系统能力切回前台） |
| **60fps H.264 / JPEG 预览与触控** | ✅ | ✅（HyperOS 需开启「USB 调试（安全设置）」） |
| **Virtual ADB Bridge（后台跑 MAA）** | ✅ | ✅ |
| **应用静音** | ✅（AppOps + 音频焦点隔离） | ⚠️ 仅 AppOps（无音频焦点隔离） |
| **资源监控** | ✅（CPU / PSS 内存 / FPS / 温控） | ✅（`smaps_rollup` 受限时自动回退 `VmRSS`） |
| **锁屏保活 / 防冻结 / 防重启 / 物理熄屏** | ✅ | ❌（设置页自动置灰并提示） |
| **开机自启** | ✅ | ❌（重启后需重新启动 Shizuku） |

| 已验证环境 | 状态 |
| :--- | :--- |
| **Android 17 / Pixel 7 Pro（AOSP）** | 已验证 Root+LSPosed 完整模式（锁屏保活、`AppCompatRecreateOnConfigChangePolicy` 防重建、60fps H.264 预览、触控/返回键注入、最近任务归还）与 Shizuku 免 Root 轻量模式（`flags=0x15cc9` 虚拟屏、H.264 预览、远程触控、AppOps 静音、Virtual ADB Bridge） |
| **Android 16 / HyperOS 3（小米平板）** | 已验证 Root+LSPosed 完整模式、Shizuku 轻量模式、Virtual ADB Bridge（实测 MAA `v6.23.5` 日常流程）与 GPU 缩放 H.264 预览 |
| **Android 11–15 / 其他 OEM ROM** | ⚠️ 未经完整验证（部分定制系统的私有省电、权限或窗口管理策略可能存在差异） |
| **Android 7–10** | ❌ 不支持（`minSdk 30`） |

---

## 安装与快速开始

### 方式 A：Shizuku 免 Root 轻量模式
1. 安装并启动 **Shizuku**（通过无线调试或电脑 ADB 启动）。
2. 从 [Releases](https://github.com/Linoleic/VirtualStage/releases) 下载并安装 `VirtualStage-<VersionCode>-<VersionName>.apk`。
3. 打开 VirtualStage，在控制台或 **设置 → 运行模式** 点击 **授权 Shizuku** 并允许。
4. 确认控制台显示 **Shizuku 轻量模式 · 已就绪** 即可使用（HyperOS 等机型如需触控注入，请同时开启开发者选项中的「USB 调试（安全设置）」）。

### 方式 B：Root + LSPosed 完整模式
1. **安装 APK**：从 [Releases](https://github.com/Linoleic/VirtualStage/releases) 下载 `VirtualStage-<VersionCode>-<VersionName>.apk` 并安装。
2. **在 LSPosed 中启用**：打开 **LSPosed 管理器 → 模块 → VirtualStage**，启用模块并勾选 **系统框架（`system`）** 作用域（支持自动读取安装包内置 `scope.list`）。
3. **重启设备**：重启手机或平板，使 `system_server` 模块加载生效。
4. **验证状态**：打开 VirtualStage 并授予 Root 权限，确认控制台顶部状态卡显示 **已就绪**；若遇到异常，状态卡会提示具体缺口，也可点击右上角状态图标查看详情与日志。

<details>
<summary>从 Debug 测试包切换至正式签名包</summary>

1. 卸载旧的 `debug` 签名版本（保存在 `Settings.Global` 中的白名单与规则设置会保留）。
2. 安装正式签名的 `Release` APK。
3. 在 LSPosed 管理器中重新启用 `VirtualStage`、确认勾选 **系统框架** 后重启一次设备，再打开应用授予 Root 权限。

</details>

<details>
<summary>卸载与清理</summary>

1. 在应用内先将所有后台挂机中的应用点击 **归还主屏**，并确认无运行中的虚拟屏。
2. 在 LSPosed 管理器中取消勾选或关闭 `VirtualStage` 模块。
3. 卸载 APK 并重启设备。
- 若无法打开应用或希望手工清理残留状态，请参阅 [手动清理与排障命令](ARCHITECTURE_CN.md#手动清理与排障命令)。

</details>

---

## 使用说明

VirtualStage 提供三个主页面（**控制台**、**白名单**、**设置**），窄屏使用底部导航栏，平板宽屏自动切换为侧边导航栏与双栏排版：

### 1. 控制台
- **状态与服务控制**：正常就绪时保持精简显示，仅在缺少 Root、框架未加载、后台服务离线、锁屏保护未生效或电量过低时展示具体异常胶囊；支持一键启动后台服务与退出物理熄屏。
- **后台挂机任务**：显示已迁入虚拟屏的任务列表与缩略图；点击缩略图或「预览」打开交互式实时预览弹窗，支持旋转、暂停/继续、多点触控、虚拟返回键及「归还主屏」。
- **主屏正在运行**：列出主屏可手动挂起的任务，支持一键转入后台虚拟屏。
- **系统诊断与高级控制**：提供预建/清理空闲虚拟屏、5 秒熄屏安全测试，以及右上角状态弹窗与「查看 / 导出日志」。

### 2. 白名单
- 支持按应用名称或包名实时搜索，提供 **全部 / 已选 / 系统与隐藏组件** 过滤标签与一键清空。
- 勾选进入白名单的应用将在「按电源键自动挂起并锁屏」、「切换应用时自动挂起」及 HyperOS 防冻结保护中自动生效。

### 3. 设置
- **运行模式**：在 **自动 / Root+Xposed / Shizuku** 之间切换，查看 Shizuku 授权与服务状态；切换模式时会自动清理空闲的旧后端进程。
- **锁屏与后台保活**：控制锁屏持续渲染、按电源键自动挂起并锁屏、切换应用时自动挂起、挂起后自动静音与常驻通知（轻量模式下仅完整模式可用项会自动置灰并说明）。
- **仅熄灭屏幕（兼容模式）**：在未开启「按电源键自动挂起并锁屏」时生效，支持单次熄屏超时保护、低电量自动亮屏与 5 秒安全测试。
- **虚拟屏画质与尺寸**：默认 **跟随主屏原生**，可选 3 组常用预设或自定义宽高与 DPI，并支持悬浮小窗默认直通触摸。
- **后台自动化桥接（Virtual ADB）**：开启后监听 `127.0.0.1:5556`（可选局域网）并提供隔离虚拟屏分辨率设置、地址与 `adb forward` 一键复制。
- **安全保护、外观与关于**：低电量/过热自动归还、主题与动态取色、中英文切换、配置导入导出、检查更新与版本/协议信息。

---

## 常见问题与排查

<details>
<summary><strong>提示「系统框架尚未生效」或「系统侧模块版本不一致」</strong></summary>

- **系统框架尚未生效**：确认已在 LSPosed 管理器中启用 `VirtualStage` 且作用域勾选了 **系统框架（`system`）**，然后重启设备。
- **版本不一致**：更新 APK 后，如果改动了系统侧 Hook 代码，`system_server` 无法在运行中热更新，重启一次设备即可同步；若只改动了界面或守护进程逻辑，且当前无挂起任务时，应用会自动热重启后台服务。

</details>

<details>
<summary><strong>部分游戏切入后台后闪退，或归还主屏后战斗画面变模糊</strong></summary>

- **跨屏闪退/重启**：`TaskRelaunchGuardHooks` 已在 Android 16 与 Android 17 上拦截虚拟屏迁移导致的破坏性 Activity 重建；若仍遇到特定应用异常，请在控制台右上角状态弹窗导出诊断报告排查日志。
- **归还后画面变模糊**：部分 Unity 游戏在战斗场景内不会于分辨率恢复后重建离屏渲染缓冲。请保持 **设置 → 虚拟屏画质与尺寸** 为默认的 **跟随主屏原生**（`matchMainDisplay`），即可避免切屏导致渲染分辨率下降。

</details>

<details>
<summary><strong>预览画面黑屏或部分受保护页面无法显示</strong></summary>

- 若目标窗口设置了 `FLAG_SECURE`（如部分支付、密码或受 DRM 保护的内容），Android SurfaceFlinger 会阻止虚拟屏抓帧与编码输出，属于系统安全机制限制；常规游戏与普通应用不受影响。

</details>

<details>
<summary><strong>从最近任务直接点回已挂起应用时没有过渡动画</strong></summary>

- 从系统最近任务或桌面图标拉起处于虚拟屏中的任务时，系统侧会执行跨显示器重挂载，当前可能不会触发系统默认的缩放过渡动画，属已知现象。

</details>

<details>
<summary><strong>其他第三方 OEM ROM 是否可用</strong></summary>

- 本项目当前仅在 **AOSP（Pixel）** 与 **HyperOS** 上完成完整验证。其他定制 ROM 可能存在私有后台冻结、电源组管理或窗口重挂载差异，不保证所有功能都能完整生效。

</details>

---

## 开源协议与扩展文档

- 本项目基于 [GNU GPL-3.0](LICENSE) 协议开源。
- **延伸阅读**：[ARCHITECTURE_CN.md](ARCHITECTURE_CN.md)（系统架构、Hook 清单与预览/输入链路） · [BUILDING_CN.md](BUILDING_CN.md)（源码构建、签名与发版流程） · [CHANGELOG.md](CHANGELOG.md)（版本变更日志）。

# PhantomStage

**PhantomStage**（`0.1.0-beta` · `io.github.linoleic.phantomstage`）是一款基于 **Root + LSPosed（Modern Xposed API / libxposed）** 的 Android 后台虚拟屏挂机工具。  
无需 Hook 目标应用，只需将模块作用于**系统框架（`android`）**，即可将运行中的任务转移到隔离虚拟屏继续渲染与运行，并支持主屏正常锁屏、仅熄灭物理屏、60fps 实时预览以及远程触控与返回键注入。

> **适配范围**
> - **可靠适配**：当前完整测试并支持 **AOSP（Pixel）** 与 **HyperOS**（已在 Android 16 / HyperOS 3 与 Android 17 / AOSP 实机验证）。
> - **运行条件**：必须具备 **Root 权限** 与 **LSPosed（`libxposed` API 101–102）**，不提供 Shizuku 降级方案。
> - **其他系统**：其他第三方 OEM ROM 未经针对性适配，可能存在私有省电或窗口管理差异，不保证全部特性生效。

---

## 核心功能

- **真实锁屏持续挂机（主模式）**  
  主屏正常熄屏上锁时，后台隔离虚拟屏仍保持独立唤醒与持续渲染，并自动豁免系统休眠（Doze）与后台断网限制；支持「白名单应用在前台时按电源键自动转入虚拟屏并锁屏」以及「切离白名单应用时自动挂起」。
- **防切屏重建与原画质保持**  
  在任务迁入虚拟屏或归还主屏时抑制不必要的 Activity 重建，避免游戏类应用跨屏切换崩溃或重启。虚拟屏尺寸默认**跟随主屏原生分辨率与 DPI**（避免部分游戏在挂起后渲染分辨率退化），同时提供 3 组常用预设与自定义宽高/DPI（含一键填充主屏 50% 尺寸）。
- **60fps 实时预览与远程触控**  
  卡片缩略图实时刷新，点开预览弹窗可查看最高 60fps 硬件 H.264 画面（编码器不可用时自动降级为 JPEG 流）；高分辨率虚拟屏自动启用 GPU 等比缩放，完整保留画面无裁切；支持横竖屏动态同步、多点触控与虚拟返回键注入。
- **无感归还与快捷入口**  
  从系统**最近任务**或**桌面图标**重新打开已挂起应用时，自动将任务迁回主屏并回收空闲虚拟屏；内置「一键挂机」与「物理熄屏」系统快捷设置磁贴，支持开机自启。
- **仅熄灭物理屏（兼容模式）**  
  不触发系统深度休眠，仅关闭主物理屏显示面板供电，提供超时自动恢复、低电量自动亮屏与 5 秒安全测试。
- **HyperOS 专项防冻结与诊断导出**  
  自动豁免 HyperOS / MIUI 后台冻结与查杀机制（AOSP 设备上自动跳过）；内置一键收集并导出/分享完整运行诊断报告。

---

## 环境要求

- **系统版本**：Android 11 及以上（`minSdk 30`，`targetSdk 36`）
- **支持 ROM**：**AOSP（Pixel）**、**HyperOS**
- **Root 权限**：用于拉起后台守护进程及写入全局配置兜底
- **LSPosed 环境**：支持 Modern Xposed API（`libxposed` 101–102），作用域仅需勾选 **系统框架（`android`）**

---

## 快速使用

1. 安装 `PhantomStage` APK，在 LSPosed 中启用模块并勾选 **系统框架** 作用域。
2. **重启设备**，让系统级保护生效。
3. 打开应用授予 Root 权限，确认控制台显示「已就绪」。
4. 在 **白名单** 中勾选需要挂机的应用，在 **设置** 中按需调整挂机策略与虚拟屏尺寸（默认跟随主屏原生分辨率与 DPI）。
5. 白名单应用位于前台时按下电源键即可转入后台并锁屏，或通过控制台 / 快捷磁贴手动挂起；点击缩略图可随时预览并触控画面，点击「归还主屏」或从最近任务/桌面点回即可恢复。

---

## 从源码构建

- **环境**：JDK 17、Android SDK（`compileSdk 37`）
- **单测与 Debug 构建**：
  ```bash
  ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  ```
- **Release 构建**：
  ```bash
  ./gradlew :app:assembleRelease
  ```
- **Windows 提示**：若在本机遇到 Gradle Daemon IPv6 锁通信异常，可附加 `-Djava.net.preferIPv4Stack=true`。
- **签名与开源协议**：`release` 构建优先读取根目录 `keystore.properties`（模板见 [keystore.properties.example](keystore.properties.example)），未配置时自动回退到 `debug` 签名；项目采用 [GPL-3.0](LICENSE) 开源协议。

---

## 注意事项与已知限制

- 只要修改了 `system_server` 相关代码并重新安装 APK，就必须**重启设备**才能生效最新系统模块（控制台检测到版本指纹不一致时会主动提示）；若仅调整界面或守护进程逻辑，且当前无挂起任务时，应用会自动热重启后台服务。
- 从 `debug` 签名切换为正式 `release` 签名时，需要先卸载旧包再安装，并在 LSPosed 中重新勾选作用域后重启一次设备。
- 从系统最近任务直接拉起处于虚拟屏中的任务时，由于涉及跨显示器重挂载，可能不会触发系统默认的缩放过渡动画。

---

## 技术架构与开发文档

如果你希望了解三进程通信模型、`system_server` Hook 清单、Android 16 / 17 适配细节、H.264 / OpenGL ES 预览流与触控注入实现，请参阅 **[ARCHITECTURE.md](ARCHITECTURE.md)**；版本变更记录见 **[CHANGELOG.md](CHANGELOG.md)**。

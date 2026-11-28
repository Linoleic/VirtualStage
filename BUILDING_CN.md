# 构建与发版指南（Building & Releasing）

[English](BUILDING.md) | [简体中文](BUILDING_CN.md) | [← 返回 README](README_CN.md)

---

## 构建环境要求

- **JDK**：21（Gradle / AGP 运行时；编译目标为 Java 17）
- **Android SDK**：Platform 37（`compileSdk = 37`、`targetSdk = 36`、`minSdk = 30`）

---

## 构建与测试命令

```bash
# 单元测试（纯 JVM）与 Lint 检查
./gradlew :app:testDebugUnitTest :app:lintDebug

# Debug / Release APK
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease

# Release 重要 Lint 校验
./gradlew :app:lintVitalRelease
```

本地依赖已缓存时可附加 `--offline` 加速：

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease --offline
```

- **Windows 提示**：若本机遇到 Gradle Daemon IPv6 锁通信异常，可附加 `-Djava.net.preferIPv4Stack=true`。
- **Release 产物与 R8**：输出路径为 `app/build/outputs/apk/release/app-release.apk`；`release` 构建默认开启 `isMinifyEnabled = true`，混淆保留规则定义在 [`app/proguard-rules.pro`](app/proguard-rules.pro)。

---

## 签名配置

1. 将根目录 [`keystore.properties.example`](keystore.properties.example) 复制为 `keystore.properties`（已在 `.gitignore` 中忽略），并填入 `storePassword`、`keyPassword`、`keyAlias` 与 `storeFile`。
2. 若未配置 `keystore.properties` 或密钥库文件不存在，`assembleRelease` 会输出警告并自动回退到 `debug` 签名，方便本地直接编译验证。

> 使用不同证书签名的 APK 无法直接覆盖安装（例如从 `debug` 切换为正式 `release` 签名），需先卸载旧版本再安装。

---

## `tools/probe` 测试探针

[`tools/probe`](tools/probe) 是用于真机调试的独立辅助应用（包名 `com.virtualstage.probe`），包含 `ProbeActivity`，用于测试虚拟屏内的多点触控落点、系统返回回调以及横竖屏动态切换行为，不属于 LSPosed 模块本体。

---

## 版本号与发布流程

[`app/build.gradle.kts`](app/build.gradle.kts) 会从 Git 状态自动推导版本与校验字段：

- **`versionName`**：读取最近可达的 Git Tag（`git describe --tags --abbrev=0`，无 Tag 时回退 `0.1.0-beta`）；若工作区存在未提交改动，会自动附加 `-local` 后缀。
- **`versionCode`**：`100` 加上 `origin/master`、`origin/main` 与 `HEAD` 中的最大提交数。
- **`HOOK_BUILD_ID` & `HOOK_CONTENT_HASH`**：写入 `BuildConfig`，分别记录 Git 短 SHA（含 `-dirty` 标记）以及 `hook/` 与 `StageModels.kt` 的 SHA-256 指纹，供控制台判断 `system_server` 是否需要重启同步。

可通过 Gradle 属性手动覆写版本字段：

```bash
./gradlew :app:assembleRelease -PvirtualStageVersionName=0.1.0-beta -PvirtualStageVersionCode=111
```

### 正式发版步骤

1. 在 [`CHANGELOG.md`](CHANGELOG.md) 顶部补充对应版本的中英文更新日志（`## vX.Y.Z - YYYY-MM-DD`）。
2. 更新 [`xposed_update.json`](xposed_update.json) 中的 `version`、`versionCode` 与 `zipUrl`，确保与 [`app/build.gradle.kts`](app/build.gradle.kts) 及即将创建的 Release Tag 一致。
3. 提交更改后保持工作区干净，执行：
   ```bash
   ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
   ```
4. 打 Tag 并推送（例如 `<versionCode>-<versionName>`），在 GitHub Releases 上传正式签名后的 `VirtualStage-<versionCode>-<versionName>.apk`。

### CI 与自动发版

- **[`.github/workflows/build.yml`](.github/workflows/build.yml)**：在推送到 `main` 分支或提交 Pull Request 时自动运行 `test_release_notes.py`、`:app:testDebugUnitTest`、`:app:lintDebug` 与 `:app:assembleRelease`。
- **[`.github/workflows/release.yml`](.github/workflows/release.yml)**：推送 `<versionCode>-<versionName>` 格式 Tag 时自动触发，依次校验签名证书、`xposed_update.json`、R8 体积上限与 `CHANGELOG.md` 更新日志，随后发布 GitHub Release。
- **仓库 Secrets 配置**：
  - `RELEASE_KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`：用于 CI 自动对 Release APK 进行正式签名。
  - `LSPOSED_REPO_TOKEN` *（可选）*：具备 `Xposed-Modules-Repo/io.github.linoleic.virtualstage` 写入权限的 Token；配置后，正式版本（非 Pre-release）会自动同步发布到 Xposed 官方模块仓库，Pre-release 仅保留在 GitHub Releases。

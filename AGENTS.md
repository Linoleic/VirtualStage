# VirtualStage Agent Guidelines (Local)

## Git & Commits
- **Atomic commits**: One logical feature or fix per commit, independently buildable and covered by unit tests.
- **Commit style**: English Conventional Commits (`feat(scope): ...`, `fix(scope): ...`, `refactor(scope): ...`, `chore: ...`).
- **Auto-commit policy**: Only create a local `git commit` after thorough verification (unit tests + live device check when applicable). Never run `git push` or create release tags without explicit user approval.

## Build & Shell Environment
- **Shell**: Windows PowerShell 5.1 — never use `&&` or `||` command chaining (use `;` and check `$LASTEXITCODE`); quote Gradle `-Pkey=val` arguments containing dots.
- **Gradle**: Clear `$env:JAVA_TOOL_OPTIONS = ""` before invoking `.\gradlew.bat`. Verify changes with `:app:testDebugUnitTest :app:lintDebug :app:assembleRelease`.
- **Release notes**: Run `python -m unittest discover -s .github/scripts -p "test_release_notes.py"` and verify `release_notes.py <version> CHANGELOG.md <output>` before tagging.

## Device Verification
- **Online ADB device**: Default to live device verification for new features, core fixes, or daemon refactors.
- **In-place upgrade**: If the connected device already runs a release-signed build, build and install `app/build/outputs/apk/release/app-release.apk` with `adb install -r` so app data and signing stay intact.
- **Cleanup**: Restore the device's initial `virtualstage_config` baseline, verify zero lingering VirtualDisplays (`dumpsys display | grep -i VirtualStage`), check zero crashes/ANRs, and remove temporary files from `/sdcard` and `/data/local/tmp`.
- **Never reboot** or toggle system connectivity without explicit user permission.

## Architecture & Compatibility Invariants
- **Hook ABI hash**: `app/src/main/java/com/virtualstage/model/HookContractModels.kt` and everything under `app/src/main/java/com/virtualstage/hook/` are hashed into `HOOK_CONTENT_HASH`. Do not modify them for daemon/UI-only changes so upgrades do not require a reboot.
- **Pure-Java daemon collaborators**: `StageDaemon` and its helpers in `com.virtualstage.daemon` execute inside bare `/system/bin/app_process` (UID 0) and Shizuku `:shizuku` (`StageUserService`, UID 2000). Keep them pure Java without AndroidX or Coroutine dependencies.
- **Daemon status JSON contract**: `DaemonStatus.fromJson` maps `"ok"` directly to `connected`. Keep `"ok": true` on connected status payloads and expose explicit operation-outcome flags (`staged`, `unstaged`, `unstagedAll`, `globalPersisted`, `daemonApplied`, etc.).
- **JVM unit tests**: `testOptions.unitTests.isReturnDefaultValues` is disabled; never call unguarded `android.util.Log.*` inside code exercised directly by JVM unit tests.
- **i18n parity**: Keep `app/src/main/res/values/strings.xml` and `app/src/main/res/values-zh/strings.xml` synchronized with exact key parity.

## Documentation Style
- **User-facing docs** (`CHANGELOG.md`, `README*.md` feature overviews): Keep each bullet to 1 crisp sentence focused on user-visible behavior; avoid class/file/method/command names, internal constants, benchmark numbers, and nested parenthetical remarks.
  - Bad: `新增 TaskStagingFilter，在 display0Tasks 过滤 WINDOWING_MODE_MULTI_WINDOW (6)`
  - Good: `过滤系统气泡、分屏与画中画等特殊窗口，避免将其误列为可挂起应用或强行迁移至虚拟屏`
- **Technical/reference docs** (`ARCHITECTURE*.md`, README FAQ): Keep exact parameters, protocols, architecture diagrams, and troubleshooting commands here.

## Safety & Privacy
- Never commit, print, or log keystore credentials, device serials, private LAN IPs, or personal paths inside tracked repository files.

## Communication
- Reply concisely in Chinese Markdown with clickable `file://` links using forward slashes.

package com.virtualstage.daemon;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Deflater;

/**
 * Strict allowlist command router for Virtual ADB Bridge.
 * Never executes arbitrary shell commands: only virtual-display automation protocols
 * (screencap, MaaTouch, minitouch, minicap, input, am, wm, dumpsys, getprop, pm) are served.
 */
final class VirtualAdbCommandRouter {

    interface BridgeBackend {
        int ensureBridgeDisplay();
        VirtualDisplayPool.DisplayGeometry getBridgeGeometry(int displayId);
        int getBridgeDpi(int displayId);
        int getProcessPid();
        FrameCaptureService.RawFrame captureRgba(int displayId);
        byte[] capturePng(int displayId);
        byte[] captureJpeg(int displayId, int quality);
        boolean injectTap(int displayId, float x, float y);
        boolean injectSwipe(int displayId, float x1, float y1, float x2, float y2, long durationMs);
        boolean injectKey(int displayId, int keyCode);
        boolean injectKeyAction(int displayId, int keyCode, boolean down);
        boolean injectTouchAction(int displayId, PointerTracker tracker, char action, int pointerId, float x, float y);
        void cancelTouchTracker(int displayId, PointerTracker tracker);
        String launchOnBridgeDisplay(int displayId, List<String> amStartArgs);
        boolean forceStopPackage(String pkg);
        StageDaemon.TaskSummary getTopTaskOnDisplay(int displayId);
        String listPackages(String filter);
        String getPackagePath(String pkg);
        String getSafeProp(String key);
    }

    static final class CommandResult {
        final byte[] stdout;
        final byte[] stderr;
        final int exitCode;

        CommandResult(byte[] stdout, byte[] stderr, int exitCode) {
            this.stdout = stdout != null ? stdout : new byte[0];
            this.stderr = stderr != null ? stderr : new byte[0];
            this.exitCode = exitCode;
        }

        static CommandResult okText(String text) {
            return new CommandResult(text.getBytes(StandardCharsets.UTF_8), null, 0);
        }

        static CommandResult okBytes(byte[] bytes) {
            return new CommandResult(bytes, null, 0);
        }

        static CommandResult error(int code, String stderr) {
            return new CommandResult(null, stderr.getBytes(StandardCharsets.UTF_8), code);
        }
    }

    private static final int MAX_VFS_FILES = 8;
    private static final int MAX_VFS_FILE_BYTES = 16 * 1024 * 1024;
    private static final long MAX_VFS_TOTAL_BYTES = 32L * 1024L * 1024L;

    private final BridgeBackend backend;
    private final ConcurrentHashMap<String, byte[]> virtualFs = new ConcurrentHashMap<>();
    private final AtomicLong vfsBytes = new AtomicLong(0L);

    VirtualAdbCommandRouter(BridgeBackend backend) {
        this.backend = backend;
    }

    void putVirtualFile(String rawPath, byte[] content) {
        String key = VirtualAdbProtocolHelper.normalizeVirtualPath(rawPath);
        if (key.isEmpty() || content == null || content.length > MAX_VFS_FILE_BYTES) return;
        byte[] prev = virtualFs.remove(key);
        if (prev != null) vfsBytes.addAndGet(-prev.length);
        while (virtualFs.size() >= MAX_VFS_FILES || (vfsBytes.get() + content.length) > MAX_VFS_TOTAL_BYTES) {
            Iterator<Map.Entry<String, byte[]>> it = virtualFs.entrySet().iterator();
            if (!it.hasNext()) break;
            Map.Entry<String, byte[]> victim = it.next();
            if (virtualFs.remove(victim.getKey(), victim.getValue())) {
                vfsBytes.addAndGet(-victim.getValue().length);
            }
        }
        virtualFs.put(key, content);
        vfsBytes.addAndGet(content.length);
    }

    byte[] getVirtualFile(String rawPath) {
        String key = VirtualAdbProtocolHelper.normalizeVirtualPath(rawPath);
        return key.isEmpty() ? null : virtualFs.get(key);
    }

    boolean removeVirtualFile(String rawPath) {
        String key = VirtualAdbProtocolHelper.normalizeVirtualPath(rawPath);
        byte[] removed = key.isEmpty() ? null : virtualFs.remove(key);
        if (removed != null) {
            vfsBytes.addAndGet(-removed.length);
            return true;
        }
        return false;
    }

    static boolean isMaaTouchInvocation(String cmd) {
        if (cmd == null) return false;
        String lower = cmd.toLowerCase(Locale.ROOT);
        return lower.contains("com.shxyke.maatouch.app") || lower.contains("maatouch");
    }

    static boolean isMinitouchInvocation(String cmd) {
        if (cmd == null) return false;
        String lower = cmd.toLowerCase(Locale.ROOT);
        return lower.contains("minitouch") && !lower.contains("kill") && !lower.contains("rm ") && !lower.contains("chmod ");
    }

    static boolean isMinicapInvocation(String cmd) {
        if (cmd == null) return false;
        String lower = cmd.toLowerCase(Locale.ROOT);
        return lower.contains("minicap") && !lower.contains("kill") && !lower.contains("rm ") && !lower.contains("chmod ");
    }

    CommandResult executeOneShot(String rawCmd) {
        if (rawCmd == null || rawCmd.trim().isEmpty()) {
            return CommandResult.okText("");
        }
        String trimmed = rawCmd.trim();
        // Fast-path: check pipelines like `screencap | gzip -1` or `screencap -p | base64`
        if (trimmed.contains("|")) {
            List<String> compound = VirtualAdbProtocolHelper.splitCompoundCommands(trimmed);
            if (compound.size() == 1) {
                return executePipeline(compound.get(0));
            }
        }

        List<String> parts = VirtualAdbProtocolHelper.splitCompoundCommands(trimmed);
        ByteArrayOutputStream stdoutBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream stderrBuf = new ByteArrayOutputStream();
        int lastCode = 0;
        for (String part : parts) {
            CommandResult res = part.contains("|")
                    ? executePipeline(part)
                    : executeSingle(part);
            try {
                if (res.stdout.length > 0) stdoutBuf.write(res.stdout);
                if (res.stderr.length > 0) stderrBuf.write(res.stderr);
            } catch (IOException ignored) {
            }
            lastCode = res.exitCode;
            if (lastCode != 0 && trimmed.contains("&&")) {
                break;
            }
        }
        return new CommandResult(stdoutBuf.toByteArray(), stderrBuf.toByteArray(), lastCode);
    }

    private CommandResult executePipeline(String pipeline) {
        String[] stages = pipeline.split("\\|");
        if (stages.length == 0) return CommandResult.okText("");
        CommandResult cur = executeSingle(stages[0].trim());
        if (cur.exitCode != 0) return cur;
        for (int i = 1; i < stages.length; i++) {
            String stage = stages[i].trim();
            List<String> args = VirtualAdbProtocolHelper.tokenizeArgs(stage);
            if (args.isEmpty()) continue;
            String bin = basename(args.get(0));
            if ("gzip".equals(bin)) {
                try {
                    int level = Deflater.DEFAULT_COMPRESSION;
                    for (int idx = 1; idx < args.size(); idx++) {
                        String a = args.get(idx);
                        if ("--fast".equals(a)) {
                            level = 1;
                        } else if ("--best".equals(a)) {
                            level = 9;
                        } else if (a.length() == 2 && a.charAt(0) == '-' && a.charAt(1) >= '1' && a.charAt(1) <= '9') {
                            level = a.charAt(1) - '0';
                        }
                    }
                    cur = CommandResult.okBytes(VirtualAdbProtocolHelper.gzipCompress(cur.stdout, level));
                } catch (IOException e) {
                    return CommandResult.error(1, "gzip failed: " + e.getMessage() + "\n");
                }
            } else if ("base64".equals(bin)) {
                String encoded = Base64.getEncoder().encodeToString(cur.stdout) + "\n";
                cur = CommandResult.okText(encoded);
            } else if ("cat".equals(bin)) {
                // passthrough
            } else if ("sed".equals(bin) || "tr".equals(bin)) {
                // Only used by legacy tools to normalize line endings from screencap -p
                // Keep output intact to avoid corrupting binary PNG data.
            } else if ("head".equals(bin)) {
                cur = applyHeadFilter(cur.stdout, args);
            } else if ("tail".equals(bin)) {
                cur = applyTailFilter(cur.stdout, args);
            } else if ("grep".equals(bin)) {
                cur = applyGrepFilter(cur.stdout, args);
            } else if ("sort".equals(bin)) {
                cur = applySortFilter(cur.stdout);
            } else {
                return CommandResult.error(126, "VirtualStage Virtual ADB: command not permitted\n");
            }
        }
        return cur;
    }

    private CommandResult executeSingle(String single) {
        List<String> args = VirtualAdbProtocolHelper.tokenizeArgs(single);
        if (args.isEmpty()) return CommandResult.okText("");
        String rawBin = args.get(0);
        String bin = basename(rawBin);

        if (isMinicapInvocation(single)) {
            return handleMinicapOneShot(args);
        }

        switch (bin) {
            case "screencap":
                return handleScreencap(args);
            case "wm":
                return handleWm(args);
            case "input":
                return handleInput(args);
            case "am":
                return handleAm(args);
            case "dumpsys":
                return handleDumpsys(args);
            case "getprop":
                return handleGetprop(args);
            case "pm":
                return handlePm(args);
            case "settings":
                if (args.size() == 4
                        && "get".equals(args.get(1))
                        && "secure".equals(args.get(2))
                        && "android_id".equals(args.get(3))) {
                    return CommandResult.okText("a1b2c3d4e5f60708\n");
                }
                return CommandResult.error(126, "VirtualStage Virtual ADB: command not permitted\n");
            case "echo": {
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i < args.size(); i++) {
                    if (i > 1) sb.append(' ');
                    sb.append(args.get(i));
                }
                sb.append('\n');
                return CommandResult.okText(sb.toString());
            }
            case "id":
                return CommandResult.okText("uid=2000(shell) gid=2000(shell) groups=2000(shell)\n");
            case "uname":
                return CommandResult.okText("Linux virtualstage armv8l\n");
            case "pwd":
                return CommandResult.okText("/data/local/tmp\n");
            case "true":
            case "mkdir":
            case "chmod":
            case "chown":
            case "kill":
            case "killall":
            case "pkill":
                return CommandResult.okText("");
            case "rm": {
                for (int i = 1; i < args.size(); i++) {
                    String a = args.get(i);
                    if (a.startsWith("-")) continue;
                    removeVirtualFile(a);
                }
                return CommandResult.okText("");
            }
            case "ls": {
                if (args.size() >= 2) {
                    String target = args.get(args.size() - 1);
                    if (!target.startsWith("-") && getVirtualFile(target) != null) {
                        return CommandResult.okText(target + "\n");
                    }
                }
                StringBuilder sb = new StringBuilder();
                for (String k : virtualFs.keySet()) {
                    sb.append(k).append('\n');
                }
                return CommandResult.okText(sb.toString());
            }
            case "cat": {
                if (args.size() >= 2) {
                    byte[] data = getVirtualFile(args.get(1));
                    if (data != null) return CommandResult.okBytes(data);
                }
                return CommandResult.error(126, "VirtualStage Virtual ADB: command not permitted\n");
            }
            case "base64": {
                if (args.size() >= 2) {
                    String path = args.get(args.size() - 1);
                    byte[] data = getVirtualFile(path);
                    if (data != null) {
                        return CommandResult.okText(Base64.getEncoder().encodeToString(data) + "\n");
                    }
                }
                return CommandResult.error(126, "VirtualStage Virtual ADB: command not permitted\n");
            }
            default:
                return CommandResult.error(126, "VirtualStage Virtual ADB: command not permitted\n");
        }
    }

    private CommandResult handleScreencap(List<String> args) {
        boolean png = false;
        String outPath = null;
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if ("-p".equals(a)) {
                png = true;
            } else if ("-d".equals(a) && i + 1 < args.size()) {
                i++; // Always capture the bound bridge display
            } else if (a.contains(">")) {
                // Ignore shell redirection tokens like 2>/dev/null
            } else if (!a.startsWith("-")) {
                outPath = a;
            }
        }
        int displayId = backend.ensureBridgeDisplay();
        if (displayId <= 0) {
            return CommandResult.error(1, "bridge display unavailable\n");
        }
        byte[] payload;
        if (png) {
            payload = backend.capturePng(displayId);
        } else {
            FrameCaptureService.RawFrame raw = backend.captureRgba(displayId);
            payload = raw != null
                    ? VirtualAdbProtocolHelper.encodeScreencapRaw(raw.width, raw.height, raw.rgba)
                    : null;
        }
        if (payload == null) {
            return CommandResult.error(1, "screencap failed\n");
        }
        if (outPath != null) {
            putVirtualFile(outPath, payload);
            return CommandResult.okText("");
        }
        return CommandResult.okBytes(payload);
    }

    private CommandResult handleMinicapOneShot(List<String> args) {
        int displayId = backend.ensureBridgeDisplay();
        VirtualDisplayPool.DisplayGeometry geo = backend.getBridgeGeometry(displayId);
        int dpi = backend.getBridgeDpi(displayId);
        if (args.contains("-i")) {
            String json = "{"
                    + "\"id\":" + displayId + ","
                    + "\"width\":" + geo.logicalWidth + ","
                    + "\"height\":" + geo.logicalHeight + ","
                    + "\"xdpi\":" + dpi + ","
                    + "\"ydpi\":" + dpi + ","
                    + "\"size\":0,"
                    + "\"density\":" + (dpi / 160f) + ","
                    + "\"fps\":60,"
                    + "\"secure\":true,"
                    + "\"rotation\":0"
                    + "}\n";
            return CommandResult.okText(json);
        }
        if (args.contains("-s")) {
            byte[] jpeg = backend.captureJpeg(displayId, 85);
            if (jpeg == null) return CommandResult.error(1, "minicap capture failed\n");
            return CommandResult.okBytes(jpeg);
        }
        return CommandResult.okText("INFO: VirtualStage minicap ready\n");
    }

    private CommandResult handleWm(List<String> args) {
        if (args.size() < 2) return CommandResult.error(1, "wm: missing subcommand\n");
        int displayId = backend.ensureBridgeDisplay();
        VirtualDisplayPool.DisplayGeometry geo = backend.getBridgeGeometry(displayId);
        String sub = args.get(1);
        if ("size".equals(sub)) {
            return CommandResult.okText("Physical size: " + geo.logicalWidth + "x" + geo.logicalHeight + "\n");
        }
        if ("density".equals(sub)) {
            return CommandResult.okText("Physical density: " + backend.getBridgeDpi(displayId) + "\n");
        }
        return CommandResult.error(126, "VirtualStage Virtual ADB: command not permitted\n");
    }

    private CommandResult handleInput(List<String> args) {
        int idx = 1;
        while (idx < args.size()) {
            String tok = args.get(idx);
            if ("-d".equals(tok) && idx + 1 < args.size()) {
                idx += 2;
            } else if ("touchscreen".equals(tok) || "keyboard".equals(tok) || "dpad".equals(tok)) {
                idx++;
            } else {
                break;
            }
        }
        if (idx >= args.size()) return CommandResult.error(1, "input: missing action\n");
        String action = args.get(idx++);
        int displayId = backend.ensureBridgeDisplay();
        try {
            switch (action) {
                case "tap": {
                    if (idx + 1 >= args.size()) return CommandResult.error(1, "input tap: missing coords\n");
                    float x = Float.parseFloat(args.get(idx));
                    float y = Float.parseFloat(args.get(idx + 1));
                    boolean ok = backend.injectTap(displayId, x, y);
                    return ok ? CommandResult.okText("") : CommandResult.error(1, "inject tap failed\n");
                }
                case "swipe": {
                    if (idx + 3 >= args.size()) return CommandResult.error(1, "input swipe: missing coords\n");
                    float x1 = Float.parseFloat(args.get(idx));
                    float y1 = Float.parseFloat(args.get(idx + 1));
                    float x2 = Float.parseFloat(args.get(idx + 2));
                    float y2 = Float.parseFloat(args.get(idx + 3));
                    long dur = (idx + 4 < args.size()) ? Long.parseLong(args.get(idx + 4)) : 300L;
                    boolean ok = backend.injectSwipe(displayId, x1, y1, x2, y2, dur);
                    return ok ? CommandResult.okText("") : CommandResult.error(1, "inject swipe failed\n");
                }
                case "keyevent": {
                    if (idx >= args.size()) return CommandResult.error(1, "input keyevent: missing key\n");
                    if ("--longpress".equals(args.get(idx)) && idx + 1 < args.size()) idx++;
                    int keyCode = VirtualAdbProtocolHelper.parseKeyCode(args.get(idx));
                    if (keyCode <= 0) return CommandResult.error(1, "unknown keycode\n");
                    boolean ok = backend.injectKey(displayId, keyCode);
                    return ok ? CommandResult.okText("") : CommandResult.error(1, "inject key failed\n");
                }
                default:
                    return CommandResult.error(126, "VirtualStage Virtual ADB: command not permitted\n");
            }
        } catch (NumberFormatException e) {
            return CommandResult.error(1, "invalid numeric argument\n");
        }
    }

    private CommandResult handleAm(List<String> args) {
        if (args.size() < 2) return CommandResult.error(1, "am: missing subcommand\n");
        String sub = args.get(1);
        if ("start".equals(sub) || "start-activity".equals(sub)) {
            int displayId = backend.ensureBridgeDisplay();
            List<String> startArgs = new ArrayList<>();
            for (int i = 2; i < args.size(); i++) {
                String a = args.get(i);
                if ("--display".equals(a) && i + 1 < args.size()) {
                    i++; // Override target display with bound bridge display
                    continue;
                }
                startArgs.add(a);
            }
            String out = backend.launchOnBridgeDisplay(displayId, startArgs);
            return CommandResult.okText(out != null ? out : "Starting on display " + displayId + "\n");
        }
        if ("force-stop".equals(sub) && args.size() >= 3) {
            String pkg = args.get(2);
            if (!VirtualAdbProtocolHelper.isValidPackageOrComponent(pkg)) {
                return CommandResult.error(1, "invalid package name\n");
            }
            boolean ok = backend.forceStopPackage(pkg);
            return ok ? CommandResult.okText("") : CommandResult.error(1, "force-stop failed\n");
        }
        return CommandResult.error(126, "VirtualStage Virtual ADB: command not permitted\n");
    }

    private CommandResult handleDumpsys(List<String> args) {
        String service = args.size() >= 2 ? args.get(1) : "";
        int displayId = backend.ensureBridgeDisplay();
        VirtualDisplayPool.DisplayGeometry geo = backend.getBridgeGeometry(displayId);
        StageDaemon.TaskSummary top = backend.getTopTaskOnDisplay(displayId);
        String topComp = (top != null && top.topActivity != null && !top.topActivity.isEmpty())
                ? top.topActivity
                : (top != null ? top.packageName : "");
        if ("window".equals(service) || "activity".equals(service)) {
            String focusLine = topComp.isEmpty()
                    ? "  mCurrentFocus=null\n  mFocusedApp=null\n"
                    : "  mCurrentFocus=Window{0 u0 " + topComp + "}\n"
                    + "  mFocusedApp=ActivityRecord{0 u0 " + topComp + " t" + top.taskId + "}\n"
                    + "  topResumedActivity=ActivityRecord{0 u0 " + topComp + " t" + top.taskId + "}\n";
            return CommandResult.okText(
                    focusLine
                            + "  mDisplayRotation=0\n"
                            + "  cur=" + geo.logicalWidth + "x" + geo.logicalHeight + "\n"
            );
        }
        if ("display".equals(service)) {
            return CommandResult.okText(
                    "  DisplayDeviceInfo{\"VirtualStage\", " + geo.logicalWidth + " x " + geo.logicalHeight
                            + ", density " + backend.getBridgeDpi(displayId)
                            + ", rotation 0, type VIRTUAL}\n"
            );
        }
        if ("input".equals(service)) {
            return CommandResult.okText("  SurfaceOrientation: 0\n");
        }
        if ("SurfaceFlinger".equalsIgnoreCase(service)) {
            return CommandResult.okText("16666666\n");
        }
        return CommandResult.okText("");
    }

    private CommandResult handleGetprop(List<String> args) {
        if (args.size() >= 2) {
            return CommandResult.okText(backend.getSafeProp(args.get(1)) + "\n");
        }
        String[] keys = {
                "ro.build.version.sdk",
                "ro.build.version.release",
                "ro.product.cpu.abi",
                "ro.product.cpu.abilist",
                "ro.product.model",
                "ro.product.device"
        };
        StringBuilder sb = new StringBuilder();
        for (String k : keys) {
            sb.append('[').append(k).append("]: [").append(backend.getSafeProp(k)).append("]\n");
        }
        return CommandResult.okText(sb.toString());
    }

    private CommandResult handlePm(List<String> args) {
        if (args.size() >= 3 && "path".equals(args.get(1))) {
            String pkg = args.get(2);
            if (!VirtualAdbProtocolHelper.isValidPackageOrComponent(pkg)) {
                return CommandResult.error(1, "invalid package\n");
            }
            return CommandResult.okText(backend.getPackagePath(pkg));
        }
        if (args.size() >= 3 && "list".equals(args.get(1)) && "packages".equals(args.get(2))) {
            String filter = "";
            for (int i = 3; i < args.size(); i++) {
                if (!args.get(i).startsWith("-")) {
                    filter = args.get(i);
                    break;
                }
            }
            return CommandResult.okText(backend.listPackages(filter));
        }
        return CommandResult.error(126, "VirtualStage Virtual ADB: command not permitted\n");
    }

    private static String basename(String path) {
        if (path == null) return "";
        int slash = path.lastIndexOf('/');
        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    private static List<String> splitLines(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        List<String> lines = new ArrayList<>();
        if (text.isEmpty()) return lines;
        String[] raw = text.split("\n", -1);
        int end = raw.length;
        if (end > 0 && raw[end - 1].isEmpty()) {
            end--;
        }
        for (int i = 0; i < end; i++) {
            String line = raw[i];
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }
            lines.add(line);
        }
        return lines;
    }

    private static CommandResult joinLines(List<String> lines) {
        if (lines.isEmpty()) return CommandResult.okText("");
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        return CommandResult.okText(sb.toString());
    }

    private static int parseLineCountArg(List<String> args, int defaultCount) {
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if ("-n".equals(a) && i + 1 < args.size()) {
                try {
                    return Math.max(0, Integer.parseInt(args.get(i + 1)));
                } catch (NumberFormatException ignored) {
                    return defaultCount;
                }
            }
            if (a.startsWith("-") && a.length() > 1 && Character.isDigit(a.charAt(1))) {
                try {
                    return Math.max(0, Integer.parseInt(a.substring(1)));
                } catch (NumberFormatException ignored) {
                    return defaultCount;
                }
            }
        }
        return defaultCount;
    }

    private static CommandResult applyHeadFilter(byte[] input, List<String> args) {
        int n = parseLineCountArg(args, 10);
        List<String> lines = splitLines(input);
        int end = Math.min(n, lines.size());
        return joinLines(lines.subList(0, end));
    }

    private static CommandResult applyTailFilter(byte[] input, List<String> args) {
        int n = parseLineCountArg(args, 10);
        List<String> lines = splitLines(input);
        int start = Math.max(0, lines.size() - n);
        return joinLines(lines.subList(start, lines.size()));
    }

    private static CommandResult applySortFilter(byte[] input) {
        List<String> lines = splitLines(input);
        Collections.sort(lines);
        return joinLines(lines);
    }

    private static CommandResult applyGrepFilter(byte[] input, List<String> args) {
        boolean onlyMatching = false;
        boolean ignoreCase = false;
        boolean invert = false;
        boolean fixed = false;
        int maxCount = Integer.MAX_VALUE;
        String patternStr = null;

        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if ("-e".equals(a) && i + 1 < args.size()) {
                patternStr = args.get(++i);
            } else if ("-m".equals(a) && i + 1 < args.size()) {
                try {
                    maxCount = Math.max(0, Integer.parseInt(args.get(++i)));
                } catch (NumberFormatException ignored) {
                    return CommandResult.error(1, "grep: invalid max count\n");
                }
            } else if (a.startsWith("-") && a.length() > 1 && patternStr == null) {
                for (int j = 1; j < a.length(); j++) {
                    char c = a.charAt(j);
                    if (c == 'o') onlyMatching = true;
                    else if (c == 'i') ignoreCase = true;
                    else if (c == 'v') invert = true;
                    else if (c == 'F') fixed = true;
                    else if (c == 'E') { /* regex is default */ }
                }
            } else if (patternStr == null) {
                patternStr = a;
            }
        }
        if (patternStr == null) {
            return CommandResult.error(1, "grep: missing pattern\n");
        }
        int flags = ignoreCase ? Pattern.CASE_INSENSITIVE : 0;
        Pattern pattern;
        try {
            pattern = Pattern.compile(fixed ? Pattern.quote(patternStr) : patternStr, flags);
        } catch (Throwable t) {
            return CommandResult.error(1, "grep: invalid pattern\n");
        }

        List<String> lines = splitLines(input);
        List<String> out = new ArrayList<>();
        int matchedLines = 0;
        for (String line : lines) {
            if (matchedLines >= maxCount) break;
            Matcher m = pattern.matcher(line);
            if (onlyMatching && !invert) {
                boolean anyInLine = false;
                while (m.find()) {
                    out.add(m.group());
                    anyInLine = true;
                }
                if (anyInLine) matchedLines++;
            } else {
                boolean found = m.find();
                if (found != invert) {
                    out.add(line);
                    matchedLines++;
                }
            }
        }
        return joinLines(out);
    }
}

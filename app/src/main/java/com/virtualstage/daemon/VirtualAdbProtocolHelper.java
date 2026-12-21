package com.virtualstage.daemon;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

/**
 * Pure protocol helpers for the VirtualStage Virtual ADB Bridge:
 * ADB wire framing, shell,v2 framing, Android screencap headers, Minicap banners/frames,
 * MaaTouch/Minitouch line parsing, keycode lookup, and quote-aware command tokenization.
 */
final class VirtualAdbProtocolHelper {
    static final int A_SYNC = 0x434e5953;
    static final int A_CNXN = 0x4e584e43;
    static final int A_OPEN = 0x4e45504f;
    static final int A_OKAY = 0x59414b4f;
    static final int A_CLSE = 0x45534c43;
    static final int A_WRTE = 0x45545257;
    static final int A_AUTH = 0x48545541;

    static final int A_VERSION = 0x01000001;
    static final int DEFAULT_MAX_PAYLOAD = 256 * 1024;
    static final int MAX_ALLOWED_PAYLOAD = 1024 * 1024;

    static final byte SHELL_ID_STDIN = 0;
    static final byte SHELL_ID_STDOUT = 1;
    static final byte SHELL_ID_STDERR = 2;
    static final byte SHELL_ID_EXIT = 3;
    static final byte SHELL_ID_CLOSE_STDIN = 4;
    static final byte SHELL_ID_WINDOW_SIZE_CHANGE = 5;

    private static final int SCREENCAP_PIXEL_FORMAT_RGBA_8888 = 1;
    private static final int SCREENCAP_COLOR_SPACE_SRGB = 1;
    private static final int MINICAP_VERSION = 1;
    private static final int MINICAP_HEADER_SIZE = 24;
    private static final int MINICAP_QUIRK_ALWAYS_UPRIGHT = 2;

    private static final Pattern VALID_PKG_OR_COMPONENT = Pattern.compile("^[a-zA-Z0-9._/$]+$");

    private VirtualAdbProtocolHelper() {
    }

    static final class AdbPacket {
        final int command;
        final int arg0;
        final int arg1;
        final byte[] data;

        AdbPacket(int command, int arg0, int arg1, byte[] data) {
            this.command = command;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.data = data != null ? data : new byte[0];
        }
    }

    static int computeChecksum(byte[] data) {
        if (data == null || data.length == 0) return 0;
        int sum = 0;
        for (byte b : data) {
            sum += (b & 0xFF);
        }
        return sum;
    }

    static AdbPacket readPacket(InputStream in, int maxPayloadLimit) throws IOException {
        byte[] header = new byte[24];
        int first = in.read();
        if (first < 0) return null;
        header[0] = (byte) first;
        readFully(in, header, 1, 23);

        int command = readLeInt(header, 0);
        int arg0 = readLeInt(header, 4);
        int arg1 = readLeInt(header, 8);
        int dataLength = readLeInt(header, 12);
        // header[16..19] = dataCheck (adb v1.0.35+ may send 0)
        int magic = readLeInt(header, 20);
        if (magic != (command ^ 0xFFFFFFFF)) {
            throw new IOException("Invalid ADB packet magic for cmd=0x" + Integer.toHexString(command));
        }
        int limit = Math.max(4096, Math.min(MAX_ALLOWED_PAYLOAD, maxPayloadLimit));
        if (dataLength < 0 || dataLength > limit) {
            throw new IOException("Invalid ADB payload length: " + dataLength);
        }
        byte[] data = new byte[dataLength];
        if (dataLength > 0) {
            readFully(in, data, 0, dataLength);
        }
        return new AdbPacket(command, arg0, arg1, data);
    }

    static void writePacket(OutputStream out, int command, int arg0, int arg1, byte[] data) throws IOException {
        byte[] payload = data != null ? data : new byte[0];
        byte[] header = new byte[24];
        writeLeInt(header, 0, command);
        writeLeInt(header, 4, arg0);
        writeLeInt(header, 8, arg1);
        writeLeInt(header, 12, payload.length);
        writeLeInt(header, 16, computeChecksum(payload));
        writeLeInt(header, 20, command ^ 0xFFFFFFFF);
        out.write(header);
        if (payload.length > 0) {
            out.write(payload);
        }
        out.flush();
    }

    static byte[] buildCnxnBanner() {
        String banner = "device::ro.product.name=VirtualStage;"
                + "ro.product.model=VirtualStage;"
                + "ro.product.device=virtualstage;"
                + "features=shell_v2";
        return banner.getBytes(StandardCharsets.UTF_8);
    }

    static byte[] encodeShellV2Frame(byte id, byte[] payload) {
        byte[] data = payload != null ? payload : new byte[0];
        byte[] out = new byte[5 + data.length];
        out[0] = id;
        writeLeInt(out, 1, data.length);
        if (data.length > 0) {
            System.arraycopy(data, 0, out, 5, data.length);
        }
        return out;
    }

    static byte[] encodeShellV2Exit(int exitCode) {
        return encodeShellV2Frame(SHELL_ID_EXIT, new byte[] { (byte) (exitCode & 0xFF) });
    }

    static byte[] encodeScreencapRaw(int width, int height, byte[] rgba) {
        byte[] pixels = rgba != null ? rgba : new byte[0];
        byte[] out = new byte[16 + pixels.length];
        writeLeInt(out, 0, width);
        writeLeInt(out, 4, height);
        writeLeInt(out, 8, SCREENCAP_PIXEL_FORMAT_RGBA_8888);
        writeLeInt(out, 12, SCREENCAP_COLOR_SPACE_SRGB);
        if (pixels.length > 0) {
            System.arraycopy(pixels, 0, out, 16, pixels.length);
        }
        return out;
    }

    static byte[] gzipCompress(byte[] data) throws IOException {
        return gzipCompress(data, Deflater.DEFAULT_COMPRESSION);
    }

    static byte[] gzipCompress(byte[] data, int level) throws IOException {
        int clamped = (level == Deflater.DEFAULT_COMPRESSION)
                ? Deflater.DEFAULT_COMPRESSION
                : Math.max(Deflater.NO_COMPRESSION, Math.min(Deflater.BEST_COMPRESSION, level));
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(1024, data.length / 4));
        try (GZIPOutputStream gz = new GZIPOutputStream(baos, 65536) {
            {
                def.setLevel(clamped);
            }
        }) {
            gz.write(data);
        }
        return baos.toByteArray();
    }

    static byte[] encodeMinicapBanner(int pid, int realW, int realH, int virtW, int virtH) {
        byte[] out = new byte[MINICAP_HEADER_SIZE];
        out[0] = MINICAP_VERSION;
        out[1] = MINICAP_HEADER_SIZE;
        writeLeInt(out, 2, pid);
        writeLeInt(out, 6, realW);
        writeLeInt(out, 10, realH);
        writeLeInt(out, 14, virtW);
        writeLeInt(out, 18, virtH);
        out[22] = 0; // orientation
        out[23] = MINICAP_QUIRK_ALWAYS_UPRIGHT;
        return out;
    }

    static byte[] encodeMinicapFrame(byte[] jpeg) {
        byte[] body = jpeg != null ? jpeg : new byte[0];
        byte[] out = new byte[4 + body.length];
        writeLeInt(out, 0, body.length);
        if (body.length > 0) {
            System.arraycopy(body, 0, out, 4, body.length);
        }
        return out;
    }

    static String buildTouchBanner(int maxX, int maxY, int pid) {
        int safeX = Math.max(1, maxX);
        int safeY = Math.max(1, maxY);
        return "v 1\n^ 10 " + safeX + " " + safeY + " 100\n$ " + pid + "\n";
    }

    static final class TouchCommand {
        enum Type { DOWN, MOVE, UP, COMMIT, RESET, WAIT, KEY_DOWN, KEY_UP }

        final Type type;
        final int contact;
        final float x;
        final float y;
        final int value;

        TouchCommand(Type type, int contact, float x, float y, int value) {
            this.type = type;
            this.contact = contact;
            this.x = x;
            this.y = y;
            this.value = value;
        }
    }

    static TouchCommand parseTouchCommand(String rawLine) {
        if (rawLine == null) return null;
        String line = rawLine.trim();
        if (line.isEmpty()) return null;
        String[] parts = line.split("\\s+");
        String op = parts[0];
        try {
            switch (op) {
                case "d":
                    if (parts.length < 4) return null;
                    return new TouchCommand(
                            TouchCommand.Type.DOWN,
                            Integer.parseInt(parts[1]),
                            Float.parseFloat(parts[2]),
                            Float.parseFloat(parts[3]),
                            parts.length >= 5 ? Integer.parseInt(parts[4]) : 50
                    );
                case "m":
                    if (parts.length < 4) return null;
                    return new TouchCommand(
                            TouchCommand.Type.MOVE,
                            Integer.parseInt(parts[1]),
                            Float.parseFloat(parts[2]),
                            Float.parseFloat(parts[3]),
                            parts.length >= 5 ? Integer.parseInt(parts[4]) : 50
                    );
                case "u":
                    if (parts.length < 2) return null;
                    return new TouchCommand(
                            TouchCommand.Type.UP,
                            Integer.parseInt(parts[1]),
                            Float.NaN,
                            Float.NaN,
                            0
                    );
                case "c":
                    return new TouchCommand(TouchCommand.Type.COMMIT, 0, 0f, 0f, 0);
                case "r":
                    return new TouchCommand(TouchCommand.Type.RESET, 0, 0f, 0f, 0);
                case "w":
                    if (parts.length < 2) return null;
                    return new TouchCommand(TouchCommand.Type.WAIT, 0, 0f, 0f, Math.max(0, Integer.parseInt(parts[1])));
                case "k": {
                    if (parts.length < 3) return null;
                    int keyCode = parseKeyCode(parts[1]);
                    if (keyCode <= 0) return null;
                    String action = parts[2].toLowerCase(Locale.ROOT);
                    if ("d".equals(action) || "down".equals(action)) {
                        return new TouchCommand(TouchCommand.Type.KEY_DOWN, 0, 0f, 0f, keyCode);
                    }
                    if ("u".equals(action) || "up".equals(action)) {
                        return new TouchCommand(TouchCommand.Type.KEY_UP, 0, 0f, 0f, keyCode);
                    }
                    return null;
                }
                default:
                    return null;
            }
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    static int parseKeyCode(String raw) {
        if (raw == null) return -1;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return -1;
        try {
            return Integer.parseInt(trimmed);
        } catch (NumberFormatException ignored) {
        }
        String norm = trimmed.toUpperCase(Locale.ROOT);
        if (norm.startsWith("KEYCODE_")) {
            norm = norm.substring(8);
        }
        switch (norm) {
            case "HOME": return 3;
            case "BACK": return 4;
            case "CALL": return 5;
            case "ENDCALL": return 6;
            case "DPAD_UP": return 19;
            case "DPAD_DOWN": return 20;
            case "DPAD_LEFT": return 21;
            case "DPAD_RIGHT": return 22;
            case "DPAD_CENTER": return 23;
            case "VOLUME_UP": return 24;
            case "VOLUME_DOWN": return 25;
            case "POWER": return 26;
            case "TAB": return 61;
            case "SPACE": return 62;
            case "ENTER": return 66;
            case "DEL":
            case "BACKSPACE": return 67;
            case "MENU": return 82;
            case "MEDIA_PLAY_PAUSE": return 85;
            case "ESCAPE": return 111;
            case "MOVE_HOME": return 122;
            case "MOVE_END": return 123;
            case "APP_SWITCH": return 187;
            case "SLEEP": return 223;
            case "WAKEUP": return 224;
            default: return -1;
        }
    }

    static List<String> splitCompoundCommands(String cmd) {
        List<String> out = new ArrayList<>();
        if (cmd == null) return out;
        StringBuilder cur = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        boolean escaped = false;
        for (int i = 0; i < cmd.length(); i++) {
            char ch = cmd.charAt(i);
            if (escaped) {
                cur.append(ch);
                escaped = false;
                continue;
            }
            if (ch == '\\' && !inSingle) {
                cur.append(ch);
                escaped = true;
                continue;
            }
            if (ch == '\'' && !inDouble) {
                inSingle = !inSingle;
                cur.append(ch);
                continue;
            }
            if (ch == '"' && !inSingle) {
                inDouble = !inDouble;
                cur.append(ch);
                continue;
            }
            if (!inSingle && !inDouble) {
                if (ch == ';') {
                    String part = cur.toString().trim();
                    if (!part.isEmpty()) out.add(part);
                    cur.setLength(0);
                    continue;
                }
                if (ch == '&' && i + 1 < cmd.length() && cmd.charAt(i + 1) == '&') {
                    String part = cur.toString().trim();
                    if (!part.isEmpty()) out.add(part);
                    cur.setLength(0);
                    i++;
                    continue;
                }
            }
            cur.append(ch);
        }
        String tail = cur.toString().trim();
        if (!tail.isEmpty()) out.add(tail);
        return out;
    }

    static List<String> tokenizeArgs(String cmd) {
        List<String> args = new ArrayList<>();
        if (cmd == null) return args;
        StringBuilder cur = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        boolean escaped = false;
        boolean tokenStarted = false;
        for (int i = 0; i < cmd.length(); i++) {
            char ch = cmd.charAt(i);
            if (escaped) {
                cur.append(ch);
                escaped = false;
                tokenStarted = true;
                continue;
            }
            if (ch == '\\' && !inSingle) {
                escaped = true;
                tokenStarted = true;
                continue;
            }
            if (ch == '\'' && !inDouble) {
                inSingle = !inSingle;
                tokenStarted = true;
                continue;
            }
            if (ch == '"' && !inSingle) {
                inDouble = !inDouble;
                tokenStarted = true;
                continue;
            }
            if (!inSingle && !inDouble && Character.isWhitespace(ch)) {
                if (tokenStarted) {
                    args.add(cur.toString());
                    cur.setLength(0);
                    tokenStarted = false;
                }
                continue;
            }
            cur.append(ch);
            tokenStarted = true;
        }
        if (tokenStarted) {
            args.add(cur.toString());
        }
        return args;
    }

    static boolean isValidPackageOrComponent(String s) {
        return s != null && !s.isEmpty() && VALID_PKG_OR_COMPONENT.matcher(s).matches();
    }

    static String normalizeVirtualPath(String rawPath) {
        if (rawPath == null) return "";
        String p = rawPath.trim().replace('\\', '/');
        if (p.isEmpty()) return "";
        if (!p.startsWith("/")) p = "/" + p;
        while (p.contains("//")) {
            p = p.replace("//", "/");
        }
        return p;
    }

    static int readLeInt(byte[] buf, int off) {
        return (buf[off] & 0xFF)
                | ((buf[off + 1] & 0xFF) << 8)
                | ((buf[off + 2] & 0xFF) << 16)
                | ((buf[off + 3] & 0xFF) << 24);
    }

    static void writeLeInt(byte[] buf, int off, int value) {
        buf[off] = (byte) (value & 0xFF);
        buf[off + 1] = (byte) ((value >>> 8) & 0xFF);
        buf[off + 2] = (byte) ((value >>> 16) & 0xFF);
        buf[off + 3] = (byte) ((value >>> 24) & 0xFF);
    }

    static void readFully(InputStream in, byte[] buf, int off, int len) throws IOException {
        int remaining = len;
        int pos = off;
        while (remaining > 0) {
            int n = in.read(buf, pos, remaining);
            if (n < 0) throw new EOFException("Unexpected EOF while reading ADB packet");
            pos += n;
            remaining -= n;
        }
    }
}

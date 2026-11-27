package com.phantomstage.daemon;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Pure-JVM command line parsing and ASCII stream helpers for {@link StageDaemon}.
 */
final class DaemonCommandParser {

    static final class SnapshotRequest {
        final int displayId;
        final int maxEdge;
        final int quality;
        final long knownSeq;

        SnapshotRequest(int displayId, int maxEdge, int quality, long knownSeq) {
            this.displayId = displayId;
            this.maxEdge = maxEdge;
            this.quality = quality;
            this.knownSeq = knownSeq;
        }
    }

    static final class StreamRequest {
        final int displayId;
        final int maxEdge;
        final int quality;
        final int targetFps;

        StreamRequest(int displayId, int maxEdge, int quality, int targetFps) {
            this.displayId = displayId;
            this.maxEdge = maxEdge;
            this.quality = quality;
            this.targetFps = targetFps;
        }
    }

    private DaemonCommandParser() {
    }

    static SnapshotRequest parseSnapshotRequest(String cmdLine) {
        String[] parts = splitTokens(cmdLine);
        int displayId = parseIntOrDefault(parts, 1, -1);
        int maxEdge = clampInt(parseIntOrDefault(parts, 2, 320), 64, 2160);
        int quality = clampInt(parseIntOrDefault(parts, 3, 70), 20, 95);
        long knownSeq = parseLongOrDefault(parts, 4, -1L);
        return new SnapshotRequest(displayId, maxEdge, quality, knownSeq);
    }

    static StreamRequest parseStreamRequest(String cmdLine) {
        String[] parts = splitTokens(cmdLine);
        int displayId = parseIntOrDefault(parts, 1, -1);
        int maxEdge = clampInt(parseIntOrDefault(parts, 2, 880), 160, 2160);
        int quality = clampInt(parseIntOrDefault(parts, 3, 78), 25, 95);
        int targetFps = clampInt(parseIntOrDefault(parts, 4, 15), 1, 24);
        return new StreamRequest(displayId, maxEdge, quality, targetFps);
    }

    static String readAsciiLine(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(64);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r' && buf.size() < maxBytes) {
                buf.write(b);
            }
        }
        if (b == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    static int parseIntOrDefault(String[] parts, int idx, int def) {
        if (parts == null || idx < 0 || idx >= parts.length) return def;
        try {
            return Integer.parseInt(parts[idx]);
        } catch (Throwable ignored) {
            return def;
        }
    }

    static long parseLongOrDefault(String[] parts, int idx, long def) {
        if (parts == null || idx < 0 || idx >= parts.length) return def;
        try {
            return Long.parseLong(parts[idx]);
        } catch (Throwable ignored) {
            return def;
        }
    }

    static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String[] splitTokens(String cmdLine) {
        if (cmdLine == null) return new String[0];
        String trimmed = cmdLine.trim();
        if (trimmed.isEmpty()) return new String[0];
        return trimmed.split("\\s+");
    }
}

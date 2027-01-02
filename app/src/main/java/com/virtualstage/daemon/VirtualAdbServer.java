package com.virtualstage.daemon;

import android.util.Log;
import com.virtualstage.model.StageConfig;
import com.virtualstage.model.StageConstants;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/**
 * Embedded Virtual ADB TCP server exposing a single bound VirtualDisplay through
 * allowlisted ADB wire protocol commands (zero arbitrary shell execution).
 */
final class VirtualAdbServer {

    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final int OKAY_WAIT_TIMEOUT_MS = 10_000;
    private static final int MINICAP_FRAME_INTERVAL_MS = 50;

    private final VirtualAdbCommandRouter.BridgeBackend backend;
    private final VirtualAdbCommandRouter router;
    private final ExecutorService clientExecutor;
    private final ExecutorService streamExecutor;
    private final boolean ownsExecutors;
    private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();
    private final AtomicInteger activeClients = new AtomicInteger(0);
    private final Runnable onBridgeDisabled;

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running = false;
    private volatile boolean allowLan = false;
    private volatile int port = StageConfig.DEFAULT_ADB_BRIDGE_PORT;
    private volatile String bindHost = "127.0.0.1";
    private volatile int boundDisplayId = -1;
    private volatile String lastError = "";

    VirtualAdbServer(VirtualAdbCommandRouter.BridgeBackend backend, Runnable onBridgeDisabled) {
        this(backend, onBridgeDisabled, null, null);
    }

    VirtualAdbServer(
            VirtualAdbCommandRouter.BridgeBackend backend,
            Runnable onBridgeDisabled,
            ExecutorService sharedClientExecutor,
            ExecutorService sharedStreamExecutor
    ) {
        this.backend = backend;
        this.router = new VirtualAdbCommandRouter(backend);
        this.onBridgeDisabled = onBridgeDisabled;
        boolean owns = (sharedClientExecutor == null || sharedStreamExecutor == null);
        this.ownsExecutors = owns;
        this.clientExecutor = sharedClientExecutor != null
                ? sharedClientExecutor
                : Executors.newCachedThreadPool(r -> {
                    Thread t = new Thread(r, "VirtualStage-VirtualAdbClient");
                    t.setDaemon(true);
                    return t;
                });
        this.streamExecutor = sharedStreamExecutor != null
                ? sharedStreamExecutor
                : Executors.newCachedThreadPool(r -> {
                    Thread t = new Thread(r, "VirtualStage-VirtualAdbStream");
                    t.setDaemon(true);
                    return t;
                });
    }

    int getBoundDisplayId() {
        return boundDisplayId;
    }

    void setBoundDisplayId(int displayId) {
        this.boundDisplayId = displayId;
    }

    VirtualAdbCommandRouter getRouter() {
        return router;
    }

    synchronized void reconfigure(StageConfig cfg) {
        if (cfg == null) return;
        boolean wantEnabled = cfg.getAdbBridgeEnabled();
        int wantPort = cfg.getAdbBridgePort();
        boolean wantLan = cfg.getAdbBridgeAllowLan();
        if (!wantEnabled) {
            boolean wasRunning = running;
            stopInternal();
            this.port = wantPort;
            this.allowLan = wantLan;
            this.bindHost = wantLan ? "0.0.0.0" : "127.0.0.1";
            this.lastError = "";
            if (wasRunning && onBridgeDisabled != null) {
                onBridgeDisabled.run();
            }
            return;
        }
        if (running && this.port == wantPort && this.allowLan == wantLan) {
            return;
        }
        stopInternal();
        startInternal(wantPort, wantLan);
    }

    synchronized void retryIfNeeded(StageConfig cfg) {
        if (cfg != null && cfg.getAdbBridgeEnabled() && !running && !lastError.isEmpty()) {
            startInternal(cfg.getAdbBridgePort(), cfg.getAdbBridgeAllowLan());
        }
    }

    synchronized boolean startFixed(int targetPort, boolean targetAllowLan, int fixedDisplayId) {
        stopInternal();
        this.boundDisplayId = fixedDisplayId;
        startInternal(targetPort, targetAllowLan);
        if (!running) {
            this.boundDisplayId = -1;
        }
        return running;
    }

    synchronized void shutdown() {
        stopInternal();
        if (ownsExecutors) {
            clientExecutor.shutdownNow();
            streamExecutor.shutdownNow();
        }
    }

    private void startInternal(int targetPort, boolean targetAllowLan) {
        this.port = targetPort;
        this.allowLan = targetAllowLan;
        this.bindHost = targetAllowLan ? "0.0.0.0" : "127.0.0.1";
        try {
            InetAddress addr = InetAddress.getByName(this.bindHost);
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(addr, targetPort), 16);
            this.serverSocket = ss;
            this.port = ss.getLocalPort();
            this.running = true;
            this.lastError = "";
            Thread t = new Thread(() -> acceptLoop(ss), "VirtualStage-VirtualAdbAccept");
            t.setDaemon(true);
            this.acceptThread = t;
            t.start();
            logInfo("Virtual ADB Bridge listening on " + this.bindHost + ":" + this.port);
        } catch (Throwable t) {
            this.running = false;
            this.lastError = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            logWarn("Virtual ADB Bridge failed to bind " + this.bindHost + ":" + targetPort + ": " + this.lastError);
        }
    }

    private void stopInternal() {
        this.running = false;
        ServerSocket ss = this.serverSocket;
        this.serverSocket = null;
        if (ss != null) {
            try {
                ss.close();
            } catch (IOException ignored) {
            }
        }
        for (Socket s : activeSockets) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
        activeSockets.clear();
        this.boundDisplayId = -1;
        this.acceptThread = null;
    }

    private void acceptLoop(ServerSocket ss) {
        while (running && !ss.isClosed()) {
            try {
                Socket client = ss.accept();
                client.setTcpNoDelay(true);
                activeSockets.add(client);
                clientExecutor.execute(() -> handleClient(client));
            } catch (IOException e) {
                if (running) {
                    logWarn("Virtual ADB accept error: " + e.getMessage());
                }
                break;
            }
        }
    }

    int getListeningPort() {
        return port;
    }

    boolean isRunning() {
        return running;
    }

    int getActiveClients() {
        return activeClients.get();
    }

    String getBindHost() {
        return bindHost;
    }

    boolean isAllowLan() {
        return allowLan;
    }

    String getLastError() {
        return lastError != null ? lastError : "";
    }

    JSONObject buildStatusJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("running", running);
            obj.put("bindHost", bindHost);
            obj.put("lanIp", allowLan ? findBestLanIpv4() : "");
            obj.put("port", port);
            obj.put("allowLan", allowLan);
            obj.put("boundDisplayId", boundDisplayId);
            obj.put("activeClients", activeClients.get());
            obj.put("error", lastError != null ? lastError : "");
        } catch (Throwable ignored) {
        }
        return obj;
    }

    static String findBestLanIpv4() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return "";
            String fallback = "";
            for (NetworkInterface ni : Collections.list(ifaces)) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() != null ? ni.getName() : "";
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && !addr.isLinkLocalAddress()) {
                        String ip = addr.getHostAddress();
                        if (ip == null) continue;
                        if (name.startsWith("wlan") || name.startsWith("eth")) {
                            return ip;
                        }
                        if (fallback.isEmpty()) fallback = ip;
                    }
                }
            }
            return fallback;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private void handleClient(Socket socket) {
        activeClients.incrementAndGet();
        AdbSession session = new AdbSession(socket);
        try {
            session.run();
        } catch (Throwable ignored) {
        } finally {
            session.closeAll();
            activeSockets.remove(socket);
            activeClients.decrementAndGet();
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private final class AdbSession {
        private final Socket socket;
        private final Object writeLock = new Object();
        private final ConcurrentHashMap<Integer, AdbStream> streams = new ConcurrentHashMap<>();
        private final AtomicInteger nextLocalId = new AtomicInteger(1);
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private volatile int maxPayload = VirtualAdbProtocolHelper.DEFAULT_MAX_PAYLOAD;
        private BufferedOutputStream out;

        AdbSession(Socket socket) {
            this.socket = socket;
        }

        void run() throws IOException {
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            this.out = new BufferedOutputStream(socket.getOutputStream());
            while (!closed.get() && running) {
                VirtualAdbProtocolHelper.AdbPacket pkt =
                        VirtualAdbProtocolHelper.readPacket(in, VirtualAdbProtocolHelper.MAX_ALLOWED_PAYLOAD);
                if (pkt == null) break;
                switch (pkt.command) {
                    case VirtualAdbProtocolHelper.A_CNXN: {
                        int peerMax = pkt.arg1 > 0 ? pkt.arg1 : VirtualAdbProtocolHelper.DEFAULT_MAX_PAYLOAD;
                        maxPayload = Math.max(4096, Math.min(VirtualAdbProtocolHelper.DEFAULT_MAX_PAYLOAD, peerMax));
                        sendPacket(
                                VirtualAdbProtocolHelper.A_CNXN,
                                VirtualAdbProtocolHelper.A_VERSION,
                                maxPayload,
                                VirtualAdbProtocolHelper.buildCnxnBanner()
                        );
                        break;
                    }
                    case VirtualAdbProtocolHelper.A_OPEN: {
                        int remoteId = pkt.arg0;
                        String dest = decodeNullTerminated(pkt.data);
                        int localId = nextLocalId.getAndIncrement();
                        AdbStream stream = new AdbStream(localId, remoteId);
                        streams.put(localId, stream);
                        if (!dispatchOpen(stream, dest)) {
                            streams.remove(localId);
                            sendPacket(VirtualAdbProtocolHelper.A_CLSE, 0, remoteId, null);
                        }
                        break;
                    }
                    case VirtualAdbProtocolHelper.A_OKAY: {
                        AdbStream stream = streams.get(pkt.arg1);
                        if (stream != null) {
                            stream.markOkay();
                        }
                        break;
                    }
                    case VirtualAdbProtocolHelper.A_WRTE: {
                        AdbStream stream = streams.get(pkt.arg1);
                        if (stream != null) {
                            sendPacket(VirtualAdbProtocolHelper.A_OKAY, stream.localId, stream.remoteId, null);
                            stream.enqueueInput(pkt.data);
                        }
                        break;
                    }
                    case VirtualAdbProtocolHelper.A_CLSE: {
                        AdbStream stream = streams.remove(pkt.arg1);
                        if (stream != null) {
                            stream.close();
                        }
                        break;
                    }
                    default:
                        break;
                }
            }
        }

        private boolean dispatchOpen(AdbStream stream, String destination) {
            int colon = destination.indexOf(':');
            if (colon >= 0) {
                String service = destination.substring(0, colon);
                String arg = destination.substring(colon + 1);
                if ("shell".equals(service) || service.startsWith("shell,")) {
                    boolean shellV2 = false;
                    String[] opts = service.split(",");
                    for (int i = 1; i < opts.length; i++) {
                        if ("v2".equals(opts[i])) {
                            shellV2 = true;
                            break;
                        }
                    }
                    sendOkayQuietly(stream);
                    boolean finalShellV2 = shellV2;
                    streamExecutor.execute(() -> runShellStream(stream, arg, finalShellV2, false));
                    return true;
                }
                if ("exec".equals(service)) {
                    sendOkayQuietly(stream);
                    streamExecutor.execute(() -> runShellStream(stream, arg, false, true));
                    return true;
                }
                if ("sync".equals(service)) {
                    sendOkayQuietly(stream);
                    streamExecutor.execute(() -> runSyncStream(stream));
                    return true;
                }
            }
            if (destination.startsWith("localabstract:minicap")) {
                sendOkayQuietly(stream);
                streamExecutor.execute(() -> runMinicapStream(stream));
                return true;
            }
            if (destination.startsWith("localabstract:minitouch")) {
                sendOkayQuietly(stream);
                streamExecutor.execute(() -> runTouchStream(stream, false));
                return true;
            }
            logWarn("Virtual ADB Bridge unsupported open destination: " + destination);
            return false;
        }

        private void runShellStream(AdbStream stream, String cmd, boolean shellV2, boolean rawExec) {
            try {
                if (VirtualAdbCommandRouter.isMaaTouchInvocation(cmd)) {
                    runTouchStream(stream, shellV2);
                    return;
                }
                if (VirtualAdbCommandRouter.isMinitouchInvocation(cmd)) {
                    if (cmd.contains("-h")) {
                        writeShellOutput(stream, shellV2, VirtualAdbProtocolHelper.SHELL_ID_STDOUT,
                                "Usage: minitouch [-i] [-h]\n".getBytes(StandardCharsets.UTF_8));
                        writeShellExit(stream, shellV2, 0);
                    } else {
                        runTouchStream(stream, shellV2);
                    }
                    return;
                }
                if (VirtualAdbCommandRouter.isMinicapInvocation(cmd) && !cmd.contains("-i") && !cmd.contains("-s")) {
                    writeShellOutput(stream, shellV2, VirtualAdbProtocolHelper.SHELL_ID_STDOUT,
                            "INFO: VirtualStage minicap ready\n".getBytes(StandardCharsets.UTF_8));
                    while (!stream.isClosed() && running) {
                        byte[] chunk = stream.pollInput(500);
                        if (chunk == AdbStream.EOF_MARKER) break;
                    }
                    writeShellExit(stream, shellV2, 0);
                    return;
                }

                VirtualAdbCommandRouter.CommandResult res = router.executeOneShot(cmd);
                if (res.stdout.length > 0) {
                    writeShellOutput(stream, shellV2, VirtualAdbProtocolHelper.SHELL_ID_STDOUT, res.stdout);
                }
                if (!rawExec && res.stderr.length > 0) {
                    writeShellOutput(stream, shellV2, VirtualAdbProtocolHelper.SHELL_ID_STDERR, res.stderr);
                }
                writeShellExit(stream, shellV2, res.exitCode);
                if (shellV2) {
                    stream.awaitOkay(500);
                }
            } catch (Throwable ignored) {
            } finally {
                closeStreamAndNotify(stream);
            }
        }

        private void runTouchStream(AdbStream stream, boolean shellV2) {
            int displayId = backend.ensureBridgeDisplay();
            VirtualDisplayPool.DisplayGeometry geo = backend.getBridgeGeometry(displayId);
            String banner = VirtualAdbProtocolHelper.buildTouchBanner(
                    geo.logicalWidth, geo.logicalHeight, backend.getProcessPid()
            );
            PointerTracker tracker = new PointerTracker();
            StringBuilder lineBuf = new StringBuilder();
            ByteArrayOutputStream v2StdinAccum = new ByteArrayOutputStream();
            try {
                writeShellOutput(stream, shellV2, VirtualAdbProtocolHelper.SHELL_ID_STDOUT,
                        banner.getBytes(StandardCharsets.UTF_8));
                while (!stream.isClosed() && running) {
                    byte[] chunk = stream.pollInput(500);
                    if (chunk == null) continue;
                    if (chunk == AdbStream.EOF_MARKER) break;

                    byte[] textBytes;
                    if (shellV2) {
                        v2StdinAccum.write(chunk);
                        textBytes = drainShellV2Stdin(v2StdinAccum, stream);
                    } else {
                        textBytes = chunk;
                    }
                    if (textBytes == null) break;
                    for (byte b : textBytes) {
                        if (b == '\n' || b == '\r') {
                            if (lineBuf.length() > 0) {
                                handleTouchLine(displayId, tracker, lineBuf.toString());
                                lineBuf.setLength(0);
                            }
                        } else if (lineBuf.length() < 256) {
                            lineBuf.append((char) (b & 0xFF));
                        }
                    }
                }
                writeShellExit(stream, shellV2, 0);
            } catch (Throwable ignored) {
            } finally {
                backend.cancelTouchTracker(displayId, tracker);
                closeStreamAndNotify(stream);
            }
        }

        private byte[] drainShellV2Stdin(ByteArrayOutputStream accum, AdbStream stream) {
            byte[] all = accum.toByteArray();
            int pos = 0;
            ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
            boolean sawClose = false;
            while (pos + 5 <= all.length) {
                byte id = all[pos];
                int len = VirtualAdbProtocolHelper.readLeInt(all, pos + 1);
                if (len < 0 || pos + 5 + len > all.length) break;
                if (id == VirtualAdbProtocolHelper.SHELL_ID_STDIN && len > 0) {
                    outBytes.write(all, pos + 5, len);
                } else if (id == VirtualAdbProtocolHelper.SHELL_ID_CLOSE_STDIN) {
                    sawClose = true;
                }
                pos += 5 + len;
            }
            accum.reset();
            if (pos < all.length) {
                accum.write(all, pos, all.length - pos);
            }
            if (sawClose) {
                return null;
            }
            return outBytes.toByteArray();
        }

        private void handleTouchLine(int displayId, PointerTracker tracker, String line) {
            VirtualAdbProtocolHelper.TouchCommand cmd = VirtualAdbProtocolHelper.parseTouchCommand(line);
            if (cmd == null) return;
            switch (cmd.type) {
                case DOWN:
                    backend.injectTouchAction(displayId, tracker, 'D', cmd.contact, cmd.x, cmd.y);
                    break;
                case MOVE:
                    backend.injectTouchAction(displayId, tracker, 'M', cmd.contact, cmd.x, cmd.y);
                    break;
                case UP:
                    backend.injectTouchAction(displayId, tracker, 'U', cmd.contact, cmd.x, cmd.y);
                    break;
                case RESET:
                    backend.cancelTouchTracker(displayId, tracker);
                    break;
                case WAIT:
                    if (cmd.value > 0) {
                        try {
                            Thread.sleep(Math.min(5000, cmd.value));
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    break;
                case KEY_DOWN:
                    backend.injectKeyAction(displayId, cmd.value, true);
                    break;
                case KEY_UP:
                    backend.injectKeyAction(displayId, cmd.value, false);
                    break;
                case COMMIT:
                default:
                    break;
            }
        }

        private void runMinicapStream(AdbStream stream) {
            try {
                int displayId = backend.ensureBridgeDisplay();
                VirtualDisplayPool.DisplayGeometry geo = backend.getBridgeGeometry(displayId);
                byte[] banner = VirtualAdbProtocolHelper.encodeMinicapBanner(
                        backend.getProcessPid(),
                        geo.logicalWidth, geo.logicalHeight,
                        geo.logicalWidth, geo.logicalHeight
                );
                writeRawBytes(stream, banner);
                while (!stream.isClosed() && running) {
                    long start = System.currentTimeMillis();
                    byte[] jpeg = backend.captureJpeg(displayId, 80);
                    if (jpeg != null && jpeg.length > 0) {
                        writeRawBytes(stream, VirtualAdbProtocolHelper.encodeMinicapFrame(jpeg));
                    }
                    long elapsed = System.currentTimeMillis() - start;
                    long wait = Math.max(10L, MINICAP_FRAME_INTERVAL_MS - elapsed);
                    byte[] ev = stream.pollInput(wait);
                    if (ev == AdbStream.EOF_MARKER) break;
                }
            } catch (Throwable ignored) {
            } finally {
                closeStreamAndNotify(stream);
            }
        }

        private void runSyncStream(AdbStream stream) {
            StreamInputAdapter in = new StreamInputAdapter(stream);
            try {
                byte[] idBuf = new byte[4];
                while (!stream.isClosed() && running) {
                    try {
                        VirtualAdbProtocolHelper.readFully(in, idBuf, 0, 4);
                    } catch (EOFException eof) {
                        break;
                    }
                    String op = new String(idBuf, StandardCharsets.US_ASCII);
                    int len = readLeIntFrom(in);
                    if ("STAT".equals(op)) {
                        byte[] pathBytes = new byte[len];
                        VirtualAdbProtocolHelper.readFully(in, pathBytes, 0, len);
                        String path = new String(pathBytes, StandardCharsets.UTF_8);
                        byte[] data = router.getVirtualFile(path);
                        byte[] resp = new byte[16];
                        System.arraycopy("STAT".getBytes(StandardCharsets.US_ASCII), 0, resp, 0, 4);
                        if (data != null) {
                            VirtualAdbProtocolHelper.writeLeInt(resp, 4, 0100755);
                            VirtualAdbProtocolHelper.writeLeInt(resp, 8, data.length);
                            VirtualAdbProtocolHelper.writeLeInt(resp, 12, (int) (System.currentTimeMillis() / 1000L));
                        }
                        writeRawBytes(stream, resp);
                    } else if ("SEND".equals(op)) {
                        byte[] pathBytes = new byte[len];
                        VirtualAdbProtocolHelper.readFully(in, pathBytes, 0, len);
                        String pathAndMode = new String(pathBytes, StandardCharsets.UTF_8);
                        int comma = pathAndMode.lastIndexOf(',');
                        String path = comma > 0 ? pathAndMode.substring(0, comma) : pathAndMode;
                        ByteArrayOutputStream fileBuf = new ByteArrayOutputStream();
                        byte[] tag = new byte[4];
                        boolean done = false;
                        while (!done && !stream.isClosed()) {
                            VirtualAdbProtocolHelper.readFully(in, tag, 0, 4);
                            String sub = new String(tag, StandardCharsets.US_ASCII);
                            int subLen = readLeIntFrom(in);
                            if ("DATA".equals(sub)) {
                                byte[] chunk = new byte[subLen];
                                VirtualAdbProtocolHelper.readFully(in, chunk, 0, subLen);
                                if (fileBuf.size() + chunk.length <= 16 * 1024 * 1024) {
                                    fileBuf.write(chunk);
                                }
                            } else if ("DONE".equals(sub)) {
                                router.putVirtualFile(path, fileBuf.toByteArray());
                                byte[] okay = new byte[8];
                                System.arraycopy("OKAY".getBytes(StandardCharsets.US_ASCII), 0, okay, 0, 4);
                                writeRawBytes(stream, okay);
                                done = true;
                            } else {
                                break;
                            }
                        }
                    } else if ("RECV".equals(op)) {
                        byte[] pathBytes = new byte[len];
                        VirtualAdbProtocolHelper.readFully(in, pathBytes, 0, len);
                        String path = new String(pathBytes, StandardCharsets.UTF_8);
                        byte[] data = router.getVirtualFile(path);
                        if (data == null) {
                            byte[] msg = "No such file".getBytes(StandardCharsets.UTF_8);
                            byte[] fail = new byte[8 + msg.length];
                            System.arraycopy("FAIL".getBytes(StandardCharsets.US_ASCII), 0, fail, 0, 4);
                            VirtualAdbProtocolHelper.writeLeInt(fail, 4, msg.length);
                            System.arraycopy(msg, 0, fail, 8, msg.length);
                            writeRawBytes(stream, fail);
                        } else {
                            int pos = 0;
                            while (pos < data.length && !stream.isClosed()) {
                                int n = Math.min(64 * 1024, data.length - pos);
                                byte[] pkt = new byte[8 + n];
                                System.arraycopy("DATA".getBytes(StandardCharsets.US_ASCII), 0, pkt, 0, 4);
                                VirtualAdbProtocolHelper.writeLeInt(pkt, 4, n);
                                System.arraycopy(data, pos, pkt, 8, n);
                                writeRawBytes(stream, pkt);
                                pos += n;
                            }
                            byte[] done = new byte[8];
                            System.arraycopy("DONE".getBytes(StandardCharsets.US_ASCII), 0, done, 0, 4);
                            writeRawBytes(stream, done);
                        }
                    } else if ("QUIT".equals(op)) {
                        break;
                    } else {
                        break;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                closeStreamAndNotify(stream);
            }
        }

        private void writeShellOutput(AdbStream stream, boolean shellV2, byte channelId, byte[] data) throws IOException {
            if (data == null || data.length == 0) return;
            if (!shellV2) {
                writeRawBytes(stream, data);
                return;
            }
            int chunkMax = Math.max(1024, maxPayload - 5);
            int pos = 0;
            while (pos < data.length) {
                int n = Math.min(chunkMax, data.length - pos);
                byte[] slice = new byte[n];
                System.arraycopy(data, pos, slice, 0, n);
                writeRawBytes(stream, VirtualAdbProtocolHelper.encodeShellV2Frame(channelId, slice));
                pos += n;
            }
        }

        private void writeShellExit(AdbStream stream, boolean shellV2, int exitCode) throws IOException {
            if (shellV2) {
                writeRawBytes(stream, VirtualAdbProtocolHelper.encodeShellV2Exit(exitCode));
            }
        }

        private void writeRawBytes(AdbStream stream, byte[] data) throws IOException {
            if (data == null || data.length == 0) return;
            int chunkMax = Math.max(1024, maxPayload);
            int pos = 0;
            while (pos < data.length && !stream.isClosed() && !closed.get()) {
                int n = Math.min(chunkMax, data.length - pos);
                byte[] chunk;
                if (pos == 0 && n == data.length) {
                    chunk = data;
                } else {
                    chunk = new byte[n];
                    System.arraycopy(data, pos, chunk, 0, n);
                }
                if (!stream.awaitOkay(OKAY_WAIT_TIMEOUT_MS)) {
                    throw new IOException("ADB flow-control timeout waiting for A_OKAY");
                }
                sendPacket(VirtualAdbProtocolHelper.A_WRTE, stream.localId, stream.remoteId, chunk);
                pos += n;
            }
        }

        private void sendOkayQuietly(AdbStream stream) {
            try {
                sendPacket(VirtualAdbProtocolHelper.A_OKAY, stream.localId, stream.remoteId, null);
            } catch (IOException ignored) {
            }
        }

        private void closeStreamAndNotify(AdbStream stream) {
            streams.remove(stream.localId);
            stream.close();
            if (!closed.get()) {
                try {
                    sendPacket(VirtualAdbProtocolHelper.A_CLSE, stream.localId, stream.remoteId, null);
                } catch (IOException ignored) {
                }
            }
        }

        private void sendPacket(int command, int arg0, int arg1, byte[] data) throws IOException {
            synchronized (writeLock) {
                if (closed.get()) throw new IOException("ADB session closed");
                VirtualAdbProtocolHelper.writePacket(out, command, arg0, arg1, data);
            }
        }

        void closeAll() {
            closed.set(true);
            for (AdbStream s : streams.values()) {
                s.close();
            }
            streams.clear();
        }
    }

    private static final class AdbStream {
        static final byte[] EOF_MARKER = new byte[0];

        final int localId;
        final int remoteId;
        private final Object okayLock = new Object();
        private boolean okayReady = true;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final LinkedBlockingQueue<byte[]> inputQueue = new LinkedBlockingQueue<>();

        AdbStream(int localId, int remoteId) {
            this.localId = localId;
            this.remoteId = remoteId;
        }

        boolean isClosed() {
            return closed.get();
        }

        void markOkay() {
            synchronized (okayLock) {
                okayReady = true;
                okayLock.notifyAll();
            }
        }

        boolean awaitOkay(long timeoutMs) {
            long deadline = System.currentTimeMillis() + timeoutMs;
            synchronized (okayLock) {
                while (!okayReady && !closed.get()) {
                    long rem = deadline - System.currentTimeMillis();
                    if (rem <= 0) return false;
                    try {
                        okayLock.wait(rem);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
                if (closed.get()) return false;
                okayReady = false;
                return true;
            }
        }

        void enqueueInput(byte[] data) {
            if (!closed.get() && data != null && data.length > 0) {
                inputQueue.offer(data);
            }
        }

        byte[] pollInput(long timeoutMs) {
            try {
                return inputQueue.poll(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return EOF_MARKER;
            }
        }

        void close() {
            if (closed.compareAndSet(false, true)) {
                inputQueue.offer(EOF_MARKER);
                synchronized (okayLock) {
                    okayLock.notifyAll();
                }
            }
        }
    }

    private static final class StreamInputAdapter extends InputStream {
        private final AdbStream stream;
        private byte[] buf = null;
        private int pos = 0;

        StreamInputAdapter(AdbStream stream) {
            this.stream = stream;
        }

        @Override
        public int read() throws IOException {
            byte[] single = new byte[1];
            int n = read(single, 0, 1);
            return n < 0 ? -1 : (single[0] & 0xFF);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            while (buf == null || pos >= buf.length) {
                byte[] next = stream.pollInput(500);
                if (next == null) {
                    if (stream.isClosed()) return -1;
                    continue;
                }
                if (next == AdbStream.EOF_MARKER) return -1;
                buf = next;
                pos = 0;
            }
            int avail = Math.min(len, buf.length - pos);
            System.arraycopy(buf, pos, b, off, avail);
            pos += avail;
            return avail;
        }
    }

    private static void logInfo(String msg) {
        try {
            Log.i(TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    private static void logWarn(String msg) {
        try {
            Log.w(TAG, msg);
        } catch (Throwable ignored) {
        }
    }

    private static int readLeIntFrom(InputStream in) throws IOException {
        byte[] b = new byte[4];
        VirtualAdbProtocolHelper.readFully(in, b, 0, 4);
        return VirtualAdbProtocolHelper.readLeInt(b, 0);
    }

    private static String decodeNullTerminated(byte[] data) {
        if (data == null || data.length == 0) return "";
        int end = data.length;
        for (int i = 0; i < data.length; i++) {
            if (data[i] == 0) {
                end = i;
                break;
            }
        }
        return new String(data, 0, end, StandardCharsets.UTF_8);
    }
}

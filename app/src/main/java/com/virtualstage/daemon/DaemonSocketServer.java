package com.virtualstage.daemon;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Process;
import android.system.Os;
import android.util.Log;
import com.virtualstage.model.DaemonLoopbackAuth;
import com.virtualstage.model.LoopbackEndpoint;
import com.virtualstage.model.StageConstants;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Owns the daemon's abstract LocalServerSocket and authenticated loopback TCP
 * fallback listener, including UID authorization and endpoint file publishing.
 */
final class DaemonSocketServer {
    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final int MAX_CLIENT_THREADS = 16;

    interface StreamHandler {
        void handleClientStream(InputStream rawIn, OutputStream rawOut) throws IOException;
    }

    private final Context systemContext;
    private final String appPackage;
    private final AtomicBoolean running;
    private final StreamHandler streamHandler;

    private volatile LocalServerSocket serverSocket;
    private volatile ServerSocket tcpServerSocket;
    private volatile String loopbackToken;
    private volatile int loopbackPort = -1;
    private int cachedAppUid = -1;

    DaemonSocketServer(
            Context systemContext,
            String appPackage,
            AtomicBoolean running,
            StreamHandler streamHandler
    ) {
        this.systemContext = systemContext;
        this.appPackage = appPackage;
        this.running = running;
        this.streamHandler = streamHandler;
    }

    void refreshAppUid() {
        try {
            cachedAppUid = systemContext.getPackageManager().getPackageUid(appPackage, 0);
        } catch (PackageManager.NameNotFoundException ignored) {
            cachedAppUid = -1;
        } catch (Throwable t) {
            Log.w(TAG, "getPackageUid failed: " + t.getMessage());
        }
    }

    boolean hasLoopbackEndpoint() {
        return loopbackPort > 0 && loopbackToken != null;
    }

    int getLoopbackPort() {
        return loopbackPort;
    }

    void serveLoop(Runnable onCleanup) throws Exception {
        ThreadPoolExecutor clientPool = new ThreadPoolExecutor(
                2,
                MAX_CLIENT_THREADS,
                30L,
                TimeUnit.SECONDS,
                new SynchronousQueue<>(),
                new ThreadFactory() {
                    private final AtomicInteger tid = new AtomicInteger(1);

                    @Override
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "VirtualStage-Client-" + tid.getAndIncrement());
                        t.setDaemon(true);
                        return t;
                    }
                }
        );

        LocalServerSocket server = new LocalServerSocket(StageConstants.DAEMON_SOCKET_NAME);
        this.serverSocket = server;
        Log.i(TAG, "StageDaemon listening on @" + StageConstants.DAEMON_SOCKET_NAME + " pid=" + Process.myPid());
        startLoopbackListener(clientPool);
        try {
            while (running.get()) {
                final LocalSocket client;
                try {
                    client = server.accept();
                } catch (IOException e) {
                    if (!running.get()) break;
                    throw e;
                }
                try {
                    clientPool.execute(() -> handleClient(client));
                } catch (RejectedExecutionException full) {
                    Log.w(TAG, "Client pool saturated (max=" + MAX_CLIENT_THREADS + "), dropping connection");
                    try {
                        client.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        } finally {
            closeServerQuietly(server);
            closeTcpServerQuietly(tcpServerSocket);
            clearLoopbackEndpoints();
            clientPool.shutdownNow();
            if (onCleanup != null) {
                onCleanup.run();
            }
        }
    }

    void closeForShutdown() {
        closeServerQuietly(serverSocket);
        closeTcpServerQuietly(tcpServerSocket);
        clearLoopbackEndpoints();
    }

    void publishLoopbackEndpoints() {
        int port = this.loopbackPort;
        String token = this.loopbackToken;
        if (port <= 0 || token == null) return;
        String json = new LoopbackEndpoint(port, token, Process.myPid()).toJson();

        if (cachedAppUid <= 0) refreshAppUid();
        File appEndpoint = resolveAppEndpointFile();
        if (appEndpoint != null) {
            writeEndpointSecurely(appEndpoint, json, cachedAppUid > 0 ? cachedAppUid : -1);
        }
        writeEndpointSecurely(new File(StageConstants.DAEMON_SYS_ENDPOINT_PATH), json, Process.SYSTEM_UID);
    }

    static String sendLocalCommand(String cmd, String emptyRespJson, String errorPrefixJsonFactoryFallback) {
        try (LocalSocket sock = new LocalSocket()) {
            sock.connect(new LocalSocketAddress(
                    StageConstants.DAEMON_SOCKET_NAME,
                    LocalSocketAddress.Namespace.ABSTRACT));
            sock.setSoTimeout(3000);
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader reader = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            writer.write(cmd);
            writer.write('\n');
            writer.flush();
            String resp = reader.readLine();
            return resp != null ? resp : emptyRespJson;
        } catch (Throwable t) {
            return StageDaemon.errorJson(errorPrefixJsonFactoryFallback + t.getMessage());
        }
    }

    private void startLoopbackListener(ExecutorService clientPool) {
        try {
            String token = DaemonLoopbackAuth.generateToken();
            ServerSocket tcp = new ServerSocket(0, 16, InetAddress.getByName(StageConstants.DAEMON_LOOPBACK_HOST));
            this.loopbackToken = token;
            this.loopbackPort = tcp.getLocalPort();
            this.tcpServerSocket = tcp;
            publishLoopbackEndpoints();
            Log.i(TAG, "StageDaemon loopback listening on " + StageConstants.DAEMON_LOOPBACK_HOST + ":" + loopbackPort);

            Thread acceptThread = new Thread(() -> {
                while (running.get()) {
                    final Socket tcpClient;
                    try {
                        tcpClient = tcp.accept();
                    } catch (IOException e) {
                        if (!running.get() || tcp.isClosed()) break;
                        Log.w(TAG, "Loopback accept failed: " + e.getMessage());
                        continue;
                    }
                    try {
                        clientPool.execute(() -> handleTcpClient(tcpClient));
                    } catch (RejectedExecutionException full) {
                        Log.w(TAG, "Client pool saturated (loopback), dropping connection");
                        try {
                            tcpClient.close();
                        } catch (IOException ignored) {
                        }
                    }
                }
            }, "VirtualStage-TcpAccept");
            acceptThread.setDaemon(true);
            acceptThread.start();
        } catch (Throwable t) {
            Log.w(TAG, "Loopback listener unavailable: " + t.getMessage());
        }
    }

    private void clearLoopbackEndpoints() {
        File appEndpoint = resolveAppEndpointFile();
        if (appEndpoint != null && appEndpoint.exists()) {
            DaemonLoopbackAuth.writeFileInPlace(appEndpoint, "");
        }
        File sysEndpoint = new File(StageConstants.DAEMON_SYS_ENDPOINT_PATH);
        if (sysEndpoint.exists()) {
            DaemonLoopbackAuth.writeFileInPlace(sysEndpoint, "");
        }
    }

    private File resolveAppEndpointFile() {
        try {
            ApplicationInfo info = systemContext.getPackageManager().getApplicationInfo(appPackage, 0);
            if (info != null && info.dataDir != null && !info.dataDir.isEmpty()) {
                return new File(new File(info.dataDir, "files"), StageConstants.DAEMON_APP_ENDPOINT_FILE);
            }
        } catch (Throwable ignored) {
        }
        return new File("/data/user/0/" + appPackage + "/files/" + StageConstants.DAEMON_APP_ENDPOINT_FILE);
    }

    private void writeEndpointSecurely(File file, String json, int ownerUid) {
        try {
            if (file.exists()) {
                DaemonLoopbackAuth.writeFileInPlace(file, json);
                return;
            }
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            if (!DaemonLoopbackAuth.writeFileInPlace(file, json)) return;
            Os.chmod(file.getAbsolutePath(), 0600);
            if (ownerUid > 0) {
                Os.chown(file.getAbsolutePath(), ownerUid, ownerUid);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed writing endpoint " + file.getAbsolutePath() + ": " + t.getMessage());
        }
    }

    private boolean isAuthorizedUid(int uid) {
        if (uid == 0 || uid == Process.SYSTEM_UID || uid == 2000) return true;
        if (cachedAppUid < 0) refreshAppUid();
        return cachedAppUid > 0 && uid == cachedAppUid;
    }

    private void handleClient(LocalSocket client) {
        try (LocalSocket s = client) {
            Credentials cred = s.getPeerCredentials();
            int peerUid = cred != null ? cred.getUid() : -1;
            if (!isAuthorizedUid(peerUid)) {
                Log.w(TAG, "Rejected unauthorized socket peer uid=" + peerUid);
                return;
            }
            streamHandler.handleClientStream(new BufferedInputStream(s.getInputStream()), s.getOutputStream());
        } catch (Throwable t) {
            Log.w(TAG, "Client error: " + t.getMessage());
        }
    }

    private void handleTcpClient(Socket client) {
        try (Socket s = client) {
            s.setTcpNoDelay(true);
            s.setSoTimeout(3000);
            InputStream rawIn = new BufferedInputStream(s.getInputStream());
            OutputStream rawOut = s.getOutputStream();
            String authLine = DaemonCommandParser.readAsciiLine(rawIn, 256);
            if (!DaemonLoopbackAuth.verifyAuthLine(authLine, loopbackToken)) {
                Log.w(TAG, "Rejected unauthenticated loopback client");
                return;
            }
            rawOut.write((StageConstants.DAEMON_AUTH_OK + "\n").getBytes(StandardCharsets.UTF_8));
            rawOut.flush();
            s.setSoTimeout(0);
            streamHandler.handleClientStream(rawIn, rawOut);
        } catch (Throwable t) {
            Log.w(TAG, "Loopback client error: " + t.getMessage());
        }
    }

    private static void closeTcpServerQuietly(ServerSocket server) {
        if (server == null) return;
        try {
            server.close();
        } catch (IOException ignored) {
        }
    }

    private static void closeServerQuietly(LocalServerSocket server) {
        if (server == null) return;
        try {
            server.close();
        } catch (IOException ignored) {
        }
    }
}

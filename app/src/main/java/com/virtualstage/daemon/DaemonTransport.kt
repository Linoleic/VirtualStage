package com.virtualstage.daemon

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.util.Log
import com.virtualstage.model.BackendMode
import com.virtualstage.model.DaemonLoopbackAuth
import com.virtualstage.model.StageConstants
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

internal interface DaemonConnection : Closeable {
    val inputStream: InputStream
    val outputStream: OutputStream
    fun setSoTimeout(timeoutMs: Int)
    fun shutdownInput()
}

private class LocalDaemonConnection(private val sock: LocalSocket) : DaemonConnection {
    override val inputStream: InputStream get() = sock.inputStream
    override val outputStream: OutputStream get() = sock.outputStream
    override fun setSoTimeout(timeoutMs: Int) {
        sock.soTimeout = timeoutMs
    }
    override fun shutdownInput() {
        runCatching { sock.shutdownInput() }
    }
    override fun close() {
        sock.close()
    }
}

private class TcpDaemonConnection(private val sock: Socket) : DaemonConnection {
    override val inputStream: InputStream get() = sock.getInputStream()
    override val outputStream: OutputStream get() = sock.getOutputStream()
    override fun setSoTimeout(timeoutMs: Int) {
        sock.soTimeout = timeoutMs
    }
    override fun shutdownInput() {
        runCatching { sock.shutdownInput() }
    }
    override fun close() {
        sock.close()
    }
}

/**
 * Low-level IPC transport managing Shizuku Binder socket pairs, abstract
 * LocalSocket, and authenticated loopback TCP fallback.
 */
internal object DaemonTransport {
    private const val TAG = "VirtualStage-Client"
    private const val FALLBACK_APP_ENDPOINT_PATH =
        "/data/user/0/io.github.linoleic.virtualstage/files/${StageConstants.DAEMON_APP_ENDPOINT_FILE}"

    @Volatile private var appEndpointFile: File? = null
    @Volatile var preferredBackendMode: BackendMode = BackendMode.AUTO
    @Volatile private var preferLoopback = false
    @Volatile private var lastTransport = "none"
    @Volatile private var loggedFallback = false

    fun activeTransportName(): String = lastTransport

    fun shouldUseShizuku(): Boolean = when (preferredBackendMode) {
        BackendMode.SHIZUKU -> true
        BackendMode.ROOT_LSPOSED -> false
        BackendMode.AUTO -> ShizukuBridge.isBound()
    }

    fun prepareAppEndpointFile(context: Context): File? {
        return runCatching {
            val dir = context.filesDir
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, StageConstants.DAEMON_APP_ENDPOINT_FILE)
            if (!file.exists()) {
                file.createNewFile()
                file.setReadable(false, false)
                file.setReadable(true, true)
                file.setWritable(false, false)
                file.setWritable(true, true)
            }
            appEndpointFile = file
            file
        }.getOrNull()
    }

    fun openConnection(readTimeoutMs: Int = 3000): DaemonConnection {
        if (shouldUseShizuku()) {
            return try {
                val conn = ShizukuBridge.openStreamConnection(readTimeoutMs)
                lastTransport = "shizuku-binder"
                conn
            } catch (shizukuErr: Throwable) {
                if (preferredBackendMode == BackendMode.SHIZUKU) {
                    throw IOException("Shizuku stream failed: ${shizukuErr.message}", shizukuErr)
                }
                openRootConnection(readTimeoutMs)
            }
        }
        return try {
            openRootConnection(readTimeoutMs)
        } catch (rootErr: Throwable) {
            if (preferredBackendMode == BackendMode.AUTO && ShizukuBridge.isBound()) {
                val conn = ShizukuBridge.openStreamConnection(readTimeoutMs)
                lastTransport = "shizuku-binder"
                conn
            } else {
                throw rootErr
            }
        }
    }

    fun sendRootCommand(cmd: String): String? {
        return try {
            openRootConnection(readTimeoutMs = 3000).use { conn ->
                val writer = BufferedWriter(OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8))
                writer.write(cmd)
                writer.newLine()
                writer.flush()
                reader.readLine()
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Daemon root cmd '$cmd' failed: ${t.message}")
            null
        }
    }

    fun sendCommand(cmd: String): String? {
        if (preferredBackendMode == BackendMode.SHIZUKU) {
            val resp = ShizukuBridge.executeCommand(cmd)
            if (resp != null) lastTransport = "shizuku-binder"
            return resp
        }
        if (preferredBackendMode == BackendMode.AUTO) {
            if (ShizukuBridge.isBound()) {
                val resp = ShizukuBridge.executeCommand(cmd)
                if (resp != null) {
                    lastTransport = "shizuku-binder"
                    return resp
                }
            }
            val rootResp = sendRootCommand(cmd)
            if (rootResp != null) return rootResp
            if (ShizukuBridge.isBound()) {
                val resp = ShizukuBridge.executeCommand(cmd)
                if (resp != null) lastTransport = "shizuku-binder"
                return resp
            }
            return null
        }
        return sendRootCommand(cmd)
    }

    fun markShizukuTransport() {
        lastTransport = "shizuku-binder"
    }

    private fun openRootConnection(readTimeoutMs: Int = 3000): DaemonConnection {
        val tryLoopbackFirst = preferLoopback
        var primaryErr: Throwable? = null
        try {
            val conn = if (tryLoopbackFirst) {
                openLoopbackConnection(readTimeoutMs)
            } else {
                openLocalConnection(readTimeoutMs)
            }
            lastTransport = if (tryLoopbackFirst) "loopback" else "local"
            return conn
        } catch (t: Throwable) {
            primaryErr = t
        }

        return try {
            val conn = if (tryLoopbackFirst) {
                openLocalConnection(readTimeoutMs)
            } else {
                openLoopbackConnection(readTimeoutMs)
            }
            val nowLoopback = !tryLoopbackFirst
            preferLoopback = nowLoopback
            lastTransport = if (nowLoopback) "loopback" else "local"
            if (nowLoopback && !loggedFallback) {
                loggedFallback = true
                Log.i(TAG, "LocalSocket unavailable (${primaryErr.message}); switched to authenticated loopback")
            }
            conn
        } catch (fallbackErr: Throwable) {
            throw IOException("Local & loopback failed: ${primaryErr.message}; ${fallbackErr.message}", fallbackErr)
        }
    }

    private fun openLocalConnection(readTimeoutMs: Int): DaemonConnection {
        val sock = LocalSocket()
        return try {
            sock.connect(LocalSocketAddress(StageConstants.DAEMON_SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
            if (readTimeoutMs > 0) sock.soTimeout = readTimeoutMs
            LocalDaemonConnection(sock)
        } catch (t: Throwable) {
            runCatching { sock.close() }
            throw t
        }
    }

    private fun openLoopbackConnection(readTimeoutMs: Int): DaemonConnection {
        val epFile = appEndpointFile ?: File(FALLBACK_APP_ENDPOINT_PATH)
        val ep = DaemonLoopbackAuth.readEndpointFile(epFile)
            ?: throw IOException("Loopback endpoint missing")
        val sock = Socket()
        return try {
            sock.connect(InetSocketAddress(StageConstants.DAEMON_LOOPBACK_HOST, ep.port), 2000)
            sock.tcpNoDelay = true
            sock.soTimeout = 2000
            val out = sock.getOutputStream()
            out.write(DaemonLoopbackAuth.formatAuthLine(ep.token).toByteArray(StandardCharsets.UTF_8))
            out.flush()
            val ack = DaemonLoopbackAuth.readAsciiLine(sock.getInputStream(), 64)
            if (ack != StageConstants.DAEMON_AUTH_OK) {
                throw IOException("Loopback auth rejected")
            }
            sock.soTimeout = if (readTimeoutMs > 0) readTimeoutMs else 0
            TcpDaemonConnection(sock)
        } catch (t: Throwable) {
            runCatching { sock.close() }
            throw t
        }
    }
}

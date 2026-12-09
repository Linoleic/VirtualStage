package com.virtualstage.model

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONObject

data class LoopbackEndpoint(
    val port: Int,
    val token: String,
    val pid: Int = -1
) {
    fun toJson(): String = JSONObject().apply {
        put("port", port)
        put("token", token)
        put("pid", pid)
    }.toString()

    companion object {
        private const val MIN_TOKEN_LENGTH = 32

        @JvmStatic
        fun fromJson(raw: String?): LoopbackEndpoint? {
            val trimmed = raw?.trim() ?: return null
            if (trimmed.isEmpty()) return null
            return try {
                val obj = JSONObject(trimmed)
                val port = obj.optInt("port", -1)
                val token = obj.optString("token", "").trim()
                val pid = obj.optInt("pid", -1)
                if (port !in 1..65535 || !isValidToken(token)) return null
                LoopbackEndpoint(port = port, token = token, pid = pid)
            } catch (_: Throwable) {
                null
            }
        }

        internal fun isValidToken(token: String?): Boolean {
            if (token == null || token.length < MIN_TOKEN_LENGTH) return false
            for (ch in token) {
                if (ch.isWhitespace()) return false
            }
            return true
        }
    }
}

/**
 * Shared pure-JVM authentication, framing, and in-place endpoint file helpers for
 * the authenticated 127.0.0.1 loopback fallback used when SELinux Enforcing blocks
 * untrusted_app / system_server from connecting to root-domain LocalSocket.
 */
object DaemonLoopbackAuth {
    private val secureRandom = SecureRandom()
    private val hexDigits = "0123456789abcdef".toCharArray()
    private const val MAX_ENDPOINT_FILE_BYTES = 4096

    @JvmStatic
    fun generateToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        val chars = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = hexDigits[v ushr 4]
            chars[i * 2 + 1] = hexDigits[v and 0x0F]
        }
        return String(chars)
    }

    @JvmStatic
    fun formatAuthLine(token: String): String =
        "${StageConstants.DAEMON_AUTH_PREFIX}$token\n"

    @JvmStatic
    fun verifyAuthLine(line: String?, expectedToken: String?): Boolean {
        if (line == null || expectedToken == null || !LoopbackEndpoint.isValidToken(expectedToken)) {
            return false
        }
        val clean = line.trimEnd('\r', '\n')
        if (!clean.startsWith(StageConstants.DAEMON_AUTH_PREFIX)) return false
        val candidate = clean.substring(StageConstants.DAEMON_AUTH_PREFIX.length)
        if (!LoopbackEndpoint.isValidToken(candidate)) return false
        return MessageDigest.isEqual(
            candidate.toByteArray(StandardCharsets.UTF_8),
            expectedToken.toByteArray(StandardCharsets.UTF_8)
        )
    }

    @JvmStatic
    @Throws(IOException::class)
    fun readAsciiLine(input: InputStream, maxBytes: Int): String? {
        val buf = ByteArrayOutputStream(64)
        var b: Int
        while (true) {
            b = input.read()
            if (b == -1 || b == '\n'.code) break
            if (b != '\r'.code && buf.size() < maxBytes) {
                buf.write(b)
            }
        }
        if (b == -1 && buf.size() == 0) return null
        return String(buf.toByteArray(), StandardCharsets.UTF_8)
    }

    /**
     * Overwrites an existing file in place (truncate + write) without deleting or renaming,
     * preserving the existing inode, UID ownership, and SELinux MCS categories.
     */
    @JvmStatic
    fun writeFileInPlace(file: File, content: String): Boolean {
        return try {
            FileOutputStream(file, false).use { out ->
                out.write(content.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun readEndpointFile(file: File): LoopbackEndpoint? {
        if (!file.exists() || !file.isFile) return null
        return try {
            val len = file.length()
            if (len <= 0L || len > MAX_ENDPOINT_FILE_BYTES) return null
            FileInputStream(file).use { input ->
                val out = ByteArrayOutputStream(len.toInt())
                val buf = ByteArray(1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_ENDPOINT_FILE_BYTES) return null
                    out.write(buf, 0, n)
                }
                LoopbackEndpoint.fromJson(String(out.toByteArray(), StandardCharsets.UTF_8))
            }
        } catch (_: Throwable) {
            null
        }
    }
}

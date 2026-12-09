package com.virtualstage.model

import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DaemonLoopbackAuthTest {

    @Test
    fun generateToken_returns64HexCharsAndIsUnique() {
        val t1 = DaemonLoopbackAuth.generateToken()
        val t2 = DaemonLoopbackAuth.generateToken()
        assertEquals(64, t1.length)
        assertEquals(64, t2.length)
        assertTrue(t1.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(t1, t2)
    }

    @Test
    fun loopEndpoint_roundTripAndValidation() {
        val token = DaemonLoopbackAuth.generateToken()
        val ep = LoopbackEndpoint(port = 43210, token = token, pid = 1234)
        val parsed = LoopbackEndpoint.fromJson(ep.toJson())
        assertEquals(ep, parsed)

        assertNull(LoopbackEndpoint.fromJson(null))
        assertNull(LoopbackEndpoint.fromJson(""))
        assertNull(LoopbackEndpoint.fromJson("""{"port":0,"token":"$token"}"""))
        assertNull(LoopbackEndpoint.fromJson("""{"port":65536,"token":"$token"}"""))
        assertNull(LoopbackEndpoint.fromJson("""{"port":1234,"token":"short"}"""))
        assertNull(LoopbackEndpoint.fromJson("""{"port":1234,"token":"${"a".repeat(30)} b"}"""))
    }

    @Test
    fun verifyAuthLine_handlesValidInvalidAndCrLf() {
        val token = DaemonLoopbackAuth.generateToken()
        assertTrue(DaemonLoopbackAuth.verifyAuthLine("AUTH $token", token))
        assertTrue(DaemonLoopbackAuth.verifyAuthLine("AUTH $token\r\n", token))
        assertFalse(DaemonLoopbackAuth.verifyAuthLine("AUTH ${"0".repeat(64)}", token))
        assertFalse(DaemonLoopbackAuth.verifyAuthLine("PING", token))
        assertFalse(DaemonLoopbackAuth.verifyAuthLine("AUTH short", token))
        assertFalse(DaemonLoopbackAuth.verifyAuthLine(null, token))
        assertFalse(DaemonLoopbackAuth.verifyAuthLine("AUTH $token", null))
    }

    @Test
    fun writeFileInPlace_truncatesShorterContentWithoutTrailingBytes() {
        val dir = createTempDirectory("vs_loopback_test").toFile()
        try {
            val file = File(dir, "endpoint.json")
            assertTrue(file.createNewFile())
            val first = LoopbackEndpoint(45678, DaemonLoopbackAuth.generateToken(), 999).toJson()
            assertTrue(DaemonLoopbackAuth.writeFileInPlace(file, first))
            assertNotNull(DaemonLoopbackAuth.readEndpointFile(file))

            assertTrue(DaemonLoopbackAuth.writeFileInPlace(file, ""))
            assertEquals(0L, file.length())
            assertNull(DaemonLoopbackAuth.readEndpointFile(file))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun readAsciiLine_preservesSubsequentBinaryBytes() {
        val header = "OK\n".toByteArray(StandardCharsets.UTF_8)
        val binary = byteArrayOf(0x50, 0x53, 0x46, 0x31, 0x00, 0x7F, -1)
        val stream = ByteArrayInputStream(header + binary)
        val line = DaemonLoopbackAuth.readAsciiLine(stream, 64)
        assertEquals("OK", line)
        val remaining = stream.readBytes()
        assertArrayEquals(binary, remaining)
    }

    @Test
    fun loopbackHandshake_acceptsAuthenticatedClientAndRejectsUnauthorized() {
        val token = DaemonLoopbackAuth.generateToken()
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val pool = Executors.newSingleThreadExecutor()
        try {
            val serverFuture = pool.submit {
                repeat(2) {
                    server.accept().use { client ->
                        client.soTimeout = 2000
                        val rawIn = BufferedInputStream(client.getInputStream())
                        val rawOut = client.getOutputStream()
                        val authLine = DaemonLoopbackAuth.readAsciiLine(rawIn, 256)
                        if (!DaemonLoopbackAuth.verifyAuthLine(authLine, token)) {
                            return@use
                        }
                        rawOut.write("OK\n".toByteArray(StandardCharsets.UTF_8))
                        rawOut.flush()
                        val cmd = DaemonLoopbackAuth.readAsciiLine(rawIn, 256)
                        if (cmd == "PING") {
                            rawOut.write("{\"ok\":true}\n".toByteArray(StandardCharsets.UTF_8))
                            rawOut.flush()
                        }
                    }
                }
            }

            // 1. Unauthenticated client is rejected cleanly without OK.
            Socket().use { bad ->
                bad.connect(InetSocketAddress("127.0.0.1", server.localPort), 2000)
                bad.soTimeout = 2000
                bad.getOutputStream().write("PING\n".toByteArray(StandardCharsets.UTF_8))
                bad.getOutputStream().flush()
                assertNull(DaemonLoopbackAuth.readAsciiLine(bad.getInputStream(), 64))
            }

            // 2. Authenticated client receives OK then command response.
            Socket().use { good ->
                good.connect(InetSocketAddress("127.0.0.1", server.localPort), 2000)
                good.soTimeout = 2000
                val out = good.getOutputStream()
                out.write(DaemonLoopbackAuth.formatAuthLine(token).toByteArray(StandardCharsets.UTF_8))
                out.flush()
                assertEquals("OK", DaemonLoopbackAuth.readAsciiLine(good.getInputStream(), 64))
                out.write("PING\n".toByteArray(StandardCharsets.UTF_8))
                out.flush()
                assertEquals("{\"ok\":true}", DaemonLoopbackAuth.readAsciiLine(good.getInputStream(), 256))
            }

            serverFuture.get(3, TimeUnit.SECONDS)
        } finally {
            server.close()
            pool.shutdownNow()
        }
    }
}

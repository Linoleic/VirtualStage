package com.virtualstage.daemon

import com.virtualstage.model.StageConfig
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArraySet
import java.util.function.IntConsumer
import java.util.function.IntSupplier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAdbBridgeManagerTest {

    private class FakeBridgeBackend(private val fixedDisplayId: Int) : VirtualAdbCommandRouter.BridgeBackend {
        override fun ensureBridgeDisplay(): Int = fixedDisplayId
        override fun getBridgeGeometry(displayId: Int): VirtualDisplayPool.DisplayGeometry =
            if (displayId == 10) VirtualDisplayPool.DisplayGeometry(1280, 720, 0)
            else VirtualDisplayPool.DisplayGeometry(1920, 1080, 0)
        override fun getBridgeDpi(displayId: Int): Int = if (displayId == 10) 240 else 420
        override fun getProcessPid(): Int = 999
        override fun captureRgba(displayId: Int): FrameCaptureService.RawFrame? = null
        override fun capturePng(displayId: Int): ByteArray = ByteArray(0)
        override fun captureJpeg(displayId: Int, quality: Int): ByteArray = ByteArray(0)
        override fun injectTap(displayId: Int, x: Float, y: Float): Boolean = true
        override fun injectSwipe(displayId: Int, x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean = true
        override fun injectKey(displayId: Int, keyCode: Int): Boolean = true
        override fun injectKeyAction(displayId: Int, keyCode: Int, down: Boolean): Boolean = true
        override fun injectTouchAction(displayId: Int, tracker: PointerTracker, action: Char, pointerId: Int, x: Float, y: Float): Boolean = true
        override fun cancelTouchTracker(displayId: Int, tracker: PointerTracker) {}
        override fun launchOnBridgeDisplay(displayId: Int, amStartArgs: List<String>): String = ""
        override fun forceStopPackage(pkg: String): Boolean = true
        override fun getTopTaskOnDisplay(displayId: Int): StageDaemon.TaskSummary? = null
        override fun listPackages(filter: String): String = ""
        override fun getPackagePath(pkg: String): String = ""
        override fun getSafeProp(key: String): String = ""
    }

    private class FakeDisplayOps : VirtualAdbBridgeManager.DisplayOps {
        val alive = CopyOnWriteArraySet<Int>()
        val pinned = CopyOnWriteArraySet<Int>()
        val packages = mutableMapOf<Int, String>()

        override fun createPrimaryBackend(
            boundDisplayIdGetter: IntSupplier,
            boundDisplayIdSetter: IntConsumer
        ): VirtualAdbCommandRouter.BridgeBackend = FakeBridgeBackend(99)

        override fun createFixedDisplayBackend(displayId: Int): VirtualAdbCommandRouter.BridgeBackend =
            FakeBridgeBackend(displayId)

        override fun pinDisplay(displayId: Int): Boolean {
            if (displayId !in alive) return false
            pinned.add(displayId)
            return true
        }

        override fun unpinDisplay(displayId: Int) {
            pinned.remove(displayId)
        }

        override fun unpinAllDisplays() {
            pinned.clear()
        }

        override fun isDisplayAlive(displayId: Int): Boolean = displayId in alive

        override fun getDisplayPackageName(displayId: Int): String = packages[displayId] ?: ""
    }

    private fun allocateFreePortBlock(size: Int): Int {
        for (attempt in 0 until 50) {
            val candidate = 31000 + (attempt * 37)
            val sockets = mutableListOf<ServerSocket>()
            try {
                for (i in 0 until size) {
                    sockets.add(ServerSocket(candidate + i, 1, java.net.InetAddress.getByName("127.0.0.1")))
                }
                return candidate
            } catch (_: Throwable) {
                // try next block
            } finally {
                sockets.forEach { runCatching { it.close() } }
            }
        }
        return ServerSocket(0).use { it.localPort }
    }

    private fun runAdbShellV2(port: Int, command: String): String {
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 5000
            val input = BufferedInputStream(sock.getInputStream())
            val output = BufferedOutputStream(sock.getOutputStream())
            VirtualAdbProtocolHelper.writePacket(
                output,
                VirtualAdbProtocolHelper.A_CNXN,
                VirtualAdbProtocolHelper.A_VERSION,
                VirtualAdbProtocolHelper.DEFAULT_MAX_PAYLOAD,
                "host::features=shell_v2".toByteArray(StandardCharsets.UTF_8)
            )
            output.flush()
            val cnxnAck = VirtualAdbProtocolHelper.readPacket(input, VirtualAdbProtocolHelper.MAX_ALLOWED_PAYLOAD)
            assertEquals(VirtualAdbProtocolHelper.A_CNXN, cnxnAck!!.command)

            val remoteId = 7
            VirtualAdbProtocolHelper.writePacket(
                output,
                VirtualAdbProtocolHelper.A_OPEN,
                remoteId,
                0,
                "shell,v2:$command\u0000".toByteArray(StandardCharsets.UTF_8)
            )
            output.flush()

            val stdout = ByteArrayOutputStream()
            while (true) {
                val pkt = VirtualAdbProtocolHelper.readPacket(input, VirtualAdbProtocolHelper.MAX_ALLOWED_PAYLOAD)
                    ?: break
                if (pkt.command == VirtualAdbProtocolHelper.A_WRTE) {
                    VirtualAdbProtocolHelper.writePacket(output, VirtualAdbProtocolHelper.A_OKAY, remoteId, pkt.arg0, null)
                    output.flush()
                    if (pkt.data.size >= 5) {
                        val id = pkt.data[0]
                        val len = VirtualAdbProtocolHelper.readLeInt(pkt.data, 1)
                        if (id == VirtualAdbProtocolHelper.SHELL_ID_STDOUT && len > 0 && 5 + len <= pkt.data.size) {
                            stdout.write(pkt.data, 5, len)
                        }
                    }
                } else if (pkt.command == VirtualAdbProtocolHelper.A_CLSE) {
                    break
                }
            }
            return stdout.toString(StandardCharsets.UTF_8.name())
        }
    }

    @Test
    fun selectCandidatePortSkipsUsedAndWraps() {
        assertEquals(5557, VirtualAdbBridgeManager.selectCandidatePort(5556, setOf(5556), 0, 0))
        assertEquals(5558, VirtualAdbBridgeManager.selectCandidatePort(5556, setOf(5556, 5557), 0, 0))
        assertEquals(5560, VirtualAdbBridgeManager.selectCandidatePort(5556, setOf(5556), 5560, 0))
        assertEquals(-1, VirtualAdbBridgeManager.selectCandidatePort(5556, setOf(5556, 5560), 5560, 0))
        assertEquals(1024, VirtualAdbBridgeManager.selectCandidatePort(65535, setOf(65535), 0, 0))
    }

    @Test
    fun multiPortBindingsIsolateConcurrentClientsAndHandleUnbindPruneAndDisable() {
        val basePort = allocateFreePortBlock(10)
        val ops = FakeDisplayOps()
        ops.alive.addAll(listOf(10, 20, 30, 40, 50))
        ops.packages[10] = "com.example.a"
        ops.packages[20] = "com.example.b"

        val cfg = StageConfig(adbBridgeEnabled = true, adbBridgePort = basePort, adbBridgeAllowLan = false)
        val manager = VirtualAdbBridgeManager(ops)
        try {
            manager.reconfigure(cfg)

            // Hold basePort+1 occupied externally so manager skips it cleanly
            ServerSocket(basePort + 1).use { _ ->
                val bind10 = manager.bindDisplay(10, 0, cfg)
                assertTrue(bind10.ok)
                assertNotEquals(basePort, bind10.port)
                assertNotEquals(basePort + 1, bind10.port)

                // Idempotent re-bind returns same port
                val bind10Again = manager.bindDisplay(10, 0, cfg)
                assertTrue(bind10Again.ok)
                assertEquals(bind10.port, bind10Again.port)

                val bind20 = manager.bindDisplay(20, 0, cfg)
                assertTrue(bind20.ok)
                assertNotEquals(bind10.port, bind20.port)

                // End-to-end concurrent wire-protocol isolation check
                val size10 = runAdbShellV2(bind10.port, "wm size")
                val size20 = runAdbShellV2(bind20.port, "wm size")
                assertTrue("Expected 1280x720 for VD#10, got: $size10", size10.contains("1280x720"))
                assertTrue("Expected 1920x1080 for VD#20, got: $size20", size20.contains("1920x1080"))

                val status = manager.buildStatusJson()
                val bindings = status.getJSONArray("bindings")
                assertEquals(2, bindings.length())

                // Enforce MAX_EXTRA_BINDINGS = 4 cap
                assertTrue(manager.bindDisplay(30, 0, cfg).ok)
                assertTrue(manager.bindDisplay(40, 0, cfg).ok)
                val overCap = manager.bindDisplay(50, 0, cfg)
                assertFalse(overCap.ok)
                assertEquals("max bindings reached", overCap.error)

                // Unbind #10 closes only #10 while #20 continues serving
                assertTrue(manager.unbindDisplay(10))
                assertFalse(10 in ops.pinned)
                assertTrue(runAdbShellV2(bind20.port, "wm size").contains("1920x1080"))

                // Prune dead display #20
                ops.alive.remove(20)
                manager.pruneDeadDisplayBindings()
                val afterPrune = manager.buildStatusJson().getJSONArray("bindings")
                assertEquals(2, afterPrune.length()) // #30 and #40 remain

                // Disabling bridge shuts down all extra bindings and unpins everything
                manager.reconfigure(cfg.copy(adbBridgeEnabled = false))
                assertEquals(0, manager.buildStatusJson().getJSONArray("bindings").length())
                assertTrue(ops.pinned.isEmpty())
            }
        } finally {
            manager.shutdown()
        }
    }
}

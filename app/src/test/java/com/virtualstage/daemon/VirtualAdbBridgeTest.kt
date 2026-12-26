package com.virtualstage.daemon

import com.virtualstage.model.StageConfig
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAdbBridgeTest {

    private class FakeBackend : VirtualAdbCommandRouter.BridgeBackend {
        val actions = mutableListOf<String>()
        val rawRgba = byteArrayOf(1, 2, 3, -1, 4, 5, 6, -1)
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())

        override fun ensureBridgeDisplay(): Int = 42
        override fun getBridgeGeometry(displayId: Int) = VirtualDisplayPool.DisplayGeometry(1280, 720, 0)
        override fun getBridgeDpi(displayId: Int): Int = 320
        override fun getProcessPid(): Int = 1234
        override fun captureRgba(displayId: Int) = FrameCaptureService.RawFrame(2, 1, rawRgba)
        override fun capturePng(displayId: Int): ByteArray = pngBytes
        override fun captureJpeg(displayId: Int, quality: Int): ByteArray = jpegBytes
        override fun injectTap(displayId: Int, x: Float, y: Float): Boolean {
            actions.add("tap:$displayId:$x,$y")
            return true
        }
        override fun injectSwipe(displayId: Int, x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
            actions.add("swipe:$displayId:$x1,$y1->$x2,$y2:$durationMs")
            return true
        }
        override fun injectKey(displayId: Int, keyCode: Int): Boolean {
            actions.add("key:$displayId:$keyCode")
            return true
        }
        override fun injectKeyAction(displayId: Int, keyCode: Int, down: Boolean): Boolean {
            actions.add("keyAction:$displayId:$keyCode:$down")
            return true
        }
        override fun injectTouchAction(displayId: Int, tracker: PointerTracker, action: Char, pointerId: Int, x: Float, y: Float): Boolean {
            actions.add("touch:$displayId:$action:$pointerId:$x,$y")
            return true
        }
        override fun cancelTouchTracker(displayId: Int, tracker: PointerTracker) {
            actions.add("cancel:$displayId")
        }
        override fun launchOnBridgeDisplay(displayId: Int, amStartArgs: List<String>): String {
            actions.add("launch:$displayId:${amStartArgs.joinToString(" ")}")
            return "Starting: Intent on display $displayId\n"
        }
        override fun forceStopPackage(pkg: String): Boolean {
            actions.add("stop:$pkg")
            return true
        }
        override fun getTopTaskOnDisplay(displayId: Int) =
            StageDaemon.TaskSummary(77, "com.hypergryph.arknights", "com.hypergryph.arknights/com.u8.sdk.U8UnityContext", displayId, 0, true, true, false, true)
        override fun listPackages(filter: String): String = "package:com.hypergryph.arknights\n"
        override fun getPackagePath(pkg: String): String = "package:/data/app/$pkg/base.apk\n"
        override fun getSafeProp(key: String): String = when (key) {
            "ro.build.version.sdk" -> "36"
            "ro.product.cpu.abi" -> "arm64-v8a"
            else -> ""
        }
    }

    @Test
    fun packetAndShellV2FramingRoundTrip() {
        val baos = ByteArrayOutputStream()
        val payload = "hello-adb".toByteArray(StandardCharsets.UTF_8)
        VirtualAdbProtocolHelper.writePacket(baos, VirtualAdbProtocolHelper.A_WRTE, 1, 2, payload)

        val pkt = VirtualAdbProtocolHelper.readPacket(
            ByteArrayInputStream(baos.toByteArray()),
            VirtualAdbProtocolHelper.DEFAULT_MAX_PAYLOAD
        )
        assertNotNull(pkt)
        assertEquals(VirtualAdbProtocolHelper.A_WRTE, pkt!!.command)
        assertEquals(1, pkt.arg0)
        assertEquals(2, pkt.arg1)
        assertArrayEquals(payload, pkt.data)

        // Ensure zero checksum from newer adb clients is accepted
        val rawZeroCheck = baos.toByteArray().copyOf()
        rawZeroCheck[16] = 0
        rawZeroCheck[17] = 0
        rawZeroCheck[18] = 0
        rawZeroCheck[19] = 0
        val pktZero = VirtualAdbProtocolHelper.readPacket(
            ByteArrayInputStream(rawZeroCheck),
            VirtualAdbProtocolHelper.DEFAULT_MAX_PAYLOAD
        )
        assertArrayEquals(payload, pktZero!!.data)

        val exitFrame = VirtualAdbProtocolHelper.encodeShellV2Exit(42)
        assertEquals(VirtualAdbProtocolHelper.SHELL_ID_EXIT, exitFrame[0])
        assertEquals(1, VirtualAdbProtocolHelper.readLeInt(exitFrame, 1))
        assertEquals(42, exitFrame[5].toInt() and 0xFF)
    }

    @Test
    fun screencapMinicapAndTouchProtocolHelpers() {
        val raw = VirtualAdbProtocolHelper.encodeScreencapRaw(1280, 720, byteArrayOf(10, 20, 30, 40))
        assertEquals(1280, VirtualAdbProtocolHelper.readLeInt(raw, 0))
        assertEquals(720, VirtualAdbProtocolHelper.readLeInt(raw, 4))
        assertEquals(1, VirtualAdbProtocolHelper.readLeInt(raw, 8))
        assertEquals(1, VirtualAdbProtocolHelper.readLeInt(raw, 12))
        assertEquals(10, raw[16].toInt())

        val gz = VirtualAdbProtocolHelper.gzipCompress(raw)
        val unzipped = GZIPInputStream(ByteArrayInputStream(gz)).readBytes()
        assertArrayEquals(raw, unzipped)

        val banner = VirtualAdbProtocolHelper.encodeMinicapBanner(99, 1280, 720, 1280, 720)
        assertEquals(24, banner.size)
        assertEquals(1, banner[0].toInt())
        assertEquals(24, banner[1].toInt())
        assertEquals(99, VirtualAdbProtocolHelper.readLeInt(banner, 2))
        assertEquals(1280, VirtualAdbProtocolHelper.readLeInt(banner, 6))
        assertEquals(720, VirtualAdbProtocolHelper.readLeInt(banner, 10))
        assertEquals(2, banner[23].toInt())

        val touchBanner = VirtualAdbProtocolHelper.buildTouchBanner(1280, 720, 99)
        assertTrue(touchBanner.contains("v 1\n^ 10 1280 720 100\n$ 99\n"))

        val down = VirtualAdbProtocolHelper.parseTouchCommand("d 0 100 200 50")!!
        assertEquals(VirtualAdbProtocolHelper.TouchCommand.Type.DOWN, down.type)
        assertEquals(0, down.contact)
        assertEquals(100f, down.x, 0.01f)
        assertEquals(200f, down.y, 0.01f)

        val keyDown = VirtualAdbProtocolHelper.parseTouchCommand("k 4 d")!!
        assertEquals(VirtualAdbProtocolHelper.TouchCommand.Type.KEY_DOWN, keyDown.type)
        assertEquals(4, keyDown.value)

        val keyUp = VirtualAdbProtocolHelper.parseTouchCommand("k BACK u")!!
        assertEquals(VirtualAdbProtocolHelper.TouchCommand.Type.KEY_UP, keyUp.type)
        assertEquals(4, keyUp.value)

        val tracker = PointerTracker()
        val downFrame = tracker.apply('D', 0, 306f, 406f, 100L)!!
        assertEquals(306f, downFrame.xs[0], 0.01f)
        assertEquals(406f, downFrame.ys[0], 0.01f)
        val upCmd = VirtualAdbProtocolHelper.parseTouchCommand("u 0")!!
        val upFrame = tracker.apply('U', upCmd.contact, upCmd.x, upCmd.y, 140L)!!
        assertEquals(PointerTracker.ACTION_UP, upFrame.androidAction)
        assertEquals(306f, upFrame.xs[0], 0.01f)
        assertEquals(406f, upFrame.ys[0], 0.01f)
    }

    @Test
    fun routerSupportsAutomationAllowlistAndBlocksArbitraryShell() {
        val backend = FakeBackend()
        val router = VirtualAdbCommandRouter(backend)

        assertEquals("Physical size: 1280x720\n", String(router.executeOneShot("wm size").stdout))
        assertEquals("Physical density: 320\n", String(router.executeOneShot("wm density").stdout))

        val pngRes = router.executeOneShot("screencap -p")
        assertEquals(0, pngRes.exitCode)
        assertArrayEquals(backend.pngBytes, pngRes.stdout)

        val rawRes = router.executeOneShot("screencap")
        assertEquals(0, rawRes.exitCode)
        assertEquals(16 + backend.rawRgba.size, rawRes.stdout.size)

        val gzRes = router.executeOneShot("screencap | gzip -1")
        assertEquals(0, gzRes.exitCode)
        val gzUnzipped = GZIPInputStream(ByteArrayInputStream(gzRes.stdout)).readBytes()
        assertArrayEquals(rawRes.stdout, gzUnzipped)

        val fastGz = VirtualAdbProtocolHelper.gzipCompress(backend.rawRgba, 1)
        assertArrayEquals(backend.rawRgba, GZIPInputStream(ByteArrayInputStream(fastGz)).readBytes())

        val saveRes = router.executeOneShot("screencap -p /data/local/tmp/shot.png")
        assertEquals(0, saveRes.exitCode)
        assertArrayEquals(backend.pngBytes, router.getVirtualFile("/data/local/tmp/shot.png"))

        assertEquals(0, router.executeOneShot("input tap 120 340").exitCode)
        assertEquals(0, router.executeOneShot("input swipe 10 20 300 400 250").exitCode)
        assertEquals(0, router.executeOneShot("input keyevent KEYCODE_BACK").exitCode)
        assertTrue(backend.actions.contains("tap:42:120.0,340.0"))
        assertTrue(backend.actions.contains("swipe:42:10.0,20.0->300.0,400.0:250"))
        assertTrue(backend.actions.contains("key:42:4"))

        val launchRes = router.executeOneShot("am start -n com.hypergryph.arknights/com.u8.sdk.U8UnityContext --display 0")
        assertEquals(0, launchRes.exitCode)
        assertTrue(backend.actions.any { it.startsWith("launch:42:") && !it.contains("--display") })

        val stopRes = router.executeOneShot("am force-stop com.hypergryph.arknights")
        assertEquals(0, stopRes.exitCode)
        assertTrue(backend.actions.contains("stop:com.hypergryph.arknights"))

        val winRes = String(router.executeOneShot("dumpsys window").stdout)
        assertTrue(winRes.contains("com.hypergryph.arknights"))

        val minicapInfo = String(router.executeOneShot("/data/local/tmp/minicap -i").stdout)
        assertTrue(minicapInfo.contains("\"width\":1280"))
        val minicapShot = router.executeOneShot("/data/local/tmp/minicap -s")
        assertArrayEquals(backend.jpegBytes, minicapShot.stdout)

        assertTrue(VirtualAdbCommandRouter.isMaaTouchInvocation("CLASSPATH=/data/local/tmp/maatouch app_process / com.shxyke.MaaTouch.App"))
        assertTrue(VirtualAdbCommandRouter.isMinitouchInvocation("/data/local/tmp/minitouch -i"))
        assertFalse(VirtualAdbCommandRouter.isMinitouchInvocation("killall minitouch"))

        // MAA General connection commands
        val banner = String(VirtualAdbProtocolHelper.buildCnxnBanner(), StandardCharsets.UTF_8)
        assertTrue(banner.endsWith("features=shell_v2"))
        assertFalse(banner.endsWith("\u0000"))

        val uuidRes = router.executeOneShot("settings get secure android_id")
        assertEquals(0, uuidRes.exitCode)
        assertEquals("a1b2c3d4e5f60708\n", String(uuidRes.stdout))
        assertEquals(126, router.executeOneShot("settings put global foo bar").exitCode)

        val displayRes = router.executeOneShot("wm size | tail -n 1 | grep -o -E [0-9]+")
        assertEquals(0, displayRes.exitCode)
        assertEquals("1280\n720\n", String(displayRes.stdout))

        val orientRes = router.executeOneShot("dumpsys input | grep SurfaceOrientation | grep -m 1 -o -E [0-9]")
        assertEquals(0, orientRes.exitCode)
        assertEquals("0\n", String(orientRes.stdout))

        val fpsRes = router.executeOneShot("dumpsys SurfaceFlinger --latency | head -n 1")
        assertEquals(0, fpsRes.exitCode)
        assertEquals("16666666\n", String(fpsRes.stdout))

        // Strict allowlist security checks: arbitrary shell commands must be rejected with 126
        assertEquals(126, router.executeOneShot("su -c id").exitCode)
        assertEquals(126, router.executeOneShot("sh -c whoami").exitCode)
        assertEquals(126, router.executeOneShot("cat /etc/hosts").exitCode)
        assertEquals(126, router.executeOneShot("reboot").exitCode)
        assertEquals(126, router.executeOneShot("wm size && su -c id").exitCode)
    }

    @Test
    fun tcpServerEndToEndCnxnShellV2AndSyncRoundTrip() {
        val backend = FakeBackend()
        val server = VirtualAdbServer(backend, null)
        server.reconfigure(StageConfig(adbBridgeEnabled = true, adbBridgePort = 0, adbBridgeAllowLan = false))
        try {
            val port = server.listeningPort
            assertTrue(port > 0)
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 5000
                val inStream = BufferedInputStream(sock.getInputStream())
                val outStream = BufferedOutputStream(sock.getOutputStream())

                VirtualAdbProtocolHelper.writePacket(
                    outStream,
                    VirtualAdbProtocolHelper.A_CNXN,
                    VirtualAdbProtocolHelper.A_VERSION,
                    VirtualAdbProtocolHelper.DEFAULT_MAX_PAYLOAD,
                    "host::\u0000".toByteArray(StandardCharsets.UTF_8)
                )
                val cnxn = VirtualAdbProtocolHelper.readPacket(inStream, VirtualAdbProtocolHelper.MAX_ALLOWED_PAYLOAD)!!
                assertEquals(VirtualAdbProtocolHelper.A_CNXN, cnxn.command)

                // 1. shell,v2:wm size
                VirtualAdbProtocolHelper.writePacket(
                    outStream,
                    VirtualAdbProtocolHelper.A_OPEN,
                    10,
                    0,
                    "shell,v2:wm size\u0000".toByteArray(StandardCharsets.UTF_8)
                )
                val okay = VirtualAdbProtocolHelper.readPacket(inStream, VirtualAdbProtocolHelper.MAX_ALLOWED_PAYLOAD)!!
                assertEquals(VirtualAdbProtocolHelper.A_OKAY, okay.command)
                val serverStreamId = okay.arg0

                val collected = ByteArrayOutputStream()
                while (true) {
                    val pkt = VirtualAdbProtocolHelper.readPacket(inStream, VirtualAdbProtocolHelper.MAX_ALLOWED_PAYLOAD)!!
                    if (pkt.command == VirtualAdbProtocolHelper.A_WRTE) {
                        collected.write(pkt.data)
                        VirtualAdbProtocolHelper.writePacket(outStream, VirtualAdbProtocolHelper.A_OKAY, 10, serverStreamId, null)
                    } else if (pkt.command == VirtualAdbProtocolHelper.A_CLSE) {
                        break
                    }
                }
                val stdoutBytes = collected.toByteArray()
                assertEquals(VirtualAdbProtocolHelper.SHELL_ID_STDOUT, stdoutBytes[0])
                val textLen = VirtualAdbProtocolHelper.readLeInt(stdoutBytes, 1)
                val text = String(stdoutBytes, 5, textLen, StandardCharsets.UTF_8)
                assertEquals("Physical size: 1280x720\n", text)

                // 1b. shell,v2 with options (TERM=...,raw) as sent by modern adb CLI
                VirtualAdbProtocolHelper.writePacket(
                    outStream,
                    VirtualAdbProtocolHelper.A_OPEN,
                    12,
                    0,
                    "shell,v2,TERM=xterm-256color,raw:wm size\u0000".toByteArray(StandardCharsets.UTF_8)
                )
                val optOkay = VirtualAdbProtocolHelper.readPacket(inStream, VirtualAdbProtocolHelper.MAX_ALLOWED_PAYLOAD)!!
                assertEquals(VirtualAdbProtocolHelper.A_OKAY, optOkay.command)
                val optServerStreamId = optOkay.arg0

                val optCollected = ByteArrayOutputStream()
                while (true) {
                    val pkt = VirtualAdbProtocolHelper.readPacket(inStream, VirtualAdbProtocolHelper.MAX_ALLOWED_PAYLOAD)!!
                    if (pkt.command == VirtualAdbProtocolHelper.A_WRTE) {
                        optCollected.write(pkt.data)
                        VirtualAdbProtocolHelper.writePacket(outStream, VirtualAdbProtocolHelper.A_OKAY, 12, optServerStreamId, null)
                    } else if (pkt.command == VirtualAdbProtocolHelper.A_CLSE) {
                        break
                    }
                }
                val optBytes = optCollected.toByteArray()
                assertEquals(VirtualAdbProtocolHelper.SHELL_ID_STDOUT, optBytes[0])
                val optTextLen = VirtualAdbProtocolHelper.readLeInt(optBytes, 1)
                assertEquals("Physical size: 1280x720\n", String(optBytes, 5, optTextLen, StandardCharsets.UTF_8))
                val exitOffset = 5 + optTextLen
                assertEquals(VirtualAdbProtocolHelper.SHELL_ID_EXIT, optBytes[exitOffset])
                assertEquals(1, VirtualAdbProtocolHelper.readLeInt(optBytes, exitOffset + 1))
                assertEquals(0, optBytes[exitOffset + 5].toInt())

                // 2. sync: SEND then RECV roundtrip
                val fileData = "maatouch-dummy".toByteArray(StandardCharsets.UTF_8)
                VirtualAdbProtocolHelper.writePacket(
                    outStream,
                    VirtualAdbProtocolHelper.A_OPEN,
                    11,
                    0,
                    "sync:\u0000".toByteArray(StandardCharsets.UTF_8)
                )
                val syncOkay = VirtualAdbProtocolHelper.readPacket(inStream, VirtualAdbProtocolHelper.MAX_ALLOWED_PAYLOAD)!!
                val syncServerId = syncOkay.arg0

                val sendBuf = ByteArrayOutputStream().apply {
                    val pathSpec = "/data/local/tmp/test.bin,0755".toByteArray(StandardCharsets.UTF_8)
                    val hdr = ByteArray(8)
                    System.arraycopy("SEND".toByteArray(StandardCharsets.US_ASCII), 0, hdr, 0, 4)
                    VirtualAdbProtocolHelper.writeLeInt(hdr, 4, pathSpec.size)
                    write(hdr)
                    write(pathSpec)

                    val dataHdr = ByteArray(8)
                    System.arraycopy("DATA".toByteArray(StandardCharsets.US_ASCII), 0, dataHdr, 0, 4)
                    VirtualAdbProtocolHelper.writeLeInt(dataHdr, 4, fileData.size)
                    write(dataHdr)
                    write(fileData)

                    val doneHdr = ByteArray(8)
                    System.arraycopy("DONE".toByteArray(StandardCharsets.US_ASCII), 0, doneHdr, 0, 4)
                    write(doneHdr)
                }.toByteArray()
                VirtualAdbProtocolHelper.writePacket(outStream, VirtualAdbProtocolHelper.A_WRTE, 11, syncServerId, sendBuf)

                var gotSyncOkay = false
                while (!gotSyncOkay) {
                    val pkt = VirtualAdbProtocolHelper.readPacket(inStream, VirtualAdbProtocolHelper.MAX_ALLOWED_PAYLOAD)!!
                    if (pkt.command == VirtualAdbProtocolHelper.A_WRTE) {
                        assertEquals("OKAY", String(pkt.data, 0, 4, StandardCharsets.US_ASCII))
                        gotSyncOkay = true
                        VirtualAdbProtocolHelper.writePacket(outStream, VirtualAdbProtocolHelper.A_OKAY, 11, syncServerId, null)
                    }
                }
                assertArrayEquals(fileData, server.router.getVirtualFile("/data/local/tmp/test.bin"))
                VirtualAdbProtocolHelper.writePacket(outStream, VirtualAdbProtocolHelper.A_CLSE, 11, syncServerId, null)
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun retryIfNeededRecoversAfterTransientBindConflict() {
        val blocker = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val conflictPort = blocker.localPort
        val server = VirtualAdbServer(FakeBackend(), null)
        val cfg = StageConfig(adbBridgeEnabled = true, adbBridgePort = conflictPort, adbBridgeAllowLan = false)
        try {
            server.reconfigure(cfg)
            val failedStatus = server.buildStatusJson()
            assertFalse(failedStatus.getBoolean("running"))
            assertTrue(failedStatus.getString("error").isNotEmpty())

            blocker.close()
            server.retryIfNeeded(cfg)

            val recoveredStatus = server.buildStatusJson()
            assertTrue(recoveredStatus.getBoolean("running"))
            assertEquals("", recoveredStatus.getString("error"))
            assertEquals(conflictPort, server.listeningPort)
        } finally {
            runCatching { blocker.close() }
            server.shutdown()
        }
    }
}

package com.phantomstage.daemon

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class H264StreamCodecTest {

    @Test
    fun headerAndPackets_roundTrip() {
        val sps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67, 0x42)
        val idr = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte())
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            H264StreamCodec.writeHeader(out, 1080, 2400, 576, 1280)
            H264StreamCodec.writePacket(out, H264StreamCodec.PACKET_CONFIG, 2, 0L, sps)
            H264StreamCodec.writePacket(out, H264StreamCodec.PACKET_FRAME, 1, 16666L, idr)
            H264StreamCodec.writePacket(out, H264StreamCodec.PACKET_HEARTBEAT, 0, 0L, null)
            H264StreamCodec.writePacket(out, H264StreamCodec.PACKET_CLOSED, 0, 0L, null)
            out.flush()
        }

        DataInputStream(ByteArrayInputStream(baos.toByteArray())).use { input ->
            val h = H264StreamCodec.readHeader(input)
            assertEquals(1080, h.displayWidth)
            assertEquals(2400, h.displayHeight)
            assertEquals(576, h.videoWidth)
            assertEquals(1280, h.videoHeight)

            val p1 = H264StreamCodec.readPacket(input)
            assertEquals(H264StreamCodec.PACKET_CONFIG, p1.type)
            assertEquals(2, p1.flags)
            assertArrayEquals(sps, p1.payload)

            val p2 = H264StreamCodec.readPacket(input)
            assertEquals(H264StreamCodec.PACKET_FRAME, p2.type)
            assertEquals(16666L, p2.ptsUs)
            assertArrayEquals(idr, p2.payload)

            val p3 = H264StreamCodec.readPacket(input)
            assertEquals(H264StreamCodec.PACKET_HEARTBEAT, p3.type)
            assertEquals(0, p3.payload.size)

            val p4 = H264StreamCodec.readPacket(input)
            assertEquals(H264StreamCodec.PACKET_CLOSED, p4.type)
        }
    }

    @Test
    fun rejectsBadMagicAndInvalidPayloadLength() {
        val badMagic = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).apply {
                writeInt(0x11223344)
                writeInt(720)
                writeInt(1280)
                writeInt(720)
                writeInt(1280)
                flush()
            }
        }.toByteArray()
        assertThrows(IOException::class.java) {
            H264StreamCodec.readHeader(DataInputStream(ByteArrayInputStream(badMagic)))
        }

        val badLen = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).apply {
                writeByte(H264StreamCodec.PACKET_FRAME)
                writeInt(0)
                writeLong(0L)
                writeInt(-1)
                flush()
            }
        }.toByteArray()
        assertThrows(IOException::class.java) {
            H264StreamCodec.readPacket(DataInputStream(ByteArrayInputStream(badLen)))
        }
    }

    @Test
    fun computeAlignedVideoSize_alignsTo16AndScales() {
        assertArrayEquals(intArrayOf(720, 1280), H264StreamCodec.computeAlignedVideoSize(720, 1280, 1280))
        assertArrayEquals(intArrayOf(576, 1280), H264StreamCodec.computeAlignedVideoSize(1080, 2400, 1280))
        assertArrayEquals(intArrayOf(1280, 800), H264StreamCodec.computeAlignedVideoSize(1920, 1200, 1280))
        assertArrayEquals(intArrayOf(720, 1264), H264StreamCodec.computeAlignedVideoSize(725, 1279, 1280))
    }

    @Test
    fun orientationPayload_roundTripAndRotationDegrees() {
        val payload = H264StreamCodec.encodeOrientationPayload(1280, 720, 1)
        val decoded = H264StreamCodec.decodeOrientationPayload(payload)
        assertEquals(1280, decoded.displayWidth)
        assertEquals(720, decoded.displayHeight)
        assertEquals(1, decoded.rotation)

        assertEquals(0f, H264StreamCodec.uprightRotationDegrees(0), 0.01f)
        assertEquals(-90f, H264StreamCodec.uprightRotationDegrees(1), 0.01f)
        assertEquals(180f, H264StreamCodec.uprightRotationDegrees(2), 0.01f)
        assertEquals(90f, H264StreamCodec.uprightRotationDegrees(3), 0.01f)
    }

    @Test
    fun needsSurfaceScaling_detectsMismatchBetweenVirtualDisplayAndEncoder() {
        assertFalse(H264PreviewService.needsSurfaceScaling(1280, 720, 1280, 720))
        assertTrue(H264PreviewService.needsSurfaceScaling(3048, 2032, 1280, 848))
        assertTrue(H264PreviewService.needsSurfaceScaling(1440, 3120, 592, 1280))
    }
}

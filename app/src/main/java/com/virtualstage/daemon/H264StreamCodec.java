package com.virtualstage.daemon;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Pure-JVM binary framing codec ("PSV1") for H.264 live preview streaming
 * between StageDaemon and H264PreviewPlayer.
 */
public final class H264StreamCodec {

    public static final int MAGIC = 0x50535631; // "PSV1"
    public static final int PACKET_HEARTBEAT = 0;
    public static final int PACKET_CONFIG = 1;
    public static final int PACKET_FRAME = 2;
    public static final int PACKET_ORIENTATION = 3;
    public static final int PACKET_CLOSED = -2;
    public static final int MAX_PAYLOAD_BYTES = 4 * 1024 * 1024;

    public static final class OrientationInfo {
        public final int displayWidth;
        public final int displayHeight;
        public final int rotation;

        public OrientationInfo(int displayWidth, int displayHeight, int rotation) {
            this.displayWidth = displayWidth;
            this.displayHeight = displayHeight;
            this.rotation = rotation;
        }
    }

    public static final class StreamHeader {
        public final int displayWidth;
        public final int displayHeight;
        public final int videoWidth;
        public final int videoHeight;

        public StreamHeader(int displayWidth, int displayHeight, int videoWidth, int videoHeight) {
            this.displayWidth = displayWidth;
            this.displayHeight = displayHeight;
            this.videoWidth = videoWidth;
            this.videoHeight = videoHeight;
        }
    }

    public static final class StreamPacket {
        public final int type;
        public final int flags;
        public final long ptsUs;
        public final byte[] payload;

        public StreamPacket(int type, int flags, long ptsUs, byte[] payload) {
            this.type = type;
            this.flags = flags;
            this.ptsUs = ptsUs;
            this.payload = payload != null ? payload : new byte[0];
        }
    }

    private H264StreamCodec() {
    }

    public static void writeHeader(
            DataOutputStream out,
            int displayWidth,
            int displayHeight,
            int videoWidth,
            int videoHeight
    ) throws IOException {
        out.writeInt(MAGIC);
        out.writeInt(displayWidth);
        out.writeInt(displayHeight);
        out.writeInt(videoWidth);
        out.writeInt(videoHeight);
    }

    public static StreamHeader readHeader(DataInputStream in) throws IOException {
        int magic = in.readInt();
        if (magic != MAGIC) {
            throw new IOException("Invalid PSV1 magic: 0x" + Integer.toHexString(magic));
        }
        int dw = in.readInt();
        int dh = in.readInt();
        int vw = in.readInt();
        int vh = in.readInt();
        return new StreamHeader(dw, dh, vw, vh);
    }

    public static void writePacket(
            DataOutputStream out,
            int type,
            int flags,
            long ptsUs,
            byte[] payload
    ) throws IOException {
        int len = payload != null ? payload.length : 0;
        if (len < 0 || len > MAX_PAYLOAD_BYTES) {
            throw new IOException("Invalid PSV1 payload length: " + len);
        }
        out.writeByte(type);
        out.writeInt(flags);
        out.writeLong(ptsUs);
        out.writeInt(len);
        if (len > 0) {
            out.write(payload, 0, len);
        }
    }

    public static StreamPacket readPacket(DataInputStream in) throws IOException {
        int type = in.readByte();
        int flags = in.readInt();
        long ptsUs = in.readLong();
        int len = in.readInt();
        if (len < 0 || len > MAX_PAYLOAD_BYTES) {
            throw new IOException("Invalid PSV1 payload length: " + len);
        }
        byte[] payload;
        if (len > 0) {
            payload = new byte[len];
            in.readFully(payload);
        } else {
            payload = new byte[0];
        }
        return new StreamPacket(type, flags, ptsUs, payload);
    }

    /**
     * Scales dimensions proportionally if longest edge exceeds maxEdge,
     * then aligns both width and height down to multiples of 16 (min 64)
     * for hardware H.264 encoder compatibility.
     */
    public static int[] computeAlignedVideoSize(int displayW, int displayH, int maxEdge) {
        if (displayW <= 0 || displayH <= 0) {
            return new int[] { 64, 64 };
        }
        int w = displayW;
        int h = displayH;
        int longest = Math.max(w, h);
        if (maxEdge > 0 && longest > maxEdge) {
            float scale = (float) maxEdge / (float) longest;
            w = Math.round(w * scale);
            h = Math.round(h * scale);
        }
        int alignedW = Math.max(64, (w / 16) * 16);
        int alignedH = Math.max(64, (h / 16) * 16);
        return new int[] { alignedW, alignedH };
    }

    public static byte[] encodeOrientationPayload(int displayWidth, int displayHeight, int rotation) {
        ByteBuffer buf = ByteBuffer.allocate(12);
        buf.putInt(displayWidth);
        buf.putInt(displayHeight);
        buf.putInt(rotation & 3);
        return buf.array();
    }

    public static OrientationInfo decodeOrientationPayload(byte[] payload) throws IOException {
        if (payload == null || payload.length < 12) {
            throw new IOException("Invalid PSV1 orientation payload");
        }
        ByteBuffer buf = ByteBuffer.wrap(payload);
        int dw = buf.getInt();
        int dh = buf.getInt();
        int rot = buf.getInt() & 3;
        return new OrientationInfo(dw, dh, rot);
    }

    public static float uprightRotationDegrees(int surfaceRotation) {
        switch (surfaceRotation & 3) {
            case 1:
                return -90f;
            case 2:
                return 180f;
            case 3:
                return 90f;
            default:
                return 0f;
        }
    }
}

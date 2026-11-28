package com.phantomstage.daemon;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.Surface;
import com.phantomstage.model.StageConstants;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Hardware H.264 encoder streaming service inspired by scrcpy's SurfaceEncoder.
 * Dynamically leases the VirtualDisplay output Surface via VirtualDisplayPool.SurfaceLease
 * and restores the fallback ImageReader Surface immediately on close/disconnect.
 */
final class H264PreviewService {

    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final long DEQUEUE_TIMEOUT_US = 100_000L;
    private static final long HEARTBEAT_INTERVAL_MS = 650L;

    private final VirtualDisplayPool pool;
    private final AtomicBoolean running;

    H264PreviewService(VirtualDisplayPool pool, AtomicBoolean running) {
        this.pool = pool;
        this.running = running;
    }

    static boolean needsSurfaceScaling(int slotWidth, int slotHeight, int encWidth, int encHeight) {
        return slotWidth > 0 && slotHeight > 0 && (slotWidth != encWidth || slotHeight != encHeight);
    }

    void handleH264Stream(String cmdLine, OutputStream rawOut) throws IOException {
        DaemonCommandParser.H264StreamRequest req = DaemonCommandParser.parseH264StreamRequest(cmdLine);
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(rawOut, 32 * 1024));

        VirtualDisplayPool.StageSlot initialSlot = pool.findSlotByDisplayId(req.displayId);
        if (initialSlot == null || initialSlot.frameHolder.released) {
            H264StreamCodec.writeHeader(out, 0, 0, 0, 0);
            H264StreamCodec.writePacket(out, H264StreamCodec.PACKET_CLOSED, 0, 0L, null);
            out.flush();
            return;
        }

        VirtualDisplayPool.DisplayGeometry initialGeo = pool.queryDisplayGeometry(initialSlot);
        int[] encSize = H264StreamCodec.computeAlignedVideoSize(initialSlot.width, initialSlot.height, req.maxEdge);
        int encW = encSize[0];
        int encH = encSize[1];

        MediaCodec codec = null;
        Surface inputSurface = null;
        EglSurfaceScaler scaler = null;
        VirtualDisplayPool.SurfaceLease lease = null;

        try {
            codec = configureEncoder(encW, encH, req.bitrateKbps, req.targetFps);
            inputSurface = codec.createInputSurface();
            codec.start();

            Surface vdSurface = inputSurface;
            if (needsSurfaceScaling(initialSlot.width, initialSlot.height, encW, encH)) {
                scaler = new EglSurfaceScaler(initialSlot.width, initialSlot.height, encW, encH, inputSurface);
                vdSurface = scaler.start();
            }

            lease = pool.attachPreviewSurface(req.displayId, vdSurface);
            if (lease == null) {
                H264StreamCodec.writeHeader(out, 0, 0, 0, 0);
                H264StreamCodec.writePacket(out, H264StreamCodec.PACKET_CLOSED, 0, 0L, null);
                out.flush();
                return;
            }

            try {
                Bundle sync = new Bundle();
                sync.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                codec.setParameters(sync);
            } catch (Throwable ignored) {
            }

            H264StreamCodec.writeHeader(out, initialGeo.logicalWidth, initialGeo.logicalHeight, encW, encH);
            H264StreamCodec.writePacket(
                    out,
                    H264StreamCodec.PACKET_ORIENTATION,
                    0,
                    0L,
                    H264StreamCodec.encodeOrientationPayload(initialGeo.logicalWidth, initialGeo.logicalHeight, initialGeo.rotation)
            );
            out.flush();
            Log.i(TAG, "PREVIEW_H264 started D#" + req.displayId
                    + " src=" + initialSlot.width + "x" + initialSlot.height
                    + " enc=" + encW + "x" + encH + "@" + req.targetFps + "fps"
                    + " (" + req.bitrateKbps + "kbps) rot=" + initialGeo.rotation
                    + " scaled=" + (scaler != null));

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long lastSendMs = System.currentTimeMillis();
            long lastGeoCheckMs = lastSendMs;
            int trackedW = initialGeo.logicalWidth;
            int trackedH = initialGeo.logicalHeight;
            int trackedRot = initialGeo.rotation;

            while (running.get()) {
                if (!pool.isLeaseActive(lease)) {
                    H264StreamCodec.writePacket(out, H264StreamCodec.PACKET_CLOSED, 0, 0L, null);
                    out.flush();
                    break;
                }

                long nowCheck = System.currentTimeMillis();
                if (nowCheck - lastGeoCheckMs >= 150L) {
                    lastGeoCheckMs = nowCheck;
                    VirtualDisplayPool.StageSlot curSlot = pool.findSlotByDisplayId(req.displayId);
                    VirtualDisplayPool.DisplayGeometry geo = pool.queryDisplayGeometry(curSlot);
                    if (geo.logicalWidth > 0 && geo.logicalHeight > 0 && (geo.logicalWidth != trackedW || geo.logicalHeight != trackedH || geo.rotation != trackedRot)) {
                        trackedW = geo.logicalWidth;
                        trackedH = geo.logicalHeight;
                        trackedRot = geo.rotation;
                        H264StreamCodec.writePacket(
                                out,
                                H264StreamCodec.PACKET_ORIENTATION,
                                0,
                                0L,
                                H264StreamCodec.encodeOrientationPayload(trackedW, trackedH, trackedRot)
                        );
                        out.flush();
                        lastSendMs = nowCheck;
                        try {
                            Bundle sync = new Bundle();
                            sync.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                            codec.setParameters(sync);
                        } catch (Throwable ignored) {
                        }
                        Log.i(TAG, "PREVIEW_H264 D#" + req.displayId + " orientation -> " + trackedW + "x" + trackedH + " rot=" + trackedRot);
                    }
                }

                int idx = codec.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US);
                if (idx >= 0) {
                    try {
                        if (info.size > 0) {
                            ByteBuffer buf = codec.getOutputBuffer(idx);
                            if (buf != null) {
                                ByteBuffer dup = buf.duplicate();
                                dup.position(info.offset);
                                dup.limit(info.offset + info.size);
                                byte[] bytes = new byte[info.size];
                                dup.get(bytes);
                                int pktType = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                                        ? H264StreamCodec.PACKET_CONFIG
                                        : H264StreamCodec.PACKET_FRAME;
                                H264StreamCodec.writePacket(out, pktType, info.flags, info.presentationTimeUs, bytes);
                                out.flush();
                                lastSendMs = System.currentTimeMillis();
                            }
                        }
                    } finally {
                        codec.releaseOutputBuffer(idx, false);
                    }
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break;
                    }
                } else if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    long now = System.currentTimeMillis();
                    if (now - lastSendMs >= HEARTBEAT_INTERVAL_MS) {
                        H264StreamCodec.writePacket(out, H264StreamCodec.PACKET_HEARTBEAT, 0, 0L, null);
                        out.flush();
                        lastSendMs = now;
                    }
                }
            }
        } catch (IOException e) {
            Log.d(TAG, "PREVIEW_H264 D#" + req.displayId + " client disconnected: " + e.getMessage());
        } catch (Throwable t) {
            Log.w(TAG, "PREVIEW_H264 D#" + req.displayId + " encoder failed, client may fallback to JPEG: " + t.getMessage());
            try {
                H264StreamCodec.writeHeader(out, 0, 0, 0, 0);
                H264StreamCodec.writePacket(out, H264StreamCodec.PACKET_CLOSED, 0, 0L, null);
                out.flush();
            } catch (Throwable ignored) {
            }
        } finally {
            pool.detachPreviewSurface(lease);
            if (scaler != null) {
                try {
                    scaler.release();
                } catch (Throwable ignored) {
                }
            }
            if (codec != null) {
                try {
                    codec.stop();
                } catch (Throwable ignored) {
                }
                try {
                    codec.release();
                } catch (Throwable ignored) {
                }
            }
            if (inputSurface != null) {
                try {
                    inputSurface.release();
                } catch (Throwable ignored) {
                }
            }
            Log.i(TAG, "PREVIEW_H264 stopped D#" + req.displayId);
        }
    }

    private static MediaCodec configureEncoder(int width, int height, int bitrateKbps, int targetFps) throws IOException {
        MediaFormat format = createBaseFormat(width, height, bitrateKbps, targetFps);
        if (Build.VERSION.SDK_INT >= 30) {
            format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
            format.setInteger(MediaFormat.KEY_PRIORITY, 0);
        }
        MediaCodec codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            return codec;
        } catch (Throwable firstErr) {
            try {
                codec.release();
            } catch (Throwable ignored) {
            }
            if (Build.VERSION.SDK_INT >= 30) {
                MediaFormat fallbackFormat = createBaseFormat(width, height, bitrateKbps, targetFps);
                MediaCodec retry = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
                try {
                    retry.configure(fallbackFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                    return retry;
                } catch (Throwable secondErr) {
                    try {
                        retry.release();
                    } catch (Throwable ignored) {
                    }
                    throw secondErr;
                }
            }
            throw firstErr;
        }
    }

    private static MediaFormat createBaseFormat(int width, int height, int bitrateKbps, int targetFps) {
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps * 1000);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, targetFps);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L);
        return format;
    }
}

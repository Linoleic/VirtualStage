package com.virtualstage.daemon;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;
import com.virtualstage.model.StageConstants;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Zero-copy GPU OpenGL ES downscaler bridging a full-resolution VirtualDisplay
 * SurfaceTexture (OES) to a smaller MediaCodec input Surface without resizing
 * the underlying VirtualDisplay.
 */
final class EglSurfaceScaler {

    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final int EGL_RECORDABLE_ANDROID = 0x3142;

    private static final String VERTEX_SHADER =
            "uniform mat4 uTexMatrix;\n" +
            "attribute vec4 aPosition;\n" +
            "attribute vec4 aTexCoord;\n" +
            "varying vec2 vTexCoord;\n" +
            "void main() {\n" +
            "    gl_Position = aPosition;\n" +
            "    vTexCoord = (uTexMatrix * aTexCoord).xy;\n" +
            "}\n";

    private static final String FRAGMENT_SHADER =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "varying vec2 vTexCoord;\n" +
            "uniform samplerExternalOES sTexture;\n" +
            "void main() {\n" +
            "    gl_FragColor = texture2D(sTexture, vTexCoord);\n" +
            "}\n";

    private static final String VERTEX_SHADER_BOX2X2 =
            "uniform mat4 uTexMatrix;\n" +
            "uniform vec2 uTexOffset;\n" +
            "attribute vec4 aPosition;\n" +
            "attribute vec4 aTexCoord;\n" +
            "varying vec2 vTexCoord0;\n" +
            "varying vec2 vTexCoord1;\n" +
            "varying vec2 vTexCoord2;\n" +
            "varying vec2 vTexCoord3;\n" +
            "void main() {\n" +
            "    gl_Position = aPosition;\n" +
            "    vTexCoord0 = (uTexMatrix * vec4(aTexCoord.xy + vec2(-uTexOffset.x, -uTexOffset.y), 0.0, 1.0)).xy;\n" +
            "    vTexCoord1 = (uTexMatrix * vec4(aTexCoord.xy + vec2( uTexOffset.x, -uTexOffset.y), 0.0, 1.0)).xy;\n" +
            "    vTexCoord2 = (uTexMatrix * vec4(aTexCoord.xy + vec2(-uTexOffset.x,  uTexOffset.y), 0.0, 1.0)).xy;\n" +
            "    vTexCoord3 = (uTexMatrix * vec4(aTexCoord.xy + vec2( uTexOffset.x,  uTexOffset.y), 0.0, 1.0)).xy;\n" +
            "}\n";

    private static final String FRAGMENT_SHADER_BOX2X2 =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "varying vec2 vTexCoord0;\n" +
            "varying vec2 vTexCoord1;\n" +
            "varying vec2 vTexCoord2;\n" +
            "varying vec2 vTexCoord3;\n" +
            "uniform samplerExternalOES sTexture;\n" +
            "void main() {\n" +
            "    vec4 c = texture2D(sTexture, vTexCoord0)\n" +
            "           + texture2D(sTexture, vTexCoord1)\n" +
            "           + texture2D(sTexture, vTexCoord2)\n" +
            "           + texture2D(sTexture, vTexCoord3);\n" +
            "    gl_FragColor = c * 0.25;\n" +
            "}\n";

    private static final float[] QUAD_COORDS = {
            -1.0f, -1.0f,
             1.0f, -1.0f,
            -1.0f,  1.0f,
             1.0f,  1.0f
    };

    private static final float[] TEX_COORDS = {
            0.0f, 0.0f,
            1.0f, 0.0f,
            0.0f, 1.0f,
            1.0f, 1.0f
    };

    private final int srcWidth;
    private final int srcHeight;
    private final int dstWidth;
    private final int dstHeight;
    private final Surface encoderInputSurface;

    private final FloatBuffer vertexBuffer;
    private final FloatBuffer texCoordBuffer;
    private final float[] texMatrix = new float[16];
    private final AtomicBoolean released = new AtomicBoolean(false);

    private HandlerThread glThread;
    private Handler glHandler;

    private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private int program = 0;
    private int aPositionLoc = -1;
    private int aTexCoordLoc = -1;
    private int uTexMatrixLoc = -1;
    private int uTexOffsetLoc = -1;
    private boolean useBoxFilter = false;
    private int oesTextureId = 0;
    private SurfaceTexture surfaceTexture;
    private Surface inputSurface;

    static boolean shouldUseBoxFilter(int srcWidth, int srcHeight, int dstWidth, int dstHeight) {
        return dstWidth > 0 && dstHeight > 0
                && (srcWidth * 2L > dstWidth * 3L || srcHeight * 2L > dstHeight * 3L);
    }

    EglSurfaceScaler(
            int srcWidth,
            int srcHeight,
            int dstWidth,
            int dstHeight,
            Surface encoderInputSurface
    ) {
        this.srcWidth = srcWidth;
        this.srcHeight = srcHeight;
        this.dstWidth = dstWidth;
        this.dstHeight = dstHeight;
        this.encoderInputSurface = encoderInputSurface;
        this.vertexBuffer = toFloatBuffer(QUAD_COORDS);
        this.texCoordBuffer = toFloatBuffer(TEX_COORDS);
    }

    Surface start() throws IOException {
        HandlerThread thread = new HandlerThread("VirtualStage-GLScaler");
        thread.start();
        this.glThread = thread;
        Handler handler = new Handler(thread.getLooper());
        this.glHandler = handler;

        CountDownLatch latch = new CountDownLatch(1);
        final Throwable[] initError = new Throwable[1];
        handler.post(() -> {
            try {
                initGl();
            } catch (Throwable t) {
                initError[0] = t;
                releaseGlResources();
            } finally {
                latch.countDown();
            }
        });

        try {
            if (!latch.await(5L, TimeUnit.SECONDS)) {
                release();
                throw new IOException("EglSurfaceScaler init timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            release();
            throw new IOException("EglSurfaceScaler init interrupted", e);
        }

        if (initError[0] != null) {
            release();
            if (initError[0] instanceof IOException) {
                throw (IOException) initError[0];
            }
            throw new IOException("EglSurfaceScaler init failed: " + initError[0].getMessage(), initError[0]);
        }
        if (inputSurface == null || !inputSurface.isValid()) {
            release();
            throw new IOException("EglSurfaceScaler produced invalid input Surface");
        }
        return inputSurface;
    }

    void release() {
        if (!released.compareAndSet(false, true)) {
            return;
        }
        Handler handler = glHandler;
        HandlerThread thread = glThread;
        if (handler != null && thread != null && thread.isAlive()) {
            CountDownLatch latch = new CountDownLatch(1);
            boolean posted = handler.post(() -> {
                try {
                    releaseGlResources();
                } finally {
                    latch.countDown();
                }
            });
            if (posted) {
                try {
                    latch.await(1500L, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            thread.quitSafely();
        } else {
            releaseGlResources();
        }
    }

    private void initGl() throws IOException {
        EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (display == EGL14.EGL_NO_DISPLAY) {
            throw new IOException("eglGetDisplay failed");
        }
        int[] version = new int[2];
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            throw new IOException("eglInitialize failed");
        }
        eglDisplay = display;

        EGLConfig config = chooseEglConfig(display, true);
        if (config == null) {
            config = chooseEglConfig(display, false);
        }
        if (config == null) {
            throw new IOException("eglChooseConfig failed");
        }

        int[] ctxAttribs = {
                EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
                EGL14.EGL_NONE
        };
        EGLContext context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
        if (context == null || context == EGL14.EGL_NO_CONTEXT) {
            throw new IOException("eglCreateContext failed: 0x" + Integer.toHexString(EGL14.eglGetError()));
        }
        eglContext = context;

        int[] surfaceAttribs = { EGL14.EGL_NONE };
        EGLSurface surface = EGL14.eglCreateWindowSurface(display, config, encoderInputSurface, surfaceAttribs, 0);
        if (surface == null || surface == EGL14.EGL_NO_SURFACE) {
            throw new IOException("eglCreateWindowSurface failed: 0x" + Integer.toHexString(EGL14.eglGetError()));
        }
        eglSurface = surface;

        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
            throw new IOException("eglMakeCurrent failed: 0x" + Integer.toHexString(EGL14.eglGetError()));
        }

        useBoxFilter = shouldUseBoxFilter(srcWidth, srcHeight, dstWidth, dstHeight);
        program = useBoxFilter
                ? buildProgram(VERTEX_SHADER_BOX2X2, FRAGMENT_SHADER_BOX2X2)
                : buildProgram(VERTEX_SHADER, FRAGMENT_SHADER);
        aPositionLoc = GLES20.glGetAttribLocation(program, "aPosition");
        aTexCoordLoc = GLES20.glGetAttribLocation(program, "aTexCoord");
        uTexMatrixLoc = GLES20.glGetUniformLocation(program, "uTexMatrix");
        uTexOffsetLoc = useBoxFilter ? GLES20.glGetUniformLocation(program, "uTexOffset") : -1;

        int[] textures = new int[1];
        GLES20.glGenTextures(1, textures, 0);
        oesTextureId = textures[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0);

        SurfaceTexture st = new SurfaceTexture(oesTextureId);
        st.setDefaultBufferSize(srcWidth, srcHeight);
        st.setOnFrameAvailableListener(ignored -> renderFrame(), glHandler);
        surfaceTexture = st;
        inputSurface = new Surface(st);
    }

    private void renderFrame() {
        if (released.get()) return;
        SurfaceTexture st = surfaceTexture;
        if (st == null || eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) {
            return;
        }
        try {
            st.updateTexImage();
            st.getTransformMatrix(texMatrix);

            GLES20.glViewport(0, 0, dstWidth, dstHeight);
            GLES20.glUseProgram(program);

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId);

            GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0);
            if (useBoxFilter && uTexOffsetLoc >= 0) {
                GLES20.glUniform2f(uTexOffsetLoc, 0.25f / dstWidth, 0.25f / dstHeight);
            }

            vertexBuffer.position(0);
            GLES20.glEnableVertexAttribArray(aPositionLoc);
            GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer);

            texCoordBuffer.position(0);
            GLES20.glEnableVertexAttribArray(aTexCoordLoc);
            GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer);

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

            GLES20.glDisableVertexAttribArray(aPositionLoc);
            GLES20.glDisableVertexAttribArray(aTexCoordLoc);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0);

            long ts = st.getTimestamp();
            if (ts <= 0L) {
                ts = System.nanoTime();
            }
            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ts);
            EGL14.eglSwapBuffers(eglDisplay, eglSurface);
        } catch (Throwable t) {
            if (!released.get()) {
                Log.w(TAG, "EglSurfaceScaler renderFrame failed: " + t.getMessage());
            }
        }
    }

    private void releaseGlResources() {
        SurfaceTexture st = surfaceTexture;
        surfaceTexture = null;
        if (st != null) {
            try { st.setOnFrameAvailableListener(null); } catch (Throwable ignored) {}
        }

        Surface s = inputSurface;
        inputSurface = null;
        if (s != null) {
            try { s.release(); } catch (Throwable ignored) {}
        }
        if (st != null) {
            try { st.release(); } catch (Throwable ignored) {}
        }

        if (oesTextureId != 0) {
            try {
                int[] tex = { oesTextureId };
                GLES20.glDeleteTextures(1, tex, 0);
            } catch (Throwable ignored) {
            }
            oesTextureId = 0;
        }
        if (program != 0) {
            try { GLES20.glDeleteProgram(program); } catch (Throwable ignored) {}
            program = 0;
        }

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            try {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            } catch (Throwable ignored) {
            }
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                try { EGL14.eglDestroySurface(eglDisplay, eglSurface); } catch (Throwable ignored) {}
                eglSurface = EGL14.EGL_NO_SURFACE;
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                try { EGL14.eglDestroyContext(eglDisplay, eglContext); } catch (Throwable ignored) {}
                eglContext = EGL14.EGL_NO_CONTEXT;
            }
            try { EGL14.eglTerminate(eglDisplay); } catch (Throwable ignored) {}
            eglDisplay = EGL14.EGL_NO_DISPLAY;
        }
    }

    private static EGLConfig chooseEglConfig(EGLDisplay display, boolean withRecordable) {
        int[] attribs = withRecordable
                ? new int[] {
                        EGL14.EGL_RED_SIZE, 8,
                        EGL14.EGL_GREEN_SIZE, 8,
                        EGL14.EGL_BLUE_SIZE, 8,
                        EGL14.EGL_ALPHA_SIZE, 8,
                        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                        EGL_RECORDABLE_ANDROID, 1,
                        EGL14.EGL_NONE
                }
                : new int[] {
                        EGL14.EGL_RED_SIZE, 8,
                        EGL14.EGL_GREEN_SIZE, 8,
                        EGL14.EGL_BLUE_SIZE, 8,
                        EGL14.EGL_ALPHA_SIZE, 8,
                        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                        EGL14.EGL_NONE
                };
        EGLConfig[] configs = new EGLConfig[1];
        int[] numConfigs = new int[1];
        if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, configs.length, numConfigs, 0)) {
            return null;
        }
        return numConfigs[0] > 0 ? configs[0] : null;
    }

    private static int buildProgram(String vertexSrc, String fragmentSrc) throws IOException {
        int vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc);
        int fs = 0;
        int prog = 0;
        try {
            fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc);
            prog = GLES20.glCreateProgram();
            if (prog == 0) {
                throw new IOException("glCreateProgram failed");
            }
            GLES20.glAttachShader(prog, vs);
            GLES20.glAttachShader(prog, fs);
            GLES20.glLinkProgram(prog);
            int[] linkStatus = new int[1];
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0);
            if (linkStatus[0] != GLES20.GL_TRUE) {
                String log = GLES20.glGetProgramInfoLog(prog);
                GLES20.glDeleteProgram(prog);
                prog = 0;
                throw new IOException("glLinkProgram failed: " + log);
            }
            return prog;
        } finally {
            GLES20.glDeleteShader(vs);
            if (fs != 0) {
                GLES20.glDeleteShader(fs);
            }
        }
    }

    private static int compileShader(int type, String source) throws IOException {
        int shader = GLES20.glCreateShader(type);
        if (shader == 0) {
            throw new IOException("glCreateShader(" + type + ") failed");
        }
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] compiled = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0);
        if (compiled[0] == 0) {
            String log = GLES20.glGetShaderInfoLog(shader);
            GLES20.glDeleteShader(shader);
            throw new IOException("glCompileShader(" + type + ") failed: " + log);
        }
        return shader;
    }

    private static FloatBuffer toFloatBuffer(float[] data) {
        FloatBuffer bb = ByteBuffer.allocateDirect(data.length * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        bb.put(data);
        bb.position(0);
        return bb;
    }
}

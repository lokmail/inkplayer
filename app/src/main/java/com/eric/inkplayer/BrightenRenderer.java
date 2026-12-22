package com.eric.inkplayer;

import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * 把视频解码输出画到 GLSurfaceView，并在着色器里按亮度曲线（LUT）提亮暗部。
 * 视频帧 -> SurfaceTexture(外部纹理) -> 着色器 -> 屏幕。
 */
public final class BrightenRenderer implements GLSurfaceView.Renderer, SurfaceTexture.OnFrameAvailableListener {
    private static final String TAG = "BrightenRenderer";

    public interface SurfaceListener {
        /** 在 GL 线程调用；播放器应使用此 Surface 输出视频。 */
        void onSurface(Surface surface);
    }

    private static final String VS =
            "attribute vec4 aPos;\n" +
            "attribute vec2 aTex;\n" +
            "uniform mat4 uMat;\n" +
            "varying vec2 vUv;\n" +
            "void main() {\n" +
            "  gl_Position = aPos;\n" +
            "  vUv = (uMat * vec4(aTex, 0.0, 1.0)).xy;\n" +
            "}\n";

    private static final String FS =
            "#extension GL_OES_EGL_image_external : require\n" +
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\n" +
            "precision highp float;\n" +
            "#else\n" +
            "precision mediump float;\n" +
            "#endif\n" +
            "varying vec2 vUv;\n" +
            "uniform samplerExternalOES uTex;\n" +
            "uniform sampler2D uLut;\n" +
            "uniform float uDith;\n" +
            "uniform float uGray;\n" +
            "uniform float uByp;\n" +
            "void main() {\n" +
            "  vec3 c = texture2D(uTex, vUv).rgb;\n" +
            "  if (uByp > 0.5) { gl_FragColor = vec4(c, 1.0); return; }\n" +
            "  float l = dot(c, vec3(0.2126, 0.7152, 0.0722));\n" +
            "  float y = texture2D(uLut, vec2((clamp(l, 0.0, 1.0) * 1023.0 + 0.5) / 1024.0, 0.5)).r;\n" +
            "  vec3 o;\n" +
            "  if (uGray > 0.5) {\n" +
            "    o = vec3(y);\n" +
            "  } else {\n" +
            "    o = c * (y / max(l, 0.001));\n" +
            "    o = mix(vec3(y), o, smoothstep(0.0, 0.03, l));\n" +
            "  }\n" +
            "  float n = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));\n" +
            "  o += (n - 0.5) * uDith * (1.0 / 16.0);\n" +
            "  gl_FragColor = vec4(clamp(o, 0.0, 1.0), 1.0);\n" +
            "}\n";

    private final GLSurfaceView view;
    private volatile SurfaceListener listener;

    private int program;
    private int aPos, aTex, uMat, uTex, uLut, uDith, uGray, uByp;
    private int texOes, texLut;
    private SurfaceTexture surfaceTexture;
    private final float[] texMatrix = new float[16];
    private final AtomicBoolean frameAvailable = new AtomicBoolean(false);
    private boolean hasFrame = false;

    private final FloatBuffer posBuf;
    private final FloatBuffer texBuf;

    private volatile byte[] lutBytes;
    private volatile boolean lutDirty = true;
    private volatile float dither = 0f;
    private volatile boolean gray = true;
    private volatile boolean bypass = false;
    private volatile float videoAspect = 0f;
    private volatile int insetRight = 0;
    private volatile int insetBottom = 0;

    private int surfW = 0, surfH = 0;

    public BrightenRenderer(GLSurfaceView view) {
        this.view = view;
        Matrix.setIdentityM(texMatrix, 0);
        float[] pos = {-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f};
        float[] tex = {0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f};
        posBuf = ByteBuffer.allocateDirect(pos.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        posBuf.put(pos);
        posBuf.position(0);
        texBuf = ByteBuffer.allocateDirect(tex.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        texBuf.put(tex);
        texBuf.position(0);
        // 默认恒等曲线，避免在设置曲线前出现黑屏
        byte[] id = new byte[CurveParams.N];
        for (int i = 0; i < id.length; i++) {
            id[i] = (byte) Math.round(i * 255f / (id.length - 1));
        }
        lutBytes = id;
    }

    public void setSurfaceListener(SurfaceListener l) {
        this.listener = l;
    }

    public void setCurve(byte[] lut, float dither, boolean gray, boolean bypass) {
        this.lutBytes = lut;
        this.lutDirty = true;
        this.dither = dither;
        this.gray = gray;
        this.bypass = bypass;
    }

    public void setVideoAspect(float aspect) {
        this.videoAspect = aspect;
    }

    /** 控制面板占用的区域（像素），视频画面会缩放到剩余区域内。 */
    public void setInsets(int right, int bottom) {
        this.insetRight = right;
        this.insetBottom = bottom;
    }

    @Override
    public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        program = buildProgram();
        aPos = GLES20.glGetAttribLocation(program, "aPos");
        aTex = GLES20.glGetAttribLocation(program, "aTex");
        uMat = GLES20.glGetUniformLocation(program, "uMat");
        uTex = GLES20.glGetUniformLocation(program, "uTex");
        uLut = GLES20.glGetUniformLocation(program, "uLut");
        uDith = GLES20.glGetUniformLocation(program, "uDith");
        uGray = GLES20.glGetUniformLocation(program, "uGray");
        uByp = GLES20.glGetUniformLocation(program, "uByp");

        int[] t = new int[2];
        GLES20.glGenTextures(2, t, 0);
        texOes = t[0];
        texLut = t[1];

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texOes);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texLut);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        lutDirty = true;

        // 新建 SurfaceTexture。旧的不主动释放，由播放器切换到新 Surface 后再回收，避免向已销毁的 Surface 输出。
        hasFrame = false;
        frameAvailable.set(false);
        surfaceTexture = new SurfaceTexture(texOes);
        surfaceTexture.setOnFrameAvailableListener(this);
        Surface s = new Surface(surfaceTexture);
        SurfaceListener l = listener;
        if (l != null) {
            l.onSurface(s);
        }
    }

    @Override
    public void onSurfaceChanged(GL10 unused, int width, int height) {
        surfW = width;
        surfH = height;
    }

    @Override
    public void onFrameAvailable(SurfaceTexture st) {
        frameAvailable.set(true);
        view.requestRender();
    }

    @Override
    public void onDrawFrame(GL10 unused) {
        GLES20.glViewport(0, 0, surfW, surfH);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        if (surfaceTexture == null || program == 0) {
            return;
        }
        if (frameAvailable.getAndSet(false)) {
            try {
                surfaceTexture.updateTexImage();
                surfaceTexture.getTransformMatrix(texMatrix);
                hasFrame = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "updateTexImage failed", e);
            }
        }
        if (!hasFrame) {
            return;
        }

        if (lutDirty) {
            byte[] src = lutBytes;
            if (src != null && src.length == CurveParams.N) {
                ByteBuffer bb = ByteBuffer.allocateDirect(CurveParams.N);
                bb.put(src);
                bb.position(0);
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texLut);
                GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1);
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, CurveParams.N, 1, 0,
                        GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, bb);
                lutDirty = false;
            }
        }

        // 视口：在未被控制面板占用的区域内按视频比例居中（不拉伸）
        int availW = surfW - insetRight;
        int availH = surfH - insetBottom;
        if (availW <= 0 || availH <= 0) {
            return;
        }
        int vw = availW, vh = availH, vx = 0, vy = insetBottom;
        float aspect = videoAspect;
        if (aspect > 0f) {
            float areaAspect = availW / (float) availH;
            if (aspect > areaAspect) {
                vw = availW;
                vh = Math.max(1, Math.round(availW / aspect));
            } else {
                vh = availH;
                vw = Math.max(1, Math.round(availH * aspect));
            }
            vx = (availW - vw) / 2;
            vy = insetBottom + (availH - vh) / 2;
        }
        GLES20.glViewport(vx, vy, vw, vh);

        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texOes);
        GLES20.glUniform1i(uTex, 0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texLut);
        GLES20.glUniform1i(uLut, 1);
        GLES20.glUniform1f(uDith, dither);
        GLES20.glUniform1f(uGray, gray ? 1f : 0f);
        GLES20.glUniform1f(uByp, bypass ? 1f : 0f);
        GLES20.glUniformMatrix4fv(uMat, 1, false, texMatrix, 0);

        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, posBuf);
        GLES20.glEnableVertexAttribArray(aTex);
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, texBuf);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(aPos);
        GLES20.glDisableVertexAttribArray(aTex);
    }

    private static int compile(int type, String src) {
        int sh = GLES20.glCreateShader(type);
        GLES20.glShaderSource(sh, src);
        GLES20.glCompileShader(sh);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            Log.e(TAG, "Shader compile error: " + GLES20.glGetShaderInfoLog(sh));
            GLES20.glDeleteShader(sh);
            return 0;
        }
        return sh;
    }

    private static int buildProgram() {
        int vs = compile(GLES20.GL_VERTEX_SHADER, VS);
        int fs = compile(GLES20.GL_FRAGMENT_SHADER, FS);
        if (vs == 0 || fs == 0) {
            return 0;
        }
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, vs);
        GLES20.glAttachShader(p, fs);
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) {
            Log.e(TAG, "Program link error: " + GLES20.glGetProgramInfoLog(p));
            GLES20.glDeleteProgram(p);
            return 0;
        }
        return p;
    }
}

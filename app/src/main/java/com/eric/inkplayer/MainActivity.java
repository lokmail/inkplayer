package com.eric.inkplayer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 墨水屏播放器：ExoPlayer 解码 -> OpenGL 着色器按曲线提亮暗部 -> 屏幕。
 * 界面为黑白高对比、无动画，适合墨水屏。
 */
public class MainActivity extends Activity {

    private static final int REQ_OPEN = 101;
    private static final int REQ_PERM = 102;
    private static final float[] RATES = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    private static final String[] PRESET_KEYS = {"off", "light", "medium", "strong"};
    private static final String[] PRESET_NAMES = {"关闭", "轻", "中", "强"};
    private static final String[] SL_LABELS = {"黑位抬升", "暗部提亮", "高光保护", "保护起点", "灰阶抖动"};
    private static final float[] SL_MIN = {0f, 0.10f, 0f, 0.30f, 0f};
    private static final float[] SL_MAX = {0.30f, 1f, 1f, 0.95f, 100f};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private final CurveParams params = new CurveParams();
    private boolean bypass = false;

    private ExoPlayer player;
    private Surface videoSurface;

    // views
    private FrameLayout root;
    private GLSurfaceView glView;
    private BrightenRenderer renderer;
    private LinearLayout emptyView;
    private TextView infoView;
    private TextView banner;
    private LinearLayout bar;
    private MaxHeightScrollView panel;
    private TextView tCur, tDur;
    private InkSlider seek;
    private InkButton bPlay, bRate, bAudio, bAdj;
    private final InkButton[] presetBtns = new InkButton[4];
    private InkButton bGray, bBypass;
    private final InkSlider[] sl = new InkSlider[5];
    private final TextView[] slVal = new TextView[5];
    private CurveView curveView;

    // state
    private boolean uiVisible = true;
    private boolean panelOpen = false;
    private boolean sideMode = false;
    private boolean scrubbing = false;
    private boolean hasVideo = false;
    private int rateIdx = 2;
    private Uri pendingUri;
    private String currentKey;
    private long resumeMs = 0;
    private int tickCount = 0;
    private String lastCur = "";
    private String lastDur = "";
    private final List<Tracks.Group> audioGroups = new ArrayList<>();

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("ink", MODE_PRIVATE);
        loadParams();
        buildUi();
        initPlayer();
        hideSystemUi();
        refreshAll();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        glView.onResume();
        hideSystemUi();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        glView.onPause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (player != null) {
            player.pause();
        }
        saveProgress();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (player != null) {
            saveProgress();
            player.release();
            player = null;
        }
        if (videoSurface != null) {
            videoSurface.release();
            videoSurface = null;
        }
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemUi();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (panelOpen) {
            setPanelOpen(false);
        } else {
            super.onBackPressed();
        }
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    // ------------------------------------------------------------------ player

    private void initPlayer() {
        DefaultRenderersFactory rf = new DefaultRenderersFactory(this).setEnableDecoderFallback(true);
        player = new ExoPlayer.Builder(this, rf).build();
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
        if (videoSurface != null) {
            player.setVideoSurface(videoSurface);
        }
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY) {
                    onReady();
                } else if (state == Player.STATE_ENDED) {
                    bPlay.setText("播放");
                    if (currentKey != null) {
                        prefs.edit().remove("pos_" + currentKey).apply();
                    }
                    if (!uiVisible) {
                        toggleUi();
                    }
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                bPlay.setText(isPlaying ? "暂停" : "播放");
                if (isPlaying) {
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                } else {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
            }

            @Override
            public void onVideoSizeChanged(VideoSize vs) {
                if (vs.width <= 0 || vs.height <= 0) {
                    return;
                }
                float w = vs.width * (vs.pixelWidthHeightRatio > 0f ? vs.pixelWidthHeightRatio : 1f);
                float h = vs.height;
                if (vs.unappliedRotationDegrees == 90 || vs.unappliedRotationDegrees == 270) {
                    float t = w;
                    w = h;
                    h = t;
                }
                renderer.setVideoAspect(w / h);
                glView.requestRender();
                infoView.setText(vs.width + "×" + vs.height + " · OpenGL");
            }

            @Override
            public void onTracksChanged(Tracks tracks) {
                handleTracks(tracks);
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                showMsg("无法播放：" + error.getErrorCodeName()
                        + "。常见原因：视频编码（如 HEVC/H.265）本机不支持硬解，或文件损坏。", 0);
            }
        });
    }

    private void attachSurface(Surface s) {
        Surface old = videoSurface;
        videoSurface = s;
        if (player != null) {
            player.setVideoSurface(s);
        }
        if (old != null && old != s) {
            old.release();
            // 画面表面被重建（如从后台回来）：重新请求一帧，避免暂停时黑屏
            if (player != null && player.getMediaItemCount() > 0) {
                player.seekTo(player.getCurrentPosition());
            }
        }
    }

    private void onReady() {
        if (resumeMs > 0) {
            long dur = player.getDuration();
            if (dur > 0 && resumeMs < dur - 10000) {
                player.seekTo(resumeMs);
                showMsg("已从 " + fmt(resumeMs) + " 继续播放", 3000);
            }
            resumeMs = 0;
        }
    }

    private void handleTracks(Tracks tracks) {
        audioGroups.clear();
        boolean anyVideo = false, videoOk = false, audioOk = false;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() == C.TRACK_TYPE_VIDEO) {
                anyVideo = true;
                if (g.isSupported()) {
                    videoOk = true;
                }
            } else if (g.getType() == C.TRACK_TYPE_AUDIO) {
                audioGroups.add(g);
                if (g.isSupported()) {
                    audioOk = true;
                }
            }
        }
        int n = 0;
        for (Tracks.Group g : audioGroups) {
            n += g.length;
        }
        bAudio.setVisibility(n > 1 ? View.VISIBLE : View.GONE);
        if (anyVideo && !videoOk) {
            showMsg("本机不支持该视频的编码（可能是 HEVC/H.265），无法显示画面。", 0);
        } else if (!audioGroups.isEmpty() && !audioOk) {
            showMsg("音轨编码不被支持（如 DTS），将没有声音。如有多条音轨，可点“音轨”切换。", 8000);
        }
    }

    private void showAudioDialog() {
        final List<Tracks.Group> gs = new ArrayList<>();
        final List<Integer> idx = new ArrayList<>();
        List<String> names = new ArrayList<>();
        int no = 1;
        for (Tracks.Group g : audioGroups) {
            for (int i = 0; i < g.length; i++) {
                Format f = g.getTrackFormat(i);
                StringBuilder sb = new StringBuilder();
                sb.append(g.isTrackSelected(i) ? "✓ " : "    ");
                sb.append("音轨 ").append(no).append(" · ");
                if (f.label != null) {
                    sb.append(f.label);
                } else if (f.language != null) {
                    sb.append(f.language);
                } else {
                    sb.append("未知语言");
                }
                if (f.sampleMimeType != null) {
                    String m = f.sampleMimeType;
                    int slash = m.indexOf('/');
                    sb.append(" · ").append((slash >= 0 ? m.substring(slash + 1) : m).toUpperCase(Locale.US));
                }
                if (f.channelCount > 0) {
                    sb.append(" ").append(f.channelCount).append("ch");
                }
                if (!g.isTrackSupported(i)) {
                    sb.append("（不支持）");
                }
                names.add(sb.toString());
                gs.add(g);
                idx.add(i);
                no++;
            }
        }
        if (names.isEmpty()) {
            showMsg("没有可切换的音轨。", 3000);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择音轨")
                .setItems(names.toArray(new CharSequence[0]), (dialog, which) -> {
                    TrackSelectionParameters p = player.getTrackSelectionParameters().buildUpon()
                            .setOverrideForType(new TrackSelectionOverride(gs.get(which).getMediaTrackGroup(), idx.get(which)))
                            .build();
                    player.setTrackSelectionParameters(p);
                })
                .show();
    }

    // ------------------------------------------------------------------ open file

    private void handleIntent(Intent i) {
        if (i == null) {
            return;
        }
        Uri u = i.getData();
        if (Intent.ACTION_VIEW.equals(i.getAction()) && u != null) {
            openUri(u);
        }
    }

    private void openPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "application/x-matroska"});
        try {
            startActivityForResult(i, REQ_OPEN);
        } catch (ActivityNotFoundException e) {
            Intent g = new Intent(Intent.ACTION_GET_CONTENT);
            g.addCategory(Intent.CATEGORY_OPENABLE);
            g.setType("video/*");
            try {
                startActivityForResult(g, REQ_OPEN);
            } catch (ActivityNotFoundException e2) {
                showMsg("系统里没有可用的文件选择器。", 5000);
            }
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OPEN && resultCode == RESULT_OK && data != null && data.getData() != null) {
            openUri(data.getData());
        }
    }

    private boolean hasReadPermission() {
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM) {
            boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (ok && pendingUri != null) {
                Uri u = pendingUri;
                pendingUri = null;
                openUri(u);
            } else {
                showMsg("没有读取存储的权限，无法打开该文件。可改用“打开”按钮选择文件。", 6000);
            }
        }
    }

    private void openUri(Uri uri) {
        if ("file".equals(uri.getScheme()) && !hasReadPermission()) {
            pendingUri = uri;
            String perm = Build.VERSION.SDK_INT >= 33
                    ? Manifest.permission.READ_MEDIA_VIDEO
                    : Manifest.permission.READ_EXTERNAL_STORAGE;
            requestPermissions(new String[]{perm}, REQ_PERM);
            return;
        }
        saveProgress();
        currentKey = makeKey(uri);
        resumeMs = prefs.getLong("pos_" + currentKey, 0L);
        banner.setVisibility(View.GONE);
        emptyView.setVisibility(View.GONE);
        hasVideo = true;
        infoView.setVisibility(uiVisible ? View.VISIBLE : View.GONE);
        player.setMediaItem(MediaItem.fromUri(uri));
        player.prepare();
        player.play();
    }

    private String makeKey(Uri uri) {
        String name = null;
        long size = -1;
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0) {
                    name = c.getString(ni);
                }
                if (si >= 0 && !c.isNull(si)) {
                    size = c.getLong(si);
                }
            }
        } catch (Exception ignored) {
            // 取不到名称时退回到 URI
        } finally {
            if (c != null) {
                c.close();
            }
        }
        if (name == null) {
            name = uri.getLastPathSegment() != null ? uri.getLastPathSegment() : uri.toString();
        }
        return name + "|" + size;
    }

    private void saveProgress() {
        if (player == null || currentKey == null) {
            return;
        }
        long pos = player.getCurrentPosition();
        long dur = player.getDuration();
        if (dur <= 0) {
            return;
        }
        if (pos > 5000 && pos < dur - 10000) {
            prefs.edit().putLong("pos_" + currentKey, pos).apply();
        } else {
            prefs.edit().remove("pos_" + currentKey).apply();
        }
    }

    // ------------------------------------------------------------------ periodic tick

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            tickCount++;
            if (tickCount % 10 == 0 && player != null && player.isPlaying()) {
                saveProgress();
            }
            handler.postDelayed(this, 500);
        }
    };

    private void updateProgress() {
        if (player == null || !uiVisible) {
            return;
        }
        long pos = player.getCurrentPosition();
        long dur = player.getDuration();
        if (dur < 0) {
            dur = 0;
        }
        String c = fmt(pos);
        String d = fmt(dur);
        if (!scrubbing) {
            if (!c.equals(lastCur)) {
                tCur.setText(c);
                lastCur = c;
            }
            float v = dur > 0 ? (float) pos / dur : 0f;
            if (Math.abs(seek.getValue() - v) > 0.0008f) {
                seek.setValue(v);
            }
        }
        if (!d.equals(lastDur)) {
            tDur.setText(d);
            lastDur = d;
        }
    }

    private static String fmt(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600, m = (s % 3600) / 60, ss = s % 60;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, ss);
        }
        return String.format(Locale.US, "%d:%02d", m, ss);
    }

    // ------------------------------------------------------------------ UI building

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    private TextView text(String s, float sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.BLACK);
        if (bold) {
            t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        }
        return t;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private LinearLayout.LayoutParams weighted(float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        return lp;
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        // --- GL 视频画面
        glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(2);
        glView.setEGLConfigChooser(8, 8, 8, 0, 0, 0);
        glView.setPreserveEGLContextOnPause(true);
        renderer = new BrightenRenderer(glView);
        renderer.setSurfaceListener(s -> runOnUiThread(() -> attachSurface(s)));
        glView.setRenderer(renderer);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        glView.setOnClickListener(v -> toggleUi());
        root.addView(glView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // --- 空状态
        emptyView = new LinearLayout(this);
        emptyView.setOrientation(LinearLayout.VERTICAL);
        emptyView.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyView.setPadding(dp(24), dp(24), dp(24), dp(24));
        TextView h1 = text("墨水屏播放器", 26, true);
        h1.setTextColor(Color.WHITE);
        TextView p1 = text("点击“打开”选择 MP4 / MKV 视频。\n画面暗部会按曲线提亮，在“调节”里可实时微调。", 16, false);
        p1.setTextColor(Color.WHITE);
        p1.setGravity(Gravity.CENTER);
        p1.setPadding(0, dp(12), 0, dp(18));
        InkButton openBig = new InkButton(this, "打开视频");
        openBig.setTextSize(20f);
        openBig.setPadding(dp(32), dp(10), dp(32), dp(10));
        openBig.setOnClickListener(v -> openPicker());
        emptyView.addView(h1);
        emptyView.addView(p1);
        emptyView.addView(openBig, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(emptyView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        // --- 信息标签
        infoView = text("", 14, false);
        infoView.setPadding(dp(10), dp(4), dp(10), dp(4));
        infoView.setBackground(Ui.box(Color.WHITE, Color.BLACK, dp(2), dp(4)));
        infoView.setVisibility(View.GONE);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT);
        ilp.setMargins(dp(12), dp(12), 0, 0);
        root.addView(infoView, ilp);

        // --- 提示条
        banner = text("", 16, false);
        banner.setPadding(dp(14), dp(10), dp(14), dp(10));
        banner.setBackground(Ui.box(Color.WHITE, Color.BLACK, dp(2), 0));
        banner.setVisibility(View.GONE);
        banner.setOnClickListener(v -> banner.setVisibility(View.GONE));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        blp.setMargins(dp(12), dp(12), dp(12), 0);
        root.addView(banner, blp);

        buildPanel();
        buildBar();

        // 面板位置与视频可用区域随布局变化而更新
        View.OnLayoutChangeListener l = (v, a, b, c, d, e, f, g, h) -> onLayoutChanged();
        root.addOnLayoutChangeListener(l);
        bar.addOnLayoutChangeListener(l);
        panel.addOnLayoutChangeListener(l);

        setContentView(root);
    }

    private void buildPanel() {
        panel = new MaxHeightScrollView(this);
        panel.setBackground(Ui.box(Color.WHITE, Color.BLACK, dp(2), 0));
        panel.setVisibility(View.GONE);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), dp(12), dp(14), dp(12));
        panel.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 预设
        LinearLayout r1 = row();
        TextView pl = text("预设", 16, true);
        r1.addView(pl, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < 4; i++) {
            final String key = PRESET_KEYS[i];
            InkButton b = new InkButton(this, PRESET_NAMES[i]);
            b.setOnClickListener(v -> {
                params.applyPreset(key);
                bypass = false;
                refreshAll();
            });
            presetBtns[i] = b;
            r1.addView(b, weighted(1f));
        }
        col.addView(r1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 曲线 + 滑块
        LinearLayout r2 = row();
        r2.setPadding(0, dp(10), 0, dp(6));
        curveView = new CurveView(this);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(130), dp(130));
        clp.setMargins(0, 0, dp(10), 0);
        r2.addView(curveView, clp);

        LinearLayout sliders = new LinearLayout(this);
        sliders.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            LinearLayout sr = row();
            TextView lab = text(SL_LABELS[i], 14, false);
            sr.addView(lab, new LinearLayout.LayoutParams(dp(66), ViewGroup.LayoutParams.WRAP_CONTENT));
            InkSlider s = new InkSlider(this);
            s.setRange(SL_MIN[i], SL_MAX[i]);
            s.setListener((slider, value, done) -> onParamSlider(idx, value));
            sl[i] = s;
            sr.addView(s, new LinearLayout.LayoutParams(0, dp(44), 1f));
            TextView val = text("", 14, false);
            val.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            slVal[i] = val;
            sr.addView(val, new LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));
            sliders.addView(sr, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        r2.addView(sliders, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(r2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 开关
        LinearLayout r3 = row();
        bGray = new InkButton(this, "黑白模式");
        bGray.setOnClickListener(v -> {
            params.gray = !params.gray;
            refreshAll();
        });
        bBypass = new InkButton(this, "对比原画");
        bBypass.setOnClickListener(v -> {
            bypass = !bypass;
            refreshAll();
        });
        InkButton bReset = new InkButton(this, "恢复默认");
        bReset.setOnClickListener(v -> {
            params.applyPreset("medium");
            params.gray = true;
            params.dither = 0;
            bypass = false;
            refreshAll();
        });
        r3.addView(bGray, weighted(1f));
        r3.addView(bBypass, weighted(1f));
        r3.addView(bReset, weighted(1f));
        col.addView(r3, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView hint = text("曲线横轴为原亮度、纵轴为输出亮度，虚线为不处理。“暗部提亮”数值越小，暗部越亮；"
                + "“高光保护”让亮部保持原样；灰阶抖动用于减轻暗部渐变的色带，0 为关闭。", 13, false);
        hint.setPadding(0, dp(8), 0, 0);
        col.addView(hint);

        root.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    private void buildBar() {
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackground(Ui.box(Color.WHITE, Color.BLACK, dp(2), 0));
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));

        LinearLayout seekRow = row();
        tCur = text("0:00", 15, false);
        tCur.setGravity(Gravity.CENTER);
        tDur = text("0:00", 15, false);
        tDur.setGravity(Gravity.CENTER);
        seek = new InkSlider(this);
        seek.setRange(0f, 1f);
        seek.setListener((slider, value, done) -> {
            scrubbing = !done;
            long dur = player != null ? player.getDuration() : 0;
            if (dur > 0) {
                tCur.setText(fmt((long) (value * dur)));
                if (done) {
                    player.seekTo((long) (value * dur));
                }
            }
        });
        seekRow.addView(tCur, new LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT));
        seekRow.addView(seek, new LinearLayout.LayoutParams(0, dp(44), 1f));
        seekRow.addView(tDur, new LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT));
        bar.addView(seekRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout br = row();
        InkButton bOpen = new InkButton(this, "打开");
        bOpen.setOnClickListener(v -> openPicker());
        InkButton bBack = new InkButton(this, "−10s");
        bBack.setOnClickListener(v -> {
            if (player != null) {
                player.seekTo(Math.max(0, player.getCurrentPosition() - 10000));
            }
        });
        bPlay = new InkButton(this, "播放");
        bPlay.setOnClickListener(v -> togglePlay());
        InkButton bFwd = new InkButton(this, "+10s");
        bFwd.setOnClickListener(v -> {
            if (player != null) {
                long dur = player.getDuration();
                long target = player.getCurrentPosition() + 10000;
                player.seekTo(dur > 0 ? Math.min(dur, target) : target);
            }
        });
        bRate = new InkButton(this, "1×");
        bRate.setOnClickListener(v -> {
            rateIdx = (rateIdx + 1) % RATES.length;
            player.setPlaybackSpeed(RATES[rateIdx]);
            bRate.setText(formatRate(RATES[rateIdx]));
        });
        bAudio = new InkButton(this, "音轨");
        bAudio.setOnClickListener(v -> showAudioDialog());
        bAudio.setVisibility(View.GONE);
        bAdj = new InkButton(this, "调节");
        bAdj.setOnClickListener(v -> setPanelOpen(!panelOpen));

        br.addView(bOpen, weighted(1f));
        br.addView(bBack, weighted(1f));
        br.addView(bPlay, weighted(1.3f));
        br.addView(bFwd, weighted(1f));
        br.addView(bRate, weighted(1f));
        br.addView(bAudio, weighted(1f));
        br.addView(bAdj, weighted(1f));
        bar.addView(br, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    private static String formatRate(float r) {
        return (r == (int) r ? String.valueOf((int) r) : String.valueOf(r)) + "×";
    }

    // ------------------------------------------------------------------ UI behavior

    private void togglePlay() {
        if (player == null) {
            return;
        }
        if (player.getMediaItemCount() == 0) {
            openPicker();
            return;
        }
        if (player.isPlaying()) {
            player.pause();
        } else {
            if (player.getPlaybackState() == Player.STATE_ENDED) {
                player.seekTo(0);
            }
            player.play();
        }
    }

    private void toggleUi() {
        uiVisible = !uiVisible;
        bar.setVisibility(uiVisible ? View.VISIBLE : View.GONE);
        panel.setVisibility(uiVisible && panelOpen ? View.VISIBLE : View.GONE);
        infoView.setVisibility(uiVisible && hasVideo ? View.VISIBLE : View.GONE);
        if (uiVisible) {
            lastCur = "";
            updateProgress();
        }
        updateInsets();
    }

    private void setPanelOpen(boolean open) {
        panelOpen = open;
        panel.setVisibility(uiVisible && panelOpen ? View.VISIBLE : View.GONE);
        bAdj.setOn(panelOpen);
        updateInsets();
    }

    private void onLayoutChanged() {
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0) {
            return;
        }
        boolean side = w >= dp(640) && w > h;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panel.getLayoutParams();
        if (side != sideMode || lp.bottomMargin != bar.getHeight()) {
            sideMode = side;
            root.post(this::applyPanelParams);
        }
        updateInsets();
    }

    private void applyPanelParams() {
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0) {
            return;
        }
        FrameLayout.LayoutParams lp;
        if (sideMode) {
            lp = new FrameLayout.LayoutParams(Math.min(dp(460), (int) (w * 0.42f)),
                    ViewGroup.LayoutParams.MATCH_PARENT, Gravity.RIGHT | Gravity.TOP);
            panel.maxHeight = 0;
        } else {
            lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            panel.maxHeight = (int) (h * 0.5f);
        }
        lp.bottomMargin = bar.getHeight();
        panel.setLayoutParams(lp);
    }

    /** 视频画面缩放到未被控制栏/面板遮住的区域内。 */
    private void updateInsets() {
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0) {
            return;
        }
        int bottom = 0, right = 0;
        if (uiVisible) {
            if (bar.getHeight() == 0) {
                return;
            }
            bottom = h - bar.getTop();
            if (panelOpen && panel.getHeight() > 0) {
                if (sideMode) {
                    right = w - panel.getLeft();
                } else {
                    bottom = h - panel.getTop();
                }
            }
        }
        renderer.setInsets(Math.max(0, right), Math.max(0, bottom));
        glView.requestRender();
    }

    private void showMsg(String msg, long ms) {
        banner.setText(msg);
        banner.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideBanner);
        if (ms > 0) {
            handler.postDelayed(hideBanner, ms);
        }
    }

    private final Runnable hideBanner = () -> banner.setVisibility(View.GONE);

    // ------------------------------------------------------------------ curve params

    private void onParamSlider(int i, float v) {
        switch (i) {
            case 0:
                params.lift = v;
                break;
            case 1:
                params.gamma = v;
                break;
            case 2:
                params.protect = v;
                break;
            case 3:
                params.knee = v;
                break;
            default:
                params.dither = Math.round(v / 5f) * 5;
                break;
        }
        if (i != 4) {
            params.preset = "custom";
        }
        refreshAll();
    }

    private void refreshAll() {
        for (int i = 0; i < 4; i++) {
            presetBtns[i].setOn(PRESET_KEYS[i].equals(params.preset));
        }
        float[] vals = {params.lift, params.gamma, params.protect, params.knee, params.dither};
        for (int i = 0; i < 5; i++) {
            sl[i].setValue(vals[i]);
        }
        slVal[0].setText(Math.round(params.lift * 100) + "%");
        slVal[1].setText(String.format(Locale.US, "%.2f", params.gamma));
        slVal[2].setText(Math.round(params.protect * 100) + "%");
        slVal[3].setText(Math.round(params.knee * 100) + "%");
        slVal[4].setText(params.dither == 0 ? "关" : params.dither + "%");

        bGray.setText(params.gray ? "黑白模式：开" : "黑白模式：关");
        bGray.setOn(params.gray);
        bBypass.setText(bypass ? "当前：原画" : "对比原画");
        bBypass.setOn(bypass);

        float[] lut = params.buildLut();
        curveView.setCurve(lut, bypass);
        renderer.setCurve(CurveParams.toBytes(lut), params.dither / 100f, params.gray, bypass);
        glView.requestRender();
        saveParams();
    }

    private void loadParams() {
        params.preset = prefs.getString("preset", "medium");
        params.lift = prefs.getFloat("lift", 0.06f);
        params.gamma = prefs.getFloat("gamma", 0.28f);
        params.protect = prefs.getFloat("protect", 0.7f);
        params.knee = prefs.getFloat("knee", 0.6f);
        params.dither = prefs.getInt("dither", 0);
        params.gray = prefs.getBoolean("gray", true);
    }

    private void saveParams() {
        prefs.edit()
                .putString("preset", params.preset)
                .putFloat("lift", params.lift)
                .putFloat("gamma", params.gamma)
                .putFloat("protect", params.protect)
                .putFloat("knee", params.knee)
                .putInt("dither", params.dither)
                .putBoolean("gray", params.gray)
                .apply();
    }
}

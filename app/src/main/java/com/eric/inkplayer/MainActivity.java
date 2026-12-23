package com.eric.inkplayer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 墨水屏播放器：ExoPlayer 解码 -> OpenGL 着色器按曲线提亮暗部 -> 屏幕。
 * 界面为黑白高对比、无动画，适合墨水屏。
 * 功能：位置记忆、最近播放、外挂字幕、MKV 内嵌文字字幕、手势（双击暂停、左右拖动进度、上下拖动音量）。
 */
public class MainActivity extends Activity {

    private static final int REQ_OPEN = 101;
    private static final int REQ_PERM = 102;
    private static final int REQ_SUB = 103;

    private static final float[] RATES = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    private static final String[] PRESET_KEYS = {"off", "light", "medium", "strong"};
    private static final String[] PRESET_NAMES = {"关闭", "轻", "中", "强"};
    private static final String[] SL_LABELS = {"黑位抬升", "暗部提亮", "高光保护", "保护起点", "灰阶抖动"};
    private static final float[] SL_MIN = {0f, 0.10f, 0f, 0.30f, 0f};
    private static final float[] SL_MAX = {0.30f, 1f, 1f, 0.95f, 100f};
    private static final String[] ENC_KEYS = {"auto", "UTF-8", "GB18030", "Big5", "Shift_JIS", "windows-1252"};
    private static final String[] ENC_NAMES = {"自动识别", "UTF-8", "简体中文 GBK", "繁体中文 Big5", "日文 Shift-JIS", "西欧 Windows-1252"};
    private static final String[] SIZE_NAMES = {"小", "中", "大", "特大"};

    private static final int MAX_REC = 30;
    private static final int MAX_EXT = 6;
    private static final long MAX_SUB_BYTES = 8L * 1024 * 1024;

    private static final int P_NONE = 0;
    private static final int P_ADJ = 1;
    private static final int P_SUB = 2;
    private static final int P_REC = 3;

    // ------------------------------------------------------------------ 状态

    /** 当前视频的字幕状态（只在界面线程修改；轨道里的字幕条目由 SubTrack 自己加锁）。 */
    private static final class SubState {
        final List<SubTrack> ext = new ArrayList<>();
        List<SubTrack> emb = new ArrayList<>();
        String sel = null;
        String savedSel = null;
        long offset = 0;
        boolean decided = false;
        String scanState = "idle";
        float pct = 0f;
        int count = 0;
        String err = "";
    }

    private static final class ScanJob {
        volatile boolean cancelled = false;
    }

    private static final class ExtBatch {
        final List<SubTrack> tracks = new ArrayList<>();
        final List<String> msgs = new ArrayList<>();
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private RecordStore store;
    private AudioManager audio;
    private final CurveParams params = new CurveParams();
    private boolean bypass = false;
    private int subSize = 1;
    private boolean subBox = true;

    private ExoPlayer player;
    private Surface videoSurface;

    // views
    private FrameLayout root;
    private GLSurfaceView glView;
    private BrightenRenderer renderer;
    private SubtitleView subtitleView;
    private ScrollView emptyScroll;
    private LinearLayout recentEmptyBox;
    private TextView emptyRecentTitle;
    private TextView infoView;
    private LinearLayout banner;
    private TextView bannerText;
    private InkButton bannerBtn;
    private TextView hud;
    private LinearLayout bar;
    private final MaxHeightScrollView[] panels = new MaxHeightScrollView[3];
    private TextView tCur, tDur;
    private InkSlider seek;
    private InkButton bPlay, bRate, bAudio, bAdj, bSub, bRec;
    private final InkButton[] presetBtns = new InkButton[4];
    private InkButton bGray, bBypass;
    private final InkSlider[] sl = new InkSlider[5];
    private final TextView[] slVal = new TextView[5];
    private CurveView curveView;
    // 字幕面板
    private LinearLayout subListBox;
    private TextView offVal, subStat, encInfo;
    private InkButton bEnc;
    private final InkButton[] sizeBtns = new InkButton[4];
    private final InkButton[] styleBtns = new InkButton[2];
    // 最近播放面板
    private LinearLayout recentPanelBox;
    private TextView recTitle, recNote;
    private InkButton bRecClear;

    // 状态
    private boolean uiVisible = true;
    private int openPanel = P_NONE;
    private boolean sideMode = false;
    private boolean scrubbing = false;
    private boolean hasVideo = false;
    private int rateIdx = 2;
    private Uri pendingUri;
    private int tickCount = 0;
    private String lastCur = "";
    private String lastDur = "";
    private final List<Tracks.Group> audioGroups = new ArrayList<>();

    private int loadToken = 0;
    private RecordStore.Rec curRec;
    private SubState ST = new SubState();
    private ScanJob scanJob;
    private boolean metaReady = false;
    private boolean resumed = true;
    private List<RecordStore.Rec> recList = new ArrayList<>();
    private float videoAspect = 0f;
    private int insR = 0, insB = 0;
    private int emptyPadBottom = -1;

    // 手势
    private DragTracker tracker;
    private boolean dragValid = false;
    private int dragMode = DragTracker.NONE;
    private long dragStartPos, dragDur, dragTarget;
    private int dragSpeed = GestureMath.SPEED_DEFAULT;
    private final InkButton[] speedBtns = new InkButton[3];
    private float dragStartVol;
    private int dragLastSteps = -1;
    private String hudText = "";

    // ------------------------------------------------------------------ 生命周期

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("ink", MODE_PRIVATE);
        store = new RecordStore(new File(getFilesDir(), "ink"));
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        loadParams();
        buildUi();
        initPlayer();
        hideSystemUi();
        refreshAll();
        refreshRecent();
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
        if (scanJob != null) {
            scanJob.cancelled = true;
        }
        if (player != null) {
            saveProgress();
            player.release();
            player = null;
        }
        if (videoSurface != null) {
            videoSurface.release();
            videoSurface = null;
        }
        io.shutdown();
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
        if (openPanel != P_NONE) {
            setPanel(openPanel);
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


    /** 提交后台任务；界面已销毁、线程池已关闭时直接忽略，避免退出后崩溃。 */
    private void runIo(Runnable r) {
        try {
            io.execute(r);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // 已退出
        }
    }

    // ------------------------------------------------------------------ 播放器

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
                    metaReady = true;
                    tryResume();
                } else if (state == Player.STATE_ENDED) {
                    bPlay.setText("播放");
                    saveProgress();
                    refreshRecent();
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
                    saveProgress();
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
                videoAspect = w / h;
                renderer.setVideoAspect(videoAspect);
                glView.requestRender();
                updateSubtitleArea();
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

    private void tryResume() {
        if (curRec == null || !metaReady || resumed || player == null) {
            return;
        }
        resumed = true;
        long p = curRec.pos;
        long dur = player.getDuration();
        if (p > 5000 && dur > 0 && p < dur - 10000) {
            player.seekTo(p);
            showMsg("已从 " + Fmt.time(p) + " 继续播放", 8000, "从头播放", new Runnable() {
                @Override
                public void run() {
                    if (player != null) {
                        player.seekTo(0);
                    }
                }
            });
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

    // ------------------------------------------------------------------ 打开文件

    private void handleIntent(Intent i) {
        if (i == null) {
            return;
        }
        Uri u = i.getData();
        if (Intent.ACTION_VIEW.equals(i.getAction()) && u != null) {
            takePersist(u);
            loadVideo(u, null);
        }
    }

    private void takePersist(Uri u) {
        try {
            getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // 来源不支持长期授权（如部分文件管理器）：本次可播放，下次从“最近”重开时会提示重新选择
        }
    }

    private void releaseUri(String uri) {
        if (uri == null || uri.isEmpty()) {
            return;
        }
        try {
            getContentResolver().releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // 忽略
        }
    }

    private void pick(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, req);
        } catch (ActivityNotFoundException e) {
            Intent g = new Intent(Intent.ACTION_GET_CONTENT);
            g.addCategory(Intent.CATEGORY_OPENABLE);
            g.setType("*/*");
            g.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            try {
                startActivityForResult(g, req);
            } catch (ActivityNotFoundException e2) {
                showMsg("系统里没有可用的文件选择器。", 5000);
            }
        }
    }

    private void openPicker() {
        pick(REQ_OPEN);
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) {
            return;
        }
        List<Uri> uris = new ArrayList<>();
        if (data.getData() != null) {
            uris.add(data.getData());
        }
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null && !uris.contains(u)) {
                    uris.add(u);
                }
            }
        }
        if (uris.isEmpty()) {
            return;
        }
        if (requestCode == REQ_OPEN) {
            openItems(uris);
        } else if (requestCode == REQ_SUB) {
            addExtUris(uris);
        }
    }

    private static boolean hasExt(String name, String... exts) {
        String n = name.toLowerCase(Locale.US);
        for (String e : exts) {
            if (n.endsWith(e)) {
                return true;
            }
        }
        return false;
    }

    /** 把选中的文件分成视频和字幕；在后台线程里查询文件名。 */
    private void openItems(final List<Uri> uris) {
        runIo(new Runnable() {
            @Override
            public void run() {
                final List<Uri> vids = new ArrayList<>();
                final List<Uri> subs = new ArrayList<>();
                final List<Uri> others = new ArrayList<>();
                boolean imgSub = false;
                for (Uri u : uris) {
                    String name = queryName(u);
                    String type = getContentResolver().getType(u);
                    if (hasExt(name, ".srt", ".ass", ".ssa", ".vtt")) {
                        subs.add(u);
                    } else if (hasExt(name, ".sub", ".idx", ".sup")) {
                        imgSub = true;
                    } else if (hasExt(name, ".mp4", ".mkv", ".m4v", ".mov", ".webm", ".avi", ".ts", ".mpg", ".mpeg",
                            ".wmv", ".flv", ".3gp", ".ogv", ".m2ts") || (type != null && type.startsWith("video/"))) {
                        vids.add(u);
                    } else {
                        others.add(u);
                    }
                }
                final boolean fImg = imgSub;
                for (Uri u : vids) {
                    takePersist(u);
                }
                if (vids.isEmpty() && subs.isEmpty() && !others.isEmpty()) {
                    vids.add(others.get(0));
                    takePersist(others.get(0));
                }
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (fImg) {
                            showMsg("图片字幕（VobSub / PGS）不支持。", 5000);
                        }
                        if (!vids.isEmpty()) {
                            if (vids.size() > 1) {
                                showMsg("一次只播放一个视频，已打开第一个。", 4000);
                            }
                            loadVideo(vids.get(0), subs);
                        } else if (!subs.isEmpty()) {
                            if (curRec != null) {
                                addExtUris(subs);
                            } else {
                                showMsg("请先打开视频，再加载字幕。", 5000);
                            }
                        }
                    }
                });
            }
        });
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
                loadVideo(u, null);
            } else {
                showMsg("没有读取存储的权限，无法打开该文件。可改用“打开”按钮选择文件。", 6000);
            }
        }
    }

    /** 文件名与大小；取不到时退回到 URI 的最后一段。 */
    private String queryName(Uri uri) {
        String name = null;
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (ni >= 0) {
                    name = c.getString(ni);
                }
            }
        } catch (Exception ignored) {
            // 取不到名称时退回到 URI
        } finally {
            if (c != null) {
                c.close();
            }
        }
        if (name == null || name.isEmpty()) {
            String seg = uri.getLastPathSegment();
            name = seg != null ? seg : uri.toString();
            int slash = name.lastIndexOf('/');
            if (slash >= 0 && slash < name.length() - 1) {
                name = name.substring(slash + 1);
            }
        }
        return name;
    }

    private long querySize(Uri uri) {
        long size = -1;
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (si >= 0 && !c.isNull(si)) {
                    size = c.getLong(si);
                }
            }
        } catch (Exception ignored) {
            // 忽略
        } finally {
            if (c != null) {
                c.close();
            }
        }
        if (size < 0) {
            try (AssetFileDescriptor fd = getContentResolver().openAssetFileDescriptor(uri, "r")) {
                if (fd != null) {
                    size = fd.getLength();
                }
            } catch (Exception ignored) {
                // 忽略
            }
        }
        return size;
    }

    private byte[] readAll(Uri uri, long max) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                return null;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > max) {
                    return null;
                }
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 加载视频与记录

    private void loadVideo(final Uri uri, final List<Uri> subUris) {
        if ("file".equals(uri.getScheme()) && !hasReadPermission()) {
            pendingUri = uri;
            String perm = Build.VERSION.SDK_INT >= 33
                    ? Manifest.permission.READ_MEDIA_VIDEO
                    : Manifest.permission.READ_EXTERNAL_STORAGE;
            requestPermissions(new String[]{perm}, REQ_PERM);
            return;
        }
        final int token = ++loadToken;
        saveProgress();                       // 先保存上一个视频的位置
        if (scanJob != null) {
            scanJob.cancelled = true;
        }
        curRec = null;
        ST = new SubState();
        subtitleView.setText("");
        metaReady = false;
        resumed = false;
        videoAspect = 0f;
        banner.setVisibility(View.GONE);
        emptyScroll.setVisibility(View.GONE);
        hasVideo = true;
        infoView.setVisibility(uiVisible ? View.VISIBLE : View.GONE);
        player.setMediaItem(MediaItem.fromUri(uri));
        player.prepare();
        player.play();
        refreshSubUI(true);
        runIo(new Runnable() {
            @Override
            public void run() {
                loadMeta(uri, subUris, token);
            }
        });
    }

    /** 后台线程：读取/创建播放记录、字幕设置、外挂字幕、内嵌字幕缓存。 */
    private void loadMeta(final Uri uri, final List<Uri> subUris, final int token) {
        final String name = queryName(uri);
        final long size = querySize(uri);
        final String id = name + "|" + size;
        RecordStore.Rec found = store.get(id);
        final RecordStore.Rec rec = found != null ? found : new RecordStore.Rec();
        rec.id = id;
        rec.name = name;
        rec.size = size;
        rec.uri = uri.toString();
        rec.ts = System.currentTimeMillis();
        store.put(rec);
        for (RecordStore.Rec r : store.trim(MAX_REC)) {
            if (!r.uri.equals(rec.uri)) {
                releaseUri(r.uri);
            }
        }
        final RecordStore.SubSet ss = store.getSubs(id);
        final List<SubTrack> ext = new ArrayList<>();
        final Set<String> keys = new HashSet<>();
        if (ss != null) {
            for (RecordStore.ExtMeta m : ss.ext) {
                byte[] raw = store.readRaw(id, m.rawFile);
                if (raw == null) {
                    continue;
                }
                SubTrack t = new SubTrack(SubTrack.EXT);
                t.name = m.name;
                t.raw = raw;
                t.rawFile = m.rawFile;
                t.enc = m.enc;
                SubInfo.parseExt(t);
                ext.add(t);
                keys.add(t.name + "|" + raw.length);
            }
        }
        final ExtBatch batch = (subUris == null || subUris.isEmpty()) ? null : readExt(id, subUris, keys, ext.size());
        final List<SubTrack> cached = size > 0 ? store.readCache(id, size) : null;
        handler.post(new Runnable() {
            @Override
            public void run() {
                applyLoaded(token, uri, rec, ss, ext, batch, cached);
            }
        });
    }

    private void applyLoaded(int token, Uri uri, RecordStore.Rec rec, RecordStore.SubSet ss, List<SubTrack> ext,
                             ExtBatch batch, List<SubTrack> cached) {
        if (token != loadToken) {
            return;
        }
        curRec = rec;
        ST.offset = ss != null ? ss.offset : 0;
        ST.savedSel = ss != null ? ss.sel : null;
        ST.ext.addAll(ext);
        boolean changed = false;
        if (batch != null) {
            showBatchMessages(batch);
            if (!batch.tracks.isEmpty()) {
                ST.ext.addAll(batch.tracks);
                SubTrack best = SubSelect.pickBest(batch.tracks, rec.name);
                if (best != null) {
                    ST.sel = "e" + ST.ext.indexOf(best);
                    ST.decided = true;
                }
                changed = true;
            }
        }
        if (changed) {
            saveSubs();
        }
        tryResume();
        refreshRecent();
        if (cached != null) {
            ST.emb = cached;
            ST.scanState = "done";
        } else if (rec.size > 0) {
            startScan(uri, rec.id, rec.size, token);
        } else {
            ST.scanState = "none";
        }
        decideSelection();
        refreshSubUI(true);
    }

    private void saveProgress() {
        if (player == null || curRec == null || !resumed) {
            return;
        }
        long dur = player.getDuration();
        long pos = player.getCurrentPosition();
        if (dur <= 0 || dur == C.TIME_UNSET) {
            return;
        }
        RecordStore.Rec r = curRec;
        r.dur = dur;
        if (pos >= dur - 10000) {
            r.pos = 0;
            r.finished = true;
        } else if (pos < 5000) {
            r.pos = 0;
        } else {
            r.pos = pos;
            r.finished = false;
        }
        final RecordStore.Rec copy = r.copy();
        runIo(new Runnable() {
            @Override
            public void run() {
                store.put(copy);
            }
        });
    }

    private void refreshRecent() {
        runIo(new Runnable() {
            @Override
            public void run() {
                final List<RecordStore.Rec> l = store.list();
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        recList = l;
                        renderRecent();
                    }
                });
            }
        });
    }

    private void openRecent(final RecordStore.Rec r) {
        if (r.uri == null || r.uri.isEmpty()) {
            showMsg("需要重新选择视频：" + r.name, 8000, "选择文件", new Runnable() {
                @Override
                public void run() {
                    openPicker();
                }
            });
            return;
        }
        final Uri u = Uri.parse(r.uri);
        runIo(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try (AssetFileDescriptor fd = getContentResolver().openAssetFileDescriptor(u, "r")) {
                    ok = fd != null;
                } catch (Exception e) {
                    ok = false;
                }
                final boolean fok = ok;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (fok) {
                            loadVideo(u, null);
                        } else {
                            showMsg("找不到该文件，或已失去访问权限：" + r.name, 8000, "重新选择", new Runnable() {
                                @Override
                                public void run() {
                                    openPicker();
                                }
                            });
                        }
                    }
                });
            }
        });
    }

    private void deleteRecord(final RecordStore.Rec r) {
        runIo(new Runnable() {
            @Override
            public void run() {
                store.delete(r.id);
                releaseUri(r.uri);
                refreshRecent();
            }
        });
    }

    private void confirmClear() {
        if (recList.isEmpty()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage("清空全部 " + recList.size() + " 条播放记录（含播放位置和字幕设置）？")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (dialog, which) -> runIo(new Runnable() {
                    @Override
                    public void run() {
                        for (RecordStore.Rec r : store.clear()) {
                            releaseUri(r.uri);
                        }
                        refreshRecent();
                    }
                }))
                .show();
    }

    // ------------------------------------------------------------------ 字幕：选择、外挂、扫描

    private SubTrack selTrack() {
        String sel = ST.sel;
        if (sel == null || sel.equals("off") || sel.length() < 2) {
            return null;
        }
        try {
            if (sel.charAt(0) == 'e') {
                int i = Integer.parseInt(sel.substring(1));
                return i >= 0 && i < ST.ext.size() ? ST.ext.get(i) : null;
            }
            if (sel.charAt(0) == 'm') {
                int num = Integer.parseInt(sel.substring(1));
                for (SubTrack t : ST.emb) {
                    if (t.num == num && t.supported) {
                        return t;
                    }
                }
            }
        } catch (NumberFormatException ignored) {
            // 忽略
        }
        return null;
    }

    private void decideSelection() {
        if (ST.decided) {
            return;
        }
        ST.decided = true;
        if (ST.savedSel != null) {
            ST.sel = ST.savedSel;
            return;
        }
        ST.sel = SubSelect.decide(ST.ext, ST.emb);
        saveSubs();
    }

    private void saveSubs() {
        if (curRec == null) {
            return;
        }
        final String id = curRec.id;
        final RecordStore.SubSet set = new RecordStore.SubSet();
        set.sel = ST.sel;
        set.offset = ST.offset;
        for (SubTrack t : ST.ext) {
            RecordStore.ExtMeta m = new RecordStore.ExtMeta();
            m.name = t.name;
            m.enc = t.enc;
            m.rawFile = t.rawFile;
            set.ext.add(m);
        }
        runIo(new Runnable() {
            @Override
            public void run() {
                store.putSubs(id, set);
            }
        });
    }

    /** 后台线程：读入外挂字幕文件、去重、限制数量与大小、保存原文件。 */
    private ExtBatch readExt(String id, List<Uri> uris, Set<String> keys, int existingCount) {
        ExtBatch batch = new ExtBatch();
        int n = 0;
        for (Uri u : uris) {
            String name = queryName(u);
            byte[] bytes = readAll(u, MAX_SUB_BYTES);
            if (bytes == null) {
                batch.msgs.add("字幕文件过大或无法读取：" + name);
                continue;
            }
            String key = name + "|" + bytes.length;
            if (keys.contains(key)) {
                continue;
            }
            if (existingCount + batch.tracks.size() >= MAX_EXT) {
                batch.msgs.add("最多保存 " + MAX_EXT + " 个外挂字幕，请先删除不用的。");
                break;
            }
            SubTrack t = new SubTrack(SubTrack.EXT);
            t.name = name;
            t.raw = bytes;
            t.rawFile = "x" + System.currentTimeMillis() + "_" + (n++);
            t.enc = "auto";
            SubInfo.parseExt(t);
            if (t.size() == 0) {
                batch.msgs.add("没有解析出字幕内容：" + name + "。可在“字幕”面板里换一种编码试试。");
            }
            store.writeRaw(id, t.rawFile, bytes);
            keys.add(key);
            batch.tracks.add(t);
        }
        return batch;
    }

    private void showBatchMessages(ExtBatch batch) {
        if (!batch.msgs.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String m : batch.msgs) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(m);
            }
            showMsg(sb.toString(), 8000);
        }
    }

    /** 视频已打开时加载字幕文件（“加载字幕文件”按钮，或同时选中视频以外的字幕）。 */
    private void addExtUris(final List<Uri> uris) {
        if (curRec == null) {
            showMsg("请先打开视频，再加载字幕。", 5000);
            return;
        }
        final String id = curRec.id;
        final String vname = curRec.name;
        final int token = loadToken;
        final Set<String> keys = new HashSet<>();
        for (SubTrack t : ST.ext) {
            keys.add(t.name + "|" + (t.raw == null ? 0 : t.raw.length));
        }
        final int existing = ST.ext.size();
        runIo(new Runnable() {
            @Override
            public void run() {
                final ExtBatch batch = readExt(id, uris, keys, existing);
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (token != loadToken) {
                            return;
                        }
                        showBatchMessages(batch);
                        if (batch.tracks.isEmpty()) {
                            return;
                        }
                        ST.ext.addAll(batch.tracks);
                        SubTrack best = SubSelect.pickBest(batch.tracks, vname);
                        if (best != null) {
                            ST.sel = "e" + ST.ext.indexOf(best);
                            ST.decided = true;
                            showMsg("已加载字幕：" + best.name, 3000);
                        }
                        saveSubs();
                        refreshSubUI(true);
                    }
                });
            }
        });
    }

    private void deleteExt(int i) {
        if (i < 0 || i >= ST.ext.size()) {
            return;
        }
        SubTrack selTr = selTrack();
        String wasKey = "e" + i;
        SubTrack gone = ST.ext.remove(i);
        if (curRec != null) {
            final String id = curRec.id;
            final String rf = gone.rawFile;
            runIo(new Runnable() {
                @Override
                public void run() {
                    store.deleteRaw(id, rf);
                }
            });
        }
        if (wasKey.equals(ST.sel)) {
            ST.sel = "off";
        } else if (selTr != null && selTr.source == SubTrack.EXT) {
            ST.sel = "e" + ST.ext.indexOf(selTr);
        }
        saveSubs();
        refreshSubUI(true);
    }

    private void selectSub(String key) {
        ST.sel = key;
        ST.decided = true;
        saveSubs();
        refreshSubUI(true);
    }

    private void nudgeOffset(long ms) {
        ST.offset = Math.round((ST.offset + ms) / 100.0) * 100;
        saveSubs();
        refreshSubUI(true);
    }

    private void showEncDialog() {
        final SubTrack t = selTrack();
        if (t == null || t.source != SubTrack.EXT) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("外挂字幕编码")
                .setItems(ENC_NAMES, (dialog, which) -> {
                    t.enc = ENC_KEYS[which];
                    SubInfo.parseExt(t);
                    saveSubs();
                    refreshSubUI(true);
                })
                .show();
    }

    /** 后台扫描 MKV 内嵌字幕：不影响播放，结果缓存起来，下次打开直接使用。 */
    private void startScan(final Uri uri, final String id, final long size, final int token) {
        final ScanJob job = new ScanJob();
        scanJob = job;
        ST.scanState = "scan";
        Thread th = new Thread(new Runnable() {
            @Override
            public void run() {
                runScan(uri, id, size, token, job);
            }
        }, "mkv-scan");
        th.setPriority(Thread.MIN_PRIORITY);
        th.start();
    }

    private void runScan(final Uri uri, final String id, final long size, final int token, final ScanJob job) {
        ChannelSource src = null;
        final List<SubTrack> last = new ArrayList<>();
        try {
            src = new ChannelSource(getContentResolver(), uri);
            byte[] head = new byte[4];
            int n = src.read(0, head, 0, 4);
            boolean mkv = n == 4 && head[0] == 0x1A && (head[1] & 0xFF) == 0x45
                    && (head[2] & 0xFF) == 0xDF && (head[3] & 0xFF) == 0xA3;
            if (!mkv) {
                postScanState(job, token, "none", "");
                return;
            }
            MkvScanner.Result res = MkvScanner.scan(src, 4096, new MkvScanner.Callback() {
                @Override
                public void onTracks(final List<SubTrack> tracks) {
                    last.clear();
                    last.addAll(tracks);
                    final List<SubTrack> copy = new ArrayList<>(tracks);
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (job.cancelled || token != loadToken) {
                                return;
                            }
                            ST.emb = copy;
                            decideSelection();
                            refreshSubUI(true);
                        }
                    });
                }

                @Override
                public void onProgress(final float pct, final int count) {
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (job.cancelled || token != loadToken) {
                                return;
                            }
                            ST.pct = pct;
                            ST.count = count;
                            refreshSubUI(false);
                        }
                    });
                }

                @Override
                public boolean cancelled() {
                    return job.cancelled;
                }
            });
            if (res.cancelled) {
                return;
            }
            if (res.ok) {
                store.writeCache(id, size, last);
                postScanState(job, token, "done", "");
            } else {
                postScanState(job, token, "fail", res.err);
            }
        } catch (Exception e) {
            postScanState(job, token, "fail", e.getMessage() != null ? e.getMessage() : "读取失败");
        } finally {
            if (src != null) {
                src.close();
            }
        }
    }

    private void postScanState(final ScanJob job, final int token, final String state, final String err) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (job.cancelled || token != loadToken) {
                    return;
                }
                ST.scanState = state;
                ST.err = err;
                decideSelection();
                refreshSubUI(true);
            }
        });
    }

    // ------------------------------------------------------------------ 字幕与进度刷新

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            tickCount++;
            if (tickCount % 2 == 0) {
                updateProgress();
            }
            updateSubtitle();
            if (tickCount % 20 == 0 && player != null && player.isPlaying()) {
                saveProgress();
            }
            handler.postDelayed(this, 250);
        }
    };

    private void updateSubtitle() {
        if (player == null || subtitleView == null) {
            return;
        }
        SubTrack tr = hasVideo ? selTrack() : null;
        String txt = tr == null ? "" : tr.activeText(player.getCurrentPosition() - ST.offset);
        subtitleView.setText(txt);
    }

    private void updateProgress() {
        if (player == null || !uiVisible) {
            return;
        }
        long pos = player.getCurrentPosition();
        long dur = player.getDuration();
        if (dur < 0) {
            dur = 0;
        }
        String c = Fmt.time(pos);
        String d = Fmt.time(dur);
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

    // ------------------------------------------------------------------ 界面构建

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

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private InkButton btn(String label, View.OnClickListener l) {
        InkButton b = new InkButton(this, label);
        b.setOnClickListener(l);
        return b;
    }

    private MaxHeightScrollView newPanel(LinearLayout[] colOut) {
        MaxHeightScrollView p = new MaxHeightScrollView(this);
        p.setBackground(Ui.box(Color.WHITE, Color.BLACK, dp(2), 0));
        p.setVisibility(View.GONE);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), dp(12), dp(14), dp(12));
        p.addView(col, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        colOut[0] = col;
        root.addView(p, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        return p;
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
        root.addView(glView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // --- 字幕层
        subtitleView = new SubtitleView(this);
        subtitleView.setSizeIdx(subSize);
        subtitleView.setBox(subBox);
        root.addView(subtitleView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // --- 空状态（含最近播放）
        emptyScroll = new ScrollView(this);
        emptyScroll.setFillViewport(true);
        emptyScroll.setBackgroundColor(Color.BLACK);
        LinearLayout emptyIn = new LinearLayout(this);
        emptyIn.setOrientation(LinearLayout.VERTICAL);
        emptyIn.setGravity(Gravity.CENTER_HORIZONTAL);
        emptyIn.setPadding(dp(8), dp(8), dp(8), dp(8));
        TextView h1 = text("墨水屏播放器", 26, true);
        h1.setTextColor(Color.WHITE);
        TextView p1 = text("点击“打开视频”选择 MP4 / MKV 文件（可同时选中字幕文件）。\n"
                + "双击画面暂停 / 继续；左右拖动调进度；上下拖动调音量。", 16, false);
        p1.setTextColor(Color.WHITE);
        p1.setGravity(Gravity.CENTER);
        p1.setPadding(0, dp(12), 0, dp(18));
        InkButton openBig = btn("打开视频", v -> openPicker());
        openBig.setTextSize(20f);
        openBig.setPadding(dp(32), dp(10), dp(32), dp(10));
        emptyRecentTitle = text("最近播放", 18, true);
        emptyRecentTitle.setTextColor(Color.WHITE);
        emptyRecentTitle.setPadding(0, dp(24), 0, dp(8));
        recentEmptyBox = new LinearLayout(this);
        recentEmptyBox.setOrientation(LinearLayout.VERTICAL);
        emptyIn.addView(h1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        emptyIn.addView(p1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        emptyIn.addView(openBig, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams rt = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        emptyIn.addView(emptyRecentTitle, rt);
        LinearLayout.LayoutParams rb = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        emptyIn.addView(recentEmptyBox, rb);
        emptyScroll.addView(emptyIn, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(emptyScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // --- 信息标签
        infoView = text("", 14, false);
        infoView.setPadding(dp(10), dp(4), dp(10), dp(4));
        infoView.setBackground(Ui.box(Color.WHITE, Color.BLACK, dp(2), dp(4)));
        infoView.setVisibility(View.GONE);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT);
        ilp.setMargins(dp(12), dp(12), 0, 0);
        root.addView(infoView, ilp);

        // --- 提示条（可带一个操作按钮）
        banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(dp(14), dp(8), dp(10), dp(8));
        banner.setBackground(Ui.box(Color.WHITE, Color.BLACK, dp(2), 0));
        banner.setVisibility(View.GONE);
        bannerText = text("", 16, false);
        bannerText.setOnClickListener(v -> banner.setVisibility(View.GONE));
        bannerBtn = new InkButton(this, "");
        bannerBtn.setVisibility(View.GONE);
        banner.addView(bannerText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams bb = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bb.leftMargin = dp(10);
        banner.addView(bannerBtn, bb);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        blp.setMargins(dp(12), dp(12), dp(12), 0);
        root.addView(banner, blp);

        // --- 手势提示框
        hud = text("", 22, true);
        hud.setGravity(Gravity.CENTER);
        hud.setPadding(dp(24), dp(14), dp(24), dp(14));
        hud.setBackground(Ui.box(Color.WHITE, Color.BLACK, dp(3), dp(8)));
        hud.setVisibility(View.GONE);
        root.addView(hud, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        buildAdjPanel();
        buildSubPanel();
        buildRecPanel();
        buildBar();

        View.OnLayoutChangeListener l = (vv, l1, t1, r1, b1, l2, t2, r2, b2) -> onLayoutChanged();
        root.addOnLayoutChangeListener(l);
        bar.addOnLayoutChangeListener(l);
        for (MaxHeightScrollView p : panels) {
            p.addOnLayoutChangeListener(l);
        }

        setContentView(root);
        setupGestures();
    }

    private void buildAdjPanel() {
        LinearLayout[] holder = new LinearLayout[1];
        MaxHeightScrollView p = newPanel(holder);
        panels[0] = p;
        LinearLayout col = holder[0];

        LinearLayout r1 = row();
        TextView pl = text("预设", 16, true);
        r1.addView(pl, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < 4; i++) {
            final String key = PRESET_KEYS[i];
            InkButton b = btn(PRESET_NAMES[i], v -> {
                params.applyPreset(key);
                bypass = false;
                refreshAll();
            });
            presetBtns[i] = b;
            r1.addView(b, weighted(1f));
        }
        col.addView(r1, matchWrap());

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
            sliders.addView(sr, matchWrap());
        }
        r2.addView(sliders, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(r2, matchWrap());

        LinearLayout r3 = row();
        bGray = btn("黑白模式", v -> {
            params.gray = !params.gray;
            refreshAll();
        });
        bBypass = btn("对比原画", v -> {
            bypass = !bypass;
            refreshAll();
        });
        InkButton bReset = btn("恢复默认", v -> {
            params.applyPreset("medium");
            params.gray = true;
            params.dither = 0;
            bypass = false;
            refreshAll();
        });
        r3.addView(bGray, weighted(1f));
        r3.addView(bBypass, weighted(1f));
        r3.addView(bReset, weighted(1f));
        col.addView(r3, matchWrap());

        LinearLayout r4 = row();
        r4.addView(text("拖动速度", 16, true), new LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            InkButton b = btn(GestureMath.SPEED_NAMES[i], v -> {
                dragSpeed = idx;
                saveDragSpeed();
                updateSpeedButtons();
            });
            speedBtns[i] = b;
            r4.addView(b, weighted(1f));
        }
        col.addView(r4, matchWrap());
        TextView speedHint = text("左右拖动画面调进度时，整屏宽度约等于视频时长的 15%（2~15 分钟），再乘以速度档：慢 ×0.5、标准 ×1、快 ×2。"
                + "想精确定位可用 ±10s 按钮或进度条。", 13, false);
        speedHint.setPadding(0, dp(4), 0, 0);
        col.addView(speedHint);

        TextView hint = text("曲线横轴为原亮度、纵轴为输出亮度，虚线为不处理。“暗部提亮”数值越小，暗部越亮；"
                + "“高光保护”让亮部保持原样；灰阶抖动用于减轻暗部渐变的色带，0 为关闭。", 13, false);
        hint.setPadding(0, dp(8), 0, 0);
        col.addView(hint);
    }

    private void buildSubPanel() {
        LinearLayout[] holder = new LinearLayout[1];
        MaxHeightScrollView p = newPanel(holder);
        panels[1] = p;
        LinearLayout col = holder[0];

        LinearLayout title = row();
        TextView tt = text("字幕", 19, true);
        title.addView(tt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        title.addView(btn("加载字幕文件", v -> pick(REQ_SUB)), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(title, matchWrap());

        subListBox = new LinearLayout(this);
        subListBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams slp = matchWrap();
        slp.topMargin = dp(8);
        col.addView(subListBox, slp);

        LinearLayout ro = row();
        ro.addView(text("偏移", 16, true), new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        ro.addView(btn("−0.5s", v -> nudgeOffset(-500)), weighted(1f));
        offVal = text("0.0s", 16, false);
        offVal.setGravity(Gravity.CENTER);
        ro.addView(offVal, weighted(1f));
        ro.addView(btn("+0.5s", v -> nudgeOffset(500)), weighted(1f));
        ro.addView(btn("归零", v -> {
            ST.offset = 0;
            saveSubs();
            refreshSubUI(true);
        }), weighted(1f));
        col.addView(ro, matchWrap());

        LinearLayout rs = row();
        rs.addView(text("字号", 16, true), new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            InkButton b = btn(SIZE_NAMES[i], v -> {
                subSize = idx;
                subtitleView.setSizeIdx(idx);
                saveSubCfg();
                renderSubPanel();
            });
            sizeBtns[i] = b;
            rs.addView(b, weighted(1f));
        }
        col.addView(rs, matchWrap());

        LinearLayout rt = row();
        rt.addView(text("样式", 16, true), new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        styleBtns[0] = btn("黑底白字", v -> setSubBox(true));
        styleBtns[1] = btn("白字黑边", v -> setSubBox(false));
        rt.addView(styleBtns[0], weighted(1f));
        rt.addView(styleBtns[1], weighted(1f));
        col.addView(rt, matchWrap());

        LinearLayout re = row();
        re.addView(text("编码", 16, true), new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        bEnc = btn("自动识别", v -> showEncDialog());
        re.addView(bEnc, weighted(1f));
        encInfo = text("", 13, false);
        re.addView(encInfo, weighted(1f));
        col.addView(re, matchWrap());

        subStat = text("", 13, false);
        subStat.setPadding(0, dp(8), 0, 0);
        col.addView(subStat);
        TextView hint = text("字幕不经过提亮曲线；ASS 字幕只保留文字，统一显示在画面底部。偏移为正数表示字幕延后出现。"
                + "不支持图片字幕（PGS、VobSub）。", 13, false);
        hint.setPadding(0, dp(4), 0, 0);
        col.addView(hint);
    }

    private void setSubBox(boolean box) {
        subBox = box;
        subtitleView.setBox(box);
        saveSubCfg();
        renderSubPanel();
    }

    private void buildRecPanel() {
        LinearLayout[] holder = new LinearLayout[1];
        MaxHeightScrollView p = newPanel(holder);
        panels[2] = p;
        LinearLayout col = holder[0];

        LinearLayout title = row();
        recTitle = text("最近播放", 19, true);
        title.addView(recTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bRecClear = btn("清空记录", v -> confirmClear());
        title.addView(bRecClear, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(title, matchWrap());

        recentPanelBox = new LinearLayout(this);
        recentPanelBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(8);
        col.addView(recentPanelBox, lp);

        recNote = text("", 13, false);
        recNote.setPadding(0, dp(6), 0, 0);
        col.addView(recNote);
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
                tCur.setText(Fmt.time((long) (value * dur)));
                if (done) {
                    player.seekTo((long) (value * dur));
                }
            }
        });
        seekRow.addView(tCur, new LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT));
        seekRow.addView(seek, new LinearLayout.LayoutParams(0, dp(44), 1f));
        seekRow.addView(tDur, new LinearLayout.LayoutParams(dp(60), ViewGroup.LayoutParams.WRAP_CONTENT));
        bar.addView(seekRow, matchWrap());

        LinearLayout br = row();
        InkButton bOpen = btn("打开", v -> openPicker());
        bRec = btn("最近", v -> setPanel(P_REC));
        InkButton bBack = btn("−10s", v -> {
            if (player != null) {
                player.seekTo(Math.max(0, player.getCurrentPosition() - 10000));
            }
        });
        bPlay = btn("播放", v -> togglePlay());
        InkButton bFwd = btn("+10s", v -> {
            if (player != null) {
                long dur = player.getDuration();
                long target = player.getCurrentPosition() + 10000;
                player.seekTo(dur > 0 ? Math.min(dur, target) : target);
            }
        });
        bRate = btn("1×", v -> {
            rateIdx = (rateIdx + 1) % RATES.length;
            player.setPlaybackSpeed(RATES[rateIdx]);
            bRate.setText(formatRate(RATES[rateIdx]));
        });
        bAudio = btn("音轨", v -> showAudioDialog());
        bAudio.setVisibility(View.GONE);
        bSub = btn("字幕", v -> setPanel(P_SUB));
        bAdj = btn("调节", v -> setPanel(P_ADJ));
        for (InkButton b : new InkButton[]{bOpen, bRec, bBack, bPlay, bFwd, bRate, bAudio, bSub, bAdj}) {
            b.setTextSize(15f);
        }

        br.addView(bOpen, weighted(1f));
        br.addView(bRec, weighted(1f));
        br.addView(bBack, weighted(1f));
        br.addView(bPlay, weighted(1.2f));
        br.addView(bFwd, weighted(1f));
        br.addView(bRate, weighted(1f));
        br.addView(bAudio, weighted(1f));
        br.addView(bSub, weighted(1f));
        br.addView(bAdj, weighted(1f));
        bar.addView(br, matchWrap());

        root.addView(bar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    private static String formatRate(float r) {
        return (r == (int) r ? String.valueOf((int) r) : String.valueOf(r)) + "×";
    }

    // ------------------------------------------------------------------ 手势

    private void setupGestures() {
        float d = getResources().getDisplayMetrics().density;
        tracker = new DragTracker(16 * d, 24 * d);
        final GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                toggleUi();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                togglePlay();
                return true;
            }
        });
        glView.setOnTouchListener((v, ev) -> {
            gd.onTouchEvent(ev);
            handleDrag(v, ev);
            return true;
        });
    }

    private void handleDrag(View v, MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                tracker.down(ev.getX(), ev.getY(), v.getWidth(), v.getHeight());
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                tracker.cancel();
                endDrag(false);
                break;
            case MotionEvent.ACTION_MOVE: {
                int mode = tracker.move(ev.getX(), ev.getY());
                if (mode == DragTracker.NONE) {
                    break;
                }
                if (tracker.justLocked()) {
                    beginDrag(mode);
                }
                updateDrag(mode, v);
                break;
            }
            case MotionEvent.ACTION_UP: {
                int mode = tracker.up();
                endDrag(mode != DragTracker.NONE);
                break;
            }
            default:
                break;
        }
    }

    private void beginDrag(int mode) {
        dragValid = false;
        dragMode = mode;
        if (player == null || !hasVideo) {
            return;
        }
        if (mode == DragTracker.HORIZONTAL) {
            dragDur = player.getDuration();
            dragStartPos = player.getCurrentPosition();
            dragTarget = dragStartPos;
            dragValid = dragDur > 0 && dragDur != C.TIME_UNSET;
        } else if (mode == DragTracker.VERTICAL) {
            int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            dragStartVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) max;
            dragLastSteps = -1;
            dragValid = true;
        }
    }

    private void updateDrag(int mode, View v) {
        if (!dragValid) {
            return;
        }
        if (mode == DragTracker.HORIZONTAL) {
            dragTarget = GestureMath.seekTarget(dragStartPos, tracker.dx(), v.getWidth(), dragDur, dragSpeed);
            String arrow = dragTarget >= dragStartPos ? "▶▶ " : "◀◀ ";
            showHud(arrow + Fmt.time(dragTarget) + " / " + Fmt.time(dragDur) + "\n" + Fmt.signed(dragTarget - dragStartPos)
                    + "\n整屏约 " + Fmt.spanMinutes(GestureMath.seekSpan(dragDur, dragSpeed)));
        } else if (mode == DragTracker.VERTICAL) {
            int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            float frac = GestureMath.volumeFraction(dragStartVol, tracker.dy(), v.getHeight());
            int steps = GestureMath.volumeSteps(frac, max);
            if (steps != dragLastSteps) {
                dragLastSteps = steps;
                try {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, steps, 0);
                } catch (SecurityException ignored) {
                    // 个别系统在勿扰模式下不允许调节，忽略
                }
            }
            showHud("音量 " + Math.round(100f * steps / max) + "%");
        }
    }

    private void endDrag(boolean commit) {
        if (commit && dragValid && dragMode == DragTracker.HORIZONTAL && player != null
                && dragDur > 0 && dragTarget != dragStartPos) {
            player.seekTo(dragTarget);
        }
        dragMode = DragTracker.NONE;
        dragValid = false;
        handler.removeCallbacks(hideHud);
        if (hud.getVisibility() == View.VISIBLE) {
            handler.postDelayed(hideHud, 600);
        }
    }

    private void showHud(String s) {
        handler.removeCallbacks(hideHud);
        if (!s.equals(hudText)) {
            hudText = s;
            hud.setText(s);
        }
        hud.setVisibility(View.VISIBLE);
    }

    private final Runnable hideHud = new Runnable() {
        @Override
        public void run() {
            hud.setVisibility(View.GONE);
            hudText = "";
        }
    };

    // ------------------------------------------------------------------ 界面行为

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
            showHudBrief("⏸ 暂停");
        } else {
            if (player.getPlaybackState() == Player.STATE_ENDED) {
                player.seekTo(0);
            }
            player.play();
            showHudBrief("▶ 播放");
        }
    }

    /** 双击暂停/继续时的短暂提示。 */
    private void showHudBrief(String s) {
        handler.removeCallbacks(hideHud);
        hudText = s;
        hud.setText(s);
        hud.setVisibility(View.VISIBLE);
        handler.postDelayed(hideHud, 700);
    }

    private void toggleUi() {
        uiVisible = !uiVisible;
        bar.setVisibility(uiVisible ? View.VISIBLE : View.GONE);
        updatePanelVisibility();
        infoView.setVisibility(uiVisible && hasVideo ? View.VISIBLE : View.GONE);
        if (uiVisible) {
            lastCur = "";
            updateProgress();
        }
        updateInsets();
    }

    private View activePanel() {
        if (openPanel == P_NONE || !uiVisible) {
            return null;
        }
        return panels[openPanel - 1];
    }

    private void updatePanelVisibility() {
        for (int i = 0; i < panels.length; i++) {
            panels[i].setVisibility(uiVisible && openPanel == i + 1 ? View.VISIBLE : View.GONE);
        }
    }

    private void setPanel(int which) {
        openPanel = openPanel == which ? P_NONE : which;
        updatePanelVisibility();
        bAdj.setOn(openPanel == P_ADJ);
        bRec.setOn(openPanel == P_REC);
        bSub.setOn(openPanel == P_SUB || selTrack() != null);
        if (openPanel == P_SUB) {
            renderSubPanel();
        } else if (openPanel == P_REC) {
            saveProgress();
            refreshRecent();
        }
        updateInsets();
    }

    private void onLayoutChanged() {
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0) {
            return;
        }
        boolean side = w >= dp(640) && w > h;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panels[0].getLayoutParams();
        if (side != sideMode || lp.bottomMargin != bar.getHeight()) {
            sideMode = side;
            root.post(this::applyPanelParams);
        }
        int pad = bar.getHeight() + dp(12);
        if (bar.getVisibility() == View.VISIBLE && bar.getHeight() > 0 && pad != emptyPadBottom) {
            emptyPadBottom = pad;
            emptyScroll.setPadding(dp(16), dp(16), dp(16), pad);
        }
        updateInsets();
    }

    private void applyPanelParams() {
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0) {
            return;
        }
        for (MaxHeightScrollView p : panels) {
            FrameLayout.LayoutParams lp;
            if (sideMode) {
                lp = new FrameLayout.LayoutParams(Math.min(dp(460), (int) (w * 0.42f)),
                        ViewGroup.LayoutParams.MATCH_PARENT, Gravity.RIGHT | Gravity.TOP);
                p.maxHeight = 0;
            } else {
                lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
                p.maxHeight = (int) (h * 0.5f);
            }
            lp.bottomMargin = bar.getHeight();
            p.setLayoutParams(lp);
        }
    }

    /** 视频画面缩放到未被控制栏/面板遮住的区域内，字幕跟着画面区域走。 */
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
            View p = activePanel();
            if (p != null && p.getHeight() > 0) {
                if (sideMode) {
                    right = w - p.getLeft();
                } else {
                    bottom = h - p.getTop();
                }
            }
        }
        insR = Math.max(0, right);
        insB = Math.max(0, bottom);
        renderer.setInsets(insR, insB);
        glView.requestRender();
        updateSubtitleArea();
    }

    private void updateSubtitleArea() {
        int w = glView.getWidth(), h = glView.getHeight();
        if (w == 0 || h == 0) {
            return;
        }
        int[] gl = VideoRect.compute(w, h, insR, insB, videoAspect);
        if (gl == null) {
            return;
        }
        int[] r = VideoRect.toViewRect(h, gl);
        subtitleView.setArea(r[0], r[1], r[2], r[3]);
    }

    private void showMsg(String msg, long ms) {
        showMsg(msg, ms, null, null);
    }

    private void showMsg(String msg, long ms, String actionLabel, final Runnable action) {
        bannerText.setText(msg);
        if (actionLabel != null) {
            bannerBtn.setText(actionLabel);
            bannerBtn.setVisibility(View.VISIBLE);
            bannerBtn.setOnClickListener(v -> {
                banner.setVisibility(View.GONE);
                if (action != null) {
                    action.run();
                }
            });
        } else {
            bannerBtn.setVisibility(View.GONE);
        }
        banner.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideBanner);
        if (ms > 0) {
            handler.postDelayed(hideBanner, ms);
        }
    }

    private final Runnable hideBanner = new Runnable() {
        @Override
        public void run() {
            banner.setVisibility(View.GONE);
        }
    };

    // ------------------------------------------------------------------ 字幕面板 / 最近播放面板渲染

    private void refreshSubUI(boolean full) {
        if (bSub != null) {
            bSub.setOn(openPanel == P_SUB || selTrack() != null);
        }
        if (openPanel == P_SUB) {
            if (full) {
                renderSubPanel();
            } else {
                updateSubStatus();
            }
        }
        updateSubtitle();
    }

    private void updateSubStatus() {
        String t = "";
        switch (ST.scanState) {
            case "scan":
                t = "内嵌字幕扫描中：" + Math.round(ST.pct * 100) + "%（已读到 " + ST.count
                        + " 条）。扫描期间，尚未扫到的时间段暂时没有字幕。";
                break;
            case "done":
                boolean any = false;
                for (SubTrack s : ST.emb) {
                    if (s.text) {
                        any = true;
                    }
                }
                t = any ? "内嵌字幕已读取完成。" : (ST.emb.isEmpty() ? "这个文件没有内嵌字幕。" : "");
                break;
            case "fail":
                t = "内嵌字幕读取中断：" + (ST.err.isEmpty() ? "文件结构异常" : ST.err) + "。已读到的部分仍可使用。";
                break;
            case "none":
                t = "仅 MKV / WebM 支持读取内嵌字幕；MP4 内嵌字幕暂不支持。";
                break;
            default:
                break;
        }
        subStat.setText(t);
    }

    private void addTrackRow(String label, final String key, final int delIdx, boolean enabled) {
        LinearLayout r = row();
        InkButton main = new InkButton(this, label);
        main.setLeftWrap();
        boolean isOff = key.equals("off") && (ST.sel == null || ST.sel.equals("off"));
        main.setOn(isOff || key.equals(ST.sel));
        if (enabled) {
            main.setOnClickListener(v -> selectSub(key));
        } else {
            main.setEnabled(false);
        }
        r.addView(main, weighted(1f));
        if (delIdx >= 0) {
            InkButton x = btn("×", v -> deleteExt(delIdx));
            r.addView(x, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.MATCH_PARENT));
        }
        subListBox.addView(r, matchWrap());
    }

    private void renderSubPanel() {
        subListBox.removeAllViews();
        addTrackRow("关闭字幕", "off", -1, true);
        for (int i = 0; i < ST.ext.size(); i++) {
            addTrackRow(SubInfo.label(ST.ext.get(i)), "e" + i, i, true);
        }
        for (SubTrack t : ST.emb) {
            addTrackRow(SubInfo.label(t), "m" + t.num, -1, t.supported);
        }
        long off = ST.offset;
        offVal.setText((off >= 0 ? "+" : "−") + String.format(Locale.US, "%.1f", Math.abs(off) / 1000.0) + "s");
        for (int i = 0; i < 4; i++) {
            sizeBtns[i].setOn(i == subSize);
        }
        styleBtns[0].setOn(subBox);
        styleBtns[1].setOn(!subBox);
        SubTrack t = selTrack();
        boolean isExt = t != null && t.source == SubTrack.EXT;
        bEnc.setEnabled(isExt);
        if (isExt) {
            int ei = 0;
            for (int i = 0; i < ENC_KEYS.length; i++) {
                if (ENC_KEYS[i].equals(t.enc)) {
                    ei = i;
                }
            }
            bEnc.setText(ENC_NAMES[ei]);
            encInfo.setText("当前：" + t.encUsed);
        } else {
            bEnc.setText("自动识别");
            encInfo.setText("仅外挂字幕可选");
        }
        updateSubStatus();
    }

    private void renderRecent() {
        fillRecent(recentEmptyBox, true);
        fillRecent(recentPanelBox, false);
        recTitle.setText("最近播放（" + recList.size() + "）");
        bRecClear.setEnabled(!recList.isEmpty());
        emptyRecentTitle.setVisibility(recList.isEmpty() ? View.GONE : View.VISIBLE);
        recNote.setText("点击记录会直接打开该视频并从上次位置继续，字幕设置也会恢复。"
                + "如果提示找不到文件，请用“打开”重新选择一次。");
    }

    private void fillRecent(LinearLayout box, boolean forEmpty) {
        box.removeAllViews();
        if (recList.isEmpty()) {
            if (!forEmpty) {
                box.addView(text("还没有播放记录。", 14, false));
            }
            return;
        }
        long now = System.currentTimeMillis();
        for (final RecordStore.Rec r : recList) {
            boolean current = curRec != null && curRec.id.equals(r.id);
            String prog;
            if (r.finished) {
                prog = "已看完";
            } else if (r.pos > 0) {
                prog = Fmt.time(r.pos) + " / " + Fmt.time(r.dur);
            } else {
                prog = r.dur > 0 ? "未开始 · " + Fmt.time(r.dur) : "未开始";
            }
            float frac = r.finished ? 1f : (r.dur > 0 ? Math.min(1f, (float) r.pos / r.dur) : 0f);
            RecordRow rr = new RecordRow(this, (current ? "▶ " : "") + r.name, prog + " · " + Fmt.when(r.ts, now), frac, current);
            rr.setOnClickListener(v -> openRecent(r));
            LinearLayout row = row();
            row.addView(rr, weighted(1f));
            InkButton del = btn("×", v -> deleteRecord(r));
            row.addView(del, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.MATCH_PARENT));
            box.addView(row, matchWrap());
        }
    }

    // ------------------------------------------------------------------ 提亮参数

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

        updateSpeedButtons();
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
        subSize = prefs.getInt("subSize", 1);
        subBox = prefs.getBoolean("subBox", true);
        dragSpeed = GestureMath.clampSpeedIdx(prefs.getInt("dragSpeed", GestureMath.SPEED_DEFAULT));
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

    private void saveDragSpeed() {
        prefs.edit().putInt("dragSpeed", dragSpeed).apply();
    }

    private void updateSpeedButtons() {
        for (int i = 0; i < speedBtns.length; i++) {
            if (speedBtns[i] != null) {
                speedBtns[i].setOn(i == dragSpeed);
            }
        }
    }

    private void saveSubCfg() {
        prefs.edit().putInt("subSize", subSize).putBoolean("subBox", subBox).apply();
    }
}

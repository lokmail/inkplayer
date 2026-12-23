package com.eric.inkplayer;

/** 手势计算：左右拖动调进度，上下拖动调音量。不依赖 Android。 */
public final class GestureMath {
    private GestureMath() {}

    /** 整屏宽度对应视频时长的比例。 */
    public static final double SPAN_RATIO = 0.15;
    /** 基础跨度的下限与上限（毫秒）：2 分钟 ~ 15 分钟。 */
    public static final long SPAN_MIN_MS = 120_000L;
    public static final long SPAN_MAX_MS = 900_000L;
    /** 拖动速度三档：慢 / 标准 / 快。 */
    public static final float[] SPEED = {0.5f, 1f, 2f};
    public static final String[] SPEED_NAMES = {"慢", "标准", "快"};
    public static final int SPEED_DEFAULT = 1;
    /** 整个音量范围对应的拖动距离，占屏幕高度的比例。 */
    public static final float VOLUME_SPAN = 0.6f;

    public static int clampSpeedIdx(int idx) {
        return Math.min(SPEED.length - 1, Math.max(0, idx));
    }

    /**
     * 整屏宽度对应的时间跨度（毫秒）：视频时长的 15%，限制在 2~15 分钟，再乘以速度档，
     * 最后不超过视频总时长（很短的视频整屏就是全片）。
     */
    public static long seekSpan(long durMs, int speedIdx) {
        if (durMs <= 0) {
            return 0;
        }
        long base = Math.round(durMs * SPAN_RATIO);
        base = Math.min(SPAN_MAX_MS, Math.max(SPAN_MIN_MS, base));
        long span = Math.round(base * (double) SPEED[clampSpeedIdx(speedIdx)]);
        return Math.min(durMs, Math.max(1, span));
    }

    public static long seekTarget(long startMs, float dx, float width, long durMs, int speedIdx) {
        if (durMs <= 0 || width <= 0) {
            return Math.max(0, startMs);
        }
        long span = seekSpan(durMs, speedIdx);
        long target = startMs + Math.round(dx / width * span);
        return Math.min(durMs, Math.max(0, target));
    }

    /** startFrac 为拖动开始时的音量比例 0..1；向上拖（dy 为负）音量增大。 */
    public static float volumeFraction(float startFrac, float dy, float height) {
        if (height <= 0) {
            return startFrac;
        }
        float f = startFrac - dy / (VOLUME_SPAN * height);
        return Math.min(1f, Math.max(0f, f));
    }

    public static int volumeSteps(float frac, int max) {
        return Math.min(max, Math.max(0, Math.round(frac * max)));
    }
}

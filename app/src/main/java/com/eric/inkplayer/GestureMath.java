package com.eric.inkplayer;

/** 手势计算：左右拖动调进度，上下拖动调音量。不依赖 Android。 */
public final class GestureMath {
    private GestureMath() {}

    /** 整屏宽度约对应 2 分钟；视频更短时按视频时长缩小。 */
    public static final long FULL_WIDTH_MS = 120_000L;
    /** 整个音量范围对应的拖动距离，占屏幕高度的比例。 */
    public static final float VOLUME_SPAN = 0.6f;

    public static long seekTarget(long startMs, float dx, float width, long durMs) {
        if (durMs <= 0 || width <= 0) {
            return Math.max(0, startMs);
        }
        long span = Math.min(FULL_WIDTH_MS, durMs);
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

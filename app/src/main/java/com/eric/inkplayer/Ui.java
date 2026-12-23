package com.eric.inkplayer;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;

/** 小工具：dp 换算和黑白边框背景（墨水屏：无阴影、无半透明、无动画）。 */
final class Ui {
    private Ui() {}

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static GradientDrawable box(int fill, int stroke, int strokePx, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setStroke(strokePx, stroke);
        d.setCornerRadius(radiusPx);
        return d;
    }

    /** 虚线边框，用来表示“不可用”。 */
    static GradientDrawable dashed(int fill, int stroke, int strokePx, int radiusPx, int dash, int gap) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setStroke(strokePx, stroke, dash, gap);
        d.setCornerRadius(radiusPx);
        return d;
    }
}

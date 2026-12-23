package com.eric.inkplayer;

/** 视频画面在 GL 表面里的位置：在未被控制栏/面板占用的区域内按比例居中，不拉伸。 */
public final class VideoRect {
    private VideoRect() {}

    /** 返回 {x, y, w, h}，坐标原点在左下角（GL 习惯）。无可用区域时返回 null。 */
    public static int[] compute(int surfW, int surfH, int insetRight, int insetBottom, float aspect) {
        int availW = surfW - insetRight;
        int availH = surfH - insetBottom;
        if (availW <= 0 || availH <= 0) {
            return null;
        }
        int vw = availW, vh = availH, vx = 0, vy = insetBottom;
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
        return new int[]{vx, vy, vw, vh};
    }

    /** 转成以左上角为原点的 {left, top, right, bottom}，用于叠加在画面上的字幕视图。 */
    public static int[] toViewRect(int surfH, int[] gl) {
        return new int[]{gl[0], surfH - (gl[1] + gl[3]), gl[0] + gl[2], surfH - gl[1]};
    }
}

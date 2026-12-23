package com.eric.inkplayer;

/**
 * 单指拖动方向判定：移动超过阈值后锁定为横向或纵向，锁定后不再切换；
 * 屏幕边缘起手、多指触摸都不响应。不依赖 Android。
 */
public final class DragTracker {
    public static final int NONE = 0;
    public static final int HORIZONTAL = 1;
    public static final int VERTICAL = 2;

    private final float lockPx;
    private final float edgePx;
    private boolean active;
    private int mode = NONE;
    private float x0, y0, dx, dy;
    private boolean locked;

    public DragTracker(float lockPx, float edgePx) {
        this.lockPx = lockPx;
        this.edgePx = edgePx;
    }

    /** 返回 false 表示这次触摸从边缘开始，不参与拖动手势。 */
    public boolean down(float x, float y, float w, float h) {
        mode = NONE;
        dx = 0;
        dy = 0;
        active = x >= edgePx && x <= w - edgePx && y >= edgePx && y <= h - edgePx;
        x0 = x;
        y0 = y;
        return active;
    }

    /** 返回当前模式；刚好锁定的那一次也返回新模式，用 justLocked() 区分。 */
    public int move(float x, float y) {
        if (!active) {
            return NONE;
        }
        dx = x - x0;
        dy = y - y0;
        if (mode == NONE) {
            if (Math.max(Math.abs(dx), Math.abs(dy)) >= lockPx) {
                mode = Math.abs(dx) > Math.abs(dy) ? HORIZONTAL : VERTICAL;
                locked = true;
            }
        }
        return mode;
    }

    /** 自上次调用以来是否刚刚锁定（调用后清零）。 */
    public boolean justLocked() {
        boolean l = locked;
        locked = false;
        return l;
    }

    public float dx() {
        return dx;
    }

    public float dy() {
        return dy;
    }

    public int mode() {
        return mode;
    }

    /** 手指抬起：返回结束时的模式（未锁定为 NONE）。 */
    public int up() {
        int m = active ? mode : NONE;
        reset();
        return m;
    }

    public void cancel() {
        reset();
    }

    private void reset() {
        active = false;
        mode = NONE;
        locked = false;
    }
}

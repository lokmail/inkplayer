package com.eric.inkplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/** 细进度条（播放记录里显示已看到哪里）。 */
final class MiniBar extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private float frac = 0f;
    private boolean inverted = false;

    MiniBar(Context ctx) {
        super(ctx);
        d = ctx.getResources().getDisplayMetrics().density;
    }

    void set(float fraction, boolean inverted) {
        this.frac = Math.max(0f, Math.min(1f, fraction));
        this.inverted = inverted;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(resolveSize((int) (100 * d), w), (int) (8 * d));
    }

    @Override
    protected void onDraw(Canvas c) {
        int fg = inverted ? Color.WHITE : Color.BLACK;
        float sw = 2 * d;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(sw);
        paint.setColor(fg);
        float r = getHeight() / 2f;
        c.drawRoundRect(sw / 2, sw / 2, getWidth() - sw / 2, getHeight() - sw / 2, r, r, paint);
        paint.setStyle(Paint.Style.FILL);
        float right = sw + (getWidth() - 2 * sw) * frac;
        if (frac > 0f) {
            c.drawRoundRect(sw, sw, Math.max(sw + 2, right), getHeight() - sw, r, r, paint);
        }
    }
}

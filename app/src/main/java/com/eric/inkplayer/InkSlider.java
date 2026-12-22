package com.eric.inkplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

/** 黑白高对比滑块。监听器只在用户操作时触发。 */
final class InkSlider extends View {
    interface Listener {
        void onChanged(InkSlider slider, float value, boolean done);
    }

    private float min = 0f, max = 1f, value = 0f;
    private Listener listener;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float d;

    InkSlider(Context ctx) {
        super(ctx);
        d = ctx.getResources().getDisplayMetrics().density;
    }

    void setRange(float min, float max) {
        this.min = min;
        this.max = max;
        this.value = Math.min(max, Math.max(min, value));
        invalidate();
    }

    void setListener(Listener l) {
        this.listener = l;
    }

    float getValue() {
        return value;
    }

    void setValue(float v) {
        float nv = Math.min(max, Math.max(min, v));
        if (nv != value) {
            value = nv;
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(resolveSize((int) (120 * d), widthMeasureSpec), (int) (44 * d));
    }

    @Override
    protected void onDraw(Canvas c) {
        float pad = 16 * d;
        float left = pad, right = getWidth() - pad;
        float cy = getHeight() / 2f;
        float th = 4 * d;
        float frac = max > min ? (value - min) / (max - min) : 0f;
        float x = left + frac * (right - left);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        rect.set(left, cy - th, right, cy + th);
        c.drawRoundRect(rect, th, th, paint);

        paint.setColor(Color.BLACK);
        rect.set(left, cy - th, Math.max(left + 1f, x), cy + th);
        c.drawRoundRect(rect, th, th, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * d);
        rect.set(left, cy - th, right, cy + th);
        c.drawRoundRect(rect, th, th, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        c.drawCircle(x, cy, 15 * d, paint);
        paint.setColor(Color.BLACK);
        c.drawCircle(x, cy, 13 * d, paint);
    }

    private void update(float touchX, boolean done) {
        float pad = 16 * d;
        float left = pad, right = getWidth() - pad;
        float frac = right > left ? (touchX - left) / (right - left) : 0f;
        frac = Math.min(1f, Math.max(0f, frac));
        value = min + frac * (max - min);
        invalidate();
        if (listener != null) {
            listener.onChanged(this, value, done);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) {
            return false;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                ViewParent p = getParent();
                if (p != null) {
                    p.requestDisallowInterceptTouchEvent(true);
                }
                update(e.getX(), false);
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                update(e.getX(), false);
                return true;
            case MotionEvent.ACTION_UP:
                update(e.getX(), true);
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (listener != null) {
                    listener.onChanged(this, value, true);
                }
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }
}

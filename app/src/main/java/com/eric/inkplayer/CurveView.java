package com.eric.inkplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** 曲线预览：横轴原亮度，纵轴输出亮度；虚线为不处理。 */
final class CurveView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float d;
    private float[] lut;
    private boolean bypass;

    CurveView(Context ctx) {
        super(ctx);
        d = ctx.getResources().getDisplayMetrics().density;
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    void setCurve(float[] lut, boolean bypass) {
        this.lut = lut;
        this.bypass = bypass;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), m = 10 * d;
        float x0 = m, x1 = w - m, y0 = h - m, y1 = m;

        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        c.drawRect(0, 0, w, h, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Color.BLACK);
        paint.setStrokeWidth(Math.max(1f, d));
        for (int i = 0; i <= 4; i++) {
            float fx = x0 + (x1 - x0) * i / 4f;
            float fy = y0 + (y1 - y0) * i / 4f;
            c.drawLine(fx, y0, fx, y1, paint);
            c.drawLine(x0, fy, x1, fy, paint);
        }

        paint.setStrokeWidth(2 * d);
        paint.setPathEffect(new DashPathEffect(new float[]{6 * d, 5 * d}, 0));
        c.drawLine(x0, y0, x1, y1, paint);
        paint.setPathEffect(null);

        if (lut != null) {
            path.reset();
            for (int i = 0; i <= 100; i++) {
                float x = i / 100f;
                float y = bypass ? x : CurveParams.eval(lut, x);
                float px = x0 + (x1 - x0) * x;
                float py = y0 + (y1 - y0) * y;
                if (i == 0) {
                    path.moveTo(px, py);
                } else {
                    path.lineTo(px, py);
                }
            }
            paint.setStrokeWidth(3 * d);
            c.drawPath(path, paint);
        }

        paint.setStrokeWidth(2 * d);
        c.drawRect(x0, y1, x1, y0, paint);
    }
}

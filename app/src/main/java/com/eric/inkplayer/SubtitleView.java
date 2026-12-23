package com.eric.inkplayer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 字幕层：自己绘制文字，不经过提亮曲线。黑底白字，或白字黑边。
 * 文字居中显示在画面区域的底部，超过宽度自动换行。
 */
final class SubtitleView extends View {
    private static final float[] SIZE = {0.040f, 0.052f, 0.066f, 0.082f};

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bg = new Paint();
    private final float d;

    private String text = "";
    private int sizeIdx = 1;
    private boolean box = true;
    private float aL, aT, aR, aB;

    SubtitleView(Context ctx) {
        super(ctx);
        d = ctx.getResources().getDisplayMetrics().density;
        fill.setColor(Color.WHITE);
        fill.setTypeface(Typeface.DEFAULT_BOLD);
        stroke.setColor(Color.BLACK);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setTypeface(Typeface.DEFAULT_BOLD);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        bg.setColor(Color.BLACK);
        setClickable(false);
        setFocusable(false);
    }

    /** 字幕可显示的区域（视图坐标，左上角为原点）。 */
    void setArea(int l, int t, int r, int b) {
        if (aL != l || aT != t || aR != r || aB != b) {
            aL = l;
            aT = t;
            aR = r;
            aB = b;
            invalidate();
        }
    }

    void setText(String s) {
        String n = s == null ? "" : s;
        if (!n.equals(text)) {
            text = n;
            invalidate();
        }
    }

    void setSizeIdx(int idx) {
        int n = Math.max(0, Math.min(SIZE.length - 1, idx));
        if (n != sizeIdx) {
            sizeIdx = n;
            invalidate();
        }
    }

    void setBox(boolean b) {
        if (b != box) {
            box = b;
            invalidate();
        }
    }

    /** 把一行文字按宽度拆成若干行，尽量在空格处断开。 */
    private List<String> wrap(String line, Paint p, float maxW) {
        List<String> out = new ArrayList<>();
        String rest = line;
        int guard = 0;
        while (!rest.isEmpty() && guard++ < 20) {
            int n = p.breakText(rest, true, maxW, null);
            if (n <= 0) {
                n = 1;
            }
            if (n >= rest.length()) {
                out.add(rest);
                break;
            }
            int cut = n;
            int sp = rest.lastIndexOf(' ', n);
            if (sp > n / 2) {
                cut = sp;
            }
            out.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        return out;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (text.isEmpty() || aR - aL < 10 || aB - aT < 10) {
            return;
        }
        float areaH = aB - aT;
        float fs = Math.max(14f * d, areaH * SIZE[sizeIdx]);
        fill.setTextSize(fs);
        stroke.setTextSize(fs);
        stroke.setStrokeWidth(fs * 0.14f);
        float maxW = (aR - aL) * 0.94f - (box ? fs * 0.9f : 0f);

        List<String> lines = new ArrayList<>();
        for (String raw : text.split("\n")) {
            if (!raw.isEmpty()) {
                lines.addAll(wrap(raw, fill, maxW));
            }
        }
        if (lines.isEmpty()) {
            return;
        }
        float lineH = fs * 1.35f;
        float cx = (aL + aR) / 2f;
        float bottom = aB - areaH * 0.035f;
        Paint.FontMetrics fm = fill.getFontMetrics();
        float padX = fs * 0.45f;
        for (int i = lines.size() - 1; i >= 0; i--) {
            String s = lines.get(i);
            float top = bottom - lineH;
            float w = fill.measureText(s);
            float base = top + (lineH - (fm.descent - fm.ascent)) / 2f - fm.ascent;
            if (box) {
                c.drawRect(cx - w / 2f - padX, top, cx + w / 2f + padX, bottom, bg);
            } else {
                c.drawText(s, cx - w / 2f, base, stroke);
            }
            c.drawText(s, cx - w / 2f, base, fill);
            bottom = top;
        }
    }
}

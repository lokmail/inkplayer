package com.eric.inkplayer;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 最近播放列表里的一条：文件名、进度说明、进度条。当前正在播放的那条反色显示。 */
final class RecordRow extends LinearLayout {
    private final TextView name;
    private final TextView meta;
    private final MiniBar bar;

    RecordRow(Context ctx, String title, String metaText, float progress, boolean current) {
        super(ctx);
        setOrientation(VERTICAL);
        setClickable(true);
        setFocusable(false);
        int pad = Ui.dp(ctx, 12);
        setPadding(pad, Ui.dp(ctx, 8), pad, Ui.dp(ctx, 10));
        setMinimumHeight(Ui.dp(ctx, 46));
        setGravity(Gravity.CENTER_VERTICAL);

        name = new TextView(ctx);
        name.setTextSize(16f);
        name.setTypeface(name.getTypeface(), Typeface.BOLD);
        name.setText(title);
        addView(name, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        meta = new TextView(ctx);
        meta.setTextSize(13f);
        meta.setText(metaText);
        LayoutParams mlp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Ui.dp(ctx, 2);
        addView(meta, mlp);

        bar = new MiniBar(ctx);
        LayoutParams blp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(ctx, 6);
        addView(bar, blp);

        applyStyle(current, progress);
    }

    private void applyStyle(boolean current, float progress) {
        int stroke = Ui.dp(getContext(), 2);
        int radius = Ui.dp(getContext(), 6);
        int bg = current ? Color.BLACK : Color.WHITE;
        int fg = current ? Color.WHITE : Color.BLACK;
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, Ui.box(fg, Color.BLACK, stroke, radius));
        sld.addState(new int[]{}, Ui.box(bg, Color.BLACK, stroke, radius));
        setBackground(sld);
        name.setTextColor(new ColorStateList(new int[][]{new int[]{android.R.attr.state_pressed}, new int[]{}}, new int[]{bg, fg}));
        meta.setTextColor(new ColorStateList(new int[][]{new int[]{android.R.attr.state_pressed}, new int[]{}}, new int[]{bg, fg}));
        bar.set(progress, current);
    }
}

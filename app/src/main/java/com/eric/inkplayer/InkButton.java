package com.eric.inkplayer;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.widget.TextView;

/** 黑白高对比按钮。按下时反色，“开启”状态为黑底白字。 */
final class InkButton extends TextView {
    private boolean on = false;

    InkButton(Context ctx, String text) {
        super(ctx);
        setText(text);
        setGravity(Gravity.CENTER);
        setTextSize(16f);
        setSingleLine(true);
        setClickable(true);
        setFocusable(false);
        int h = Ui.dp(ctx, 4);
        setPadding(h, Ui.dp(ctx, 6), h, Ui.dp(ctx, 6));
        setMinHeight(Ui.dp(ctx, 46));
        setMinWidth(0);
        setMinimumWidth(0);
        applyStyle();
    }

    void setOn(boolean value) {
        if (on != value) {
            on = value;
            applyStyle();
        }
    }

    private void applyStyle() {
        int stroke = Ui.dp(getContext(), 2);
        int radius = Ui.dp(getContext(), 6);
        int normalBg = on ? Color.BLACK : Color.WHITE;
        int normalFg = on ? Color.WHITE : Color.BLACK;
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, Ui.box(normalFg, Color.BLACK, stroke, radius));
        sld.addState(new int[]{}, Ui.box(normalBg, Color.BLACK, stroke, radius));
        setBackground(sld);
        setTextColor(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_pressed}, new int[]{}},
                new int[]{normalBg, normalFg}));
    }
}

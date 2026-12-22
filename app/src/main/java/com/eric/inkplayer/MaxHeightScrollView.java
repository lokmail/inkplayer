package com.eric.inkplayer;

import android.content.Context;
import android.view.View;
import android.widget.ScrollView;

/** 可限制最大高度的 ScrollView（maxHeight 为 0 时不限制）。 */
final class MaxHeightScrollView extends ScrollView {
    int maxHeight = 0;

    MaxHeightScrollView(Context ctx) {
        super(ctx);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (maxHeight > 0) {
            heightMeasureSpec = View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST);
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}

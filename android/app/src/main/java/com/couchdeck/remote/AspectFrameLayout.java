package com.couchdeck.remote;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

public class AspectFrameLayout extends FrameLayout {
    private int videoW = 16;
    private int videoH = 9;

    public AspectFrameLayout(Context context) {
        super(context);
    }

    public AspectFrameLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public void setVideoSize(int w, int h) {
        if (w > 0 && h > 0 && (w != videoW || h != videoH)) {
            this.videoW = w;
            this.videoH = h;
            requestLayout();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int maxW = MeasureSpec.getSize(widthMeasureSpec);
        int maxH = MeasureSpec.getSize(heightMeasureSpec);
        if (maxW <= 0 || maxH <= 0 || videoW <= 0 || videoH <= 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        float videoRatio = (float) videoW / (float) videoH;
        float boxRatio = (float) maxW / (float) maxH;
        int w, h;
        if (boxRatio > videoRatio) {
            h = maxH;
            w = Math.round(maxH * videoRatio);
        } else {
            w = maxW;
            h = Math.round(maxW / videoRatio);
        }
        super.onMeasure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        );
    }
}

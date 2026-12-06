package com.couchdeck.remote;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

public class TouchpadView extends View {
    public enum Mode {
        SWIPE_DPAD,
        MOUSE_CURSOR
    }

    public interface Listener {
        void onDpadDirection(int keyCode);
        void onTapAction(boolean isMouse);
        void onTwoFingerBack();
        void onLongPressMenu();
        void onMouseMove(float dx, float dy);
        void onMouseScroll(float vscroll);
    }

    private Mode mode = Mode.SWIPE_DPAD;
    private Listener listener;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private float downX, downY, lastX, lastY;
    private float swipeAccumX, swipeAccumY;
    private boolean movedSignificantly;
    private boolean twoFingerActive;
    private float twoFingerAccumY;
    private boolean longPressTriggered;
    private float touchX = -1f, touchY = -1f;

    private float pendingMouseDx = 0f, pendingMouseDy = 0f;
    private long lastMouseSendMs = 0L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable longPressRunnable = () -> {
        if (!movedSignificantly && !twoFingerActive && listener != null) {
            longPressTriggered = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            listener.onLongPressMenu();
        }
    };

    public TouchpadView(Context context) {
        super(context);
        init();
    }

    public TouchpadView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        bgPaint.setColor(0xFF0E1420);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(3f);
        borderPaint.setColor(0xFF283752);

        gridPaint.setColor(0x1438BDF8);
        gridPaint.setStrokeWidth(1.5f);

        glowPaint.setColor(0x4438BDF8);

        labelPaint.setColor(0xFF64748B);
        labelPaint.setTextSize(34f);
        labelPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setMode(Mode mode) {
        this.mode = mode;
        borderPaint.setColor(mode == Mode.MOUSE_CURSOR ? 0x66FF7A18 : 0x6638BDF8);
        glowPaint.setColor(mode == Mode.MOUSE_CURSOR ? 0x44FF7A18 : 0x4438BDF8);
        invalidate();
    }

    public Mode getMode() {
        return mode;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        rect.set(2f, 2f, w - 2f, h - 2f);
        canvas.drawRoundRect(rect, 44f, 44f, bgPaint);
        canvas.drawRoundRect(rect, 44f, 44f, borderPaint);

        // Subtle crosshair
        canvas.drawLine(w / 2f, 24f, w / 2f, h - 24f, gridPaint);
        canvas.drawLine(24f, h / 2f, w - 24f, h / 2f, gridPaint);

        String hint = mode == Mode.MOUSE_CURSOR
                ? "Mouse Trackpad · Drag cursor · Tap click · 2-finger scroll/back"
                : "Swipe Gesture Pad · Swipe to move · Tap OK · 2-finger Back";
        canvas.drawText(hint, w / 2f, h - 28f, labelPaint);

        if (touchX >= 0 && touchY >= 0) {
            canvas.drawCircle(touchX, touchY, 54f, glowPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        float density = getResources().getDisplayMetrics().density;
        float swipeStep = 46f * density;
        float tapSlop = 10f * density;

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                downX = lastX = touchX = event.getX();
                downY = lastY = touchY = event.getY();
                swipeAccumX = 0f;
                swipeAccumY = 0f;
                twoFingerAccumY = 0f;
                movedSignificantly = false;
                twoFingerActive = false;
                longPressTriggered = false;
                handler.postDelayed(longPressRunnable, 520);
                invalidate();
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                twoFingerActive = true;
                handler.removeCallbacks(longPressRunnable);
                twoFingerAccumY = 0f;
                lastY = avgY(event);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (event.getPointerCount() >= 2) {
                    twoFingerActive = true;
                    float cy = avgY(event);
                    float dy = cy - lastY;
                    lastY = cy;
                    if (Math.abs(dy) > 2f) movedSignificantly = true;
                    if (mode == Mode.MOUSE_CURSOR && listener != null) {
                        twoFingerAccumY += dy;
                        if (Math.abs(twoFingerAccumY) > 22f * density) {
                            listener.onMouseScroll(twoFingerAccumY > 0 ? -1f : 1f);
                            twoFingerAccumY = 0f;
                        }
                    }
                    return true;
                }

                float cx = event.getX();
                float cy = event.getY();
                touchX = cx;
                touchY = cy;
                float dx = cx - lastX;
                float dy = cy - lastY;
                lastX = cx;
                lastY = cy;

                if (Math.hypot(cx - downX, cy - downY) > tapSlop) {
                    movedSignificantly = true;
                    handler.removeCallbacks(longPressRunnable);
                }

                if (mode == Mode.MOUSE_CURSOR) {
                    pendingMouseDx += dx * 1.9f;
                    pendingMouseDy += dy * 1.9f;
                    long now = System.currentTimeMillis();
                    if (now - lastMouseSendMs >= 32 && listener != null) {
                        flushMouse();
                        lastMouseSendMs = now;
                    }
                } else if (listener != null) {
                    swipeAccumX += dx;
                    swipeAccumY += dy;
                    if (Math.abs(swipeAccumX) >= swipeStep || Math.abs(swipeAccumY) >= swipeStep) {
                        if (Math.abs(swipeAccumX) > Math.abs(swipeAccumY)) {
                            int code = swipeAccumX > 0 ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT;
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                            listener.onDpadDirection(code);
                            swipeAccumX = 0f;
                            swipeAccumY = 0f;
                        } else {
                            int code = swipeAccumY > 0 ? KeyEvent.KEYCODE_DPAD_DOWN : KeyEvent.KEYCODE_DPAD_UP;
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                            listener.onDpadDirection(code);
                            swipeAccumX = 0f;
                            swipeAccumY = 0f;
                        }
                    }
                }
                invalidate();
                return true;

            case MotionEvent.ACTION_POINTER_UP:
                if (twoFingerActive && !movedSignificantly && listener != null) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    listener.onTwoFingerBack();
                    movedSignificantly = true;
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(longPressRunnable);
                touchX = -1f;
                touchY = -1f;
                if (mode == Mode.MOUSE_CURSOR) {
                    flushMouse();
                }
                if (!movedSignificantly && !twoFingerActive && !longPressTriggered && action == MotionEvent.ACTION_UP && listener != null) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    listener.onTapAction(mode == Mode.MOUSE_CURSOR);
                }
                invalidate();
                return true;
        }
        return super.onTouchEvent(event);
    }

    private void flushMouse() {
        if ((Math.abs(pendingMouseDx) >= 1f || Math.abs(pendingMouseDy) >= 1f) && listener != null) {
            listener.onMouseMove(pendingMouseDx, pendingMouseDy);
        }
        pendingMouseDx = 0f;
        pendingMouseDy = 0f;
    }

    private float avgY(MotionEvent e) {
        float sum = 0f;
        int n = e.getPointerCount();
        for (int i = 0; i < n; i++) sum += e.getY(i);
        return sum / Math.max(1, n);
    }
}

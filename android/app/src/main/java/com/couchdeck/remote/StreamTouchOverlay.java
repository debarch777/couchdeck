package com.couchdeck.remote;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

public class StreamTouchOverlay extends View {
    public enum ControlMode {
        TOUCH("Touch"),
        MOUSE("Mouse"),
        DPAD("D-Pad"),
        LOCK("View Lock");

        public final String label;
        ControlMode(String label) { this.label = label; }
    }

    public interface Listener {
        void onTouchDown(float tvX, float tvY);
        void onTouchMove(float tvX, float tvY);
        void onTouchUp(float tvX, float tvY);
        void onTouchCancel(float tvX, float tvY);

        void onMouseAbsClick(float tvX, float tvY);
        void onMouseDown(float tvX, float tvY);
        void onMouseMoveAbs(float tvX, float tvY);
        void onMouseUp();
        void onMouseScroll(float vscroll);

        void onDpadKey(int keyCode);
        void onToggleOverlay();
    }

    private ControlMode mode = ControlMode.TOUCH;
    private Listener listener;
    private float tvWidth = 1920f;
    private float tvHeight = 1080f;

    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float drawX = -1f, drawY = -1f;

    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private float downX, downY, lastX, lastY;
    private float swipeAccumX, swipeAccumY, scrollAccumY;
    private boolean movedSignificantly;
    private boolean twoFingerPending;
    private long twoFingerDownTime;
    private boolean touchDownSent;
    private boolean mouseDragging;
    private boolean longPressTriggered;
    private long lastMoveSentMs;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable longPressRunnable = () -> {
        if (movedSignificantly || twoFingerPending || listener == null) return;
        longPressTriggered = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        if (mode == ControlMode.MOUSE) {
            mouseDragging = true;
            float[] tv = mapCurrent(downX, downY);
            listener.onMouseDown(tv[0], tv[1]);
            updateVisual(downX, downY, true);
        } else if (mode == ControlMode.DPAD) {
            listener.onDpadKey(KeyEvent.KEYCODE_MENU);
        }
    };

    public StreamTouchOverlay(Context context) {
        super(context);
        init();
    }

    public StreamTouchOverlay(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(5f);
        ringPaint.setColor(0xCC38BDF8);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(0x4438BDF8);
    }

    public void setTvDimensions(float w, float h) {
        if (w > 0 && h > 0) {
            this.tvWidth = w;
            this.tvHeight = h;
        }
    }

    public void setControlMode(ControlMode mode) {
        cancelPendingGestures();
        this.mode = mode;
    }

    public ControlMode getControlMode() {
        return mode;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public static float[] mapToTv(float localX, float localY, float viewW, float viewH, float tvW, float tvH) {
        if (viewW <= 0f || viewH <= 0f) return new float[]{0f, 0f};
        float nx = Math.max(0f, Math.min(1f, localX / viewW));
        float ny = Math.max(0f, Math.min(1f, localY / viewH));
        float x = Math.max(0f, Math.min(tvW - 1f, nx * tvW));
        float y = Math.max(0f, Math.min(tvH - 1f, ny * tvH));
        return new float[]{x, y};
    }

    private float[] mapCurrent(float lx, float ly) {
        return mapToTv(lx, ly, getWidth(), getHeight(), tvWidth, tvHeight);
    }

    private void updateVisual(float x, float y, boolean orange) {
        drawX = x;
        drawY = y;
        ringPaint.setColor(orange ? 0xEEFF7A18 : 0xCC38BDF8);
        fillPaint.setColor(orange ? 0x55FF7A18 : 0x4438BDF8);
        invalidate();
    }

    private void clearVisual() {
        drawX = -1f;
        drawY = -1f;
        invalidate();
    }

    private void cancelPendingGestures() {
        handler.removeCallbacks(longPressRunnable);
        if (touchDownSent && listener != null) {
            float[] tv = mapCurrent(lastX, lastY);
            listener.onTouchCancel(tv[0], tv[1]);
        }
        if (mouseDragging && listener != null) {
            listener.onMouseUp();
        }
        touchDownSent = false;
        mouseDragging = false;
        twoFingerPending = false;
        activePointerId = MotionEvent.INVALID_POINTER_ID;
        clearVisual();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (drawX >= 0f && drawY >= 0f) {
            canvas.drawCircle(drawX, drawY, 44f, fillPaint);
            canvas.drawCircle(drawX, drawY, 44f, ringPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (listener == null) return false;
        if (mode == ControlMode.LOCK) {
            if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
                listener.onToggleOverlay();
            }
            return true;
        }

        int action = ev.getActionMasked();
        float density = getResources().getDisplayMetrics().density;
        float tapSlop = 10f * density;
        float swipeStep = 44f * density;
        float scrollStep = 22f * density;

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                activePointerId = ev.getPointerId(0);
                downX = lastX = ev.getX();
                downY = lastY = ev.getY();
                movedSignificantly = false;
                twoFingerPending = false;
                longPressTriggered = false;
                mouseDragging = false;
                swipeAccumX = 0f;
                swipeAccumY = 0f;
                scrollAccumY = 0f;

                if (mode == ControlMode.TOUCH) {
                    float[] tv = mapCurrent(downX, downY);
                    touchDownSent = true;
                    lastMoveSentMs = SystemClock.uptimeMillis();
                    listener.onTouchDown(tv[0], tv[1]);
                    updateVisual(downX, downY, false);
                } else if (mode == ControlMode.MOUSE || mode == ControlMode.DPAD) {
                    handler.postDelayed(longPressRunnable, 420);
                    updateVisual(downX, downY, false);
                }
                return true;
            }

            case MotionEvent.ACTION_POINTER_DOWN: {
                if (ev.getPointerCount() == 2 && !movedSignificantly) {
                    twoFingerPending = true;
                    twoFingerDownTime = SystemClock.uptimeMillis();
                    handler.removeCallbacks(longPressRunnable);
                    if (touchDownSent) {
                        float[] tv = mapCurrent(lastX, lastY);
                        listener.onTouchCancel(tv[0], tv[1]);
                        touchDownSent = false;
                    }
                    clearVisual();
                }
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                if (twoFingerPending) return true;
                int idx = ev.findPointerIndex(activePointerId);
                if (idx < 0) idx = 0;
                float cx = ev.getX(idx);
                float cy = ev.getY(idx);
                float dx = cx - lastX;
                float dy = cy - lastY;
                lastX = cx;
                lastY = cy;

                if (Math.hypot(cx - downX, cy - downY) > tapSlop) {
                    movedSignificantly = true;
                    if (mode != ControlMode.MOUSE || !mouseDragging) {
                        handler.removeCallbacks(longPressRunnable);
                    }
                }

                if (mode == ControlMode.TOUCH && touchDownSent) {
                    updateVisual(cx, cy, false);
                    long now = SystemClock.uptimeMillis();
                    if (now - lastMoveSentMs >= 22) {
                        lastMoveSentMs = now;
                        float[] tv = mapCurrent(cx, cy);
                        listener.onTouchMove(tv[0], tv[1]);
                    }
                } else if (mode == ControlMode.MOUSE) {
                    updateVisual(cx, cy, mouseDragging);
                    if (mouseDragging) {
                        long now = SystemClock.uptimeMillis();
                        if (now - lastMoveSentMs >= 22) {
                            lastMoveSentMs = now;
                            float[] tv = mapCurrent(cx, cy);
                            listener.onMouseMoveAbs(tv[0], tv[1]);
                        }
                    } else if (movedSignificantly) {
                        scrollAccumY += dy;
                        if (Math.abs(scrollAccumY) >= scrollStep) {
                            listener.onMouseScroll(scrollAccumY > 0 ? 1.5f : -1.5f);
                            scrollAccumY = 0f;
                        }
                    }
                } else if (mode == ControlMode.DPAD) {
                    updateVisual(cx, cy, false);
                    swipeAccumX += dx;
                    swipeAccumY += dy;
                    if (Math.abs(swipeAccumX) >= swipeStep || Math.abs(swipeAccumY) >= swipeStep) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        if (Math.abs(swipeAccumX) > Math.abs(swipeAccumY)) {
                            listener.onDpadKey(swipeAccumX > 0 ? KeyEvent.KEYCODE_DPAD_RIGHT : KeyEvent.KEYCODE_DPAD_LEFT);
                        } else {
                            listener.onDpadKey(swipeAccumY > 0 ? KeyEvent.KEYCODE_DPAD_DOWN : KeyEvent.KEYCODE_DPAD_UP);
                        }
                        swipeAccumX = 0f;
                        swipeAccumY = 0f;
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_POINTER_UP: {
                if (twoFingerPending && SystemClock.uptimeMillis() - twoFingerDownTime < 450) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    listener.onDpadKey(KeyEvent.KEYCODE_BACK);
                    twoFingerPending = false;
                    movedSignificantly = true;
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                handler.removeCallbacks(longPressRunnable);
                int idx = ev.findPointerIndex(activePointerId);
                if (idx >= 0) {
                    lastX = ev.getX(idx);
                    lastY = ev.getY(idx);
                }
                if (twoFingerPending) {
                    twoFingerPending = false;
                    activePointerId = MotionEvent.INVALID_POINTER_ID;
                    clearVisual();
                    return true;
                }

                if (mode == ControlMode.TOUCH && touchDownSent) {
                    float[] tv = mapCurrent(lastX, lastY);
                    if (action == MotionEvent.ACTION_CANCEL) {
                        listener.onTouchCancel(tv[0], tv[1]);
                    } else {
                        listener.onTouchUp(tv[0], tv[1]);
                    }
                    touchDownSent = false;
                } else if (mode == ControlMode.MOUSE) {
                    if (mouseDragging) {
                        listener.onMouseUp();
                        mouseDragging = false;
                    } else if (!movedSignificantly && action == MotionEvent.ACTION_UP) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        float[] tv = mapCurrent(lastX, lastY);
                        listener.onMouseAbsClick(tv[0], tv[1]);
                    }
                } else if (mode == ControlMode.DPAD) {
                    if (!movedSignificantly && !longPressTriggered && action == MotionEvent.ACTION_UP) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        listener.onDpadKey(KeyEvent.KEYCODE_DPAD_CENTER);
                    }
                }
                activePointerId = MotionEvent.INVALID_POINTER_ID;
                clearVisual();
                return true;
            }
        }
        return super.onTouchEvent(ev);
    }
}

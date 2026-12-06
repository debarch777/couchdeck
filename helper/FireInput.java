import android.hardware.input.InputManager;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Base64;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

public class FireInput {
    private static Object inputTarget;
    private static Method injectMethod;
    private static KeyCharacterMap kcm;

    private static float mouseX = 960f;
    private static float mouseY = 540f;
    private static float screenW = 1920f;
    private static float screenH = 1080f;
    private static long mouseDownTime = 0L;

    private static long touchDownTime = 0L;
    private static boolean touchIsDown = false;
    private static float lastTouchX = 0f;
    private static float lastTouchY = 0f;

    public static void main(String[] args) throws Exception {
        initInjector();
        detectDisplaySize();
        kcm = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
        BufferedReader br = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        System.out.println("READY");
        System.out.flush();
        String line;
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            try {
                String res = handleCommand(line);
                System.out.println(res);
            } catch (Throwable t) {
                System.out.println("ERR " + t.getClass().getSimpleName() + ": " + t.getMessage());
            }
            System.out.flush();
        }
    }

    private static void detectDisplaySize() {
        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            IBinder internal = (IBinder) sc.getMethod("getInternalDisplayToken").invoke(null);
            if (internal != null) {
                Object info = sc.getMethod("getDisplayInfo", IBinder.class).invoke(null, internal);
                if (info != null) {
                    int dw = info.getClass().getField("logicalWidth").getInt(info);
                    int dh = info.getClass().getField("logicalHeight").getInt(info);
                    if (dw > 0 && dh > 0) {
                        screenW = dw;
                        screenH = dh;
                        mouseX = screenW / 2f;
                        mouseY = screenH / 2f;
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void initInjector() throws Exception {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getService = sm.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, "input");
            Class<?> stub = Class.forName("android.hardware.input.IInputManager$Stub");
            Method asInterface = stub.getMethod("asInterface", IBinder.class);
            inputTarget = asInterface.invoke(null, binder);
            injectMethod = inputTarget.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
            return;
        } catch (Throwable ignored) {}
        try {
            Method getInstance = InputManager.class.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            inputTarget = getInstance.invoke(null);
            injectMethod = InputManager.class.getDeclaredMethod("injectInputEvent", InputEvent.class, int.class);
            injectMethod.setAccessible(true);
            return;
        } catch (Throwable ignored) {}
        Class<?> img = Class.forName("android.hardware.input.InputManagerGlobal");
        Method getInstance = img.getDeclaredMethod("getInstance");
        getInstance.setAccessible(true);
        inputTarget = getInstance.invoke(null);
        injectMethod = img.getDeclaredMethod("injectInputEvent", InputEvent.class, int.class);
        injectMethod.setAccessible(true);
    }

    private static void inject(InputEvent ev, int mode) throws Exception {
        injectMethod.invoke(inputTarget, ev, mode);
    }

    private static float clampX(float x) {
        return Math.max(0f, Math.min(screenW - 1f, x));
    }

    private static float clampY(float y) {
        return Math.max(0f, Math.min(screenH - 1f, y));
    }

    private static String handleCommand(String line) throws Exception {
        String[] parts = line.split("\\s+", 4);
        String cmd = parts[0];
        switch (cmd) {
            case "PING":
                return "PONG";
            case "SELF_TEST": {
                long now = SystemClock.uptimeMillis();
                MotionEvent ev = buildTouchEvent(now, now, MotionEvent.ACTION_DOWN, 100f, 100f, 1f);
                boolean ok = (inputTarget != null && injectMethod != null && ev.getSource() == InputDevice.SOURCE_TOUCHSCREEN);
                ev.recycle();
                return ok ? ("SELF_TEST_OK " + (int) screenW + "x" + (int) screenH) : "ERR self_test";
            }
            case "QUIT":
                System.exit(0);
                return "BYE";
            case "SIZE": {
                if (parts.length >= 3) {
                    screenW = Math.max(100f, Float.parseFloat(parts[1]));
                    screenH = Math.max(100f, Float.parseFloat(parts[2]));
                    mouseX = screenW / 2f;
                    mouseY = screenH / 2f;
                }
                return "OK";
            }
            case "K": {
                int code = Integer.parseInt(parts[1]);
                sendKeyTap(code, false);
                return "OK";
            }
            case "DELS": {
                int count = Math.max(0, Math.min(200, Integer.parseInt(parts[1])));
                for (int i = 0; i < count; i++) {
                    sendKeyTap(KeyEvent.KEYCODE_DEL, false);
                }
                return "OK";
            }
            case "L": {
                int code = Integer.parseInt(parts[1]);
                sendKeyTap(code, true);
                return "OK";
            }
            case "D": {
                int code = Integer.parseInt(parts[1]);
                long now = SystemClock.uptimeMillis();
                KeyEvent ev = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, sourceForKey(code));
                inject(ev, 0);
                return "OK";
            }
            case "U": {
                int code = Integer.parseInt(parts[1]);
                long now = SystemClock.uptimeMillis();
                KeyEvent ev = new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, 0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, sourceForKey(code));
                inject(ev, 0);
                return "OK";
            }
            case "T": {
                if (parts.length < 2) return "OK";
                byte[] raw = Base64.decode(parts[1], Base64.DEFAULT);
                String text = new String(raw, StandardCharsets.UTF_8);
                sendText(text);
                return "OK";
            }
            case "TD": {
                float x = clampX(Float.parseFloat(parts[1]));
                float y = clampY(Float.parseFloat(parts[2]));
                if (touchIsDown) {
                    long tUp = SystemClock.uptimeMillis();
                    MotionEvent prevUp = buildTouchEvent(touchDownTime, tUp, MotionEvent.ACTION_UP, lastTouchX, lastTouchY, 0f);
                    inject(prevUp, 0);
                    prevUp.recycle();
                }
                touchDownTime = SystemClock.uptimeMillis();
                touchIsDown = true;
                lastTouchX = x;
                lastTouchY = y;
                MotionEvent down = buildTouchEvent(touchDownTime, touchDownTime, MotionEvent.ACTION_DOWN, x, y, 1f);
                inject(down, 0);
                down.recycle();
                return "OK";
            }
            case "TM": {
                if (!touchIsDown) return "OK";
                float x = clampX(Float.parseFloat(parts[1]));
                float y = clampY(Float.parseFloat(parts[2]));
                lastTouchX = x;
                lastTouchY = y;
                long now = SystemClock.uptimeMillis();
                MotionEvent move = buildTouchEvent(touchDownTime, now, MotionEvent.ACTION_MOVE, x, y, 1f);
                inject(move, 0);
                move.recycle();
                return "OK";
            }
            case "TU": {
                if (!touchIsDown) return "OK";
                float x = clampX(Float.parseFloat(parts[1]));
                float y = clampY(Float.parseFloat(parts[2]));
                long now = SystemClock.uptimeMillis();
                MotionEvent up = buildTouchEvent(touchDownTime, now, MotionEvent.ACTION_UP, x, y, 0f);
                inject(up, 2);
                up.recycle();
                touchIsDown = false;
                touchDownTime = 0L;
                return "OK";
            }
            case "TC": {
                if (!touchIsDown) return "OK";
                float x = clampX(Float.parseFloat(parts[1]));
                float y = clampY(Float.parseFloat(parts[2]));
                long now = SystemClock.uptimeMillis();
                MotionEvent cancel = buildTouchEvent(touchDownTime, now, MotionEvent.ACTION_CANCEL, x, y, 0f);
                inject(cancel, 2);
                cancel.recycle();
                touchIsDown = false;
                touchDownTime = 0L;
                return "OK";
            }
            case "M": {
                float dx = Float.parseFloat(parts[1]);
                float dy = Float.parseFloat(parts[2]);
                mouseX = clampX(mouseX + dx);
                mouseY = clampY(mouseY + dy);
                if (mouseDownTime > 0) {
                    sendMouseButton(mouseDownTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, MotionEvent.BUTTON_PRIMARY);
                } else {
                    sendMouseEvent(MotionEvent.ACTION_HOVER_MOVE, 0, 0f);
                }
                return "OK";
            }
            case "MA": {
                mouseX = clampX(Float.parseFloat(parts[1]));
                mouseY = clampY(Float.parseFloat(parts[2]));
                if (mouseDownTime > 0) {
                    sendMouseButton(mouseDownTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, MotionEvent.BUTTON_PRIMARY);
                } else {
                    sendMouseEvent(MotionEvent.ACTION_HOVER_MOVE, 0, 0f);
                }
                return "OK";
            }
            case "MAC": {
                mouseX = clampX(Float.parseFloat(parts[1]));
                mouseY = clampY(Float.parseFloat(parts[2]));
                sendMouseEvent(MotionEvent.ACTION_HOVER_MOVE, 0, 0f);
                sendMouseClick(SystemClock.uptimeMillis());
                return "OK";
            }
            case "MC": {
                sendMouseClick(SystemClock.uptimeMillis());
                return "OK";
            }
            case "MD": {
                if (parts.length >= 3) {
                    mouseX = clampX(Float.parseFloat(parts[1]));
                    mouseY = clampY(Float.parseFloat(parts[2]));
                }
                mouseDownTime = SystemClock.uptimeMillis();
                sendMouseButton(mouseDownTime, mouseDownTime, MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_PRIMARY);
                return "OK";
            }
            case "MU": {
                long now = SystemClock.uptimeMillis();
                long down = mouseDownTime > 0 ? mouseDownTime : now;
                sendMouseButton(down, now, MotionEvent.ACTION_UP, 0);
                mouseDownTime = 0L;
                return "OK";
            }
            case "MS": {
                float vscroll = Float.parseFloat(parts[1]);
                sendMouseEvent(MotionEvent.ACTION_SCROLL, 0, vscroll);
                return "OK";
            }
            case "TAP": {
                float x = clampX(Float.parseFloat(parts[1]));
                float y = clampY(Float.parseFloat(parts[2]));
                long now = SystemClock.uptimeMillis();
                MotionEvent down = buildTouchEvent(now, now, MotionEvent.ACTION_DOWN, x, y, 1f);
                inject(down, 2);
                down.recycle();
                MotionEvent up = buildTouchEvent(now, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0f);
                inject(up, 2);
                up.recycle();
                return "OK";
            }
            default:
                return "ERR unknown";
        }
    }

    private static MotionEvent buildTouchEvent(long downTime, long eventTime, int action, float x, float y, float pressure) {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[1];
        props[0] = new MotionEvent.PointerProperties();
        props[0].id = 0;
        props[0].toolType = MotionEvent.TOOL_TYPE_FINGER;

        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[1];
        coords[0] = new MotionEvent.PointerCoords();
        coords[0].x = x;
        coords[0].y = y;
        coords[0].pressure = pressure;
        coords[0].size = 1f;

        return MotionEvent.obtain(
                downTime, eventTime, action, 1, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
    }

    private static int sourceForKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER:
                return InputDevice.SOURCE_DPAD;
            default:
                return InputDevice.SOURCE_KEYBOARD;
        }
    }

    private static void sendKeyTap(int keyCode, boolean longPress) throws Exception {
        long now = SystemClock.uptimeMillis();
        int source = sourceForKey(keyCode);
        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, source);
        inject(down, 2);
        if (longPress) {
            Thread.sleep(550);
            long t2 = SystemClock.uptimeMillis();
            KeyEvent repeat = new KeyEvent(now, t2, KeyEvent.ACTION_DOWN, keyCode, 1, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_LONG_PRESS, source);
            inject(repeat, 2);
        }
        long upTime = SystemClock.uptimeMillis();
        KeyEvent up = new KeyEvent(now, upTime, KeyEvent.ACTION_UP, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, source);
        inject(up, 2);
    }

    private static void sendText(String text) throws Exception {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                sendKeyTap(KeyEvent.KEYCODE_ENTER, false);
                continue;
            }
            if (c == '\t') {
                sendKeyTap(KeyEvent.KEYCODE_TAB, false);
                continue;
            }
            char[] arr = new char[]{c};
            KeyEvent[] events = kcm.getEvents(arr);
            if (events != null && events.length > 0) {
                for (KeyEvent ev : events) {
                    long now = SystemClock.uptimeMillis();
                    KeyEvent fixed = KeyEvent.changeTimeRepeat(ev, now, 0);
                    fixed.setSource(InputDevice.SOURCE_KEYBOARD);
                    inject(fixed, 2);
                }
            } else {
                long now = SystemClock.uptimeMillis();
                KeyEvent multi = new KeyEvent(now, String.valueOf(c),
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0);
                multi.setSource(InputDevice.SOURCE_KEYBOARD);
                inject(multi, 2);
            }
        }
    }

    private static void sendMouseEvent(int action, int buttonState, float vscroll) throws Exception {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[1];
        props[0] = new MotionEvent.PointerProperties();
        props[0].id = 0;
        props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;

        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[1];
        coords[0] = new MotionEvent.PointerCoords();
        coords[0].x = mouseX;
        coords[0].y = mouseY;
        coords[0].pressure = 0f;
        coords[0].size = 1f;
        if (action == MotionEvent.ACTION_SCROLL) {
            coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, vscroll);
        }

        MotionEvent ev = MotionEvent.obtain(
                now, now, action, 1, props, coords,
                0, buttonState, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        inject(ev, 0);
        ev.recycle();
    }

    private static void sendMouseButton(long downTime, long eventTime, int action, int buttonState) throws Exception {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[1];
        props[0] = new MotionEvent.PointerProperties();
        props[0].id = 0;
        props[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;

        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[1];
        coords[0] = new MotionEvent.PointerCoords();
        coords[0].x = mouseX;
        coords[0].y = mouseY;
        coords[0].pressure = (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) ? 1f : 0f;
        coords[0].size = 1f;

        MotionEvent ev = MotionEvent.obtain(
                downTime, eventTime, action, 1, props, coords,
                0, buttonState, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        inject(ev, 0);
        ev.recycle();
    }

    private static void sendMouseClick(long now) throws Exception {
        sendMouseButton(now, now, MotionEvent.ACTION_DOWN, MotionEvent.BUTTON_PRIMARY);
        sendMouseButton(now, now, MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.BUTTON_PRIMARY);
        long t2 = SystemClock.uptimeMillis();
        sendMouseButton(now, t2, MotionEvent.ACTION_BUTTON_RELEASE, 0);
        sendMouseButton(now, t2, MotionEvent.ACTION_UP, 0);
    }
}

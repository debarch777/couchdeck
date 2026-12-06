package com.couchdeck.remote;

import java.util.HashMap;
import java.util.Map;

public class HidReportHelper {
    public static final int REPORT_ID_KBD = 1;
    public static final int REPORT_ID_CONSUMER = 2;
    public static final int REPORT_ID_MOUSE = 3;

    // Composite HID Report Descriptor (Keyboard + Consumer Control + Mouse)
    // Note: Android BluetoothHidDevice strips Report ID byte from sendReport(dev, id, data) payload,
    // while Report Map declares Report IDs 1, 2, 3.
    public static final byte[] HID_REPORT_MAP = new byte[]{
            // Report ID 1: Keyboard (8 bytes: mod, reserved, 6 keys)
            0x05, 0x01, 0x09, 0x06, (byte) 0xA1, 0x01, (byte) 0x85, 0x01,
            0x05, 0x07, 0x19, (byte) 0xE0, 0x29, (byte) 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, (byte) 0x95, 0x08, (byte) 0x81, 0x02,
            (byte) 0x95, 0x01, 0x75, 0x08, (byte) 0x81, 0x01,
            (byte) 0x95, 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05, (byte) 0x91, 0x02,
            (byte) 0x95, 0x01, 0x75, 0x03, (byte) 0x91, 0x01,
            (byte) 0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x26, (byte) 0xFF, 0x00, 0x05, 0x07, 0x19, 0x00, 0x29, (byte) 0xFF, (byte) 0x81, 0x00,
            (byte) 0xC0,

            // Report ID 2: Consumer Control (2 bytes: 16-bit usage)
            0x05, 0x0C, 0x09, 0x01, (byte) 0xA1, 0x01, (byte) 0x85, 0x02,
            0x15, 0x00, 0x26, (byte) 0xFF, 0x03, 0x19, 0x00, 0x2A, (byte) 0xFF, 0x03, 0x75, 0x10, (byte) 0x95, 0x01, (byte) 0x81, 0x00,
            (byte) 0xC0,

            // Report ID 3: Mouse (4 bytes: buttons, dx, dy, wheel)
            0x05, 0x01, 0x09, 0x02, (byte) 0xA1, 0x01, (byte) 0x85, 0x03,
            0x09, 0x01, (byte) 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, (byte) 0x95, 0x03, 0x75, 0x01, (byte) 0x81, 0x02,
            (byte) 0x95, 0x01, 0x75, 0x05, (byte) 0x81, 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, (byte) 0x81, 0x25, 0x7F, 0x75, 0x08, (byte) 0x95, 0x03, (byte) 0x81, 0x06,
            (byte) 0xC0, (byte) 0xC0
    };

    public static class HidAction {
        public final int reportId;
        public final int modifier;
        public final int code; // HID keycode for kbd, or 16-bit usage for consumer

        public HidAction(int reportId, int modifier, int code) {
            this.reportId = reportId;
            this.modifier = modifier;
            this.code = code;
        }
    }

    private static final Map<Character, int[]> ASCII_MAP = new HashMap<>();
    static {
        for (int i = 0; i < 26; i++) {
            ASCII_MAP.put((char) ('a' + i), new int[]{0x00, 0x04 + i});
            ASCII_MAP.put((char) ('A' + i), new int[]{0x02, 0x04 + i});
        }
        String nums = "123456789";
        for (int i = 0; i < nums.length(); i++) {
            ASCII_MAP.put(nums.charAt(i), new int[]{0x00, 0x1E + i});
        }
        ASCII_MAP.put('0', new int[]{0x00, 0x27});
        String shiftNums = "!@#$%^&*()";
        for (int i = 0; i < shiftNums.length(); i++) {
            ASCII_MAP.put(shiftNums.charAt(i), new int[]{0x02, 0x1E + i});
        }
        ASCII_MAP.put('\n', new int[]{0x00, 0x28});
        ASCII_MAP.put('\t', new int[]{0x00, 0x2B});
        ASCII_MAP.put(' ', new int[]{0x00, 0x2C});
        ASCII_MAP.put('-', new int[]{0x00, 0x2D});
        ASCII_MAP.put('_', new int[]{0x02, 0x2D});
        ASCII_MAP.put('=', new int[]{0x00, 0x2E});
        ASCII_MAP.put('+', new int[]{0x02, 0x2E});
        ASCII_MAP.put('[', new int[]{0x00, 0x2F});
        ASCII_MAP.put('{', new int[]{0x02, 0x2F});
        ASCII_MAP.put(']', new int[]{0x00, 0x30});
        ASCII_MAP.put('}', new int[]{0x02, 0x30});
        ASCII_MAP.put('\\', new int[]{0x00, 0x31});
        ASCII_MAP.put('|', new int[]{0x02, 0x31});
        ASCII_MAP.put(';', new int[]{0x00, 0x33});
        ASCII_MAP.put(':', new int[]{0x02, 0x33});
        ASCII_MAP.put('\'', new int[]{0x00, 0x34});
        ASCII_MAP.put('"', new int[]{0x02, 0x34});
        ASCII_MAP.put('`', new int[]{0x00, 0x35});
        ASCII_MAP.put('~', new int[]{0x02, 0x35});
        ASCII_MAP.put(',', new int[]{0x00, 0x36});
        ASCII_MAP.put('<', new int[]{0x02, 0x36});
        ASCII_MAP.put('.', new int[]{0x00, 0x37});
        ASCII_MAP.put('>', new int[]{0x02, 0x37});
        ASCII_MAP.put('/', new int[]{0x00, 0x38});
        ASCII_MAP.put('?', new int[]{0x02, 0x38});
    }

    public static int[] asciiToKey(char c) {
        return ASCII_MAP.get(c);
    }

    // Map Android KeyEvent keycodes without importing android.view.KeyEvent directly
    // so this helper can be unit-tested cleanly on host JVM.
    public static HidAction mapAndroidKeyCode(int kc) {
        switch (kc) {
            case 19: return new HidAction(REPORT_ID_KBD, 0, 0x52); // DPAD_UP -> Arrow Up
            case 20: return new HidAction(REPORT_ID_KBD, 0, 0x51); // DPAD_DOWN -> Arrow Down
            case 21: return new HidAction(REPORT_ID_KBD, 0, 0x50); // DPAD_LEFT -> Arrow Left
            case 22: return new HidAction(REPORT_ID_KBD, 0, 0x4F); // DPAD_RIGHT -> Arrow Right
            case 23: // DPAD_CENTER
            case 66: return new HidAction(REPORT_ID_KBD, 0, 0x28); // ENTER
            case 4:  return new HidAction(REPORT_ID_CONSUMER, 0, 0x0224); // BACK -> AC Back
            case 3:  return new HidAction(REPORT_ID_CONSUMER, 0, 0x0223); // HOME -> AC Home
            case 82: return new HidAction(REPORT_ID_CONSUMER, 0, 0x0040); // MENU -> Menu
            case 84: return new HidAction(REPORT_ID_CONSUMER, 0, 0x0221); // SEARCH -> AC Search
            case 85: return new HidAction(REPORT_ID_CONSUMER, 0, 0x00CD); // PLAY_PAUSE
            case 86: return new HidAction(REPORT_ID_CONSUMER, 0, 0x00B7); // STOP
            case 87: return new HidAction(REPORT_ID_CONSUMER, 0, 0x00B5); // NEXT
            case 88: return new HidAction(REPORT_ID_CONSUMER, 0, 0x00B6); // PREV
            case 89: return new HidAction(REPORT_ID_CONSUMER, 0, 0x00B4); // REWIND
            case 90: return new HidAction(REPORT_ID_CONSUMER, 0, 0x00B3); // FAST_FORWARD
            case 24: return new HidAction(REPORT_ID_CONSUMER, 0, 0x00E9); // VOL_UP
            case 25: return new HidAction(REPORT_ID_CONSUMER, 0, 0x00EA); // VOL_DOWN
            case 164: return new HidAction(REPORT_ID_CONSUMER, 0, 0x00E2); // MUTE
            case 26:  // POWER
            case 223: // SLEEP
            case 224: return new HidAction(REPORT_ID_CONSUMER, 0, 0x0030); // Power
            case 175: return new HidAction(REPORT_ID_CONSUMER, 0, 0x0061); // CAPTIONS
            case 166: return new HidAction(REPORT_ID_CONSUMER, 0, 0x009C); // CH_UP
            case 167: return new HidAction(REPORT_ID_CONSUMER, 0, 0x009D); // CH_DOWN
            case 172: return new HidAction(REPORT_ID_CONSUMER, 0, 0x008D); // GUIDE
            case 165: return new HidAction(REPORT_ID_CONSUMER, 0, 0x0209); // INFO
            case 67:  return new HidAction(REPORT_ID_KBD, 0, 0x2A); // DEL / Backspace
            case 62:  return new HidAction(REPORT_ID_KBD, 0, 0x2C); // SPACE
            case 61:  return new HidAction(REPORT_ID_KBD, 0, 0x2B); // TAB
            case 111: return new HidAction(REPORT_ID_KBD, 0, 0x29); // ESC
            case 92:  return new HidAction(REPORT_ID_KBD, 0, 0x4B); // PAGE_UP
            case 93:  return new HidAction(REPORT_ID_KBD, 0, 0x4E); // PAGE_DOWN
            case 187: return new HidAction(REPORT_ID_KBD, 0x04, 0x2B); // APP_SWITCH -> Alt+Tab
            case 7:   return new HidAction(REPORT_ID_KBD, 0, 0x27); // 0
            default:
                if (kc >= 8 && kc <= 16) {
                    return new HidAction(REPORT_ID_KBD, 0, 0x1E + (kc - 8)); // 1..9
                }
                return null;
        }
    }

    public static byte[] buildKbdReport(int mod, int keyCode) {
        return new byte[]{(byte) mod, 0, (byte) keyCode, 0, 0, 0, 0, 0};
    }

    public static byte[] buildConsumerReport(int usage) {
        return new byte[]{(byte) (usage & 0xFF), (byte) ((usage >> 8) & 0xFF)};
    }

    public static byte[] buildMouseReport(int buttons, int dx, int dy, int wheel) {
        byte cdx = (byte) Math.max(-127, Math.min(127, dx));
        byte cdy = (byte) Math.max(-127, Math.min(127, dy));
        byte cwh = (byte) Math.max(-127, Math.min(127, wheel));
        return new byte[]{(byte) (buttons & 0x07), cdx, cdy, cwh};
    }
}

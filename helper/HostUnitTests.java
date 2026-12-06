import com.couchdeck.remote.HidReportHelper;
import com.couchdeck.remote.IrBlasterHelper;
import com.couchdeck.remote.StreamTouchOverlay;
import java.util.Arrays;

public class HostUnitTests {
    public static void main(String[] args) {
        // 1. Validate HID descriptor collection balance
        byte[] map = HidReportHelper.HID_REPORT_MAP;
        int depth = 0;
        for (int i = 0; i < map.length; i++) {
            int b = map[i] & 0xFF;
            int size = b & 0x03;
            int type = (b >> 2) & 0x03;
            int tag = (b >> 4) & 0x0F;
            if (size == 3) size = 4;
            if (type == 0 && tag == 0x0A) depth++;      // Collection
            else if (type == 0 && tag == 0x0C) depth--; // End Collection
            i += size;
        }
        assertTrue(depth == 0, "HID Report Map collection tags balanced (depth=" + depth + ")");
        assertTrue(map.length > 100, "HID Report Map non-trivial length");

        // 2. Validate ASCII -> HID keyboard reports
        String sample = "Abc 123!@#\n\t/?-_=+";
        for (int i = 0; i < sample.length(); i++) {
            char c = sample.charAt(i);
            int[] pair = HidReportHelper.asciiToKey(c);
            assertTrue(pair != null, "ASCII mapped for char: " + c);
            byte[] rpt = HidReportHelper.buildKbdReport(pair[0], pair[1]);
            assertTrue(rpt.length == 8, "Keyboard report is 8 bytes");
        }
        assertTrue(HidReportHelper.asciiToKey('A')[0] == 0x02, "Uppercase A has Left Shift mod");
        assertTrue(HidReportHelper.asciiToKey('a')[0] == 0x00, "Lowercase a has zero mod");

        // 3. Validate all remote buttons
        int[] keys = {19, 20, 21, 22, 23, 3, 4, 82, 84, 85, 86, 87, 88, 89, 90, 24, 25, 164, 26, 223, 224, 175, 166, 167, 172, 165, 67, 66, 62, 7, 8, 16};
        for (int kc : keys) {
            HidReportHelper.HidAction act = HidReportHelper.mapAndroidKeyCode(kc);
            assertTrue(act != null, "Mapped Android keycode " + kc);
        }
        byte[] homeRpt = HidReportHelper.buildConsumerReport(HidReportHelper.mapAndroidKeyCode(3).code);
        assertTrue((homeRpt[0] & 0xFF) == 0x23 && (homeRpt[1] & 0xFF) == 0x02, "HOME maps to 0x0223 LE");

        // 4. Validate Mouse clamping
        byte[] mr = HidReportHelper.buildMouseReport(1, 200, -250, 5);
        assertTrue(mr.length == 4 && mr[0] == 1 && mr[1] == 127 && mr[2] == -127 && mr[3] == 5,
                "Mouse report clamped cleanly: " + Arrays.toString(mr));

        // 5. Validate IR frame generation
        int[] lgPower = IrBlasterHelper.encodeNec(0x20DF, 0x10EF, 9000, 4500);
        assertTrue(lgPower.length == 67 && lgPower[0] == 9000 && lgPower[1] == 4500, "LG NEC frame valid");
        int[] samPower = IrBlasterHelper.encodeNec(0x0707, 0x02FD, 4500, 4500);
        assertTrue(samPower.length == 67 && samPower[0] == 4500 && samPower[1] == 4500, "Samsung32 frame valid");
        int[] sonyPower = IrBlasterHelper.encodeSony12(0x15, 1);
        assertTrue(sonyPower.length == 26 && sonyPower[0] == 2400 && sonyPower[1] == 600, "Sony SIRC 12-bit valid");

        // 6. Validate Touch coordinate mapping (portrait & landscape video box -> 1920x1080)
        float[] center = StreamTouchOverlay.mapToTv(640f, 362.5f, 1280f, 725f, 1920f, 1080f);
        assertTrue(Math.abs(center[0] - 960f) < 1f && Math.abs(center[1] - 540f) < 1f, "Center maps to 960x540");
        float[] clampHi = StreamTouchOverlay.mapToTv(5000f, 5000f, 2259f, 1280f, 1920f, 1080f);
        assertTrue(clampHi[0] == 1919f && clampHi[1] == 1079f, "High bounds clamped to 1919x1079");
        float[] clampLo = StreamTouchOverlay.mapToTv(-50f, -10f, 2259f, 1280f, 1920f, 1080f);
        assertTrue(clampLo[0] == 0f && clampLo[1] == 0f, "Negative bounds clamped to 0x0");

        System.out.println("ALL LAPTOP HOST TESTS PASSED!");
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }
}

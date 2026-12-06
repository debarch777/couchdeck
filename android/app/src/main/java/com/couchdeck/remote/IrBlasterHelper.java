package com.couchdeck.remote;

import android.content.Context;
import android.hardware.ConsumerIrManager;

import java.util.ArrayList;
import java.util.List;

public class IrBlasterHelper {
    public enum TvBrand {
        LG("LG TV"),
        SAMSUNG("Samsung TV"),
        SONY("Sony TV"),
        TCL_MI_NEC("TCL / Mi / Generic NEC"),
        HISENSE("Hisense TV");

        public final String displayName;
        TvBrand(String d) { this.displayName = d; }
    }

    public enum IrButton {
        POWER, VOL_UP, VOL_DOWN, MUTE, INPUT
    }

    private final ConsumerIrManager ir;

    public IrBlasterHelper(Context context) {
        this.ir = (ConsumerIrManager) context.getSystemService(Context.CONSUMER_IR_SERVICE);
    }

    public boolean isAvailable() {
        return ir != null && ir.hasIrEmitter();
    }

    public boolean send(TvBrand brand, IrButton button) {
        if (!isAvailable()) return false;
        int freq = 38000;
        int[] pattern;
        switch (brand) {
            case LG:
                pattern = encodeNec(0x20DF, necCmdLg(button), 9000, 4500);
                break;
            case SAMSUNG:
                pattern = encodeNec(0x0707, necCmdSamsung(button), 4500, 4500);
                break;
            case SONY:
                freq = 40000;
                pattern = encodeSony12(sonyCmd(button), 1);
                break;
            case HISENSE:
                pattern = encodeNec(0x00BF, necCmdGeneric(button), 9000, 4500);
                break;
            case TCL_MI_NEC:
            default:
                pattern = encodeNec(0x00FF, necCmdGeneric(button), 9000, 4500);
                break;
        }
        ir.transmit(freq, pattern);
        return true;
    }

    private static int necCmdLg(IrButton b) {
        switch (b) {
            case POWER: return 0x10EF;
            case VOL_UP: return 0x40BF;
            case VOL_DOWN: return 0xC03F;
            case MUTE: return 0x906F;
            case INPUT: return 0xD02F;
            default: return 0x10EF;
        }
    }

    private static int necCmdSamsung(IrButton b) {
        switch (b) {
            case POWER: return 0x02FD;
            case VOL_UP: return 0x07F8;
            case VOL_DOWN: return 0x0BF4;
            case MUTE: return 0x0FF0;
            case INPUT: return 0x01FE;
            default: return 0x02FD;
        }
    }

    private static int necCmdGeneric(IrButton b) {
        switch (b) {
            case POWER: return 0x00FF;
            case VOL_UP: return 0x40BF;
            case VOL_DOWN: return 0xC03F;
            case MUTE: return 0x906F;
            case INPUT: return 0x50AF;
            default: return 0x00FF;
        }
    }

    private static int sonyCmd(IrButton b) {
        switch (b) {
            case POWER: return 0x15;
            case VOL_UP: return 0x12;
            case VOL_DOWN: return 0x13;
            case MUTE: return 0x14;
            case INPUT: return 0x25;
            default: return 0x15;
        }
    }

    // Encodes 32-bit NEC/Samsung32 frame in microseconds
    public static int[] encodeNec(int addr16, int cmd16, int hdrMark, int hdrSpace) {
        long word = ((long) (addr16 & 0xFFFF) << 16) | (cmd16 & 0xFFFF);
        List<Integer> p = new ArrayList<>(68);
        p.add(hdrMark);
        p.add(hdrSpace);
        for (int i = 31; i >= 0; i--) {
            p.add(560);
            boolean one = ((word >> i) & 1L) == 1L;
            p.add(one ? 1690 : 560);
        }
        p.add(560);
        int[] out = new int[p.size()];
        for (int i = 0; i < p.size(); i++) out[i] = p.get(i);
        return out;
    }

    // Encodes 12-bit Sony SIRC frame (7-bit cmd LSB first + 5-bit addr LSB first)
    public static int[] encodeSony12(int cmd7, int addr5) {
        List<Integer> p = new ArrayList<>(26);
        p.add(2400);
        p.add(600);
        int frame = ((addr5 & 0x1F) << 7) | (cmd7 & 0x7F);
        for (int i = 0; i < 12; i++) {
            boolean one = ((frame >> i) & 1) == 1;
            p.add(one ? 1200 : 600);
            p.add(600);
        }
        int[] out = new int[p.size()];
        for (int i = 0; i < p.size(); i++) out[i] = p.get(i);
        return out;
    }
}

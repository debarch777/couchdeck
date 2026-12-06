import android.graphics.Rect;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.IBinder;
import android.view.Surface;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

public class FireStream {
    private static volatile boolean running = true;

    public static void main(String[] args) throws Exception {
        int width = args.length > 0 ? Integer.parseInt(args[0]) : 960;
        int height = args.length > 1 ? Integer.parseInt(args[1]) : 540;
        int bitrate = args.length > 2 ? Integer.parseInt(args[2]) : 2000000;
        int fps = args.length > 3 ? Integer.parseInt(args[3]) : 30;

        // Monitor stdin EOF so if caller disconnects, we clean up immediately even if encoder is idle
        Thread stdinWatcher = new Thread(() -> {
            try {
                while (System.in.read() != -1) {
                    // ignore
                }
            } catch (Throwable ignored) {}
            running = false;
        }, "StdinWatcher");
        stdinWatcher.setDaemon(true);
        stdinWatcher.start();

        DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(FileDescriptor.out), 65536));

        int srcW = 1920;
        int srcH = 1080;
        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            IBinder internal = (IBinder) sc.getMethod("getInternalDisplayToken").invoke(null);
            if (internal != null) {
                Object info = sc.getMethod("getDisplayInfo", IBinder.class).invoke(null, internal);
                if (info != null) {
                    int dw = info.getClass().getField("logicalWidth").getInt(info);
                    int dh = info.getClass().getField("logicalHeight").getInt(info);
                    if (dw > 0 && dh > 0) {
                        srcW = dw;
                        srcH = dh;
                    }
                }
            }
        } catch (Throwable ignored) {}

        // Maintain aspect ratio
        if (srcW > 0 && srcH > 0) {
            height = ((width * srcH / srcW) + 15) & ~15;
            width = (width + 15) & ~15;
        }

        MediaCodec codec = MediaCodec.createEncoderByType("video/avc");
        MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", width, height);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        fmt.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L);
        try {
            fmt.setInteger(MediaFormat.KEY_LATENCY, 0);
        } catch (Throwable ignored) {}
        try {
            fmt.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
        } catch (Throwable ignored) {}

        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        Surface inputSurface = codec.createInputSurface();
        codec.start();

        IBinder displayToken = null;
        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            Method createDisplay = sc.getMethod("createDisplay", String.class, boolean.class);
            displayToken = (IBinder) createDisplay.invoke(null, "firestream", false);

            sc.getMethod("openTransaction").invoke(null);
            try {
                sc.getMethod("setDisplaySurface", IBinder.class, Surface.class)
                        .invoke(null, displayToken, inputSurface);
                sc.getMethod("setDisplayProjection", IBinder.class, int.class, Rect.class, Rect.class)
                        .invoke(null, displayToken, 0, new Rect(0, 0, srcW, srcH), new Rect(0, 0, width, height));
                sc.getMethod("setDisplayLayerStack", IBinder.class, int.class)
                        .invoke(null, displayToken, 0);
            } finally {
                sc.getMethod("closeTransaction").invoke(null);
            }

            // Stream header: "FST1" + width + height
            out.writeBytes("FST1");
            out.writeInt(width);
            out.writeInt(height);
            out.flush();

            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            byte[] buf = new byte[256 * 1024];
            while (running) {
                int idx = codec.dequeueOutputBuffer(bi, 50_000L);
                if (idx >= 0) {
                    ByteBuffer bb = codec.getOutputBuffer(idx);
                    if (bb != null && bi.size > 0) {
                        bb.position(bi.offset);
                        bb.limit(bi.offset + bi.size);
                        if (buf.length < bi.size) buf = new byte[bi.size];
                        bb.get(buf, 0, bi.size);

                        int flag = 0;
                        if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) flag = 1;
                        else if ((bi.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) flag = 2;

                        out.writeByte(flag);
                        out.writeLong(bi.presentationTimeUs);
                        out.writeInt(bi.size);
                        out.write(buf, 0, bi.size);
                        out.flush();
                    }
                    codec.releaseOutputBuffer(idx, false);
                }
            }
        } finally {
            try {
                if (displayToken != null) {
                    Class<?> sc = Class.forName("android.view.SurfaceControl");
                    sc.getMethod("destroyDisplay", IBinder.class).invoke(null, displayToken);
                }
            } catch (Throwable ignored) {}
            try { codec.stop(); } catch (Throwable ignored) {}
            try { codec.release(); } catch (Throwable ignored) {}
            try { inputSurface.release(); } catch (Throwable ignored) {}
        }
    }
}

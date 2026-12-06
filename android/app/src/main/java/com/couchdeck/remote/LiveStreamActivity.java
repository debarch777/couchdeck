package com.couchdeck.remote;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.util.Locale;

public class LiveStreamActivity extends Activity implements SurfaceHolder.Callback {
    private static final int[][] QUALITIES = {
            {854, 480, 1200000, 30},
            {960, 540, 1800000, 30},
            {1280, 720, 2800000, 30}
    };
    private static final String[] QUALITY_LABELS = {"480p", "540p", "720p"};
    private static final StreamTouchOverlay.ControlMode[] MODES = StreamTouchOverlay.ControlMode.values();

    private RemoteController controller;
    private AspectFrameLayout streamVideoBox;
    private SurfaceView surfaceView;
    private StreamTouchOverlay touchOverlay;
    private View streamOverlay, streamStatusBanner;
    private TextView streamBannerText, streamStatsText;
    private Button btnQuality, btnControlMode, btnShowOverlayHandle;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int qualityIdx = 1; // 540p default
    private int modeIdx = 0; // TOUCH default
    private boolean surfaceReady = false;
    private volatile boolean streaming = false;
    private Thread streamThread;

    private AdbTcpClient streamAdbClient;
    private InputStream rawStream;
    private HttpURLConnection httpConn;

    private int videoW = 16;
    private int videoH = 9;
    private boolean overlayVisible = true;
    private final Runnable hideOverlayRunnable = () -> setOverlayVisible(false);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(R.layout.activity_stream);

        controller = RemoteController.getInstance(this);
        if (controller.getState() != RemoteTransport.State.CONNECTED) {
            controller.connectAsync();
        }

        streamVideoBox = findViewById(R.id.streamVideoBox);
        surfaceView = findViewById(R.id.streamSurface);
        touchOverlay = findViewById(R.id.streamTouchOverlay);
        streamOverlay = findViewById(R.id.streamOverlay);
        streamStatusBanner = findViewById(R.id.streamStatusBanner);
        streamBannerText = findViewById(R.id.streamBannerText);
        streamStatsText = findViewById(R.id.streamStatsText);
        btnQuality = findViewById(R.id.btnStreamQuality);
        btnControlMode = findViewById(R.id.btnStreamControlMode);
        btnShowOverlayHandle = findViewById(R.id.btnShowOverlayHandle);

        surfaceView.getHolder().addCallback(this);
        touchOverlay.setTvDimensions(1920f, 1080f);
        touchOverlay.setControlMode(MODES[modeIdx]);
        touchOverlay.setListener(new StreamTouchOverlay.Listener() {
            @Override public void onTouchDown(float tvX, float tvY) { controller.sendTouchDown(tvX, tvY); }
            @Override public void onTouchMove(float tvX, float tvY) { controller.sendTouchMove(tvX, tvY); }
            @Override public void onTouchUp(float tvX, float tvY) { controller.sendTouchUp(tvX, tvY); }
            @Override public void onTouchCancel(float tvX, float tvY) { controller.sendTouchCancel(tvX, tvY); }

            @Override public void onMouseAbsClick(float tvX, float tvY) { controller.sendMouseAbsClick(tvX, tvY); }
            @Override public void onMouseDown(float tvX, float tvY) { controller.sendMouseDown(tvX, tvY); }
            @Override public void onMouseMoveAbs(float tvX, float tvY) { controller.sendMouseAbs(tvX, tvY); }
            @Override public void onMouseUp() { controller.sendMouseUp(); }
            @Override public void onMouseScroll(float vscroll) { controller.sendMouseScroll(vscroll); }

            @Override public void onDpadKey(int keyCode) { controller.sendKey(keyCode); }
            @Override public void onToggleOverlay() { setOverlayVisible(!overlayVisible); }
        });

        btnShowOverlayHandle.setOnClickListener(v -> setOverlayVisible(true));
        findViewById(R.id.btnStreamClose).setOnClickListener(v -> finish());

        btnControlMode.setOnClickListener(v -> {
            modeIdx = (modeIdx + 1) % MODES.length;
            StreamTouchOverlay.ControlMode m = MODES[modeIdx];
            touchOverlay.setControlMode(m);
            btnControlMode.setText(m.label);
            btnControlMode.setBackgroundResource(
                    m == StreamTouchOverlay.ControlMode.LOCK ? R.drawable.bg_btn_danger : R.drawable.bg_btn_orange);
            String tip = m == StreamTouchOverlay.ControlMode.TOUCH ? "Touchscreen: tap, hold, drag & scroll directly"
                    : (m == StreamTouchOverlay.ControlMode.MOUSE ? "Mouse: tap to click, drag to scroll, hold-drag"
                    : (m == StreamTouchOverlay.ControlMode.DPAD ? "D-Pad: swipe arrows, tap OK, 2-finger Back"
                    : "View Lock: touches won't affect TV"));
            Toast.makeText(this, tip, Toast.LENGTH_SHORT).show();
            scheduleOverlayHide();
        });

        btnQuality.setOnClickListener(v -> {
            qualityIdx = (qualityIdx + 1) % QUALITIES.length;
            btnQuality.setText(QUALITY_LABELS[qualityIdx]);
            scheduleOverlayHide();
            restartStream();
        });
        findViewById(R.id.btnStreamRotate).setOnClickListener(v -> {
            int orient = getResources().getConfiguration().orientation;
            setRequestedOrientation(orient == Configuration.ORIENTATION_LANDSCAPE
                    ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            scheduleOverlayHide();
        });

        findViewById(R.id.sBtnBack).setOnClickListener(v -> { controller.sendKey(KeyEvent.KEYCODE_BACK); scheduleOverlayHide(); });
        findViewById(R.id.sBtnHome).setOnClickListener(v -> { controller.sendKey(KeyEvent.KEYCODE_HOME); scheduleOverlayHide(); });
        findViewById(R.id.sBtnRew).setOnClickListener(v -> { controller.sendKey(KeyEvent.KEYCODE_MEDIA_REWIND); scheduleOverlayHide(); });
        findViewById(R.id.sBtnPlay).setOnClickListener(v -> { controller.sendKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); scheduleOverlayHide(); });
        findViewById(R.id.sBtnFf).setOnClickListener(v -> { controller.sendKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD); scheduleOverlayHide(); });
        findViewById(R.id.sBtnVolDown).setOnClickListener(v -> { controller.sendKey(KeyEvent.KEYCODE_VOLUME_DOWN); scheduleOverlayHide(); });
        findViewById(R.id.sBtnVolUp).setOnClickListener(v -> { controller.sendKey(KeyEvent.KEYCODE_VOLUME_UP); scheduleOverlayHide(); });

        setOverlayVisible(true);
    }

    private void setOverlayVisible(boolean visible) {
        overlayVisible = visible;
        streamOverlay.setVisibility(visible ? View.VISIBLE : View.GONE);
        btnShowOverlayHandle.setVisibility(visible ? View.GONE : View.VISIBLE);
        if (visible) {
            scheduleOverlayHide();
        } else {
            handler.removeCallbacks(hideOverlayRunnable);
        }
    }

    private void scheduleOverlayHide() {
        handler.removeCallbacks(hideOverlayRunnable);
        handler.postDelayed(hideOverlayRunnable, 4500);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (streamVideoBox != null) streamVideoBox.requestLayout();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        startStream();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        stopStream();
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopStream();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        stopStream();
    }

    private void restartStream() {
        stopStream();
        if (surfaceReady) {
            handler.postDelayed(this::startStream, 150);
        }
    }

    private synchronized void startStream() {
        if (streaming || !surfaceReady) return;
        streaming = true;
        streamStatusBanner.setVisibility(View.VISIBLE);
        streamBannerText.setText("Connecting video stream (" + QUALITY_LABELS[qualityIdx] + ")...");
        final int[] q = QUALITIES[qualityIdx];
        final Surface outSurface = surfaceView.getHolder().getSurface();

        streamThread = new Thread(() -> runStreamLoop(q[0], q[1], q[2], q[3], outSurface), "FireVideoStream");
        streamThread.start();
    }

    private synchronized void stopStream() {
        streaming = false;
        if (rawStream != null) {
            try { rawStream.close(); } catch (Exception ignored) {}
            rawStream = null;
        }
        if (httpConn != null) {
            try { httpConn.disconnect(); } catch (Exception ignored) {}
            httpConn = null;
        }
        if (streamAdbClient != null) {
            try { streamAdbClient.disconnect(); } catch (Exception ignored) {}
            streamAdbClient = null;
        }
        if (streamThread != null) {
            streamThread.interrupt();
            streamThread = null;
        }
    }

    private void runStreamLoop(int reqW, int reqH, int bitrate, int fps, Surface outSurface) {
        MediaCodec decoder = null;
        try {
            InputStream stream;
            if (RemoteController.MODE_BRIDGE.equals(controller.getMode())) {
                String base = controller.getBridgeUrl();
                if (!base.startsWith("http://") && !base.startsWith("https://")) base = "http://" + base;
                if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
                String u = String.format(Locale.US, "%s/api/stream?w=%d&h=%d&br=%d&fps=%d", base, reqW, reqH, bitrate, fps);
                httpConn = (HttpURLConnection) new URL(u).openConnection();
                httpConn.setConnectTimeout(5000);
                httpConn.setReadTimeout(10000);
                stream = httpConn.getInputStream();
            } else {
                AdbKeyManager km = controller.getKeyManager();
                if (km == null) km = new AdbKeyManager(this);
                streamAdbClient = new AdbTcpClient(this, controller.getAdbHost(), controller.getAdbPort(), km, null);
                streamAdbClient.connect(false);
                String cmd = String.format(Locale.US,
                        "CLASSPATH=/data/local/tmp/fire_input.dex app_process /data/local/tmp FireStream %d %d %d %d",
                        reqW, reqH, bitrate, fps);
                stream = streamAdbClient.openExecInputStream(cmd);
            }
            rawStream = stream;
            DataInputStream dis = new DataInputStream(new BufferedInputStream(stream, 65536));

            byte[] magic = new byte[4];
            dis.readFully(magic);
            if (magic[0] != 'F' || magic[1] != 'S' || magic[2] != 'T' || magic[3] != '1') {
                throw new IOException("Unexpected stream header");
            }
            int w = dis.readInt();
            int h = dis.readInt();
            videoW = w;
            videoH = h;
            handler.post(() -> {
                if (streamVideoBox != null) streamVideoBox.setVideoSize(videoW, videoH);
                streamStatsText.setText(w + "x" + h);
            });

            byte[] pktBuf = new byte[256 * 1024];
            MediaCodec.BufferInfo outInfo = new MediaCodec.BufferInfo();
            boolean decoderConfigured = false;
            int fpsFrames = 0;
            long fpsWindowStart = System.currentTimeMillis();

            while (streaming) {
                int flag;
                try {
                    flag = dis.readUnsignedByte();
                } catch (EOFException eof) {
                    break;
                }
                long ptsUs = dis.readLong();
                int size = dis.readInt();
                if (size < 0 || size > 4 * 1024 * 1024) {
                    throw new IOException("Invalid frame size: " + size);
                }
                if (pktBuf.length < size) pktBuf = new byte[size];
                dis.readFully(pktBuf, 0, size);

                if (flag == 1 && !decoderConfigured) {
                    MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", w, h);
                    fmt.setByteBuffer("csd-0", ByteBuffer.wrap(pktBuf, 0, size));
                    try {
                        fmt.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
                    } catch (Throwable ignored) {}
                    decoder = MediaCodec.createDecoderByType("video/avc");
                    decoder.configure(fmt, outSurface, null, 0);
                    decoder.start();
                    decoderConfigured = true;
                    handler.post(() -> streamStatusBanner.setVisibility(View.GONE));
                    continue;
                }

                if (!decoderConfigured) continue;

                drainOutput(decoder, outInfo);

                int inIdx = decoder.dequeueInputBuffer(25_000L);
                if (inIdx >= 0) {
                    ByteBuffer inBuf = decoder.getInputBuffer(inIdx);
                    if (inBuf != null) {
                        inBuf.clear();
                        inBuf.put(pktBuf, 0, size);
                        int codecFlags = (flag == 1) ? MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                                : (flag == 2 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                        decoder.queueInputBuffer(inIdx, 0, size, ptsUs, codecFlags);
                    }
                }
                drainOutput(decoder, outInfo);

                fpsFrames++;
                long now = System.currentTimeMillis();
                if (now - fpsWindowStart >= 1000) {
                    final int measuredFps = fpsFrames;
                    fpsFrames = 0;
                    fpsWindowStart = now;
                    handler.post(() -> streamStatsText.setText(
                            String.format(Locale.US, "%dx%d · %dfps", w, h, measuredFps)));
                }
            }
        } catch (Exception e) {
            if (streaming) {
                final String msg = e.getMessage() != null ? e.getMessage() : "Stream ended";
                handler.post(() -> {
                    streamStatusBanner.setVisibility(View.VISIBLE);
                    streamBannerText.setText("Video stream paused: " + msg);
                });
            }
        } finally {
            if (decoder != null) {
                try { decoder.stop(); } catch (Exception ignored) {}
                try { decoder.release(); } catch (Exception ignored) {}
            }
            stopStream();
        }
    }

    private void drainOutput(MediaCodec decoder, MediaCodec.BufferInfo outInfo) {
        while (streaming) {
            int outIdx = decoder.dequeueOutputBuffer(outInfo, 0);
            if (outIdx >= 0) {
                decoder.releaseOutputBuffer(outIdx, true);
            } else {
                break;
            }
        }
    }
}

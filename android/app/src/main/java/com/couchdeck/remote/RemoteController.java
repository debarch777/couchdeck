package com.couchdeck.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public class RemoteController {
    private static final String TAG = "RemoteController";
    private static final String PREFS = "fire_remote_prefs";
    private static final String KEY_MODE = "mode";
    private static final String KEY_HOST = "adb_host";
    private static final String KEY_PORT = "adb_port";
    private static final String KEY_BRIDGE_URL = "bridge_url";
    private static final String KEY_BT_ADDR = "bt_addr";
    private static final String KEY_IR_BRAND = "ir_brand";

    public static final String MODE_ADB = "adb";
    public static final String MODE_BRIDGE = "bridge";
    public static final String MODE_BT = "bluetooth";

    public interface Callback {
        void onConnectionState(RemoteTransport.State state, String detail);
        void onToast(String message);
        void onDiscoveredHosts(List<DiscoveredDevice> devices);
        void onLatency(long ms);
    }

    public static class DiscoveredDevice {
        public final String name;
        public final String host;
        public final int port;

        public DiscoveredDevice(String name, String host, int port) {
            this.name = name;
            this.host = host;
            this.port = port;
        }
    }

    private final Context context;
    private final SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService inputExec = Executors.newSingleThreadExecutor();
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();

    private AdbKeyManager keyManager;
    private IrBlasterHelper irHelper;
    private RemoteTransport transport;
    private RemoteTransport.State currentState = RemoteTransport.State.DISCONNECTED;
    private String currentStatusMsg = "Not connected";
    private Callback callback;

    private NsdManager nsdManager;
    private NsdManager.DiscoveryListener discoveryListener;
    private WifiManager.MulticastLock multicastLock;
    private final List<DiscoveredDevice> discovered = Collections.synchronizedList(new ArrayList<>());

    private static RemoteController instance;

    public static synchronized RemoteController getInstance(Context context) {
        if (instance == null) {
            instance = new RemoteController(context.getApplicationContext());
        }
        return instance;
    }

    public RemoteController(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        try {
            this.keyManager = new AdbKeyManager(this.context);
        } catch (Exception e) {
            Log.e(TAG, "Key init failed", e);
        }
        this.irHelper = new IrBlasterHelper(this.context);
    }

    public AdbKeyManager getKeyManager() {
        return keyManager;
    }

    public void setCallback(Callback cb) {
        this.callback = cb;
        if (cb != null) {
            cb.onConnectionState(currentState, currentStatusMsg);
        }
    }

    public String getMode() {
        return prefs.getString(KEY_MODE, MODE_ADB);
    }

    public String getAdbHost() {
        return prefs.getString(KEY_HOST, "");
    }

    public int getAdbPort() {
        return prefs.getInt(KEY_PORT, 5555);
    }

    public String getBridgeUrl() {
        return prefs.getString(KEY_BRIDGE_URL, "http://192.168.1.10:8765");
    }

    public String getBtAddress() {
        return prefs.getString(KEY_BT_ADDR, "");
    }

    public IrBlasterHelper getIrHelper() {
        return irHelper;
    }

    public IrBlasterHelper.TvBrand getIrBrand() {
        String name = prefs.getString(KEY_IR_BRAND, IrBlasterHelper.TvBrand.LG.name());
        try {
            return IrBlasterHelper.TvBrand.valueOf(name);
        } catch (Exception e) {
            return IrBlasterHelper.TvBrand.LG;
        }
    }

    public void setIrBrand(IrBlasterHelper.TvBrand brand) {
        prefs.edit().putString(KEY_IR_BRAND, brand.name()).apply();
    }

    public String getFingerprint() {
        return keyManager != null ? keyManager.getMd5Fingerprint() : "unavailable";
    }

    public RemoteTransport.State getState() {
        return currentState;
    }

    public List<DiscoveredDevice> getDiscoveredDevices() {
        synchronized (discovered) {
            return new ArrayList<>(discovered);
        }
    }

    public void saveAndConnectAdb(String host, int port) {
        prefs.edit().putString(KEY_MODE, MODE_ADB).putString(KEY_HOST, host.trim()).putInt(KEY_PORT, port).apply();
        connectAsync();
    }

    public void saveAndConnectBridge(String url) {
        prefs.edit().putString(KEY_MODE, MODE_BRIDGE).putString(KEY_BRIDGE_URL, url.trim()).apply();
        connectAsync();
    }

    public void setBtConfig(String btAddr) {
        prefs.edit().putString(KEY_MODE, MODE_BT).putString(KEY_BT_ADDR, btAddr == null ? "" : btAddr.trim()).apply();
    }

    public void saveAndConnectBluetooth(String btAddr) {
        setBtConfig(btAddr);
        connectAsync();
    }

    public void connectAsync() {
        bgExec.execute(() -> {
            if (transport != null) {
                transport.disconnect();
            }
            RemoteTransport.StatusListener sl = (state, msg) -> {
                currentState = state;
                currentStatusMsg = msg;
                mainHandler.post(() -> {
                    if (callback != null) callback.onConnectionState(state, msg);
                });
            };
            try {
                if (MODE_BRIDGE.equals(getMode())) {
                    transport = new BridgeClient(getBridgeUrl(), sl);
                } else if (MODE_BT.equals(getMode())) {
                    transport = new BluetoothHidTransport(context, getBtAddress(), sl);
                } else {
                    String host = getAdbHost();
                    if (host.isEmpty()) {
                        sl.onStateChanged(RemoteTransport.State.DISCONNECTED,
                                "Scanning Wi-Fi for Fire TV... (or tap here)");
                        return;
                    }
                    if (keyManager == null) keyManager = new AdbKeyManager(context);
                    transport = new AdbTcpClient(context, host, getAdbPort(), keyManager, sl);
                }
                transport.connect();
                long ms = transport.ping();
                if (ms >= 0) {
                    mainHandler.post(() -> {
                        if (callback != null) callback.onLatency(ms);
                    });
                }
            } catch (Exception e) {
                currentState = RemoteTransport.State.ERROR;
                currentStatusMsg = e.getMessage() != null ? e.getMessage() : "Connection failed";
                mainHandler.post(() -> {
                    if (callback != null) callback.onConnectionState(currentState, currentStatusMsg);
                });
            }
        });
    }

    public void disconnect() {
        bgExec.execute(() -> {
            if (transport != null) transport.disconnect();
            currentState = RemoteTransport.State.DISCONNECTED;
            currentStatusMsg = "Disconnected";
            mainHandler.post(() -> {
                if (callback != null) callback.onConnectionState(currentState, currentStatusMsg);
            });
        });
    }

    public void sendKey(int keyCode) {
        runInput(() -> transport.sendKey(keyCode));
    }

    public void sendKeyLong(int keyCode) {
        runInput(() -> transport.sendKeyLong(keyCode));
    }

    public void sendKeyDown(int keyCode) {
        runInput(() -> transport.sendKeyDown(keyCode));
    }

    public void sendKeyUp(int keyCode) {
        runInput(() -> transport.sendKeyUp(keyCode));
    }

    public void sendDels(int count) {
        if (count <= 0) return;
        runInput(() -> transport.sendDels(count));
    }

    public void sendText(String text, boolean enter) {
        runInput(() -> transport.sendText(text, enter));
    }

    public void sendTextDiff(int deleteCount, String appendText) {
        if (deleteCount <= 0 && (appendText == null || appendText.isEmpty())) return;
        runInput(() -> {
            if (deleteCount > 0) transport.sendDels(deleteCount);
            if (appendText != null && !appendText.isEmpty()) transport.sendText(appendText, false);
        });
    }

    public void sendMouseMove(float dx, float dy) {
        runInput(() -> transport.sendMouseMove(dx, dy));
    }

    public void sendMouseClick() {
        runInput(() -> transport.sendMouseClick());
    }

    public void sendMouseScroll(float vscroll) {
        runInput(() -> transport.sendMouseScroll(vscroll));
    }

    private final AtomicReference<float[]> pendingTouchMove = new AtomicReference<>();
    private final AtomicBoolean pendingTouchScheduled = new AtomicBoolean(false);
    private final AtomicReference<float[]> pendingMouseAbs = new AtomicReference<>();
    private final AtomicBoolean pendingMouseAbsScheduled = new AtomicBoolean(false);

    public void sendTouchDown(float x, float y) {
        pendingTouchMove.set(null);
        runInput(() -> transport.sendTouchDown(x, y));
    }

    public void sendTouchMove(float x, float y) {
        pendingTouchMove.set(new float[]{x, y});
        if (pendingTouchScheduled.compareAndSet(false, true)) {
            runInput(() -> {
                pendingTouchScheduled.set(false);
                float[] pt = pendingTouchMove.getAndSet(null);
                if (pt != null) transport.sendTouchMove(pt[0], pt[1]);
            });
        }
    }

    public void sendTouchUp(float x, float y) {
        pendingTouchMove.set(null);
        runInput(() -> {
            transport.sendTouchMove(x, y);
            transport.sendTouchUp(x, y);
        });
    }

    public void sendTouchCancel(float x, float y) {
        pendingTouchMove.set(null);
        runInput(() -> transport.sendTouchCancel(x, y));
    }

    public void sendMouseAbs(float x, float y) {
        pendingMouseAbs.set(new float[]{x, y});
        if (pendingMouseAbsScheduled.compareAndSet(false, true)) {
            runInput(() -> {
                pendingMouseAbsScheduled.set(false);
                float[] pt = pendingMouseAbs.getAndSet(null);
                if (pt != null) transport.sendMouseAbs(pt[0], pt[1]);
            });
        }
    }

    public void sendMouseAbsClick(float x, float y) {
        pendingMouseAbs.set(null);
        runInput(() -> transport.sendMouseAbsClick(x, y));
    }

    public void sendMouseDown(float x, float y) {
        pendingMouseAbs.set(null);
        runInput(() -> transport.sendMouseDown(x, y));
    }

    public void sendMouseUp() {
        pendingMouseAbs.set(null);
        runInput(() -> transport.sendMouseUp());
    }

    public void openHud() {
        runBg(() -> transport.execShellAsync("am start -a com.amazon.device.settings.action.SHOW_HUD"));
    }

    public void openSettings(String action) {
        String act = (action == null || action.isEmpty()) ? "android.settings.SETTINGS" : action;
        runBg(() -> transport.execShellAsync("am start -a " + act));
    }

    public void openFireSearch(String query) {
        runInput(() -> {
            transport.sendKey(KeyEvent.KEYCODE_HOME);
            Thread.sleep(450);
            transport.sendKey(KeyEvent.KEYCODE_DPAD_UP);
            Thread.sleep(120);
            transport.sendKey(KeyEvent.KEYCODE_DPAD_UP);
            Thread.sleep(120);
            transport.sendKey(KeyEvent.KEYCODE_DPAD_LEFT);
            Thread.sleep(650);
            transport.sendKey(KeyEvent.KEYCODE_DPAD_DOWN);
            if (query != null && !query.trim().isEmpty()) {
                Thread.sleep(250);
                transport.sendText(query.trim(), false);
            }
        });
    }

    public void searchYoutube(String query) {
        runBg(() -> {
            String enc = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name());
            transport.execShellAsync(
                    "am start -a android.intent.action.VIEW -d 'https://www.youtube.com/results?search_query="
                            + enc + "' com.amazon.firetv.youtube"
            );
        });
    }

    public void launchApp(String component) {
        runBg(() -> transport.execShellAsync("am start -n '" + component + "'"));
    }

    public void forceStopApp(String pkg) {
        runBg(() -> transport.execShellAsync("am force-stop '" + pkg + "'"));
    }

    public void openAppInfo(String pkg) {
        runBg(() -> transport.execShellAsync("am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d 'package:" + pkg + "'"));
    }

    public void rebootStick() {
        runBg(() -> transport.execShellAsync("reboot"));
    }

    public interface DataCallback<T> {
        void onSuccess(T result);
        void onError(String error);
    }

    public void loadApps(DataCallback<List<RemoteTransport.AppEntry>> cb) {
        bgExec.execute(() -> {
            try {
                if (transport == null || !transport.isConnected()) {
                    throw new IllegalStateException("Not connected");
                }
                List<RemoteTransport.AppEntry> apps = transport.listApps();
                mainHandler.post(() -> cb.onSuccess(apps));
            } catch (Exception e) {
                mainHandler.post(() -> cb.onError(e.getMessage()));
            }
        });
    }

    public void captureScreen(DataCallback<byte[]> cb) {
        bgExec.execute(() -> {
            try {
                if (transport == null || !transport.isConnected()) {
                    throw new IllegalStateException("Not connected");
                }
                byte[] png = transport.screencap();
                mainHandler.post(() -> cb.onSuccess(png));
            } catch (Exception e) {
                mainHandler.post(() -> cb.onError(e.getMessage()));
            }
        });
    }

    public void measurePing() {
        bgExec.execute(() -> {
            try {
                if (transport != null && transport.isConnected()) {
                    long ms = transport.ping();
                    mainHandler.post(() -> {
                        if (callback != null) callback.onLatency(ms);
                    });
                }
            } catch (Exception ignored) {}
        });
    }

    public String handleVoicePhrase(String rawPhrase, boolean commandMode, boolean autoEnter, List<RemoteTransport.AppEntry> cachedApps) {
        String phrase = rawPhrase == null ? "" : rawPhrase.trim();
        if (phrase.isEmpty()) return "";
        if (!commandMode) {
            sendText(phrase, autoEnter);
            return "Typed: " + phrase;
        }
        String low = phrase.toLowerCase(Locale.US);
        if (low.equals("home") || low.equals("go home")) {
            sendKey(KeyEvent.KEYCODE_HOME);
            return "Command: Home";
        }
        if (low.equals("back") || low.equals("go back")) {
            sendKey(KeyEvent.KEYCODE_BACK);
            return "Command: Back";
        }
        if (low.equals("pause") || low.equals("play") || low.equals("resume") || low.equals("play pause")) {
            sendKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            return "Command: Play/Pause";
        }
        if (low.equals("stop")) {
            sendKey(KeyEvent.KEYCODE_MEDIA_STOP);
            return "Command: Stop";
        }
        if (low.equals("rewind")) {
            sendKey(KeyEvent.KEYCODE_MEDIA_REWIND);
            return "Command: Rewind";
        }
        if (low.equals("fast forward") || low.equals("forward")) {
            sendKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD);
            return "Command: Fast Forward";
        }
        if (low.equals("next") || low.equals("skip")) {
            sendKey(KeyEvent.KEYCODE_MEDIA_NEXT);
            return "Command: Next";
        }
        if (low.equals("previous")) {
            sendKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
            return "Command: Previous";
        }
        if (low.equals("mute") || low.equals("unmute")) {
            sendKey(KeyEvent.KEYCODE_VOLUME_MUTE);
            return "Command: Mute";
        }
        if (low.contains("volume up") || low.equals("louder")) {
            sendKey(KeyEvent.KEYCODE_VOLUME_UP);
            sendKey(KeyEvent.KEYCODE_VOLUME_UP);
            return "Command: Volume Up";
        }
        if (low.contains("volume down") || low.equals("quieter")) {
            sendKey(KeyEvent.KEYCODE_VOLUME_DOWN);
            sendKey(KeyEvent.KEYCODE_VOLUME_DOWN);
            return "Command: Volume Down";
        }
        if (low.equals("sleep") || low.contains("turn off")) {
            sendKey(KeyEvent.KEYCODE_SLEEP);
            return "Command: Sleep TV";
        }
        if (low.equals("wake") || low.equals("wake up") || low.contains("turn on")) {
            sendKey(KeyEvent.KEYCODE_WAKEUP);
            return "Command: Wake TV";
        }
        if (low.equals("menu") || low.equals("options")) {
            sendKey(KeyEvent.KEYCODE_MENU);
            return "Command: Menu";
        }
        if (low.contains("quick settings") || low.equals("hud")) {
            openHud();
            return "Command: Quick Settings";
        }
        if (low.equals("settings") || low.equals("open settings")) {
            openSettings("android.settings.SETTINGS");
            return "Command: Settings";
        }
        if (low.startsWith("search youtube for ") || low.startsWith("youtube ")) {
            String q = low.startsWith("search youtube for ") ? phrase.substring(19) : phrase.substring(8);
            searchYoutube(q);
            return "YouTube Search: " + q.trim();
        }
        if (low.startsWith("open ") || low.startsWith("launch ") || low.startsWith("start ")) {
            String target = low.replaceFirst("^(open|launch|start)\\s+", "").trim();
            if (cachedApps != null) {
                for (RemoteTransport.AppEntry a : cachedApps) {
                    if (a.label.toLowerCase(Locale.US).contains(target) || a.packageName.toLowerCase(Locale.US).contains(target)) {
                        launchApp(a.component);
                        return "Launched " + a.label;
                    }
                }
            }
        }
        String query = low.startsWith("search for ") ? phrase.substring(11)
                : (low.startsWith("search ") ? phrase.substring(7)
                : (low.startsWith("find ") ? phrase.substring(5) : phrase));
        openFireSearch(query);
        return "Fire TV Search: " + query.trim();
    }

    public void startDiscovery() {
        stopDiscovery();
        discovered.clear();
        try {
            WifiManager wm = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                multicastLock = wm.createMulticastLock("FireRemoteMdns");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
            nsdManager = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
            if (nsdManager == null) return;
            discoveryListener = new NsdManager.DiscoveryListener() {
                @Override
                public void onDiscoveryStarted(String regType) {}

                @Override
                public void onServiceFound(NsdServiceInfo service) {
                    nsdManager.resolveService(service, new NsdManager.ResolveListener() {
                        @Override
                        public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {}

                        @Override
                        public void onServiceResolved(NsdServiceInfo info) {
                            if (info.getHost() == null) return;
                            String ip = info.getHost().getHostAddress();
                            int port = info.getPort();
                            if (ip == null || ip.contains(":")) return;
                            synchronized (discovered) {
                                for (DiscoveredDevice d : discovered) {
                                    if (d.host.equals(ip) && d.port == port) return;
                                }
                                discovered.add(new DiscoveredDevice(info.getServiceName(), ip, port));
                            }
                            List<DiscoveredDevice> copy;
                            synchronized (discovered) {
                                copy = new ArrayList<>(discovered);
                            }
                            mainHandler.post(() -> {
                                if (callback != null) callback.onDiscoveredHosts(copy);
                                if (MODE_ADB.equals(getMode())
                                        && getAdbHost().isEmpty()
                                        && currentState != RemoteTransport.State.CONNECTED
                                        && currentState != RemoteTransport.State.CONNECTING) {
                                    saveAndConnectAdb(ip, port);
                                }
                            });
                        }
                    });
                }

                @Override public void onServiceLost(NsdServiceInfo service) {}
                @Override public void onDiscoveryStopped(String serviceType) {}
                @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) {}
                @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) {}
            };
            nsdManager.discoverServices("_adb._tcp.", NsdManager.PROTOCOL_DNS_SD, discoveryListener);
        } catch (Exception e) {
            Log.e(TAG, "mDNS discovery error", e);
        }
    }

    public void stopDiscovery() {
        try {
            if (nsdManager != null && discoveryListener != null) {
                nsdManager.stopServiceDiscovery(discoveryListener);
            }
        } catch (Exception ignored) {}
        discoveryListener = null;
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (Exception ignored) {}
        multicastLock = null;
    }

    private interface ThrowingTask {
        void run() throws Exception;
    }

    private void runInput(ThrowingTask task) {
        inputExec.execute(() -> {
            try {
                if (transport == null || !transport.isConnected()) {
                    toast("Not connected to Fire Stick");
                    return;
                }
                task.run();
            } catch (Exception e) {
                toast("Error: " + e.getMessage());
            }
        });
    }

    private void runBg(ThrowingTask task) {
        bgExec.execute(() -> {
            try {
                if (transport == null || !transport.isConnected()) {
                    toast("Not connected to Fire Stick");
                    return;
                }
                task.run();
            } catch (Exception e) {
                toast("Error: " + e.getMessage());
            }
        });
    }

    private void toast(String msg) {
        mainHandler.post(() -> {
            if (callback != null) callback.onToast(msg);
        });
    }
}

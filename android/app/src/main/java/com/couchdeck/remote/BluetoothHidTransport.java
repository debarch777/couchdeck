package com.couchdeck.remote;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class BluetoothHidTransport implements RemoteTransport {
    private final Context context;
    private final String targetAddress;
    private final StatusListener listener;

    private BluetoothAdapter adapter;
    private BluetoothHidDevice hidDevice;
    private BluetoothDevice activeDevice;
    private volatile boolean appRegistered = false;
    private volatile boolean connected = false;
    private CountDownLatch registerLatch;

    private final BluetoothHidDevice.Callback hidCallback = new BluetoothHidDevice.Callback() {
        @Override
        public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean registered) {
            appRegistered = registered;
            if (registerLatch != null) registerLatch.countDown();
            if (registered && hidDevice != null) {
                if (pluggedDevice != null) {
                    activeDevice = pluggedDevice;
                    hidDevice.connect(pluggedDevice);
                } else if (targetAddress != null && !targetAddress.isEmpty() && adapter != null) {
                    try {
                        BluetoothDevice dev = adapter.getRemoteDevice(targetAddress);
                        if (dev != null) {
                            activeDevice = dev;
                            hidDevice.connect(dev);
                        }
                    } catch (Exception ignored) {}
                }
            }
        }

        @Override
        public void onConnectionStateChanged(BluetoothDevice device, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                activeDevice = device;
                connected = true;
                String name = safeName(device);
                if (listener != null) listener.onStateChanged(State.CONNECTED, "Bluetooth HID · " + name);
            } else if (state == BluetoothProfile.STATE_CONNECTING) {
                if (listener != null) listener.onStateChanged(State.CONNECTING, "Connecting Bluetooth HID...");
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                if (activeDevice != null && device != null && activeDevice.equals(device)) {
                    connected = false;
                    if (listener != null) {
                        listener.onStateChanged(State.DISCONNECTED,
                                "BT Ready (Pair 'FireTV Remote' on TV or tap device)");
                    }
                }
            }
        }

        @Override
        public void onGetReport(BluetoothDevice device, byte type, byte id, int bufferSize) {
            if (hidDevice != null) {
                int len = (id == HidReportHelper.REPORT_ID_KBD) ? 8
                        : (id == HidReportHelper.REPORT_ID_CONSUMER ? 2 : 4);
                hidDevice.replyReport(device, type, id, new byte[Math.max(1, Math.min(len, bufferSize))]);
            }
        }
    };

    public BluetoothHidTransport(Context context, String targetAddress, StatusListener listener) {
        this.context = context.getApplicationContext();
        this.targetAddress = targetAddress;
        this.listener = listener;
    }

    private String safeName(BluetoothDevice d) {
        if (d == null) return "TV";
        try {
            String n = d.getName();
            return (n != null && !n.isEmpty()) ? n : d.getAddress();
        } catch (SecurityException se) {
            return d.getAddress();
        }
    }

    @Override
    public void connect() throws Exception {
        if (Build.VERSION.SDK_INT < 28) {
            throw new Exception("Bluetooth HID requires Android 9+");
        }
        BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            throw new Exception("Enable Bluetooth on your phone first");
        }
        if (listener != null) listener.onStateChanged(State.CONNECTING, "Starting Bluetooth HID...");

        CountDownLatch proxyLatch = new CountDownLatch(1);
        registerLatch = new CountDownLatch(1);
        boolean ok = adapter.getProfileProxy(context, new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int profile, BluetoothProfile proxy) {
                if (profile == BluetoothProfile.HID_DEVICE) {
                    hidDevice = (BluetoothHidDevice) proxy;
                    BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
                            "CouchDeck Remote",
                            "Bluetooth TV Remote, Keyboard & Mouse",
                            "CouchDeck",
                            BluetoothHidDevice.SUBCLASS1_COMBO,
                            HidReportHelper.HID_REPORT_MAP
                    );
                    hidDevice.registerApp(sdp, null, null, Executors.newSingleThreadExecutor(), hidCallback);
                }
                proxyLatch.countDown();
            }

            @Override
            public void onServiceDisconnected(int profile) {
                connected = false;
                appRegistered = false;
                hidDevice = null;
            }
        }, BluetoothProfile.HID_DEVICE);

        if (!ok) throw new Exception("Bluetooth HID profile unavailable on this phone");
        proxyLatch.await(5, TimeUnit.SECONDS);
        registerLatch.await(5, TimeUnit.SECONDS);

        if (!appRegistered) {
            throw new Exception("Could not register Bluetooth HID app (check Nearby Devices permission)");
        }

        // Wait briefly for auto-connect if bonded
        for (int i = 0; i < 20 && !connected; i++) {
            if (hidDevice != null && activeDevice != null
                    && hidDevice.getConnectionState(activeDevice) == BluetoothProfile.STATE_CONNECTED) {
                connected = true;
                break;
            }
            Thread.sleep(150);
        }

        if (connected) {
            if (listener != null) listener.onStateChanged(State.CONNECTED, "Bluetooth HID · " + safeName(activeDevice));
        } else if (listener != null) {
            listener.onStateChanged(State.AWAITING_TV_APPROVAL,
                    "BT HID Advertising! Pair on TV or tap status to pick bonded TV");
        }
    }

    public Set<BluetoothDevice> getBondedDevices() {
        try {
            if (adapter == null) {
                BluetoothManager bm = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
                adapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
            }
            return adapter != null ? adapter.getBondedDevices() : Collections.emptySet();
        } catch (SecurityException e) {
            return Collections.emptySet();
        }
    }

    @Override
    public void disconnect() {
        connected = false;
        try {
            if (hidDevice != null) {
                if (activeDevice != null) hidDevice.disconnect(activeDevice);
                hidDevice.unregisterApp();
                if (adapter != null) adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hidDevice);
            }
        } catch (Exception ignored) {}
        hidDevice = null;
        appRegistered = false;
    }

    @Override
    public boolean isConnected() {
        return connected && hidDevice != null && activeDevice != null;
    }

    private void ensureReady() throws Exception {
        if (!isConnected()) {
            throw new Exception("Bluetooth HID not connected to TV yet — tap status bar to pair/connect");
        }
    }

    private void sendAction(HidReportHelper.HidAction act, int holdMs) throws Exception {
        ensureReady();
        if (act == null) return;
        if (act.reportId == HidReportHelper.REPORT_ID_KBD) {
            hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_KBD,
                    HidReportHelper.buildKbdReport(act.modifier, act.code));
            Thread.sleep(holdMs);
            hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_KBD, new byte[8]);
        } else {
            hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_CONSUMER,
                    HidReportHelper.buildConsumerReport(act.code));
            Thread.sleep(holdMs);
            hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_CONSUMER, new byte[2]);
        }
    }

    @Override
    public void sendKey(int keyCode) throws Exception {
        sendAction(HidReportHelper.mapAndroidKeyCode(keyCode), 28);
    }

    @Override
    public void sendKeyLong(int keyCode) throws Exception {
        sendAction(HidReportHelper.mapAndroidKeyCode(keyCode), 550);
    }

    @Override
    public void sendKeyDown(int keyCode) throws Exception {
        ensureReady();
        HidReportHelper.HidAction act = HidReportHelper.mapAndroidKeyCode(keyCode);
        if (act == null) return;
        if (act.reportId == HidReportHelper.REPORT_ID_KBD) {
            hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_KBD,
                    HidReportHelper.buildKbdReport(act.modifier, act.code));
        } else {
            hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_CONSUMER,
                    HidReportHelper.buildConsumerReport(act.code));
        }
    }

    @Override
    public void sendKeyUp(int keyCode) throws Exception {
        ensureReady();
        HidReportHelper.HidAction act = HidReportHelper.mapAndroidKeyCode(keyCode);
        if (act == null) return;
        if (act.reportId == HidReportHelper.REPORT_ID_KBD) {
            hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_KBD, new byte[8]);
        } else {
            hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_CONSUMER, new byte[2]);
        }
    }

    @Override
    public void sendDels(int count) throws Exception {
        ensureReady();
        for (int i = 0; i < count; i++) {
            hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_KBD,
                    HidReportHelper.buildKbdReport(0, 0x2A));
            Thread.sleep(16);
            hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_KBD, new byte[8]);
            Thread.sleep(16);
        }
    }

    @Override
    public void sendText(String text, boolean pressEnter) throws Exception {
        ensureReady();
        if (text != null) {
            for (int i = 0; i < text.length(); i++) {
                int[] pair = HidReportHelper.asciiToKey(text.charAt(i));
                if (pair != null) {
                    hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_KBD,
                            HidReportHelper.buildKbdReport(pair[0], pair[1]));
                    Thread.sleep(18);
                    hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_KBD, new byte[8]);
                    Thread.sleep(18);
                }
            }
        }
        if (pressEnter) {
            sendKey(66);
        }
    }

    @Override
    public void sendMouseMove(float dx, float dy) throws Exception {
        ensureReady();
        hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_MOUSE,
                HidReportHelper.buildMouseReport(0, Math.round(dx), Math.round(dy), 0));
    }

    @Override
    public void sendMouseClick() throws Exception {
        ensureReady();
        hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_MOUSE,
                HidReportHelper.buildMouseReport(1, 0, 0, 0));
        Thread.sleep(25);
        hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_MOUSE, new byte[4]);
    }

    @Override
    public void sendMouseScroll(float vscroll) throws Exception {
        ensureReady();
        hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_MOUSE,
                HidReportHelper.buildMouseReport(0, 0, 0, Math.round(vscroll)));
    }

    @Override
    public void sendMouseAbs(float x, float y) throws Exception {}

    @Override
    public void sendMouseAbsClick(float x, float y) throws Exception {
        sendMouseClick();
    }

    @Override
    public void sendMouseDown(float x, float y) throws Exception {
        ensureReady();
        hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_MOUSE,
                HidReportHelper.buildMouseReport(1, 0, 0, 0));
    }

    @Override
    public void sendMouseUp() throws Exception {
        ensureReady();
        hidDevice.sendReport(activeDevice, HidReportHelper.REPORT_ID_MOUSE, new byte[4]);
    }

    @Override
    public void sendTouchDown(float x, float y) throws Exception {
        throw new Exception("Touchscreen coordinates require Wi-Fi ADB mode (use Mouse or D-Pad over Bluetooth)");
    }

    @Override public void sendTouchMove(float x, float y) throws Exception {}
    @Override public void sendTouchUp(float x, float y) throws Exception {}
    @Override public void sendTouchCancel(float x, float y) throws Exception {}

    @Override
    public void execShellAsync(String command) throws Exception {
        if (command.contains("SHOW_HUD")) {
            sendKeyLong(3); // Long-press Home opens Fire TV HUD!
        } else {
            throw new Exception("Shell commands require Wi-Fi ADB mode (Bluetooth HID acts as hardware remote)");
        }
    }

    @Override
    public String execShellSync(String command) throws Exception {
        execShellAsync(command);
        return "";
    }

    @Override
    public byte[] screencap() throws Exception {
        throw new Exception("Live TV Screenshot requires Wi-Fi ADB mode");
    }

    @Override
    public List<AppEntry> listApps() throws Exception {
        return Collections.emptyList();
    }

    @Override
    public long ping() throws Exception {
        return isConnected() ? 1L : -1L;
    }
}

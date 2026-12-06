package com.couchdeck.remote;

import java.util.List;

public interface RemoteTransport {
    enum State {
        DISCONNECTED,
        CONNECTING,
        AWAITING_TV_APPROVAL,
        CONNECTED,
        ERROR
    }

    class AppEntry {
        public final String packageName;
        public final String component;
        public final String label;

        public AppEntry(String packageName, String component, String label) {
            this.packageName = packageName;
            this.component = component;
            this.label = label;
        }
    }

    interface StatusListener {
        void onStateChanged(State state, String message);
    }

    void connect() throws Exception;
    void disconnect();
    boolean isConnected();

    void sendKey(int keyCode) throws Exception;
    void sendKeyLong(int keyCode) throws Exception;
    void sendKeyDown(int keyCode) throws Exception;
    void sendKeyUp(int keyCode) throws Exception;
    void sendDels(int count) throws Exception;

    void sendText(String text, boolean pressEnter) throws Exception;
    void sendMouseMove(float dx, float dy) throws Exception;
    void sendMouseClick() throws Exception;
    void sendMouseScroll(float vscroll) throws Exception;
    void sendMouseAbs(float x, float y) throws Exception;
    void sendMouseAbsClick(float x, float y) throws Exception;
    void sendMouseDown(float x, float y) throws Exception;
    void sendMouseUp() throws Exception;

    void sendTouchDown(float x, float y) throws Exception;
    void sendTouchMove(float x, float y) throws Exception;
    void sendTouchUp(float x, float y) throws Exception;
    void sendTouchCancel(float x, float y) throws Exception;

    void execShellAsync(String command) throws Exception;
    String execShellSync(String command) throws Exception;
    byte[] screencap() throws Exception;
    List<AppEntry> listApps() throws Exception;
    long ping() throws Exception;
}

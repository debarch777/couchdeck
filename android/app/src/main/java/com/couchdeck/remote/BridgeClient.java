package com.couchdeck.remote;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class BridgeClient implements RemoteTransport {
    private final String baseUrl;
    private final StatusListener listener;
    private volatile boolean connected = false;

    public BridgeClient(String baseUrl, StatusListener listener) {
        String clean = baseUrl.trim();
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            clean = "http://" + clean;
        }
        if (clean.endsWith("/")) clean = clean.substring(0, clean.length() - 1);
        this.baseUrl = clean;
        this.listener = listener;
    }

    @Override
    public void connect() throws Exception {
        if (listener != null) listener.onStateChanged(State.CONNECTING, "Connecting to Bridge " + baseUrl);
        JSONObject st = new JSONObject(getText("/api/status"));
        if (!st.optBoolean("connected", false)) {
            connected = false;
            String err = st.optString("error", "Fire Stick not connected on bridge");
            if (listener != null) listener.onStateChanged(State.ERROR, err);
            throw new Exception(err);
        }
        connected = true;
        if (listener != null) listener.onStateChanged(State.CONNECTED, "Laptop Bridge · " + st.optString("target"));
    }

    @Override
    public void disconnect() {
        connected = false;
        if (listener != null) listener.onStateChanged(State.DISCONNECTED, "Disconnected");
    }

    @Override
    public boolean isConnected() {
        return connected;
    }

    @Override
    public void sendKey(int keyCode) throws Exception {
        postJson("/api/key", new JSONObject().put("code", keyCode));
    }

    @Override
    public void sendKeyLong(int keyCode) throws Exception {
        postJson("/api/key", new JSONObject().put("code", keyCode).put("long", true));
    }

    @Override
    public void sendKeyDown(int keyCode) throws Exception {
        postJson("/api/key", new JSONObject().put("code", keyCode).put("action", "down"));
    }

    @Override
    public void sendKeyUp(int keyCode) throws Exception {
        postJson("/api/key", new JSONObject().put("code", keyCode).put("action", "up"));
    }

    @Override
    public void sendDels(int count) throws Exception {
        if (count >= 30) {
            postJson("/api/macro", new JSONObject().put("name", "clear_field"));
        } else {
            for (int i = 0; i < count; i++) sendKey(67);
        }
    }

    @Override
    public void sendText(String text, boolean pressEnter) throws Exception {
        postJson("/api/text", new JSONObject().put("text", text).put("enter", pressEnter));
    }

    @Override
    public void sendMouseMove(float dx, float dy) throws Exception {
        postJson("/api/mouse", new JSONObject().put("dx", dx).put("dy", dy));
    }

    @Override
    public void sendMouseClick() throws Exception {
        postJson("/api/mouse", new JSONObject().put("click", true));
    }

    @Override
    public void sendMouseScroll(float vscroll) throws Exception {
        postJson("/api/mouse", new JSONObject().put("scroll", vscroll));
    }

    @Override
    public void sendMouseAbs(float x, float y) throws Exception {
        postJson("/api/mouse", new JSONObject().put("abs_x", x).put("abs_y", y));
    }

    @Override
    public void sendMouseAbsClick(float x, float y) throws Exception {
        postJson("/api/mouse", new JSONObject().put("abs_x", x).put("abs_y", y).put("abs_click", true));
    }

    @Override
    public void sendMouseDown(float x, float y) throws Exception {
        postJson("/api/mouse", new JSONObject().put("abs_x", x).put("abs_y", y).put("btn_down", true));
    }

    @Override
    public void sendMouseUp() throws Exception {
        postJson("/api/mouse", new JSONObject().put("btn_up", true));
    }

    @Override
    public void sendTouchDown(float x, float y) throws Exception {
        postJson("/api/touch", new JSONObject().put("action", "down").put("x", x).put("y", y));
    }

    @Override
    public void sendTouchMove(float x, float y) throws Exception {
        postJson("/api/touch", new JSONObject().put("action", "move").put("x", x).put("y", y));
    }

    @Override
    public void sendTouchUp(float x, float y) throws Exception {
        postJson("/api/touch", new JSONObject().put("action", "up").put("x", x).put("y", y));
    }

    @Override
    public void sendTouchCancel(float x, float y) throws Exception {
        postJson("/api/touch", new JSONObject().put("action", "cancel").put("x", x).put("y", y));
    }

    @Override
    public void execShellAsync(String command) throws Exception {
        if (command.contains("SHOW_HUD")) {
            postJson("/api/macro", new JSONObject().put("name", "hud"));
        } else if (command.contains("WIFI_SETTINGS")) {
            postJson("/api/macro", new JSONObject().put("name", "wifi_settings"));
        } else if (command.contains("DISPLAY_SETTINGS")) {
            postJson("/api/macro", new JSONObject().put("name", "display_settings"));
        } else if (command.contains("android.settings.SETTINGS")) {
            postJson("/api/macro", new JSONObject().put("name", "settings"));
        } else if (command.contains("youtube.com/results")) {
            int idx = command.indexOf("search_query=");
            int end = command.indexOf('\'', idx);
            if (idx > 0 && end > idx) {
                String q = java.net.URLDecoder.decode(command.substring(idx + 13, end), "UTF-8");
                postJson("/api/macro", new JSONObject().put("name", "youtube_search").put("query", q));
            }
        } else if (command.startsWith("am force-stop ")) {
            int i1 = command.indexOf('\'');
            int i2 = command.lastIndexOf('\'');
            if (i1 >= 0 && i2 > i1) {
                postJson("/api/macro", new JSONObject().put("name", "force_stop").put("query", command.substring(i1 + 1, i2)));
            }
        } else if (command.contains("APPLICATION_DETAILS_SETTINGS")) {
            int i1 = command.indexOf("package:");
            int i2 = command.lastIndexOf('\'');
            if (i1 >= 0 && i2 > i1) {
                postJson("/api/macro", new JSONObject().put("name", "app_info").put("query", command.substring(i1 + 8, i2)));
            }
        } else if (command.equals("reboot")) {
            postJson("/api/macro", new JSONObject().put("name", "reboot"));
        } else if (command.contains("am start -n ")) {
            int i1 = command.indexOf('\'');
            int i2 = command.lastIndexOf('\'');
            if (i1 >= 0 && i2 > i1) {
                postJson("/api/launch", new JSONObject().put("component", command.substring(i1 + 1, i2)));
            }
        }
    }

    @Override
    public String execShellSync(String command) throws Exception {
        execShellAsync(command);
        return "";
    }

    @Override
    public byte[] screencap() throws Exception {
        return getBytes("/api/screenshot?t=" + System.currentTimeMillis());
    }

    @Override
    public List<AppEntry> listApps() throws Exception {
        JSONObject obj = new JSONObject(getText("/api/apps"));
        JSONArray arr = obj.getJSONArray("apps");
        List<AppEntry> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = arr.getJSONObject(i);
            out.add(new AppEntry(a.getString("package"), a.getString("component"), a.getString("label")));
        }
        return out;
    }

    @Override
    public long ping() throws Exception {
        long t0 = System.nanoTime();
        JSONObject st = new JSONObject(getText("/api/status"));
        if (!st.optBoolean("connected", false)) throw new Exception("Bridge disconnected");
        return (System.nanoTime() - t0) / 1_000_000L;
    }

    private String getText(String path) throws Exception {
        return new String(getBytes(path), StandardCharsets.UTF_8);
    }

    private byte[] getBytes(String path) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
        conn.setConnectTimeout(4000);
        conn.setReadTimeout(8000);
        int code = conn.getResponseCode();
        InputStream is = (code >= 400) ? conn.getErrorStream() : conn.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        if (is != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            is.close();
        }
        conn.disconnect();
        if (code >= 400) throw new Exception("HTTP " + code + ": " + bos.toString("UTF-8"));
        return bos.toByteArray();
    }

    private void postJson(String path, JSONObject body) throws Exception {
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(4000);
        conn.setReadTimeout(8000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream os = conn.getOutputStream()) {
            os.write(payload);
        }
        int code = conn.getResponseCode();
        conn.disconnect();
        if (code >= 400) throw new Exception("HTTP " + code);
    }
}

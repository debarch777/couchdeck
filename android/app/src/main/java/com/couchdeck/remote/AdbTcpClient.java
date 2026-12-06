package com.couchdeck.remote;

import android.content.Context;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class AdbTcpClient implements RemoteTransport {
    private static final int CMD_CNXN = 0x4e584e43;
    private static final int CMD_OPEN = 0x4e45504f;
    private static final int CMD_OKAY = 0x59414b4f;
    private static final int CMD_CLSE = 0x45534c43;
    private static final int CMD_WRTE = 0x45545257;
    private static final int CMD_AUTH = 0x48545541;

    private static final int ADB_VERSION = 0x01000000;
    private static final int MAX_DATA = 256 * 1024;
    private static final int AUTH_SIGNATURE = 2;
    private static final int AUTH_RSAPUBLICKEY = 3;

    private static final String DEX_REMOTE_PATH = "/data/local/tmp/fire_input.dex";

    private static final Map<String, String> FRIENDLY_NAMES = new HashMap<>();
    static {
        FRIENDLY_NAMES.put("com.amazon.tv.launcher", "Fire TV Home");
        FRIENDLY_NAMES.put("com.amazon.firetv.youtube", "YouTube");
        FRIENDLY_NAMES.put("com.lagradost.cloudstream3", "CloudStream");
        FRIENDLY_NAMES.put("org.xbmc.kodi", "Kodi");
        FRIENDLY_NAMES.put("org.videolan.vlc", "VLC");
        FRIENDLY_NAMES.put("com.mxtech.videoplayer.television", "MX Player TV");
        FRIENDLY_NAMES.put("com.jio.media.jiotvplus", "JioTV+ / Hotstar");
        FRIENDLY_NAMES.put("com.onemainstream.sonyliv.android", "SonyLIV");
        FRIENDLY_NAMES.put("tv.airtel.xstream.tvapp", "Airtel Xstream");
        FRIENDLY_NAMES.put("com.amazon.cloud9", "Silk Browser");
        FRIENDLY_NAMES.put("com.epicbose.browser", "Web Browser");
        FRIENDLY_NAMES.put("com.amazon.bueller.music", "Amazon Music");
        FRIENDLY_NAMES.put("ch.protonvpn.android", "Proton VPN");
        FRIENDLY_NAMES.put("com.esaba.downloader", "Downloader");
        FRIENDLY_NAMES.put("com.amazon.venezia", "Appstore");
        FRIENDLY_NAMES.put("com.amazon.avod", "Prime Video");
    }

    private final Context context;
    private final String host;
    private final int port;
    private final AdbKeyManager keyManager;
    private final StatusListener listener;

    private Socket socket;
    private InputStream sockIn;
    private OutputStream sockOut;
    private final Object writeLock = new Object();
    private final Object fireInputLock = new Object();

    private final AtomicInteger nextLocalId = new AtomicInteger(1);
    private final ConcurrentHashMap<Integer, AdbStream> streams = new ConcurrentHashMap<>();
    private volatile boolean connected = false;
    private volatile int peerMaxData = 4096;
    private Thread readerThread;
    private AdbStream fireInputStream;
    private final StringBuilder fireInputLineBuf = new StringBuilder();

    public AdbTcpClient(Context context, String host, int port, AdbKeyManager keyManager, StatusListener listener) {
        this.context = context.getApplicationContext();
        this.host = host;
        this.port = port;
        this.keyManager = keyManager;
        this.listener = listener;
    }

    private void notifyState(State state, String msg) {
        if (listener != null) listener.onStateChanged(state, msg);
    }

    @Override
    public synchronized void connect() throws Exception {
        connect(true);
    }

    public synchronized void connect(boolean startInputHelper) throws Exception {
        disconnect();
        notifyState(State.CONNECTING, "Connecting to " + host + ":" + port + "...");
        Socket s = new Socket();
        s.setTcpNoDelay(true);
        s.setKeepAlive(true);
        s.connect(new InetSocketAddress(host, port), 5000);
        s.setSoTimeout(8000);

        this.socket = s;
        this.sockIn = s.getInputStream();
        this.sockOut = s.getOutputStream();

        sendPacket(CMD_CNXN, ADB_VERSION, MAX_DATA, "host::\0".getBytes(StandardCharsets.UTF_8));

        boolean sentSig = false;
        boolean awaitingApproval = false;
        while (true) {
            AdbPacket pkt;
            try {
                pkt = readPacket(sockIn);
            } catch (java.net.SocketTimeoutException ste) {
                if (awaitingApproval) {
                    throw new IOException("TV approval timed out — tap to retry");
                }
                throw ste;
            }
            if (pkt.command == CMD_CNXN) {
                peerMaxData = Math.max(4096, Math.min(pkt.arg1, 64 * 1024));
                break;
            } else if (pkt.command == CMD_AUTH) {
                if (!sentSig) {
                    sentSig = true;
                    byte[] sig = keyManager.signToken(pkt.payload);
                    sendPacket(CMD_AUTH, AUTH_SIGNATURE, 0, sig);
                } else {
                    awaitingApproval = true;
                    notifyState(State.AWAITING_TV_APPROVAL,
                            "Approve USB Debugging on TV!\nKey MD5: " + keyManager.getMd5Fingerprint());
                    s.setSoTimeout(45000);
                    sendPacket(CMD_AUTH, AUTH_RSAPUBLICKEY, 0, keyManager.getAdbPublicPayload());
                }
            } else {
                throw new IOException("Unexpected ADB handshake command: 0x" + Integer.toHexString(pkt.command));
            }
        }

        s.setSoTimeout(0);
        connected = true;
        readerThread = new Thread(this::readLoop, "AdbReader");
        readerThread.setDaemon(true);
        readerThread.start();

        ensureFireInputDex();
        if (startInputHelper) {
            startFireInputStream();
            notifyState(State.CONNECTED, "Direct ADB · " + host + ":" + port);
        }
    }

    @Override
    public synchronized void disconnect() {
        connected = false;
        synchronized (fireInputLock) {
            if (fireInputStream != null) {
                fireInputStream.markClosed();
                fireInputStream = null;
            }
        }
        for (AdbStream st : streams.values()) {
            st.markClosed();
        }
        streams.clear();
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) {}
            socket = null;
        }
        if (readerThread != null) {
            readerThread.interrupt();
            readerThread = null;
        }
    }

    @Override
    public boolean isConnected() {
        return connected && socket != null && !socket.isClosed();
    }

    private void readLoop() {
        try {
            while (connected) {
                AdbPacket pkt = readPacket(sockIn);
                switch (pkt.command) {
                    case CMD_OKAY: {
                        AdbStream st = streams.get(pkt.arg1);
                        if (st != null) st.onOkay(pkt.arg0);
                        break;
                    }
                    case CMD_WRTE: {
                        AdbStream st = streams.get(pkt.arg1);
                        if (st != null) {
                            st.onData(pkt.payload);
                            sendPacket(CMD_OKAY, st.localId, pkt.arg0, null);
                        } else {
                            sendPacket(CMD_CLSE, pkt.arg1, pkt.arg0, null);
                        }
                        break;
                    }
                    case CMD_CLSE: {
                        AdbStream st = streams.remove(pkt.arg1);
                        if (st != null) st.markClosed();
                        break;
                    }
                    default:
                        break;
                }
            }
        } catch (Exception e) {
            if (connected) {
                connected = false;
                for (AdbStream st : streams.values()) st.markClosed();
                streams.clear();
                notifyState(State.ERROR, "Disconnected: " + e.getMessage());
            }
        }
    }

    private AdbStream openStream(String destination) throws Exception {
        if (!isConnected()) throw new IOException("Not connected");
        int localId = nextLocalId.getAndIncrement();
        AdbStream st = new AdbStream(localId);
        streams.put(localId, st);
        byte[] destBytes = (destination + "\0").getBytes(StandardCharsets.UTF_8);
        sendPacket(CMD_OPEN, localId, 0, destBytes);
        if (!st.awaitOpen(6000)) {
            streams.remove(localId);
            throw new IOException("Timeout opening ADB stream: " + destination);
        }
        return st;
    }

    private void ensureFireInputDex() throws Exception {
        byte[] dexBytes = readAsset("fire_input.dex");
        String lsOut = execShellSync("ls -l " + DEX_REMOTE_PATH + " 2>/dev/null || echo MISSING");
        if (lsOut.contains(String.valueOf(dexBytes.length)) && !lsOut.contains("MISSING")) {
            return;
        }
        String b64 = Base64.encodeToString(dexBytes, Base64.NO_WRAP);
        AdbStream st = openStream("shell:");
        try {
            StringBuilder script = new StringBuilder();
            script.append("base64 -d > ").append(DEX_REMOTE_PATH).append(" << 'EOF_FI'\n");
            for (int i = 0; i < b64.length(); i += 76) {
                script.append(b64, i, Math.min(b64.length(), i + 76)).append('\n');
            }
            script.append("EOF_FI\n");
            script.append("echo DEX_OK\nexit\n");
            st.write(script.toString().getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            long deadline = System.currentTimeMillis() + 12000;
            while (System.currentTimeMillis() < deadline) {
                byte[] chunk = st.incoming.poll(250, TimeUnit.MILLISECONDS);
                if (chunk != null) {
                    if (chunk.length > 0) bos.write(chunk);
                    String soFar = bos.toString("UTF-8");
                    if (soFar.contains("DEX_OK") || (st.closed && st.incoming.isEmpty())) break;
                } else if (st.closed) {
                    break;
                }
            }
            String res = bos.toString("UTF-8");
            if (!res.contains("DEX_OK")) {
                throw new IOException("Failed to deploy fire_input.dex: " + res);
            }
        } finally {
            streams.remove(st.localId);
            if (!st.closed && st.remoteId != 0) {
                try { sendPacket(CMD_CLSE, st.localId, st.remoteId, null); } catch (Exception ignored) {}
            }
            st.markClosed();
        }
    }

    private byte[] readAsset(String name) throws IOException {
        try (InputStream is = context.getAssets().open(name);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private void startFireInputStream() throws Exception {
        synchronized (fireInputLock) {
            if (fireInputStream != null && !fireInputStream.closed) return;
            fireInputLineBuf.setLength(0);
            fireInputStream = openStream("shell:CLASSPATH=" + DEX_REMOTE_PATH + " app_process /data/local/tmp FireInput");
            long deadline = System.currentTimeMillis() + 6000;
            while (System.currentTimeMillis() < deadline) {
                String line = readFireInputLine(2000);
                if (line != null && line.contains("READY")) {
                    return;
                }
            }
            throw new IOException("FireInput did not signal READY");
        }
    }

    private String readFireInputLine(long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            int idx = fireInputLineBuf.indexOf("\n");
            if (idx >= 0) {
                String line = fireInputLineBuf.substring(0, idx).replace("\r", "").trim();
                fireInputLineBuf.delete(0, idx + 1);
                if (!line.isEmpty()) return line;
                continue;
            }
            long rem = deadline - System.currentTimeMillis();
            if (rem <= 0) return null;
            byte[] chunk = fireInputStream.incoming.poll(rem, TimeUnit.MILLISECONDS);
            if (chunk == null) {
                if (fireInputStream.closed) throw new IOException("FireInput stream closed");
                return null;
            }
            if (chunk.length > 0) {
                fireInputLineBuf.append(new String(chunk, StandardCharsets.UTF_8));
            } else if (fireInputStream.closed) {
                throw new IOException("FireInput stream closed");
            }
        }
    }

    private String sendFireInput(String cmdLine) throws Exception {
        synchronized (fireInputLock) {
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    if (fireInputStream == null || fireInputStream.closed) {
                        startFireInputStream();
                    }
                    fireInputStream.write((cmdLine + "\n").getBytes(StandardCharsets.UTF_8));
                    String resp = readFireInputLine(4000);
                    if (resp == null) throw new IOException("Timeout waiting for FireInput response");
                    return resp;
                } catch (Exception e) {
                    if (fireInputStream != null) {
                        fireInputStream.markClosed();
                        fireInputStream = null;
                    }
                    if (attempt == 1) throw e;
                }
            }
            throw new IOException("FireInput failed");
        }
    }

    @Override
    public void sendKey(int keyCode) throws Exception {
        sendFireInput("K " + keyCode);
    }

    @Override
    public void sendKeyLong(int keyCode) throws Exception {
        sendFireInput("L " + keyCode);
    }

    @Override
    public void sendKeyDown(int keyCode) throws Exception {
        sendFireInput("D " + keyCode);
    }

    @Override
    public void sendKeyUp(int keyCode) throws Exception {
        sendFireInput("U " + keyCode);
    }

    @Override
    public void sendDels(int count) throws Exception {
        sendFireInput("DELS " + count);
    }

    @Override
    public void sendText(String text, boolean pressEnter) throws Exception {
        if (text != null && !text.isEmpty()) {
            String b64 = Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            sendFireInput("T " + b64);
        }
        if (pressEnter) {
            sendFireInput("K 66");
        }
    }

    @Override
    public void sendMouseMove(float dx, float dy) throws Exception {
        sendFireInput("M " + dx + " " + dy);
    }

    @Override
    public void sendMouseClick() throws Exception {
        sendFireInput("MC");
    }

    @Override
    public void sendMouseScroll(float vscroll) throws Exception {
        sendFireInput("MS " + vscroll);
    }

    @Override
    public void sendMouseAbs(float x, float y) throws Exception {
        sendFireInput("MA " + x + " " + y);
    }

    @Override
    public void sendMouseAbsClick(float x, float y) throws Exception {
        sendFireInput("MAC " + x + " " + y);
    }

    @Override
    public void sendMouseDown(float x, float y) throws Exception {
        sendFireInput("MD " + x + " " + y);
    }

    @Override
    public void sendMouseUp() throws Exception {
        sendFireInput("MU");
    }

    @Override
    public void sendTouchDown(float x, float y) throws Exception {
        sendFireInput("TD " + x + " " + y);
    }

    @Override
    public void sendTouchMove(float x, float y) throws Exception {
        sendFireInput("TM " + x + " " + y);
    }

    @Override
    public void sendTouchUp(float x, float y) throws Exception {
        sendFireInput("TU " + x + " " + y);
    }

    @Override
    public void sendTouchCancel(float x, float y) throws Exception {
        sendFireInput("TC " + x + " " + y);
    }

    @Override
    public void execShellAsync(String command) throws Exception {
        execShellSync(command);
    }

    @Override
    public String execShellSync(String command) throws Exception {
        byte[] raw = readStreamAll("shell:" + command, 12000);
        return new String(raw, StandardCharsets.UTF_8).replace("\r\n", "\n").trim();
    }

    public InputStream openExecInputStream(String execCommand) throws Exception {
        final AdbStream st = openStream("exec:" + execCommand);
        return new InputStream() {
            private byte[] cur = null;
            private int pos = 0;

            private boolean ensureChunk() throws IOException {
                while (cur == null || pos >= cur.length) {
                    if (st.closed && st.incoming.isEmpty()) return false;
                    try {
                        byte[] next = st.incoming.poll(250, TimeUnit.MILLISECONDS);
                        if (next == null) {
                            if (st.closed) return false;
                            continue;
                        }
                        if (next.length == 0 && st.closed) return false;
                        cur = next;
                        pos = 0;
                    } catch (InterruptedException e) {
                        throw new IOException("Stream interrupted");
                    }
                }
                return true;
            }

            @Override
            public int read() throws IOException {
                if (!ensureChunk()) return -1;
                return cur[pos++] & 0xFF;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (len == 0) return 0;
                if (!ensureChunk()) return -1;
                int avail = cur.length - pos;
                int n = Math.min(len, avail);
                System.arraycopy(cur, pos, b, off, n);
                pos += n;
                return n;
            }

            @Override
            public void close() {
                streams.remove(st.localId);
                if (!st.closed && st.remoteId != 0) {
                    try { sendPacket(CMD_CLSE, st.localId, st.remoteId, null); } catch (Exception ignored) {}
                }
                st.markClosed();
            }
        };
    }

    @Override
    public byte[] screencap() throws Exception {
        byte[] png = readStreamAll("exec:screencap -p", 12000);
        if (png.length > 100 && png[0] == (byte) 0x89 && png[1] == 0x50) {
            return png;
        }
        String b64 = execShellSync("screencap -p | base64 -w0");
        return Base64.decode(b64, Base64.DEFAULT);
    }

    private byte[] readStreamAll(String dest, long timeoutMs) throws Exception {
        AdbStream st = openStream(dest);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + timeoutMs;
        try {
            while (System.currentTimeMillis() < deadline) {
                byte[] chunk = st.incoming.poll(250, TimeUnit.MILLISECONDS);
                if (chunk != null) {
                    if (chunk.length > 0) bos.write(chunk);
                    if (st.closed && st.incoming.isEmpty()) break;
                } else if (st.closed) {
                    break;
                }
            }
        } finally {
            streams.remove(st.localId);
            if (!st.closed && st.remoteId != 0) {
                try { sendPacket(CMD_CLSE, st.localId, st.remoteId, null); } catch (Exception ignored) {}
            }
            st.markClosed();
        }
        return bos.toByteArray();
    }

    @Override
    public List<AppEntry> listApps() throws Exception {
        String raw = execShellSync(
                "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER; " +
                "echo '---'; " +
                "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
        );
        Set<String> seen = new HashSet<>();
        List<AppEntry> out = new ArrayList<>();
        for (String line : raw.split("\n")) {
            line = line.trim();
            if (line.contains("/") && !line.startsWith("Activity") && !line.contains(" ")) {
                int slash = line.indexOf('/');
                String pkg = line.substring(0, slash);
                if (seen.contains(pkg)) continue;
                seen.add(pkg);
                String label = FRIENDLY_NAMES.get(pkg);
                if (label == null) {
                    String[] parts = pkg.split("\\.");
                    String tail = parts[parts.length - 1].replace('_', ' ');
                    label = tail.isEmpty() ? pkg : Character.toUpperCase(tail.charAt(0)) + tail.substring(1);
                }
                out.add(new AppEntry(pkg, line, label));
            }
        }
        return out;
    }

    @Override
    public long ping() throws Exception {
        long t0 = System.nanoTime();
        String r = sendFireInput("PING");
        if (!"PONG".equals(r)) throw new IOException("Bad ping reply: " + r);
        return (System.nanoTime() - t0) / 1_000_000L;
    }

    private void sendPacket(int cmd, int arg0, int arg1, byte[] payload) throws IOException {
        int len = payload == null ? 0 : payload.length;
        int crc = 0;
        if (payload != null) {
            for (byte b : payload) crc += (b & 0xFF);
        }
        ByteBuffer hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        hdr.putInt(cmd);
        hdr.putInt(arg0);
        hdr.putInt(arg1);
        hdr.putInt(len);
        hdr.putInt(crc);
        hdr.putInt(cmd ^ 0xFFFFFFFF);

        synchronized (writeLock) {
            if (sockOut == null) throw new IOException("Socket closed");
            sockOut.write(hdr.array());
            if (payload != null && payload.length > 0) {
                sockOut.write(payload);
            }
            sockOut.flush();
        }
    }

    private static AdbPacket readPacket(InputStream in) throws IOException {
        byte[] hdrBytes = readExact(in, 24);
        ByteBuffer buf = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN);
        int cmd = buf.getInt();
        int arg0 = buf.getInt();
        int arg1 = buf.getInt();
        int len = buf.getInt();
        buf.getInt(); // crc
        int magic = buf.getInt();
        if (magic != (cmd ^ 0xFFFFFFFF)) {
            throw new IOException("Corrupt ADB header magic");
        }
        if (len < 0 || len > 1024 * 1024) {
            throw new IOException("Invalid ADB payload size: " + len);
        }
        byte[] payload = len > 0 ? readExact(in, len) : new byte[0];
        return new AdbPacket(cmd, arg0, arg1, payload);
    }

    private static byte[] readExact(InputStream in, int n) throws IOException {
        byte[] out = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(out, off, n - off);
            if (r < 0) throw new EOFException("ADB socket EOF");
            off += r;
        }
        return out;
    }

    private static class AdbPacket {
        final int command;
        final int arg0;
        final int arg1;
        final byte[] payload;

        AdbPacket(int command, int arg0, int arg1, byte[] payload) {
            this.command = command;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.payload = payload;
        }
    }

    private class AdbStream {
        final int localId;
        volatile int remoteId = 0;
        volatile boolean openReady = false;
        volatile boolean writeReady = false;
        volatile boolean closed = false;
        final Object stateLock = new Object();
        final BlockingQueue<byte[]> incoming = new LinkedBlockingQueue<>();

        AdbStream(int localId) {
            this.localId = localId;
        }

        void onOkay(int rId) {
            synchronized (stateLock) {
                if (!openReady) {
                    this.remoteId = rId;
                    this.openReady = true;
                }
                this.writeReady = true;
                stateLock.notifyAll();
            }
        }

        void onData(byte[] data) {
            incoming.offer(data);
        }

        void markClosed() {
            synchronized (stateLock) {
                closed = true;
                stateLock.notifyAll();
            }
            incoming.offer(new byte[0]);
        }

        boolean awaitOpen(long timeoutMs) throws InterruptedException {
            long end = System.currentTimeMillis() + timeoutMs;
            synchronized (stateLock) {
                while (!openReady && !closed) {
                    long rem = end - System.currentTimeMillis();
                    if (rem <= 0) return false;
                    stateLock.wait(rem);
                }
                return openReady && !closed;
            }
        }

        void write(byte[] data) throws Exception {
            int off = 0;
            int chunkMax = Math.min(peerMaxData, 16384);
            while (off < data.length) {
                synchronized (stateLock) {
                    long end = System.currentTimeMillis() + 5000;
                    while (!writeReady && !closed) {
                        long rem = end - System.currentTimeMillis();
                        if (rem <= 0) throw new IOException("ADB write flow-control timeout");
                        stateLock.wait(rem);
                    }
                    if (closed) throw new IOException("ADB stream closed");
                    writeReady = false;
                }
                int len = Math.min(chunkMax, data.length - off);
                byte[] slice = new byte[len];
                System.arraycopy(data, off, slice, 0, len);
                sendPacket(CMD_WRTE, localId, remoteId, slice);
                off += len;
            }
        }
    }
}

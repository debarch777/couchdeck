#!/usr/bin/env python3
import argparse
import base64
import json
import os
import shutil
import subprocess
import sys
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def find_adb():
    for candidate in (
        os.environ.get("ADB_BIN", ""),
        os.path.join(os.environ.get("ANDROID_HOME", ""), "platform-tools", "adb"),
        os.path.join(os.environ.get("ANDROID_SDK_ROOT", ""), "platform-tools", "adb"),
        os.path.expanduser("~/android-sdk/platform-tools/adb"),
        shutil.which("adb") or "",
    ):
        if candidate and os.path.exists(candidate):
            return candidate
    return "adb"


def discover_target(adb_bin: str) -> str:
    env_t = os.environ.get("FIRETV_TARGET", "").strip()
    if env_t:
        return env_t
    env = os.environ.copy()
    env["ADB_MDNS_OPENSCREEN"] = "1"
    try:
        out = subprocess.check_output([adb_bin, "devices"], stderr=subprocess.STDOUT, text=True, timeout=4, env=env)
        for line in out.splitlines()[1:]:
            parts = line.split()
            if len(parts) >= 2 and parts[1] == "device" and ":5555" in parts[0]:
                return parts[0]
        mdns = subprocess.check_output([adb_bin, "mdns", "services"], stderr=subprocess.STDOUT, text=True, timeout=4, env=env)
        for line in mdns.splitlines():
            if "_adb._tcp" in line:
                for tok in line.split():
                    if ":5555" in tok:
                        return tok
    except Exception:
        pass
    return ""


ADB_BIN = find_adb()
DEFAULT_TARGET = discover_target(ADB_BIN)
DEX_LOCAL = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "helper", "fire_input.dex"))
DEX_REMOTE = "/data/local/tmp/fire_input.dex"
PORT = int(os.environ.get("COUCHDECK_PORT", os.environ.get("FIRE_REMOTE_PORT", "8765")))

FRIENDLY_NAMES = {
    "com.amazon.tv.launcher": "Fire TV Home",
    "com.amazon.firetv.youtube": "YouTube",
    "com.lagradost.cloudstream3": "CloudStream",
    "org.xbmc.kodi": "Kodi",
    "org.videolan.vlc": "VLC",
    "com.mxtech.videoplayer.television": "MX Player TV",
    "com.jio.media.jiotvplus": "JioTV+ / Hotstar",
    "com.onemainstream.sonyliv.android": "SonyLIV",
    "tv.airtel.xstream.tvapp": "Airtel Xstream",
    "com.amazon.cloud9": "Silk Browser",
    "com.epicbose.browser": "Web Browser",
    "com.amazon.bueller.music": "Amazon Music",
    "ch.protonvpn.android": "Proton VPN",
    "com.esaba.downloader": "Downloader",
    "com.amazon.venezia": "Appstore",
    "com.amazon.avod": "Prime Video",
}


class FireStickBridge:
    def __init__(self, target: str):
        self.target = target
        self.lock = threading.Lock()
        self.proc = None
        self.last_error = ""

    def _run_adb(self, args, timeout=10, binary=False):
        cmd = [ADB_BIN, "-s", self.target] + args
        return subprocess.run(
            cmd,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=timeout,
            text=not binary,
        )

    def ensure_connected(self):
        if not self.target:
            self.target = discover_target(ADB_BIN)
        if not self.target:
            self.last_error = "No TV found. Set FIRETV_TARGET=IP:5555 or pass --target IP:5555"
            return False
        env = os.environ.copy()
        env["ADB_MDNS_OPENSCREEN"] = "1"
        res = subprocess.run(
            [ADB_BIN, "connect", self.target],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=6,
            text=True,
            env=env,
        )
        out = (res.stdout + res.stderr).strip()
        if "connected" not in out.lower() and "already" not in out.lower():
            self.last_error = out
            return False
        return True

    def ensure_dex(self):
        chk = self._run_adb(["shell", f"ls -l {DEX_REMOTE}"], timeout=5)
        if chk.returncode == 0 and str(os.path.getsize(DEX_LOCAL)) in chk.stdout:
            return True
        push = self._run_adb(["push", DEX_LOCAL, DEX_REMOTE], timeout=10)
        return push.returncode == 0

    def _start_pipe_locked(self):
        self._close_pipe_locked()
        if not self.ensure_connected():
            raise RuntimeError(f"Cannot connect to {self.target}: {self.last_error}")
        self.ensure_dex()
        cmd = [
            ADB_BIN,
            "-s",
            self.target,
            "shell",
            f"CLASSPATH={DEX_REMOTE} app_process /data/local/tmp FireInput",
        ]
        self.proc = subprocess.Popen(
            cmd,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            bufsize=1,
        )
        deadline = time.time() + 5.0
        while time.time() < deadline:
            line = self.proc.stdout.readline()
            if line and line.strip() == "READY":
                self.last_error = ""
                return
            if self.proc.poll() is not None:
                err = self.proc.stderr.read() if self.proc.stderr else ""
                raise RuntimeError(f"FireInput exited early: {err}")
        raise RuntimeError("Timed out waiting for FireInput READY")

    def _close_pipe_locked(self):
        if self.proc is not None:
            try:
                self.proc.kill()
            except Exception:
                pass
            self.proc = None

    def send_cmd(self, cmd_line: str) -> str:
        with self.lock:
            for attempt in range(2):
                try:
                    if self.proc is None or self.proc.poll() is not None:
                        self._start_pipe_locked()
                    self.proc.stdin.write(cmd_line.strip() + "\n")
                    self.proc.stdin.flush()
                    resp = self.proc.stdout.readline().strip()
                    if not resp:
                        raise RuntimeError("Empty response from FireInput pipe")
                    self.last_error = ""
                    return resp
                except Exception as e:
                    self.last_error = str(e)
                    self._close_pipe_locked()
                    if attempt == 1:
                        raise

    def send_text(self, text: str, press_enter: bool = False):
        if text:
            b64 = base64.b64encode(text.encode("utf-8")).decode("ascii")
            self.send_cmd(f"T {b64}")
        if press_enter:
            self.send_cmd("K 66")

    def shell(self, shell_cmd: str, timeout=8) -> str:
        res = self._run_adb(["shell", shell_cmd], timeout=timeout)
        return (res.stdout or res.stderr or "").strip()

    def screencap(self) -> bytes:
        res = self._run_adb(["exec-out", "screencap", "-p"], timeout=8, binary=True)
        if res.returncode != 0 or not res.stdout:
            raise RuntimeError("screencap failed")
        return res.stdout

    def list_apps(self):
        raw = self.shell(
            "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER; "
            "echo '---'; "
            "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
        )
        seen_pkgs = set()
        apps = []
        for line in raw.splitlines():
            line = line.strip()
            if "/" in line and not line.startswith("Activity") and " " not in line:
                pkg = line.split("/", 1)[0]
                if pkg in seen_pkgs:
                    continue
                seen_pkgs.add(pkg)
                label = FRIENDLY_NAMES.get(pkg)
                if not label:
                    tail = pkg.split(".")[-1]
                    label = tail.replace("_", " ").title()
                apps.append({"package": pkg, "component": line, "label": label})
        return apps


BRIDGE = FireStickBridge(DEFAULT_TARGET)

HTML_PAGE = r"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0" />
<title>Fire TV Remote — Control Center</title>
<style>
  :root {
    --bg: #0b0e14;
    --panel: #131926;
    --card: #1b2333;
    --card-hi: #243047;
    --accent: #38bdf8;
    --accent2: #f97316;
    --ok: #22c55e;
    --danger: #ef4444;
    --text: #f1f5f9;
    --muted: #94a3b8;
    --border: rgba(255,255,255,0.08);
  }
  * { box-sizing: border-box; user-select: none; }
  body {
    margin: 0; font-family: system-ui, -apple-system, Segoe UI, Roboto, sans-serif;
    background: radial-gradient(circle at top, #141e33, var(--bg) 60%);
    color: var(--text); min-height: 100vh; padding: 16px;
  }
  .wrap { max-width: 1100px; margin: 0 auto; display: grid; grid-template-columns: 380px 1fr; gap: 18px; }
  @media (max-width: 860px) { .wrap { grid-template-columns: 1fr; } }
  .panel {
    background: rgba(19, 25, 38, 0.92); border: 1px solid var(--border);
    border-radius: 24px; padding: 18px; box-shadow: 0 20px 50px rgba(0,0,0,0.45);
  }
  .header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 14px; }
  .title { font-weight: 700; font-size: 18px; letter-spacing: 0.3px; }
  .status {
    font-size: 12px; padding: 5px 10px; border-radius: 999px;
    background: rgba(34,197,94,0.15); color: #86efac; border: 1px solid rgba(34,197,94,0.3);
  }
  .status.err { background: rgba(239,68,68,0.15); color: #fca5a5; border-color: rgba(239,68,68,0.3); }
  button {
    border: 1px solid var(--border); background: var(--card); color: var(--text);
    border-radius: 14px; padding: 11px 12px; font-size: 14px; font-weight: 600;
    cursor: pointer; transition: transform 0.08s ease, background 0.15s ease;
  }
  button:hover { background: var(--card-hi); }
  button:active { transform: scale(0.95); }
  .btn-danger { background: rgba(239,68,68,0.16); color: #fca5a5; }
  .btn-accent { background: linear-gradient(135deg, #0ea5e9, #2563eb); border: none; color: #fff; }
  .btn-voice { background: linear-gradient(135deg, #f97316, #ea580c); border: none; color: #fff; }
  .btn-voice.listening { animation: pulse 1.1s infinite; }
  @keyframes pulse { 0% { box-shadow: 0 0 0 0 rgba(249,115,22,0.6);} 70% { box-shadow: 0 0 0 14px rgba(249,115,22,0);} 100% { box-shadow: 0 0 0 0 rgba(249,115,22,0);} }
  .row { display: flex; gap: 10px; margin-bottom: 12px; }
  .row > * { flex: 1; }
  .dpad {
    position: relative; width: 240px; height: 240px; margin: 14px auto;
    border-radius: 50%; background: radial-gradient(circle, #1e293b, #111827);
    border: 1px solid rgba(255,255,255,0.1); box-shadow: inset 0 0 30px rgba(0,0,0,0.5);
  }
  .dpad button { position: absolute; border-radius: 16px; background: rgba(255,255,255,0.06); }
  .d-up { top: 12px; left: 50%; transform: translateX(-50%); width: 72px; height: 52px; }
  .d-down { bottom: 12px; left: 50%; transform: translateX(-50%); width: 72px; height: 52px; }
  .d-left { left: 12px; top: 50%; transform: translateY(-50%); width: 52px; height: 72px; }
  .d-right { right: 12px; top: 50%; transform: translateY(-50%); width: 52px; height: 72px; }
  .d-ok {
    left: 50%; top: 50%; transform: translate(-50%, -50%);
    width: 84px; height: 84px; border-radius: 50% !important;
    background: linear-gradient(135deg, #38bdf8, #2563eb) !important; font-size: 16px;
  }
  .d-up:active { transform: translateX(-50%) scale(0.95); }
  .d-down:active { transform: translateX(-50%) scale(0.95); }
  .d-left:active { transform: translateY(-50%) scale(0.95); }
  .d-right:active { transform: translateY(-50%) scale(0.95); }
  .d-ok:active { transform: translate(-50%, -50%) scale(0.94); }
  .section-title { font-size: 12px; text-transform: uppercase; letter-spacing: 0.9px; color: var(--muted); margin: 14px 0 8px; }
  input[type=text], textarea {
    width: 100%; background: #0d131f; color: var(--text); border: 1px solid var(--border);
    border-radius: 12px; padding: 11px 12px; font-size: 14px; outline: none; user-select: text;
  }
  input[type=text]:focus { border-color: var(--accent); }
  .trackpad {
    height: 150px; border-radius: 18px; background: #0d131f; border: 1px dashed rgba(56,189,248,0.35);
    display: flex; align-items: center; justify-content: center; color: var(--muted); font-size: 13px;
    touch-action: none; cursor: crosshair;
  }
  .apps-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(135px, 1fr)); gap: 10px; }
  .app-btn { text-align: left; padding: 12px; display: flex; flex-direction: column; gap: 3px; }
  .app-pkg { font-size: 10px; color: var(--muted); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .screen-box {
    margin-top: 10px; background: #000; border-radius: 14px; overflow: hidden; border: 1px solid var(--border);
    min-height: 180px; display: flex; align-items: center; justify-content: center;
  }
  .screen-box img { width: 100%; display: block; }
  .hint { font-size: 12px; color: var(--muted); margin-top: 6px; }
</style>
</head>
<body>
<div class="wrap">
  <div class="panel">
    <div class="header">
      <div class="title">Fire TV Remote</div>
      <div id="statusBadge" class="status">Connecting...</div>
    </div>

    <div class="row">
      <button class="btn-danger" onclick="sendKey(224)">Wake</button>
      <button class="btn-danger" onclick="sendKey(223)">Sleep</button>
      <button onclick="macro('hud')">Quick HUD</button>
      <button onclick="macro('settings')">Settings</button>
    </div>

    <div class="dpad">
      <button class="d-up" onclick="sendKey(19)">▲</button>
      <button class="d-left" onclick="sendKey(21)">◀</button>
      <button class="d-ok" onclick="sendKey(23)">OK</button>
      <button class="d-right" onclick="sendKey(22)">▶</button>
      <button class="d-down" onclick="sendKey(20)">▼</button>
    </div>

    <div class="row">
      <button onclick="sendKey(4)">Back</button>
      <button onclick="sendKey(3)">Home</button>
      <button onclick="sendKey(82)">Menu</button>
    </div>

    <div class="section-title">Media Playback</div>
    <div class="row">
      <button onclick="sendKey(88)">⏮</button>
      <button onclick="sendKey(89)">⏪</button>
      <button class="btn-accent" onclick="sendKey(85)">⏯ Play/Pause</button>
      <button onclick="sendKey(90)">⏩</button>
      <button onclick="sendKey(87)">⏭</button>
    </div>

    <div class="section-title">Volume &amp; TV</div>
    <div class="row">
      <button onclick="sendKey(25)">Vol −</button>
      <button onclick="sendKey(164)">Mute</button>
      <button onclick="sendKey(24)">Vol +</button>
    </div>

    <div class="hint">Tip: Arrow keys, Enter, Backspace &amp; Esc on your laptop keyboard work directly when not typing in the box below!</div>
  </div>

  <div class="panel">
    <div class="section-title" style="margin-top:0">Keyboard, Live Typing &amp; Voice Search</div>
    <div class="row">
      <input id="textInput" type="text" placeholder="Type text for Fire TV (or dictate)..." onkeydown="if(event.key==='Enter'){sendText(true);}" />
      <button class="btn-accent" style="flex:0 0 auto" onclick="sendText(false)">Send</button>
      <button class="btn-accent" style="flex:0 0 auto" onclick="sendText(true)">Send+Enter</button>
      <button id="voiceBtn" class="btn-voice" style="flex:0 0 auto" onclick="toggleVoice()">🎤 Voice</button>
    </div>
    <div class="row">
      <button onclick="sendKey(67)">Backspace</button>
      <button onclick="sendKey(66)">Enter</button>
      <button onclick="macro('clear_field')">Clear Field</button>
      <button onclick="fireSearch()">🔍 Search Fire TV</button>
    </div>

    <div class="section-title">Mouse / Trackpad (Drag to move cursor, Click to tap, Right-click = Back)</div>
    <div id="trackpad" class="trackpad">Drag here to move Fire TV mouse cursor · Click to Left-Click</div>

    <div class="section-title">Installed Fire TV Apps</div>
    <div id="appsGrid" class="apps-grid">Loading apps...</div>

    <div class="section-title" style="display:flex;justify-content:space-between;align-items:center">
      <span>Live TV Screen Preview</span>
      <button style="padding:5px 10px;font-size:12px" onclick="refreshScreen()">Refresh Screen</button>
    </div>
    <div class="screen-box">
      <img id="screenImg" alt="Click Refresh Screen to capture TV" />
    </div>
  </div>
</div>

<script>
async function api(path, body) {
  const opts = body !== undefined ? {
    method: 'POST',
    headers: {'Content-Type': 'application/json'},
    body: JSON.stringify(body)
  } : {};
  const r = await fetch(path, opts);
  return r.json();
}

async function sendKey(code, longPress=false) {
  await api('/api/key', {code, long: longPress});
}

async function sendText(enter) {
  const el = document.getElementById('textInput');
  const text = el.value;
  if (!text && !enter) return;
  await api('/api/text', {text, enter});
  if (enter) el.value = '';
}

async function macro(name, query='') {
  await api('/api/macro', {name, query});
}

async function fireSearch() {
  const q = document.getElementById('textInput').value.trim();
  await macro('fire_search', q);
}

let recognition = null;
function toggleVoice() {
  const btn = document.getElementById('voiceBtn');
  const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
  if (!SR) { alert('Web Speech API not supported in this browser; use the Phone app mic or type above.'); return; }
  if (recognition) { recognition.stop(); recognition = null; btn.classList.remove('listening'); return; }
  recognition = new SR();
  recognition.lang = 'en-US';
  recognition.interimResults = false;
  btn.classList.add('listening');
  recognition.onresult = async (ev) => {
    const txt = ev.results[0][0].transcript;
    document.getElementById('textInput').value = txt;
    await api('/api/text', {text: txt, enter: false});
  };
  recognition.onend = () => { recognition = null; btn.classList.remove('listening'); };
  recognition.onerror = () => { recognition = null; btn.classList.remove('listening'); };
  recognition.start();
}

// Trackpad mouse cursor
const tp = document.getElementById('trackpad');
let dragging = false, lx = 0, ly = 0, moved = false, pendDx = 0, pendDy = 0, sendTimer = null;
tp.addEventListener('pointerdown', (e) => {
  if (e.button === 2) { sendKey(4); return; }
  dragging = true; moved = false; lx = e.clientX; ly = e.clientY;
  tp.setPointerCapture(e.pointerId);
});
tp.addEventListener('pointermove', (e) => {
  if (!dragging) return;
  const dx = (e.clientX - lx) * 2.2;
  const dy = (e.clientY - ly) * 2.2;
  lx = e.clientX; ly = e.clientY;
  if (Math.abs(dx) > 1 || Math.abs(dy) > 1) moved = true;
  pendDx += dx; pendDy += dy;
  if (!sendTimer) {
    sendTimer = setTimeout(async () => {
      const mx = Math.round(pendDx), my = Math.round(pendDy);
      pendDx = 0; pendDy = 0; sendTimer = null;
      if (mx !== 0 || my !== 0) await api('/api/mouse', {dx: mx, dy: my});
    }, 35);
  }
});
tp.addEventListener('pointerup', async () => {
  if (!dragging) return;
  dragging = false;
  if (!moved) await api('/api/mouse', {click: true});
});
tp.addEventListener('contextmenu', e => e.preventDefault());

// Laptop keyboard shortcuts when not focused on text input
document.addEventListener('keydown', (e) => {
  if (document.activeElement && document.activeElement.tagName === 'INPUT') return;
  const map = {ArrowUp:19, ArrowDown:20, ArrowLeft:21, ArrowRight:22, Enter:23, Escape:4, Backspace:67, ' ':85};
  if (map[e.key]) { e.preventDefault(); sendKey(map[e.key]); }
});

async function refreshScreen() {
  const img = document.getElementById('screenImg');
  img.src = '/api/screenshot?t=' + Date.now();
}

async function loadStatusAndApps() {
  try {
    const st = await api('/api/status');
    const b = document.getElementById('statusBadge');
    if (st.connected) {
      b.textContent = 'Connected · ' + st.target;
      b.className = 'status';
    } else {
      b.textContent = 'Error: ' + (st.error || 'Disconnected');
      b.className = 'status err';
    }
  } catch (e) {}
  try {
    const data = await api('/api/apps');
    const grid = document.getElementById('appsGrid');
    grid.innerHTML = '';
    for (const app of (data.apps || [])) {
      const btn = document.createElement('button');
      btn.className = 'app-btn';
      btn.innerHTML = `<span>${app.label}</span><span class="app-pkg">${app.package}</span>`;
      btn.onclick = () => api('/api/launch', {component: app.component});
      grid.appendChild(btn);
    }
  } catch (e) {}
}

loadStatusAndApps();
setInterval(async () => {
  try {
    const st = await api('/api/status');
    const b = document.getElementById('statusBadge');
    b.textContent = st.connected ? ('Connected · ' + st.target) : ('Disconnected');
    b.className = st.connected ? 'status' : 'status err';
  } catch (e) {}
}, 8000);
</script>
</body>
</html>
"""


class RemoteHandler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        pass

    def _send_json(self, obj, status=200):
        raw = json.dumps(obj).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(raw)

    def _read_json(self):
        n = int(self.headers.get("Content-Length", "0"))
        if n <= 0:
            return {}
        return json.loads(self.rfile.read(n).decode("utf-8"))

    def do_OPTIONS(self):
        self.send_response(204)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type")
        self.end_headers()

    def do_GET(self):
        path = urllib.parse.urlparse(self.path).path
        try:
            if path == "/":
                raw = HTML_PAGE.encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)
            elif path == "/api/status":
                ok = True
                try:
                    res = BRIDGE.send_cmd("PING")
                    ok = (res == "PONG")
                except Exception:
                    ok = False
                self._send_json({"connected": ok, "target": BRIDGE.target, "error": BRIDGE.last_error})
            elif path == "/api/apps":
                apps = BRIDGE.list_apps()
                self._send_json({"apps": apps})
            elif path == "/api/screenshot":
                png = BRIDGE.screencap()
                self.send_response(200)
                self.send_header("Content-Type", "image/png")
                self.send_header("Cache-Control", "no-store")
                self.send_header("Content-Length", str(len(png)))
                self.end_headers()
                self.wfile.write(png)
            elif path == "/api/stream":
                qs = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
                w = int(qs.get("w", ["960"])[0])
                h = int(qs.get("h", ["540"])[0])
                br = int(qs.get("br", ["1800000"])[0])
                fps = int(qs.get("fps", ["30"])[0])
                BRIDGE.ensure_connected()
                BRIDGE.ensure_dex()
                self.send_response(200)
                self.send_header("Content-Type", "application/octet-stream")
                self.send_header("Cache-Control", "no-store")
                self.end_headers()
                proc = subprocess.Popen(
                    [
                        ADB_BIN, "-s", BRIDGE.target, "exec-out",
                        f"CLASSPATH={DEX_REMOTE} app_process /data/local/tmp FireStream {w} {h} {br} {fps}",
                    ],
                    stdout=subprocess.PIPE,
                    stderr=subprocess.PIPE,
                    bufsize=0,
                )
                try:
                    while True:
                        chunk = proc.stdout.read(16384)
                        if not chunk:
                            break
                        self.wfile.write(chunk)
                        self.wfile.flush()
                except Exception:
                    pass
                finally:
                    try:
                        proc.kill()
                        proc.wait(timeout=2)
                    except Exception:
                        pass
            else:
                self._send_json({"error": "Not found"}, 404)
        except Exception as e:
            self._send_json({"error": str(e)}, 500)

    def do_POST(self):
        path = urllib.parse.urlparse(self.path).path
        try:
            body = self._read_json()
            if path == "/api/key":
                code = int(body["code"])
                action = body.get("action")
                if action == "down":
                    resp = BRIDGE.send_cmd(f"D {code}")
                elif action == "up":
                    resp = BRIDGE.send_cmd(f"U {code}")
                elif body.get("long"):
                    resp = BRIDGE.send_cmd(f"L {code}")
                else:
                    resp = BRIDGE.send_cmd(f"K {code}")
                self._send_json({"ok": True, "resp": resp})
            elif path == "/api/text":
                text = body.get("text", "")
                enter = bool(body.get("enter", False))
                BRIDGE.send_text(text, enter)
                self._send_json({"ok": True})
            elif path == "/api/mouse":
                if body.get("abs_click"):
                    BRIDGE.send_cmd(f"MAC {float(body['abs_x'])} {float(body['abs_y'])}")
                elif body.get("btn_down"):
                    BRIDGE.send_cmd(f"MD {float(body['abs_x'])} {float(body['abs_y'])}")
                elif body.get("btn_up"):
                    BRIDGE.send_cmd("MU")
                elif "abs_x" in body and "abs_y" in body:
                    BRIDGE.send_cmd(f"MA {float(body['abs_x'])} {float(body['abs_y'])}")
                elif body.get("click"):
                    BRIDGE.send_cmd("MC")
                elif "scroll" in body:
                    BRIDGE.send_cmd(f"MS {float(body['scroll'])}")
                else:
                    dx = float(body.get("dx", 0))
                    dy = float(body.get("dy", 0))
                    BRIDGE.send_cmd(f"M {dx} {dy}")
                self._send_json({"ok": True})
            elif path == "/api/touch":
                act = body.get("action", "")
                x = float(body.get("x", 0))
                y = float(body.get("y", 0))
                if act == "down":
                    BRIDGE.send_cmd(f"TD {x} {y}")
                elif act == "move":
                    BRIDGE.send_cmd(f"TM {x} {y}")
                elif act == "up":
                    BRIDGE.send_cmd(f"TU {x} {y}")
                elif act == "cancel":
                    BRIDGE.send_cmd(f"TC {x} {y}")
                self._send_json({"ok": True})
            elif path == "/api/launch":
                comp = body.get("component")
                pkg = body.get("package")
                if comp:
                    out = BRIDGE.shell(f"am start -n '{comp}'")
                elif pkg:
                    out = BRIDGE.shell(f"monkey -p '{pkg}' -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p '{pkg}' -c android.intent.category.LAUNCHER 1")
                else:
                    raise ValueError("Missing component or package")
                self._send_json({"ok": True, "out": out})
            elif path == "/api/macro":
                name = body.get("name", "")
                query = body.get("query", "")
                if name == "hud":
                    BRIDGE.shell("am start -a com.amazon.device.settings.action.SHOW_HUD")
                elif name == "settings":
                    BRIDGE.shell("am start -a android.settings.SETTINGS")
                elif name == "wifi_settings":
                    BRIDGE.shell("am start -a android.settings.WIFI_SETTINGS")
                elif name == "display_settings":
                    BRIDGE.shell("am start -a android.settings.DISPLAY_SETTINGS")
                elif name == "force_stop":
                    BRIDGE.shell(f"am force-stop '{query}'")
                elif name == "app_info":
                    BRIDGE.shell(f"am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d 'package:{query}'")
                elif name == "reboot":
                    BRIDGE.shell("reboot")
                elif name == "clear_field":
                    BRIDGE.send_cmd("DELS 40")
                elif name == "fire_search":
                    BRIDGE.send_cmd("K 3")
                    time.sleep(0.45)
                    BRIDGE.send_cmd("K 19")
                    time.sleep(0.12)
                    BRIDGE.send_cmd("K 19")
                    time.sleep(0.12)
                    BRIDGE.send_cmd("K 21")
                    time.sleep(0.65)
                    BRIDGE.send_cmd("K 20")
                    if query:
                        time.sleep(0.25)
                        BRIDGE.send_text(query, False)
                elif name == "youtube_search":
                    q_enc = urllib.parse.quote(query)
                    BRIDGE.shell(f"am start -a android.intent.action.VIEW -d 'https://www.youtube.com/results?search_query={q_enc}' com.amazon.firetv.youtube")
                else:
                    raise ValueError(f"Unknown macro: {name}")
                self._send_json({"ok": True})
            else:
                self._send_json({"error": "Not found"}, 404)
        except Exception as e:
            self._send_json({"error": str(e)}, 500)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="CouchDeck Laptop Web Remote & Phone Bridge")
    parser.add_argument("--target", default="", help="TV IP:5555 (optional, auto-discovers via mDNS)")
    parser.add_argument("--port", type=int, default=PORT, help="HTTP port (default 8765)")
    args = parser.parse_args()
    if args.target:
        BRIDGE.target = args.target
    ThreadingHTTPServer.allow_reuse_address = True
    server = ThreadingHTTPServer(("0.0.0.0", args.port), RemoteHandler)
    print(f"CouchDeck Web Remote listening on http://127.0.0.1:{args.port} (target: {BRIDGE.target or 'auto-discover'})")
    sys.stdout.flush()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass

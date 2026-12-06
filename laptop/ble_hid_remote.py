#!/usr/bin/env python3
import json
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import dbus
import dbus.exceptions
import dbus.mainloop.glib
import dbus.service
from gi.repository import GLib

BLUEZ_SERVICE = "org.bluez"
ADAPTER_PATH = "/org/bluez/hci0"
OM_IFACE = "org.freedesktop.DBus.ObjectManager"
PROP_IFACE = "org.freedesktop.DBus.Properties"
GATT_MGR_IFACE = "org.bluez.GattManager1"
GATT_SVC_IFACE = "org.bluez.GattService1"
GATT_CHRC_IFACE = "org.bluez.GattCharacteristic1"
GATT_DESC_IFACE = "org.bluez.GattDescriptor1"
LE_ADV_MGR_IFACE = "org.bluez.LEAdvertisingManager1"
LE_ADV_IFACE = "org.bluez.LEAdvertisement1"
AGENT_MGR_IFACE = "org.bluez.AgentManager1"
AGENT_IFACE = "org.bluez.Agent1"

# Composite HID Descriptor:
# Report 1: Keyboard (8 bytes)
# Report 2: Consumer Control (2 bytes LE 16-bit usage)
# Report 3: Mouse (4 bytes: buttons, dx, dy, wheel)
HID_REPORT_MAP = bytes([
    # Report ID 1: Keyboard
    0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, 0x01,
    0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
    0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
    0x95, 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x91, 0x02,
    0x95, 0x01, 0x75, 0x03, 0x91, 0x01,
    0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x26, 0xFF, 0x00, 0x05, 0x07, 0x19, 0x00, 0x29, 0xFF, 0x81, 0x00,
    0xC0,
    # Report ID 2: Consumer Control
    0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, 0x02,
    0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03, 0x75, 0x10, 0x95, 0x01, 0x81, 0x00,
    0xC0,
    # Report ID 3: Mouse
    0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x85, 0x03,
    0x09, 0x01, 0xA1, 0x00,
    0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95, 0x03, 0x75, 0x01, 0x81, 0x02,
    0x95, 0x01, 0x75, 0x05, 0x81, 0x01,
    0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
    0xC0, 0xC0
])

ASCII_TO_HID = {}
for i, ch in enumerate("abcdefghijklmnopqrstuvwxyz"):
    ASCII_TO_HID[ch] = (0x00, 0x04 + i)
    ASCII_TO_HID[ch.upper()] = (0x02, 0x04 + i)
for i, ch in enumerate("123456789"):
    ASCII_TO_HID[ch] = (0x00, 0x1E + i)
ASCII_TO_HID["0"] = (0x00, 0x27)
SHIFT_NUMS = "!@#$%^&*()"
for i, ch in enumerate(SHIFT_NUMS):
    ASCII_TO_HID[ch] = (0x02, 0x1E + (i if i < 9 else 9))
EXTRA_KEYS = {
    "\n": (0x00, 0x28), "\t": (0x00, 0x2B), " ": (0x00, 0x2C),
    "-": (0x00, 0x2D), "_": (0x02, 0x2D), "=": (0x00, 0x2E), "+": (0x02, 0x2E),
    "[": (0x00, 0x2F), "{": (0x02, 0x2F), "]": (0x00, 0x30), "}": (0x02, 0x30),
    "\\": (0x00, 0x31), "|": (0x02, 0x31), ";": (0x00, 0x33), ":": (0x02, 0x33),
    "'": (0x00, 0x34), "\"": (0x02, 0x34), "`": (0x00, 0x35), "~": (0x02, 0x35),
    ",": (0x00, 0x36), "<": (0x02, 0x36), ".": (0x00, 0x37), ">": (0x02, 0x37),
    "/": (0x00, 0x38), "?": (0x02, 0x38),
}
ASCII_TO_HID.update(EXTRA_KEYS)


class NoInputAgent(dbus.service.Object):
    PATH = "/com/couchdeck/hid_agent"

    def __init__(self, bus):
        super().__init__(bus, self.PATH)

    @dbus.service.method(AGENT_IFACE)
    def Release(self):
        pass

    @dbus.service.method(AGENT_IFACE, in_signature="os")
    def AuthorizeService(self, device, uuid):
        print(f"AuthorizeService {device} {uuid}")
        sys.stdout.flush()

    @dbus.service.method(AGENT_IFACE, in_signature="ou")
    def RequestConfirmation(self, device, passkey):
        pass

    @dbus.service.method(AGENT_IFACE, in_signature="o")
    def RequestAuthorization(self, device):
        pass

    @dbus.service.method(AGENT_IFACE)
    def Cancel(self):
        pass


class Application(dbus.service.Object):
    def __init__(self, bus):
        self.path = "/com/couchdeck/hidapp2"
        self.services = []
        super().__init__(bus, self.path)

    def add_service(self, svc):
        self.services.append(svc)

    @dbus.service.method(OM_IFACE, out_signature="a{oa{sa{sv}}}")
    def GetManagedObjects(self):
        res = {}
        for svc in self.services:
            res[dbus.ObjectPath(svc.path)] = svc.get_properties()
            for ch in svc.chrcs:
                res[dbus.ObjectPath(ch.path)] = ch.get_properties()
                for d in ch.descs:
                    res[dbus.ObjectPath(d.path)] = d.get_properties()
        return res


class Service(dbus.service.Object):
    def __init__(self, bus, idx, uuid, primary=True):
        self.path = f"/com/couchdeck/hidapp2/service{idx}"
        self.uuid = uuid
        self.primary = primary
        self.chrcs = []
        super().__init__(bus, self.path)

    def get_properties(self):
        return {GATT_SVC_IFACE: {"UUID": self.uuid, "Primary": dbus.Boolean(self.primary)}}

    @dbus.service.method(PROP_IFACE, in_signature="s", out_signature="a{sv}")
    def GetAll(self, iface):
        return self.get_properties().get(iface, {})


class Characteristic(dbus.service.Object):
    def __init__(self, bus, idx, uuid, flags, svc, value=b""):
        self.path = f"{svc.path}/char{idx}"
        self.uuid = uuid
        self.flags = flags
        self.svc = svc
        self.value = value
        self.descs = []
        self.notifying = False
        super().__init__(bus, self.path)

    def get_properties(self):
        return {
            GATT_CHRC_IFACE: {
                "Service": dbus.ObjectPath(self.svc.path),
                "UUID": self.uuid,
                "Flags": dbus.Array(self.flags, signature="s"),
            }
        }

    @dbus.service.method(PROP_IFACE, in_signature="s", out_signature="a{sv}")
    def GetAll(self, iface):
        return self.get_properties().get(iface, {})

    @dbus.service.method(GATT_CHRC_IFACE, in_signature="a{sv}", out_signature="ay")
    def ReadValue(self, options):
        return dbus.Array(self.value, signature="y")

    @dbus.service.method(GATT_CHRC_IFACE, in_signature="aya{sv}")
    def WriteValue(self, value, options):
        self.value = bytes(value)

    @dbus.service.method(GATT_CHRC_IFACE)
    def StartNotify(self):
        self.notifying = True
        print(f"StartNotify on {self.path}")
        sys.stdout.flush()

    @dbus.service.method(GATT_CHRC_IFACE)
    def StopNotify(self):
        self.notifying = False

    def send_notify(self, payload: bytes):
        self.value = payload
        if self.notifying:
            self.PropertiesChanged(
                GATT_CHRC_IFACE,
                {"Value": dbus.Array(payload, signature="y")},
                [],
            )

    @dbus.service.signal(PROP_IFACE, signature="sa{sv}as")
    def PropertiesChanged(self, interface, changed, invalidated):
        pass


class Descriptor(dbus.service.Object):
    def __init__(self, bus, idx, uuid, flags, chrc, value=b""):
        self.path = f"{chrc.path}/desc{idx}"
        self.uuid = uuid
        self.flags = flags
        self.chrc = chrc
        self.value = value
        super().__init__(bus, self.path)

    def get_properties(self):
        return {
            GATT_DESC_IFACE: {
                "Characteristic": dbus.ObjectPath(self.chrc.path),
                "UUID": self.uuid,
                "Flags": dbus.Array(self.flags, signature="s"),
            }
        }

    @dbus.service.method(PROP_IFACE, in_signature="s", out_signature="a{sv}")
    def GetAll(self, iface):
        return self.get_properties().get(iface, {})

    @dbus.service.method(GATT_DESC_IFACE, in_signature="a{sv}", out_signature="ay")
    def ReadValue(self, options):
        return dbus.Array(self.value, signature="y")


class Advertisement(dbus.service.Object):
    def __init__(self, bus):
        self.path = "/com/couchdeck/hid_adv2"
        super().__init__(bus, self.path)

    def get_properties(self):
        return {
            LE_ADV_IFACE: {
                "Type": "peripheral",
                "ServiceUUIDs": dbus.Array(["1812"], signature="s"),
                "LocalName": dbus.String("CouchDeck HID"),
                "Appearance": dbus.UInt16(0x03C1),
                "Discoverable": dbus.Boolean(True),
            }
        }

    @dbus.service.method(PROP_IFACE, in_signature="s", out_signature="a{sv}")
    def GetAll(self, iface):
        return self.get_properties().get(iface, {})

    @dbus.service.method(LE_ADV_IFACE)
    def Release(self):
        pass


class HidController:
    def __init__(self, r1_kbd, r2_cons, r3_mouse):
        self.r1_kbd = r1_kbd
        self.r2_cons = r2_cons
        self.r3_mouse = r3_mouse

    def send_kbd(self, mod, key):
        GLib.idle_add(self._emit_kbd, mod, key)

    def _emit_kbd(self, mod, key):
        self.r1_kbd.send_notify(bytes([mod, 0, key, 0, 0, 0, 0, 0]))
        GLib.timeout_add(35, lambda: (self.r1_kbd.send_notify(bytes(8)), False)[1])
        return False

    def send_consumer(self, usage):
        GLib.idle_add(self._emit_cons, usage)

    def _emit_cons(self, usage):
        self.r2_cons.send_notify(bytes([usage & 0xFF, (usage >> 8) & 0xFF]))
        GLib.timeout_add(45, lambda: (self.r2_cons.send_notify(b"\x00\x00"), False)[1])
        return False

    def send_text(self, text):
        for ch in text:
            pair = ASCII_TO_HID.get(ch)
            if pair:
                self.send_kbd(pair[0], pair[1])
                time.sleep(0.06)

    def send_mouse(self, buttons, dx, dy, wheel=0):
        dx_b = max(-127, min(127, int(dx))) & 0xFF
        dy_b = max(-127, min(127, int(dy))) & 0xFF
        wh_b = max(-127, min(127, int(wheel))) & 0xFF
        GLib.idle_add(lambda: (self.r3_mouse.send_notify(bytes([buttons & 7, dx_b, dy_b, wh_b])), False)[1])


HID_CTRL = None


class HttpApi(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def _json(self, obj):
        raw = json.dumps(obj).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        if self.path == "/":
            raw = HTML_HID_UI.encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)
        elif self.path == "/status":
            self._json({
                "ok": True,
                "kbd_notifying": HID_CTRL.r1_kbd.notifying,
                "cons_notifying": HID_CTRL.r2_cons.notifying,
                "mouse_notifying": HID_CTRL.r3_mouse.notifying,
            })

    def do_POST(self):
        n = int(self.headers.get("Content-Length", "0"))
        body = json.loads(self.rfile.read(n).decode()) if n else {}
        if self.path == "/kbd":
            HID_CTRL.send_kbd(int(body.get("mod", 0)), int(body["key"]))
        elif self.path == "/consumer":
            HID_CTRL.send_consumer(int(body["usage"]))
        elif self.path == "/text":
            HID_CTRL.send_text(body.get("text", ""))
        elif self.path == "/mouse":
            HID_CTRL.send_mouse(int(body.get("btn", 0)), int(body.get("dx", 0)), int(body.get("dy", 0)), int(body.get("wheel", 0)))
        self._json({"ok": True})


HTML_HID_UI = """<!DOCTYPE html>
<html><head><meta charset="utf-8"><title>Laptop Bluetooth HID Remote (No ADB)</title>
<style>
body{font-family:system-ui,sans-serif;background:#090d16;color:#f8fafc;padding:20px;max-width:460px;margin:auto}
.card{background:#121826;border:1px solid #26324a;border-radius:18px;padding:16px;margin-bottom:14px}
.row{display:flex;gap:8px;margin-bottom:8px}
button{flex:1;padding:12px;border-radius:12px;border:1px solid #26324a;background:#1a2234;color:#fff;font-weight:600;cursor:pointer}
button:active{transform:scale(0.96)}
input{width:100%;padding:10px;border-radius:10px;border:1px solid #26324a;background:#0c111c;color:#fff;box-sizing:border-box;margin-bottom:8px}
.badge{font-size:12px;color:#38bdf8}
</style></head><body>
<div class="card">
  <h3 style="margin:0 0 6px">Bluetooth HID Remote (Zero ADB)</h3>
  <div id="st" class="badge">Checking BlueZ BLE HID...</div>
  <div style="font-size:12px;color:#94a3b8;margin-top:6px">Pair TV once: Settings → Controllers & Bluetooth → Other Bluetooth Devices → <b>CouchDeck HID</b></div>
</div>
<div class="card">
  <div class="row"><button onclick="kbd(0,82)">▲ Up</button></div>
  <div class="row"><button onclick="kbd(0,80)">◀ Left</button><button onclick="kbd(0,40)">OK</button><button onclick="kbd(0,79)">▶ Right</button></div>
  <div class="row"><button onclick="kbd(0,81)">▼ Down</button></div>
  <div class="row"><button onclick="cons(0x0224)">Back</button><button onclick="cons(0x0223)">Home</button><button onclick="cons(0x0040)">Menu</button></div>
  <div class="row"><button onclick="cons(0x00B4)">⏪</button><button onclick="cons(0x00CD)">⏯ Play</button><button onclick="cons(0x00B3)">⏩</button></div>
  <div class="row"><button onclick="cons(0x00EA)">Vol −</button><button onclick="cons(0x00E2)">Mute</button><button onclick="cons(0x00E9)">Vol +</button></div>
  <div class="row"><button onclick="cons(0x0221)">Search</button><button onclick="cons(0x0030)">Power/Sleep</button></div>
</div>
<div class="card">
  <input id="txt" placeholder="Type via Bluetooth HID Keyboard..." onkeydown="if(event.key==='Enter')sendTxt()"/>
  <div class="row"><button onclick="sendTxt()">Send Text</button><button onclick="kbd(0,42)">Backspace</button><button onclick="kbd(0,40)">Enter</button></div>
</div>
<script>
async function post(p,b){await fetch(p,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(b)});}
function kbd(m,k){post('/kbd',{mod:m,key:k});}
function cons(u){post('/consumer',{usage:u});}
function sendTxt(){const e=document.getElementById('txt');post('/text',{text:e.value});e.value='';}
setInterval(async()=>{const r=await (await fetch('/status')).json();document.getElementById('st').textContent=(r.kbd_notifying||r.cons_notifying)?'Connected & Active over Bluetooth HID!':'Advertising as CouchDeck HID (Ready to pair)';},2000);
</script></body></html>"""


def main():
    global HID_CTRL
    dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)
    bus = dbus.SystemBus()

    adapter_props = dbus.Interface(bus.get_object(BLUEZ_SERVICE, ADAPTER_PATH), PROP_IFACE)
    adapter_props.Set("org.bluez.Adapter1", "Alias", "CouchDeck HID")
    adapter_props.Set("org.bluez.Adapter1", "Pairable", dbus.Boolean(True))
    adapter_props.Set("org.bluez.Adapter1", "DiscoverableTimeout", dbus.UInt32(0))
    adapter_props.Set("org.bluez.Adapter1", "Discoverable", dbus.Boolean(True))

    agent = NoInputAgent(bus)
    agent_mgr = dbus.Interface(bus.get_object(BLUEZ_SERVICE, "/org/bluez"), AGENT_MGR_IFACE)
    try:
        agent_mgr.RegisterAgent(agent.PATH, "NoInputNoOutput")
        agent_mgr.RequestDefaultAgent(agent.PATH)
    except Exception as e:
        print("Agent warn:", e)

    app = Application(bus)

    # Device Info Service (0x180A) with PnP ID (0x2A50)
    dis = Service(bus, 0, "180A", True)
    dis.chrcs.append(Characteristic(bus, 0, "2A50", ["read"], dis, b"\x02\x15\x19\xEE\xEE\x00\x01"))
    app.add_service(dis)

    # Battery Service (0x180F)
    bat = Service(bus, 1, "180F", True)
    bat.chrcs.append(Characteristic(bus, 0, "2A19", ["read", "notify"], bat, b"\x64"))
    app.add_service(bat)

    # HID Service (0x1812)
    hid = Service(bus, 2, "1812", True)
    hid.chrcs.append(Characteristic(bus, 0, "2A4A", ["read"], hid, b"\x11\x01\x00\x03"))
    hid.chrcs.append(Characteristic(bus, 1, "2A4B", ["read"], hid, HID_REPORT_MAP))
    hid.chrcs.append(Characteristic(bus, 2, "2A4C", ["write-without-response"], hid, b"\x00"))
    hid.chrcs.append(Characteristic(bus, 3, "2A4E", ["read", "write-without-response"], hid, b"\x01"))

    r1 = Characteristic(bus, 4, "2A4D", ["read", "notify"], hid, bytes(8))
    r1.descs.append(Descriptor(bus, 0, "2908", ["read"], r1, b"\x01\x01"))
    hid.chrcs.append(r1)

    r1_out = Characteristic(bus, 5, "2A4D", ["read", "write", "write-without-response"], hid, b"\x00")
    r1_out.descs.append(Descriptor(bus, 0, "2908", ["read"], r1_out, b"\x01\x02"))
    hid.chrcs.append(r1_out)

    r2 = Characteristic(bus, 6, "2A4D", ["read", "notify"], hid, b"\x00\x00")
    r2.descs.append(Descriptor(bus, 0, "2908", ["read"], r2, b"\x02\x01"))
    hid.chrcs.append(r2)

    r3 = Characteristic(bus, 7, "2A4D", ["read", "notify"], hid, bytes(4))
    r3.descs.append(Descriptor(bus, 0, "2908", ["read"], r3, b"\x03\x01"))
    hid.chrcs.append(r3)
    app.add_service(hid)

    HID_CTRL = HidController(r1, r2, r3)

    gm = dbus.Interface(bus.get_object(BLUEZ_SERVICE, ADAPTER_PATH), GATT_MGR_IFACE)
    am = dbus.Interface(bus.get_object(BLUEZ_SERVICE, ADAPTER_PATH), LE_ADV_MGR_IFACE)
    adv = Advertisement(bus)

    gm.RegisterApplication(app.path, {},
        reply_handler=lambda: (print("BLE HID GATT registered!"), sys.stdout.flush()),
        error_handler=lambda e: (print("GATT ERR:", e), sys.stdout.flush()))
    am.RegisterAdvertisement(adv.path, {},
        reply_handler=lambda: (print("BLE HID Advertising as 'CouchDeck HID'!"), sys.stdout.flush()),
        error_handler=lambda e: (print("ADV ERR:", e), sys.stdout.flush()))

    ThreadingHTTPServer.allow_reuse_address = True
    srv = ThreadingHTTPServer(("127.0.0.1", 8766), HttpApi)
    t = threading.Thread(target=srv.serve_forever, daemon=True)
    t.start()
    print("BLE HID HTTP control on http://127.0.0.1:8766")
    sys.stdout.flush()

    GLib.MainLoop().run()


if __name__ == "__main__":
    main()

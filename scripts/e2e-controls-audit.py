#!/usr/bin/env python3
"""
End-to-end hardware audit verifying every PhoneDeck Control Deck & Workspace button
against the live running macOS daemon (and restoring original Mac state afterward).
"""
import base64
import glob
import hashlib
import hmac
import json
import os
import socket
import struct
import subprocess
import sys
import time


def connect_ws():
    with open(os.path.expanduser("~/.config/phonedeck/auth.json")) as f:
        d = json.load(f)
    secret = bytes.fromhex(d["secretHex"])
    dev_id = next(iter(d["pairedDevices"].keys()))
    token = "pd_" + hmac.new(secret, dev_id.encode(), hashlib.sha256).hexdigest()

    sock = socket.create_connection(("127.0.0.1", 7742), timeout=5)
    sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    key = base64.b64encode(os.urandom(16)).decode()
    sock.sendall((
        "GET / HTTP/1.1\r\nHost: 127.0.0.1:7742\r\nUpgrade: websocket\r\n"
        f"Connection: Upgrade\r\nSec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n"
    ).encode())
    resp = b""
    while b"\r\n\r\n" not in resp:
        resp += sock.recv(4096)
    return sock, dev_id, token


class WsClient:
    def __init__(self):
        self.sock, self.dev_id, self.token = connect_ws()
        self.buf = bytearray()

    def send(self, t, payload):
        data = json.dumps({"v": 1, "type": t, "payload": payload}).encode()
        mask = os.urandom(4)
        hdr = bytearray([0x81])
        n = len(data)
        if n < 126:
            hdr.append(0x80 | n)
        elif n < 65536:
            hdr.append(0x80 | 126)
            hdr.extend(struct.pack("!H", n))
        else:
            hdr.append(0x80 | 127)
            hdr.extend(struct.pack("!Q", n))
        hdr.extend(mask)
        self.sock.sendall(hdr + bytes(b ^ mask[i & 3] for i, b in enumerate(data)))

    def _recv_exact(self, n):
        while len(self.buf) < n:
            chunk = self.sock.recv(65536)
            if not chunk:
                raise EOFError("closed")
            self.buf.extend(chunk)
        out = bytes(self.buf[:n])
        del self.buf[:n]
        return out

    def recv(self):
        b0, b1 = self._recv_exact(2)
        op = b0 & 0x0F
        length = b1 & 0x7F
        if length == 126:
            length = struct.unpack("!H", self._recv_exact(2))[0]
        elif length == 127:
            length = struct.unpack("!Q", self._recv_exact(8))[0]
        return op, self._recv_exact(length)

    def wait_for(self, target_type, timeout=3.5):
        self.sock.settimeout(timeout)
        t0 = time.perf_counter()
        while time.perf_counter() - t0 < timeout:
            try:
                op, p = self.recv()
            except socket.timeout:
                break
            if op == 1:
                m = json.loads(p)
                if m.get("type") == target_type:
                    return m["payload"]
        return None

    def close(self):
        self.sock.close()


def front_window_bounds():
    script = (
        'tell application "System Events" to tell (first process whose frontmost is true) '
        'to get {position, size} of window 1'
    )
    res = subprocess.run(["osascript", "-e", script], capture_output=True, text=True)
    return res.stdout.strip() if res.returncode == 0 else None


def main():
    ws = WsClient()
    passed = 0
    failed = 0

    def check(name, cond, detail=""):
        nonlocal passed, failed
        if cond:
            passed += 1
            print(f"[PASS] {name}: {detail}")
        else:
            failed += 1
            print(f"[FAIL] {name}: {detail}")

    ws.send("auth_request", {"deviceId": ws.dev_id, "deviceName": "ControlsAudit", "token": ws.token})
    snap = ws.wait_for("state_snapshot")
    sys0 = ws.wait_for("system_control_state")
    check("01. Auth & macOS Permissions", bool(snap and all(snap["permissions"].values())), snap["permissions"] if snap else None)

    # Volume
    orig_vol = sys0["volume"]
    target_vol = 0.55 if abs(orig_vol - 0.55) > 0.08 else 0.35
    ws.send("system_control", {"op": "set_volume", "value": target_vol})
    s = ws.wait_for("system_control_state")
    check("02. Volume Fader (set_volume)", bool(s and abs(s["volume"] - target_vol) < 0.06), f"{orig_vol:.2f} -> {s['volume']:.2f}")
    ws.send("system_control", {"op": "set_volume", "value": orig_vol})
    ws.wait_for("system_control_state")

    # Speaker Mute
    orig_mute = sys0["muted"]
    ws.send("system_control", {"op": "toggle_mute"})
    s = ws.wait_for("system_control_state")
    check("03. Speaker Mute (toggle_mute)", bool(s and s["muted"] != orig_mute), f"{orig_mute} -> {s['muted']}")
    ws.send("system_control", {"op": "toggle_mute"})
    ws.wait_for("system_control_state")

    # Mac Mic Mute
    orig_mic = sys0["micMuted"]
    ws.send("system_control", {"op": "toggle_mic_mute"})
    s = ws.wait_for("system_control_state")
    check("04. Mac Mic Mute (toggle_mic_mute)", bool(s and s["micMuted"] != orig_mic), f"{orig_mic} -> {s['micMuted']}")
    ws.send("system_control", {"op": "toggle_mic_mute"})
    ws.wait_for("system_control_state")

    # Display Brightness
    orig_bri = sys0["brightness"]
    target_bri = 0.80 if orig_bri > 0.5 else 0.70
    ws.send("system_control", {"op": "set_brightness", "value": target_bri})
    time.sleep(0.1)
    s = ws.wait_for("system_control_state")
    check("05. Brightness Fader (DisplayServices)", bool(s and abs(s["brightness"] - target_bri) < 0.05), f"{orig_bri:.2f} -> {s['brightness']:.2f}")
    ws.send("system_control", {"op": "set_brightness", "value": orig_bri})
    ws.wait_for("system_control_state")

    # Media Transport (Play/Pause twice to restore state)
    ws.send("system_control", {"op": "media_play_pause"})
    ar_m1 = ws.wait_for("action_result")
    time.sleep(0.15)
    ws.send("system_control", {"op": "media_play_pause"})
    ar_m2 = ws.wait_for("action_result")
    check("06. Media Transport (Play/Pause)", bool(ar_m1 and ar_m1["ok"] and ar_m2 and ar_m2["ok"]), ar_m1["message"] if ar_m1 else None)

    # Clipboard Bridge
    orig_clip = sys0["clipboardText"]
    ws.send("system_control", {"op": "set_clipboard", "arg": "PhoneDeck-Audit-OK"})
    s = ws.wait_for("system_control_state")
    check("07. Clipboard Bridge (set_clipboard)", bool(s and s["clipboardText"] == "PhoneDeck-Audit-OK"), s["clipboardText"] if s else None)
    ws.send("system_control", {"op": "set_clipboard", "arg": orig_clip})
    ws.wait_for("system_control_state")

    # Window Snapping (ensure Brave Browser is focused so a real window exists)
    ws.send("launch_app", {"requestId": "focus_brave", "bundleId": "com.brave.Browser", "name": "Brave Browser"})
    ws.wait_for("action_result")
    time.sleep(0.35)
    ws.send("system_control", {"op": "snap_window", "arg": "left"})
    ar_l = ws.wait_for("action_result")
    time.sleep(0.15)
    b_left = front_window_bounds()
    ws.send("system_control", {"op": "snap_window", "arg": "right"})
    ar_r = ws.wait_for("action_result")
    time.sleep(0.15)
    b_right = front_window_bounds()
    ws.send("system_control", {"op": "snap_window", "arg": "center"})
    ar_c = ws.wait_for("action_result")
    time.sleep(0.15)
    b_center = front_window_bounds()
    ws.send("system_control", {"op": "snap_window", "arg": "max"})
    ar_x = ws.wait_for("action_result")
    time.sleep(0.15)
    b_max = front_window_bounds()
    check(
        "08. Window Snap (Left/Right/Center/Max)",
        bool(ar_l and ar_l["ok"] and ar_r and ar_r["ok"] and ar_c and ar_c["ok"] and ar_x and ar_x["ok"] and b_left != b_right and b_center != b_max),
        f"left={b_left} | right={b_right} | max={b_max}",
    )

    # Spaces
    ws.send("system_control", {"op": "switch_space", "arg": "next"})
    ar_sp1 = ws.wait_for("action_result")
    time.sleep(0.25)
    ws.send("system_control", {"op": "switch_space", "arg": "prev"})
    ar_sp2 = ws.wait_for("action_result")
    check("09. Spaces (Prev / Next)", bool(ar_sp1 and ar_sp1["ok"] and ar_sp2 and ar_sp2["ok"]), "next+prev OK")

    # Interactive Terminal (run_shell)
    ws.send("run_shell", {"requestId": "sh1", "command": "echo SHELL_VERIFIED && uname -m", "openInTerminal": False})
    sh = ws.wait_for("shell_output")
    check("10. Interactive Terminal (run_shell)", bool(sh and sh["exitCode"] == 0 and "SHELL_VERIFIED" in sh["output"]), f"{sh['durationMs']}ms: {sh['output'].splitlines()[0]}" if sh else None)

    # Kill Port (query_ports)
    ws.send("query_ports", {"requestId": "qp1"})
    pl = ws.wait_for("port_list")
    check("11. Kill Port Picker (query_ports)", pl is not None and isinstance(pl["ports"], list), f"{len(pl['ports'])} listening ports")

    # Screenshot (clean up generated test PNG & restore clipboard)
    before_pngs = set(glob.glob(os.path.expanduser("~/Desktop/PhoneDeck-*.png")))
    ws.send("action_invoke", {"requestId": "sc1", "actionId": "sys.screenshot", "profileId": "global"})
    ar_sc = ws.wait_for("action_result")
    after_pngs = set(glob.glob(os.path.expanduser("~/Desktop/PhoneDeck-*.png")))
    created = after_pngs - before_pngs
    for p in created:
        try:
            os.remove(p)
        except OSError:
            pass
    ws.send("system_control", {"op": "set_clipboard", "arg": orig_clip})
    ws.wait_for("system_control_state")
    check("12. Screenshot (Desktop + Clipboard)", bool(ar_sc and ar_sc["ok"] and len(created) >= 1), ar_sc["message"] if ar_sc else None)

    # Apps + Windows + Browser Tabs (with icons)
    ws.send("query_apps", {"requestId": "qa1"})
    al = ws.wait_for("app_list")
    app_icons = sum(1 for a in al["apps"] if a.get("iconBase64")) if al else 0
    check("13. Apps List + Real Mac Icons", bool(al and len(al["apps"]) > 0 and app_icons > 0), f"{len(al['apps'])} apps, {app_icons} icons")

    ws.send("query_windows", {"requestId": "qw1"})
    wl = ws.wait_for("window_list")
    win_icons = sum(1 for w in wl["windows"] if w.get("iconBase64")) if wl else 0
    check("14. Window Switcher + Real Mac Icons", bool(wl and len(wl["windows"]) > 0 and win_icons > 0), f"{len(wl['windows'])} windows, {win_icons} icons")

    ws.send("query_browser_tabs", {"requestId": "qt1"})
    bt = ws.wait_for("browser_tabs")
    check("15. Browser Tabs Drawer", bt is not None, f"{bt['browser']}: {len(bt['tabs'])} tabs" if bt else None)

    # Restore Antigravity frontmost so user stays where they were
    ws.send("launch_app", {"requestId": "restore_ag", "bundleId": "com.google.antigravity", "name": "Antigravity"})
    ws.wait_for("action_result")
    ws.close()

    print(f"\nSUMMARY: {passed}/{passed + failed} checks passed.")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()

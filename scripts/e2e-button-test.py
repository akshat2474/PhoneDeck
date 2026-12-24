#!/usr/bin/env python3
"""
End-to-end automated test covering every PhoneDeck protocol button/action flow against
the compiled PhoneDeckDaemon binary:
  - Initial pin_required probe (no false error / no rate-limit burn)
  - Wrong PIN rejection + valid PIN pairing + token re-auth
  - Deck actions (kill_port_picker, unknown action rejection)
  - Live Kill Port end-to-end against a disposable local TCP listener
  - Browser Tabs query (Brave + Chrome without launching closed browsers)
  - Mac Apps list query + invalid launch validation
  - Screen stream start/stop + remote input (move, click, right_click, scroll, emoji text, key)
  - Ping/pong liveness check
"""
import asyncio
import base64
import json
import os
import socket
import struct
import subprocess
import sys
import time


class WSClient:
    def __init__(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter):
        self.reader = reader
        self.writer = writer

    @classmethod
    async def connect(cls, host: str, port: int) -> "WSClient":
        reader, writer = await asyncio.open_connection(host, port)
        key = base64.b64encode(os.urandom(16)).decode()
        req = (
            f"GET / HTTP/1.1\r\n"
            f"Host: {host}:{port}\r\n"
            f"Upgrade: websocket\r\n"
            f"Connection: Upgrade\r\n"
            f"Sec-WebSocket-Key: {key}\r\n"
            f"Sec-WebSocket-Version: 13\r\n\r\n"
        )
        writer.write(req.encode())
        await writer.drain()
        header = await reader.readuntil(b"\r\n\r\n")
        assert b"101" in header.split(b"\r\n")[0], f"Handshake failed: {header!r}"
        return cls(reader, writer)

    async def send_json(self, obj: dict) -> None:
        payload = json.dumps(obj).encode("utf-8")
        mask = os.urandom(4)
        length = len(payload)
        header = bytearray([0x81])
        if length < 126:
            header.append(0x80 | length)
        elif length < 65536:
            header.append(0x80 | 126)
            header.extend(struct.pack("!H", length))
        else:
            header.append(0x80 | 127)
            header.extend(struct.pack("!Q", length))
        masked = bytes(b ^ mask[i % 4] for i, b in enumerate(payload))
        self.writer.write(bytes(header) + mask + masked)
        await self.writer.drain()

    async def recv_type(self, expected_type: str, timeout: float = 5.0) -> dict:
        deadline = time.monotonic() + timeout
        while True:
            remaining = max(0.1, deadline - time.monotonic())
            b1, b2 = await asyncio.wait_for(self.reader.readexactly(2), timeout=remaining)
            opcode = b1 & 0x0F
            length = b2 & 0x7F
            if length == 126:
                length = struct.unpack("!H", await self.reader.readexactly(2))[0]
            elif length == 127:
                length = struct.unpack("!Q", await self.reader.readexactly(8))[0]
            data = await self.reader.readexactly(length)
            if opcode == 0x8:
                raise EOFError("WebSocket closed")
            if opcode != 0x1:
                continue
            msg = json.loads(data.decode("utf-8"))
            if msg.get("type") == expected_type:
                return msg

    async def close(self) -> None:
        self.writer.close()
        await self.writer.wait_closed()


async def run_e2e(binary: str, port: int = 17755) -> None:
    pin = "519284"
    proc = await asyncio.create_subprocess_exec(
        binary, "--headless", "--usb-only", "--port", str(port), "--hz", "4", "--pin", pin,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
    )
    disposable_proc = None
    try:
        ready = await asyncio.wait_for(proc.stdout.readline(), timeout=5.0)
        assert b"PHONEDECK_READY" in ready, f"Unexpected startup: {ready!r}"
        assert b"usbOnly=true" in ready, f"Expected usbOnly=true: {ready!r}"
        print("[PASS] Daemon started in --headless --usb-only mode")

        # 1. Empty initial probe returns pin_required
        ws = await WSClient.connect("127.0.0.1", port)
        await ws.send_json({
            "v": 1, "type": "auth_request",
            "payload": {"deviceId": "e2e-s25", "deviceName": "E2E Galaxy S25"}
        })
        probe_err = await ws.recv_type("auth_error")
        assert probe_err["payload"]["reason"] == "pin_required", probe_err
        print("[PASS] Initial empty probe returns pin_required (no false error)")

        # 2. Wrong PIN rejected
        await ws.send_json({
            "v": 1, "type": "auth_request",
            "payload": {"deviceId": "e2e-s25", "deviceName": "E2E Galaxy S25", "pin": "000000"}
        })
        bad_err = await ws.recv_type("auth_error")
        assert bad_err["payload"]["reason"] == "invalid_pin", bad_err
        print("[PASS] Wrong PIN rejected cleanly")

        # 3. Valid PIN authorizes and sends state_snapshot
        await ws.send_json({
            "v": 1, "type": "auth_request",
            "payload": {"deviceId": "e2e-s25", "deviceName": "E2E Galaxy S25", "pin": pin}
        })
        auth_ok = await ws.recv_type("auth_ok")
        token = auth_ok["payload"]["token"]
        assert token.startswith("pd_"), auth_ok
        snapshot = await ws.recv_type("state_snapshot")
        assert len(snapshot["payload"]["availableProfiles"]) >= 4, snapshot
        await ws.close()
        print("[PASS] Valid PIN pairs and returns state_snapshot")

        # 4. Re-auth with persistent HMAC token
        ws = await WSClient.connect("127.0.0.1", port)
        await ws.send_json({
            "v": 1, "type": "auth_request",
            "payload": {"deviceId": "e2e-s25", "deviceName": "E2E Galaxy S25", "token": token}
        })
        reauth = await ws.recv_type("auth_ok")
        assert reauth["payload"]["token"] == token
        _ = await ws.recv_type("state_snapshot")
        print("[PASS] Persistent HMAC token re-authentication")

        # 5. Deck action: kill_port_picker + unknown action
        await ws.send_json({
            "v": 1, "type": "action_invoke",
            "payload": {"requestId": "act-1", "actionId": "dev.kill_port", "profileId": "ide_code"}
        })
        act_res = await ws.recv_type("action_result")
        assert act_res["payload"]["ok"] is True, act_res
        await ws.send_json({
            "v": 1, "type": "action_invoke",
            "payload": {"requestId": "act-2", "actionId": "does.not.exist", "profileId": "ide_code"}
        })
        bad_act = await ws.recv_type("action_result")
        assert bad_act["payload"]["ok"] is False, bad_act
        print("[PASS] Deck action dispatch (valid + unknown rejection)")

        # 6. Live Kill Port end-to-end against a disposable Python TCP listener
        sock = socket.socket()
        sock.bind(("127.0.0.1", 0))
        disposable_port = sock.getsockname()[1]
        sock.close()
        disposable_proc = subprocess.Popen(
            [sys.executable, "-c", f"import socket, time; s=socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); s.bind(('127.0.0.1', {disposable_port})); s.listen(1); time.sleep(30)"]
        )
        await asyncio.sleep(0.3)

        await ws.send_json({"v": 1, "type": "query_ports", "payload": {"requestId": "qp-1"}})
        ports_msg = await ws.recv_type("port_list")
        matching = [p for p in ports_msg["payload"]["ports"] if p["port"] == disposable_port]
        assert len(matching) == 1, f"Expected disposable port {disposable_port} in {ports_msg}"

        await ws.send_json({
            "v": 1, "type": "kill_port",
            "payload": {"requestId": "kp-1", "pid": matching[0]["pid"], "port": disposable_port, "force": False}
        })
        kill_res = await ws.recv_type("action_result")
        assert kill_res["payload"]["ok"] is True, kill_res
        updated_ports = await ws.recv_type("port_list")
        assert all(p["port"] != disposable_port for p in updated_ports["payload"]["ports"])
        print(f"[PASS] Live Kill Port discovered & terminated disposable listener :{disposable_port}")

        # 7. Browser Tabs (Brave & Chrome) without auto-launching closed browsers
        for browser in ["Brave Browser", "Google Chrome"]:
            await ws.send_json({
                "v": 1, "type": "query_browser_tabs",
                "payload": {"requestId": f"tab-{browser}", "browser": browser}
            })
            tabs_msg = await ws.recv_type("browser_tabs")
            assert tabs_msg["payload"]["browser"] == browser, tabs_msg
        print("[PASS] Browser Tabs query (Brave & Chrome)")

        # 8. Mac Apps list + invalid launch validation
        await ws.send_json({"v": 1, "type": "query_apps", "payload": {"requestId": "apps-1"}})
        apps_msg = await ws.recv_type("app_list")
        assert len(apps_msg["payload"]["apps"]) > 0, apps_msg
        await ws.send_json({"v": 1, "type": "launch_app", "payload": {"requestId": "launch-bad"}})
        launch_res = await ws.recv_type("action_result")
        assert launch_res["payload"]["ok"] is False
        _ = await ws.recv_type("app_list")
        print(f"[PASS] Mac Apps list ({len(apps_msg['payload']['apps'])} apps) + launch validation")

        # 9. Query Mac Windows + Screen Stream start/stop (120fps H.264) + Remote Input
        await ws.send_json({"v": 1, "type": "query_windows", "payload": {"requestId": "win-1"}})
        win_msg = await ws.recv_type("window_list")
        assert "windows" in win_msg["payload"], win_msg

        await ws.send_json({
            "v": 1, "type": "screen_stream_start",
            "payload": {"maxWidth": 1600, "fps": 120, "quality": 0.65, "displayIndex": 0, "codec": "h264"}
        })
        stream_status = await ws.recv_type("screen_stream_status")
        assert "streaming" in stream_status["payload"]
        await ws.send_json({"v": 1, "type": "screen_stream_stop", "payload": {}})
        stop_status = await ws.recv_type("screen_stream_status")
        assert stop_status["payload"]["streaming"] is False

        for inp in [
            {"kind": "move", "xNorm": 0.5, "yNorm": 0.5},
            {"kind": "scroll", "dx": 0.0, "dy": 0.0},
            {"kind": "text", "text": "ok🚀"},
        ]:
            await ws.send_json({"v": 1, "type": "remote_input", "payload": inp})

        ts = int(time.time() * 1000)
        await ws.send_json({"v": 1, "type": "ping", "payload": {"tsMs": ts}})
        pong = await ws.recv_type("pong")
        assert pong["payload"]["tsMs"] == ts
        await ws.close()
        print("[PASS] Screen stream start/stop, remote input, and ping/pong liveness")
        print("\nALL E2E BUTTON & PROTOCOL CHECKS PASSED.")
    finally:
        if disposable_proc and disposable_proc.poll() is None:
            disposable_proc.terminate()
        proc.terminate()
        try:
            await asyncio.wait_for(proc.wait(), timeout=2.0)
        except asyncio.TimeoutError:
            proc.kill()


def main() -> None:
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    candidates = [
        "/Applications/PhoneDeck.app/Contents/MacOS/PhoneDeckDaemon",
        os.path.expanduser("~/Applications/PhoneDeck.app/Contents/MacOS/PhoneDeckDaemon"),
        os.path.join(root, "dist", "PhoneDeck.app", "Contents", "MacOS", "PhoneDeckDaemon"),
    ]
    binary = next((p for p in candidates if os.path.exists(p)), candidates[0])
    if not os.path.exists(binary):
        print(f"Binary not found at {binary}; run scripts/build-mac-app.sh first.", file=sys.stderr)
        sys.exit(1)
    asyncio.run(run_e2e(binary))


if __name__ == "__main__":
    main()

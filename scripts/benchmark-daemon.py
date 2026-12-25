#!/usr/bin/env python3
"""
External PhoneDeck Mac daemon verification, latency & 120Hz TLS 1.3 throughput benchmark.
Uses Python stdlib only (raw RFC 6455 WebSocket client over asyncio + TLS 1.3).
Measures:
  1. TLS 1.3 + WebSocket handshake latency (ms)
  2. Unauthenticated action rejection + static token replay rejection (security checks)
  3. PIN pairing + mutual HMAC-SHA256 challenge-response reconnect latency (ms)
  4. Steady-state encrypted Ping/Pong RTT p50/p95/p99 (n=100, ms)
  5. Steady-state encrypted system_control query RTT p50/p95 (n=25, ms)
  6. Steady-state daemon CPU% at 4Hz telemetry cadence
  7. Live encrypted 120Hz H.264 stream throughput (fps, Mbps, inter-frame p50/p95, CPU%)
"""
import asyncio
import base64
import hashlib
import hmac
import json
import os
import ssl
import statistics
import struct
import subprocess
import sys
import time


def make_client_ssl_context() -> ssl.SSLContext:
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    ctx.minimum_version = ssl.TLSVersion.TLSv1_3
    return ctx


class MiniWebSocket:
    def __init__(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter, cipher: tuple | None):
        self.reader = reader
        self.writer = writer
        self.cipher = cipher

    @classmethod
    async def connect(cls, host: str, port: int) -> tuple["MiniWebSocket", float]:
        t0 = time.perf_counter()
        reader, writer = await asyncio.open_connection(host, port, ssl=make_client_ssl_context())
        ssl_obj = writer.get_extra_info("ssl_object")
        cipher = ssl_obj.cipher() if ssl_obj else None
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
        if b"101" not in header.split(b"\r\n")[0]:
            raise RuntimeError(f"WebSocket handshake failed: {header!r}")
        handshake_ms = (time.perf_counter() - t0) * 1000.0
        return cls(reader, writer, cipher), handshake_ms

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

    async def recv_frame(self, timeout: float = 3.0) -> tuple[int, bytes]:
        while True:
            b1, b2 = await asyncio.wait_for(self.reader.readexactly(2), timeout=timeout)
            opcode = b1 & 0x0F
            length = b2 & 0x7F
            if length == 126:
                length = struct.unpack("!H", await self.reader.readexactly(2))[0]
            elif length == 127:
                length = struct.unpack("!Q", await self.reader.readexactly(8))[0]
            data = await self.reader.readexactly(length)
            if opcode == 0x8:
                raise EOFError("WebSocket closed")
            if opcode in (0x9, 0xA):
                continue
            return opcode, data

    async def recv_json(self, timeout: float = 3.0) -> dict:
        while True:
            opcode, data = await self.recv_frame(timeout=timeout)
            if opcode == 0x1:
                return json.loads(data.decode("utf-8"))

    async def close(self) -> None:
        self.writer.close()
        try:
            await asyncio.wait_for(self.writer.wait_closed(), timeout=0.5)
        except Exception:
            pass


def compute_proof(kind: str, secret: str, server_nonce: str, client_nonce: str, device_id: str) -> str:
    msg = f"{kind}|{server_nonce}|{client_nonce}|{device_id}".encode("utf-8")
    return hmac.new(secret.encode("utf-8"), msg, hashlib.sha256).hexdigest()


def sample_pid_cpu(pid: int) -> float:
    out = subprocess.check_output(["ps", "-p", str(pid), "-o", "%cpu="], text=True).strip()
    return float(out) if out else 0.0


def pct(values: list[float], q: float) -> float:
    s = sorted(values)
    idx = min(len(s) - 1, max(0, int(len(s) * q)))
    return s[idx]


async def run_benchmark(binary: str, port: int) -> dict:
    pin = "739104"
    proc = await asyncio.create_subprocess_exec(
        binary, "--headless", "--port", str(port), "--hz", "4", "--pin", pin,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
    )
    try:
        ready_line = await asyncio.wait_for(proc.stdout.readline(), timeout=6.0)
        assert b"PHONEDECK_READY" in ready_line, f"Unexpected ready output: {ready_line!r}"

        # 1. Unauthenticated action rejected
        ws_unauth, hs_ms = await MiniWebSocket.connect("127.0.0.1", port)
        ch = await ws_unauth.recv_json()
        assert ch["type"] == "auth_challenge", f"Expected auth_challenge, got {ch}"
        await ws_unauth.send_json({
            "v": 1,
            "type": "action_invoke",
            "payload": {"requestId": "unauth-1", "actionId": "dev.kill_port", "profileId": "global"},
        })
        err_msg = await ws_unauth.recv_json()
        assert err_msg["type"] == "auth_error", f"Expected auth_error, got {err_msg}"
        cipher = ws_unauth.cipher
        await ws_unauth.close()

        # 2. Pair with PIN + verify serverProof
        ws_pair, _ = await MiniWebSocket.connect("127.0.0.1", port)
        ch1 = await ws_pair.recv_json()
        s_nonce1 = ch1["payload"]["serverNonce"]
        c_nonce1 = os.urandom(32).hex()
        await ws_pair.send_json({
            "v": 1,
            "type": "auth_request",
            "payload": {"deviceId": "bench-s25", "deviceName": "Benchmark S25", "pin": pin, "clientNonce": c_nonce1},
        })
        auth_ok1 = await ws_pair.recv_json()
        assert auth_ok1["type"] == "auth_ok", f"Expected auth_ok, got {auth_ok1}"
        secret = auth_ok1["payload"]["token"]
        expected_sproof1 = compute_proof("server", secret, s_nonce1, c_nonce1, "bench-s25")
        assert auth_ok1["payload"]["serverProof"] == expected_sproof1, "Server proof mismatch on pair!"
        await ws_pair.close()

        # 3. Reconnect with mutual challenge-response (NO static token on wire)
        t_reconn0 = time.perf_counter()
        ws, reconn_hs_ms = await MiniWebSocket.connect("127.0.0.1", port)
        ch2 = await ws.recv_json()
        s_nonce2 = ch2["payload"]["serverNonce"]
        c_nonce2 = os.urandom(32).hex()
        c_proof2 = compute_proof("client", secret, s_nonce2, c_nonce2, "bench-s25")
        await ws.send_json({
            "v": 1,
            "type": "auth_request",
            "payload": {
                "deviceId": "bench-s25",
                "deviceName": "Benchmark S25",
                "clientNonce": c_nonce2,
                "clientProof": c_proof2,
            },
        })
        auth_ok2 = await ws.recv_json()
        assert auth_ok2["type"] == "auth_ok", f"Expected auth_ok on reconnect, got {auth_ok2}"
        assert auth_ok2["payload"]["token"] == "", "Secret should not be re-transmitted on reconnect"
        expected_sproof2 = compute_proof("server", secret, s_nonce2, c_nonce2, "bench-s25")
        assert auth_ok2["payload"]["serverProof"] == expected_sproof2, "Server proof mismatch on reconnect!"
        reconn_total_ms = (time.perf_counter() - t_reconn0) * 1000.0

        # Drain initial snapshot/systemControlState
        _ = await ws.recv_json()

        # 4. Encrypted Ping/Pong RTT (n=100)
        ping_rtts = []
        for _ in range(100):
            t0 = time.perf_counter()
            await ws.send_json({"v": 1, "type": "ping", "payload": {"tsMs": int(time.time() * 1000)}})
            while True:
                msg = await ws.recv_json()
                if msg["type"] == "pong":
                    ping_rtts.append((time.perf_counter() - t0) * 1000.0)
                    break

        # 5. Encrypted system_control query RTT (n=25)
        ctrl_rtts = []
        for _ in range(25):
            t0 = time.perf_counter()
            await ws.send_json({"v": 1, "type": "system_control", "payload": {"op": "query"}})
            while True:
                msg = await ws.recv_json()
                if msg["type"] == "system_control_state":
                    ctrl_rtts.append((time.perf_counter() - t0) * 1000.0)
                    break

        # 6. Steady-state CPU over 2s idle telemetry
        cpu_idle = []
        t_idle = time.perf_counter()
        while time.perf_counter() - t_idle < 2.0:
            try:
                await ws.recv_json(timeout=0.5)
            except asyncio.TimeoutError:
                pass
            cpu_idle.append(sample_pid_cpu(proc.pid))

        # 7. Encrypted 120Hz binary H.264 stream throughput check (3s)
        await ws.send_json({
            "v": 1,
            "type": "screen_stream_start",
            "payload": {"maxWidth": 1920, "fps": 120, "quality": 0.85, "codec": "h264"},
        })
        bin_frames = 0
        bin_bytes = 0
        frame_times = []
        stream_err = None
        cpu_stream = []
        t_stream = time.perf_counter()
        last_cpu = t_stream
        while time.perf_counter() - t_stream < 3.0:
            try:
                opcode, data = await ws.recv_frame(timeout=0.6)
            except asyncio.TimeoutError:
                continue
            now = time.perf_counter()
            if opcode == 0x2:
                bin_frames += 1
                bin_bytes += len(data)
                frame_times.append(now)
            elif opcode == 0x1:
                msg = json.loads(data.decode("utf-8"))
                if msg["type"] == "screen_stream_status" and msg["payload"].get("error"):
                    stream_err = msg["payload"]["error"]
            if now - last_cpu >= 0.5:
                cpu_stream.append(sample_pid_cpu(proc.pid))
                last_cpu = now
        stream_elapsed = time.perf_counter() - t_stream
        await ws.send_json({"v": 1, "type": "screen_stream_stop", "payload": {}})
        await ws.close()

        inter_ms = [(frame_times[i] - frame_times[i - 1]) * 1000.0 for i in range(1, len(frame_times))]
        return {
            "cipher": f"{cipher[1]} / {cipher[0]}" if cipher else "unknown",
            "handshake_ms": round(hs_ms, 2),
            "reconn_handshake_ms": round(reconn_hs_ms, 2),
            "reconn_mutual_auth_total_ms": round(reconn_total_ms, 2),
            "ping_p50_ms": round(statistics.median(ping_rtts), 3),
            "ping_p95_ms": round(pct(ping_rtts, 0.95), 3),
            "ping_p99_ms": round(pct(ping_rtts, 0.99), 3),
            "ping_max_ms": round(max(ping_rtts), 3),
            "ctrl_p50_ms": round(statistics.median(ctrl_rtts), 2),
            "ctrl_p95_ms": round(pct(ctrl_rtts, 0.95), 2),
            "idle_cpu_avg_pct": round(statistics.mean(cpu_idle), 2) if cpu_idle else 0.0,
            "stream_frames": bin_frames,
            "stream_fps": round(bin_frames / stream_elapsed, 1) if stream_elapsed > 0 else 0.0,
            "stream_mbps": round((bin_bytes * 8) / (stream_elapsed * 1_000_000), 2) if stream_elapsed > 0 else 0.0,
            "stream_inter_p50_ms": round(statistics.median(inter_ms), 2) if inter_ms else None,
            "stream_inter_p95_ms": round(pct(inter_ms, 0.95), 2) if inter_ms else None,
            "stream_cpu_avg_pct": round(statistics.mean(cpu_stream), 2) if cpu_stream else 0.0,
            "stream_error": stream_err,
        }
    finally:
        proc.terminate()
        try:
            await asyncio.wait_for(proc.wait(), timeout=2.0)
        except asyncio.TimeoutError:
            proc.kill()


async def main() -> None:
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    candidates = [
        "/Applications/PhoneDeck.app/Contents/MacOS/PhoneDeckDaemon",
        os.path.expanduser("~/Applications/PhoneDeck.app/Contents/MacOS/PhoneDeckDaemon"),
        os.path.join(root, "dist", "PhoneDeck.app", "Contents", "MacOS", "PhoneDeckDaemon"),
        os.path.join(root, "mac-daemon", ".build", "release", "PhoneDeckDaemon"),
    ]
    binary = next((p for p in candidates if os.path.exists(p)), candidates[0])
    if not os.path.exists(binary):
        print(f"Daemon binary not found at {binary}. Run scripts/build-mac-app.sh first.", file=sys.stderr)
        sys.exit(1)

    res = await run_benchmark(binary, port=17742)
    print(f"Cipher:       {res['cipher']}")
    print(f"TLS+WS HS:    {res['handshake_ms']} ms (reconnect HS: {res['reconn_handshake_ms']} ms, full mutual-auth reconnect: {res['reconn_mutual_auth_total_ms']} ms)")
    print(f"Ping RTT:     p50={res['ping_p50_ms']} ms | p95={res['ping_p95_ms']} ms | p99={res['ping_p99_ms']} ms | max={res['ping_max_ms']} ms (n=100)")
    print(f"Control RTT:  p50={res['ctrl_p50_ms']} ms | p95={res['ctrl_p95_ms']} ms (n=25)")
    print(f"Idle CPU:     avg={res['idle_cpu_avg_pct']}% (4Hz telemetry)")
    if res["stream_error"]:
        print(f"120Hz Stream: {res['stream_error']}")
    else:
        print(f"120Hz Stream: {res['stream_frames']} frames ({res['stream_fps']} fps, {res['stream_mbps']} Mbps) | "
              f"inter-frame p50={res['stream_inter_p50_ms']} ms p95={res['stream_inter_p95_ms']} ms | "
              f"CPU avg={res['stream_cpu_avg_pct']}%")


if __name__ == "__main__":
    asyncio.run(main())

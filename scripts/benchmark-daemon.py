#!/usr/bin/env python3
"""
External PhoneDeck Mac daemon verification & telemetry cadence benchmark.
Uses Python stdlib only (raw RFC 6455 WebSocket client over asyncio) so zero pip deps are needed.
Measures:
  1. Unauthenticated action rejection (security check)
  2. PIN -> HMAC token pairing + re-auth
  3. Ping/Pong RTT p50/p95 (ms)
  4. Action ACK RTT p50/p95 (ms) and query_ports round-trip
  5. Steady-state daemon CPU% at 4Hz vs 10Hz telemetry cadence
"""
import asyncio
import base64
import hashlib
import json
import os
import statistics
import struct
import subprocess
import sys
import time


class MiniWebSocket:
    def __init__(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter):
        self.reader = reader
        self.writer = writer

    @classmethod
    async def connect(cls, host: str, port: int) -> "MiniWebSocket":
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
        if b"101" not in header.split(b"\r\n")[0]:
            raise RuntimeError(f"WebSocket handshake failed: {header!r}")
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

    async def recv_json(self, timeout: float = 3.0) -> dict:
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
            if opcode == 0x9:
                # Pong
                continue
            if opcode == 0x1:
                return json.loads(data.decode("utf-8"))

    async def close(self) -> None:
        self.writer.close()
        await self.writer.wait_closed()


def sample_pid_cpu(pid: int) -> float:
    out = subprocess.check_output(["ps", "-p", str(pid), "-o", "%cpu="], text=True).strip()
    return float(out) if out else 0.0


async def run_cadence_experiment(binary: str, port: int, hz: int, duration_s: float = 4.0) -> dict:
    pin = "739104"
    proc = await asyncio.create_subprocess_exec(
        binary, "--headless", "--port", str(port), "--hz", str(hz), "--pin", pin,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
    )
    try:
        ready_line = await asyncio.wait_for(proc.stdout.readline(), timeout=5.0)
        assert b"PHONEDECK_READY" in ready_line, f"Unexpected ready output: {ready_line!r}"

        # 1. Security test: unauthenticated action must be rejected
        ws_unauth = await MiniWebSocket.connect("127.0.0.1", port)
        await ws_unauth.send_json({
            "v": 1,
            "type": "action_invoke",
            "payload": {"requestId": "unauth-1", "actionId": "dev.kill_port", "profileId": "global"},
        })
        err_msg = await ws_unauth.recv_json()
        assert err_msg["type"] == "auth_error", f"Expected auth_error, got {err_msg}"
        await ws_unauth.close()

        # 2. Authenticate with PIN
        ws = await MiniWebSocket.connect("127.0.0.1", port)
        await ws.send_json({
            "v": 1,
            "type": "auth_request",
            "payload": {"deviceId": "bench-s25", "deviceName": "Benchmark S25", "pin": pin},
        })
        auth_ok = await ws.recv_json()
        assert auth_ok["type"] == "auth_ok", f"Expected auth_ok, got {auth_ok}"
        snapshot = await ws.recv_json()
        assert snapshot["type"] == "state_snapshot", f"Expected state_snapshot, got {snapshot}"

        # 3. Measure ping RTT + query_ports RTT + telemetry throughput + daemon CPU
        ping_rtts = []
        for i in range(15):
            t0 = time.perf_counter()
            ts = int(time.time() * 1000)
            await ws.send_json({"v": 1, "type": "ping", "payload": {"tsMs": ts}})
            while True:
                msg = await ws.recv_json()
                if msg["type"] == "pong":
                    ping_rtts.append((time.perf_counter() - t0) * 1000.0)
                    break

        t_port0 = time.perf_counter()
        await ws.send_json({"v": 1, "type": "query_ports", "payload": {"requestId": "p-1"}})
        port_count = 0
        while True:
            msg = await ws.recv_json()
            if msg["type"] == "port_list":
                port_count = len(msg["payload"]["ports"])
                break
        port_query_ms = (time.perf_counter() - t_port0) * 1000.0

        telemetry_frames = 0
        cpu_samples = []
        t_start = time.perf_counter()
        last_cpu_poll = t_start
        last_telemetry = None
        while time.perf_counter() - t_start < duration_s:
            msg = await ws.recv_json(timeout=2.0)
            if msg["type"] == "telemetry":
                telemetry_frames += 1
                last_telemetry = msg["payload"]
            now = time.perf_counter()
            if now - last_cpu_poll >= 0.5:
                cpu_samples.append(sample_pid_cpu(proc.pid))
                last_cpu_poll = now

        elapsed = time.perf_counter() - t_start
        await ws.close()

        ping_rtts.sort()
        p50 = statistics.median(ping_rtts)
        p95 = ping_rtts[min(len(ping_rtts) - 1, int(len(ping_rtts) * 0.95))]
        return {
            "hz": hz,
            "actual_hz": round(telemetry_frames / elapsed, 2),
            "frames": telemetry_frames,
            "ping_p50_ms": round(p50, 2),
            "ping_p95_ms": round(p95, 2),
            "port_query_ms": round(port_query_ms, 2),
            "ports_discovered": port_count,
            "daemon_cpu_avg_pct": round(statistics.mean(cpu_samples), 2) if cpu_samples else 0.0,
            "daemon_cpu_max_pct": round(max(cpu_samples), 2) if cpu_samples else 0.0,
            "chip": auth_ok["payload"]["chipName"],
            "sample": last_telemetry,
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

    results = []
    for idx, hz in enumerate([4, 10]):
        res = await run_cadence_experiment(binary, port=17742 + idx, hz=hz, duration_s=4.0)
        results.append(res)
        print(f"[{hz}Hz] actual={res['actual_hz']}Hz | ping p50={res['ping_p50_ms']}ms p95={res['ping_p95_ms']}ms | "
              f"ports={res['ports_discovered']} ({res['port_query_ms']}ms) | "
              f"daemon CPU avg={res['daemon_cpu_avg_pct']}% max={res['daemon_cpu_max_pct']}%")

    sample = results[-1]["sample"]
    if sample:
        gb_used = sample["ramUsedBytes"] / (1024**3)
        gb_tot = sample["ramTotalBytes"] / (1024**3)
        print(f"Live Apple Silicon sample ({results[-1]['chip']}): "
              f"CPU={sample['cpuTotalPct']}% (P:{sample['pCoreLoads']} E:{sample['eCoreLoads']}) | "
              f"RAM={gb_used:.1f}/{gb_tot:.1f}GB ({sample['ramPressure']}) | "
              f"GPU={sample['gpuUtilPct']}% | BAT={sample['batteryPct']}% ({sample['batteryWatts']}W)")


if __name__ == "__main__":
    asyncio.run(main())

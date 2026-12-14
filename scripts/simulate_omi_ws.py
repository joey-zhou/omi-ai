#!/usr/bin/env python3
"""
Zero-dependency end-to-end verification script for omi-ai (zero Firebase, zero Pinecone).

Supports hardware-free testing with synthetic speech bursts or any local 16-bit mono WAV file
across multiple Omi codecs (pcm16, pcm8, mulaw16, mulaw8).

Verifies:
1. Health check (/actuator/health)
2. Local JWT authentication (POST /api/auth/login)
3. Real-time audio streaming over RFC 6455 WebSocket (WS /v4/listen)
4. Real-time transcript segment push + conversation finalization into MySQL + Qdrant
5. Idempotent offline audio sync (POST /v1/sync/audio called twice with same device_id + sequence_id)
6. Cross-session Qdrant semantic retrieval via POST /v1/chat/ask
"""

import argparse
import base64
import hashlib
import json
import math
import os
import socket
import ssl
import struct
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import wave

CODEC_SPECS = {
    "pcm16": (0, 16000),
    "pcm8": (1, 8000),
    "mulaw16": (10, 16000),
    "mulaw8": (11, 8000),
}


def http_json(url: str, method: str = "GET", payload=None, token: str | None = None, timeout: int = 15):
    data = None
    headers = {"Accept": "application/json"}
    if payload is not None:
        data = json.dumps(payload).encode("utf-8")
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, json.loads(raw) if raw else {}
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"HTTP {exc.code} on {method} {url}: {body}") from exc


class MinimalWebSocketClient:
    """Minimal RFC 6455 client built solely on Python standard library sockets."""

    def __init__(self, ws_url: str, headers: dict[str, str] | None = None, timeout: float = 10.0):
        parsed = urllib.parse.urlparse(ws_url)
        use_tls = parsed.scheme == "wss"
        host = parsed.hostname or "127.0.0.1"
        port = parsed.port or (443 if use_tls else 80)
        path = parsed.path or "/"
        if parsed.query:
            path = f"{path}?{parsed.query}"

        raw_sock = socket.create_connection((host, port), timeout=timeout)
        self.sock = ssl.create_default_context().wrap_socket(raw_sock, server_hostname=host) if use_tls else raw_sock
        self.sock.settimeout(timeout)

        ws_key = base64.b64encode(os.urandom(16)).decode("ascii")
        req_headers = {
            "Host": f"{host}:{port}",
            "Upgrade": "websocket",
            "Connection": "Upgrade",
            "Sec-WebSocket-Key": ws_key,
            "Sec-WebSocket-Version": "13",
        }
        if headers:
            req_headers.update(headers)

        handshake = f"GET {path} HTTP/1.1\r\n" + "".join(f"{k}: {v}\r\n" for k, v in req_headers.items()) + "\r\n"
        self.sock.sendall(handshake.encode("utf-8"))

        response = b""
        while b"\r\n\r\n" not in response:
            chunk = self.sock.recv(4096)
            if not chunk:
                raise RuntimeError("WebSocket handshake closed unexpectedly")
            response += chunk

        header_block, leftover = response.split(b"\r\n\r\n", 1)
        status_line = header_block.split(b"\r\n", 1)[0].decode("ascii", errors="replace")
        if "101" not in status_line:
            raise RuntimeError(f"WebSocket handshake rejected: {status_line}")

        expected_accept = base64.b64encode(
            hashlib.sha1((ws_key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode("ascii")).digest()
        ).decode("ascii")
        if expected_accept.encode("ascii") not in header_block:
            raise RuntimeError("Invalid Sec-WebSocket-Accept header")
        self._buf = bytearray(leftover)

    def send_binary(self, data: bytes):
        self._send_frame(0x2, data)

    def send_text(self, text: str):
        self._send_frame(0x1, text.encode("utf-8"))

    def close(self):
        try:
            self._send_frame(0x8, b"")
        except OSError:
            pass
        finally:
            self.sock.close()

    def recv_text(self, timeout: float = 5.0) -> str | None:
        self.sock.settimeout(timeout)
        while True:
            opcode, payload = self._recv_frame()
            if opcode == 0x1:
                return payload.decode("utf-8")
            if opcode == 0x9:  # ping -> pong
                self._send_frame(0xA, payload)
                continue
            if opcode == 0x8:
                return None

    def _send_frame(self, opcode: int, payload: bytes):
        mask_key = os.urandom(4)
        length = len(payload)
        header = bytearray([0x80 | opcode])
        if length < 126:
            header.append(0x80 | length)
        elif length < 65536:
            header.append(0x80 | 126)
            header.extend(struct.pack("!H", length))
        else:
            header.append(0x80 | 127)
            header.extend(struct.pack("!Q", length))
        header.extend(mask_key)
        masked = bytes(b ^ mask_key[i % 4] for i, b in enumerate(payload))
        self.sock.sendall(bytes(header) + masked)

    def _read_exact(self, n: int) -> bytes:
        while len(self._buf) < n:
            chunk = self.sock.recv(4096)
            if not chunk:
                raise EOFError("WebSocket stream closed")
            self._buf.extend(chunk)
        out = bytes(self._buf[:n])
        del self._buf[:n]
        return out

    def _recv_frame(self) -> tuple[int, bytes]:
        first_two = self._read_exact(2)
        opcode = first_two[0] & 0x0F
        masked = (first_two[1] & 0x80) != 0
        length = first_two[1] & 0x7F
        if length == 126:
            length = struct.unpack("!H", self._read_exact(2))[0]
        elif length == 127:
            length = struct.unpack("!Q", self._read_exact(8))[0]
        mask_key = self._read_exact(4) if masked else b""
        payload = self._read_exact(length)
        if masked:
            payload = bytes(b ^ mask_key[i % 4] for i, b in enumerate(payload))
        return opcode, payload


def linear_to_mulaw_byte(sample: int) -> int:
    """ITU-T G.711 mu-law compression of a signed 16-bit PCM sample."""
    bias = 0x84
    clip = 32635
    sign = 0x80 if sample < 0 else 0
    mag = -sample if sample < 0 else sample
    if mag > clip:
        mag = clip
    mag += bias
    exponent = 7
    mask = 0x4000
    while exponent > 0 and (mag & mask) == 0:
        exponent -= 1
        mask >>= 1
    mantissa = (mag >> (exponent + 3)) & 0x0F
    return (~(sign | (exponent << 4) | mantissa)) & 0xFF


def encode_pcm_for_codec(pcm_samples: list[int], codec: str) -> bytes:
    if codec in ("pcm16", "pcm8"):
        return struct.pack(f"<{len(pcm_samples)}h", *pcm_samples)
    if codec in ("mulaw16", "mulaw8"):
        return bytes(linear_to_mulaw_byte(s) for s in pcm_samples)
    raise ValueError(f"Unsupported codec: {codec}")


def synth_voiced_samples(sample_rate: int, duration_sec: float, freq_hz: float = 320.0, amplitude: int = 12000) -> list[int]:
    count = int(sample_rate * duration_sec)
    out = []
    for i in range(count):
        env = 0.7 + 0.3 * math.sin(2.0 * math.pi * 4.0 * i / sample_rate)
        val = int(amplitude * env * math.sin(2.0 * math.pi * freq_hz * i / sample_rate))
        out.append(max(-32767, min(32767, val)))
    return out


def load_wav_samples(wav_path: str, target_sr: int) -> list[int]:
    with wave.open(wav_path, "rb") as wf:
        if wf.getsampwidth() != 2:
            raise ValueError("WAV file must be 16-bit PCM")
        channels = wf.getnchannels()
        sr = wf.getframerate()
        raw = wf.readframes(wf.getnframes())
    total_samples = len(raw) // 2
    unpacked = struct.unpack(f"<{total_samples}h", raw)
    if channels > 1:
        mono = [sum(unpacked[i : i + channels]) // channels for i in range(0, total_samples, channels)]
    else:
        mono = list(unpacked)
    if sr == target_sr:
        return mono
    # Simple nearest/linear resampling for test convenience when WAV rate differs.
    ratio = sr / float(target_sr)
    out_len = max(1, int(len(mono) / ratio))
    return [mono[min(len(mono) - 1, int(i * ratio))] for i in range(out_len)]


def run_e2e(base_url: str, username: str, password: str, codec: str, wav_path: str | None):
    base = base_url.rstrip("/")
    ws_base = base.replace("https://", "wss://").replace("http://", "ws://")
    codec_id, sample_rate = CODEC_SPECS[codec]

    print(f"[1/6] Checking health at {base}/actuator/health ...")
    status, health = http_json(f"{base}/actuator/health")
    assert status == 200 and health.get("status") == "UP", f"Unexpected health response: {health}"
    print(f"      OK: {health}")

    print(f"[2/6] Logging in as '{username}' via local JWT /api/auth/login ...")
    _, login = http_json(
        f"{base}/api/auth/login",
        method="POST",
        payload={"username": username, "password": password},
    )
    token = login["token"]
    print(f"      OK: userId={login['user']['userId']} token_prefix={token[:18]}...")

    if wav_path:
        voiced_samples = load_wav_samples(wav_path, sample_rate)
        print(f"      Loaded WAV '{wav_path}' ({len(voiced_samples) / sample_rate:.2f}s @ {sample_rate}Hz)")
    else:
        voiced_samples = synth_voiced_samples(sample_rate, 1.2)
    silence_samples = [0] * int(sample_rate * 1.0)

    voiced_bytes = encode_pcm_for_codec(voiced_samples, codec)
    stream_bytes = encode_pcm_for_codec(voiced_samples + silence_samples, codec)
    bytes_per_100ms = (sample_rate // 10) * (2 if codec.startswith("pcm") else 1)

    ws_url = (
        f"{ws_base}/v4/listen?source=simulator&channels=1&codec={codec}"
        f"&sample_rate={sample_rate}&language=zh&device_id=sim-esp32-s3"
    )
    print(f"[3/6] Streaming simulated wearable audio ({codec} @ {sample_rate}Hz) to {ws_url} ...")
    ws = MinimalWebSocketClient(ws_url, headers={"Authorization": f"Bearer {token}"})
    ready = json.loads(ws.recv_text(timeout=5.0))
    assert ready.get("type") == "session_ready", f"Expected session_ready, got {ready}"
    print(f"      Connected: {ready}")

    for offset in range(0, len(stream_bytes), bytes_per_100ms):
        ws.send_binary(stream_bytes[offset : offset + bytes_per_100ms])
        time.sleep(0.02)

    received_segments = []
    conversation_id = None
    ws.send_text(json.dumps({"type": "finalize"}))

    deadline = time.time() + 15.0
    while time.time() < deadline:
        try:
            msg_text = ws.recv_text(timeout=2.0)
        except TimeoutError:
            if conversation_id is not None:
                break
            continue
        if msg_text is None:
            break
        parsed = json.loads(msg_text)
        if isinstance(parsed, list):
            received_segments.extend(parsed)
            print(f"      Live transcript push: {parsed}")
        elif isinstance(parsed, dict):
            print(f"      Lifecycle event: {parsed}")
            if parsed.get("type") == "memory_created":
                conversation_id = parsed.get("conversation_id")
                break
    ws.close()

    assert received_segments, "Did not receive any real-time transcript segments over /v4/listen"
    assert conversation_id is not None, "Did not receive memory_created event with conversation_id"

    print(f"[4/6] Verifying MySQL conversation #{conversation_id} via REST ...")
    _, detail = http_json(f"{base}/v1/conversations/{conversation_id}", token=token)
    assert detail["conversation"]["status"] == "COMPLETED", f"Unexpected detail: {detail}"
    assert len(detail["segments"]) >= 1, "No transcript segments stored in MySQL"
    print(
        f"      OK: title='{detail['conversation']['title']}', "
        f"segments={len(detail['segments'])}, audio_path='{detail['conversation']['audioPath']}'"
    )

    print(f"[5/6] Verifying idempotent offline sync (POST /v1/sync/audio x2, codec_id={codec_id}) ...")
    seq_id = f"sim-{codec}-{int(time.time())}"
    sync_payload = {
        "device_id": "sim-esp32-s3",
        "sequence_id": seq_id,
        "codec_id": codec_id,
        "sample_rate": sample_rate,
        "language": "zh",
        "audio_base64": base64.b64encode(voiced_bytes).decode("ascii"),
    }
    _, job1 = http_json(f"{base}/v1/sync/audio", method="POST", payload=sync_payload, token=token)
    _, job2 = http_json(f"{base}/v1/sync/audio", method="POST", payload=sync_payload, token=token)
    assert job1["status"] == "COMPLETED" and job1["id"] == job2["id"], f"Idempotency failed: {job1} vs {job2}"
    assert job1["conversationId"] == job2["conversationId"], "Duplicate conversation created for same sequence_id"
    print(f"      OK: jobId={job1['id']} status={job1['status']} conversationId={job1['conversationId']}")

    print("[6/6] Querying Qdrant cross-session memory via POST /v1/chat/ask ...")
    _, ask = http_json(
        f"{base}/v1/chat/ask",
        method="POST",
        payload={"question": "Captured speech segment local-sherpa pipeline", "limit": 5},
        token=token,
    )
    matches = ask.get("matches", [])
    assert matches, f"Qdrant returned zero memory matches: {ask}"
    hit_ids = {m["conversationId"] for m in matches}
    assert conversation_id in hit_ids or job1["conversationId"] in hit_ids, (
        f"Expected newly created conversation in Qdrant hits, got {hit_ids}"
    )
    print(f"      OK: Qdrant returned {len(matches)} match(es), provider={ask.get('provider')}")
    print(f"      Answer preview: {ask.get('answer', '')[:160]}")
    print(f"\nALL E2E CHECKS PASSED for codec={codec} (zero Firebase, zero Pinecone)!")


def main():
    parser = argparse.ArgumentParser(description="Simulate Omi wearable audio streaming against self-hosted omi-ai")
    parser.add_argument("--base-url", default="http://127.0.0.1:8080", help="Self-hosted omi-ai base HTTP URL")
    parser.add_argument("--username", default="admin", help="Local username")
    parser.add_argument("--password", default="omi123456", help="Local password")
    parser.add_argument("--codec", default="pcm16", choices=list(CODEC_SPECS.keys()), help="Simulated Omi audio codec")
    parser.add_argument("--wav", default=None, help="Optional 16-bit WAV file to stream instead of synthetic speech")
    args = parser.parse_args()
    try:
        run_e2e(args.base_url, args.username, args.password, args.codec, args.wav)
    except Exception as exc:
        print(f"E2E FAILED: {exc}", file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""
Lightweight spatial conference-room relay for off-the-shelf USB microphone arrays
(Seeed Studio ReSpeaker XVF3800, 360-degree DOA + 16 kHz PCM).

Streams 16 kHz mono PCM audio alongside real-time JSON DOA frames
({"type": "doa", "angle_deg": <0..359>}) over WS /v4/listen so omi-ai fuses
360-degree azimuth angles with local CPU voiceprints for 6-10 person rooms.

Supports both:
  1) Live ReSpeaker XVF3800 USB capture (requires optional `pyusb` + `sounddevice`)
  2) Zero-dependency hardware-free conference simulation (`--simulate-room 6`)
"""

import argparse
import json
import math
import struct
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import simulate_omi_ws as sim  # noqa: E402

XVF3800_VID = 0x2886
XVF3800_PID = 0x001A


def read_xvf3800_doa(usb_dev) -> int | None:
    """Reads the current 360-degree DOA azimuth from ReSpeaker XVF3800 over USB control transfer."""
    try:
        # XVF3800 control parameter: AEC/DOA resource 20, cmd 18 returns packed azimuth float/int
        raw = usb_dev.ctrl_transfer(0xC0, 0x00, 18, 20, 8, timeout=200)
        if len(raw) >= 4:
            angle = int(struct.unpack("<i", bytes(raw[:4]))[0]) % 360
            return angle
    except Exception:
        return None
    return None


def synth_participant(sample_rate: int, duration_sec: float, f0_hz: float) -> bytes:
    count = int(sample_rate * duration_sec)
    samples = []
    for i in range(count):
        t = i / float(sample_rate)
        env = 0.72 + 0.28 * math.sin(2.0 * math.pi * 3.2 * t)
        val = (
            0.65 * math.sin(2.0 * math.pi * f0_hz * t)
            + 0.25 * math.sin(2.0 * math.pi * f0_hz * 2.0 * t)
            + 0.12 * math.sin(2.0 * math.pi * f0_hz * 3.1 * t)
        )
        samples.append(max(-30000, min(30000, int(14000.0 * env * val))))
    return struct.pack(f"<{len(samples)}h", *samples)


def run_simulated_room(
    base_url: str,
    username: str,
    password: str,
    participants: int,
    space_id: int | None,
    device_id: str,
) -> int:
    base = base_url.rstrip("/")
    ws_base = base.replace("https://", "wss://").replace("http://", "ws://")

    _, login = sim.http_json(
        f"{base}/api/auth/login",
        method="POST",
        payload={"username": username, "password": password},
    )
    token = login["token"]

    space_qs = f"&space_id={space_id}" if space_id is not None else ""
    ws_url = (
        f"{ws_base}/v4/listen?source=conference&channels=1&codec=pcm16"
        f"&sample_rate=16000&language=zh&device_id={device_id}{space_qs}"
    )
    print(f"[XVF3800 Simulator] Connecting to {ws_url} ({participants} seated speakers)...")
    ws = sim.MinimalWebSocketClient(ws_url, headers={"Authorization": f"Bearer {token}"})
    ready = json.loads(ws.recv_text(timeout=5.0))
    assert ready.get("type") == "session_ready", f"Unexpected ready event: {ready}"

    silence = b"\x00\x00" * int(16000 * 1.0)
    step_deg = 360 // max(2, participants)
    f0_base = [125.0, 185.0, 260.0, 370.0, 520.0, 740.0, 960.0, 1220.0, 1500.0, 1820.0]

    for idx in range(participants):
        angle = (idx * step_deg) % 360
        f0 = f0_base[idx % len(f0_base)]
        ws.send_text(json.dumps({"type": "doa", "angle_deg": angle}))
        audio = synth_participant(16000, 1.15, f0) + silence
        for pos in range(0, len(audio), 3200):
            ws.send_binary(audio[pos : pos + 3200])
            time.sleep(0.01)
        print(f"  -> Streamed participant #{idx + 1} at DOA {angle:3d}° (f0={f0:.0f}Hz)")

    ws.send_text(json.dumps({"type": "finalize"}))
    conv_id = None
    live_segments = []
    deadline = time.time() + 20.0
    while time.time() < deadline:
        try:
            msg = ws.recv_text(timeout=2.0)
        except TimeoutError:
            if conv_id is not None:
                break
            continue
        if msg is None:
            break
        obj = json.loads(msg)
        if isinstance(obj, list):
            live_segments.extend(obj)
        elif isinstance(obj, dict) and obj.get("type") == "memory_created":
            conv_id = obj.get("conversation_id")
            break
    ws.close()

    assert conv_id is not None, "Did not receive memory_created event"
    _, detail = sim.http_json(f"{base}/v1/conversations/{conv_id}", token=token)
    labels = [(s["speakerLabel"], s.get("doaAngleDeg")) for s in detail["segments"]]
    print(f"[XVF3800 Simulator] Created conversation #{conv_id}: {len(labels)} segments -> {labels}")
    return int(conv_id)


def run_live_hardware(base_url: str, username: str, password: str, space_id: int | None, device_id: str):
    try:
        import sounddevice as sd  # type: ignore
    except ImportError:
        print("Live USB capture requires optional packages: pip install sounddevice pyusb", file=sys.stderr)
        sys.exit(2)

    usb_dev = None
    try:
        import usb.core  # type: ignore

        usb_dev = usb.core.find(idVendor=XVF3800_VID, idProduct=XVF3800_PID)
        if usb_dev is not None:
            print("Detected ReSpeaker XVF3800 USB DOA interface (2886:001a)")
        else:
            print("ReSpeaker XVF3800 USB control endpoint not found; streaming audio without DOA angles")
    except ImportError:
        print("pyusb not installed; streaming 16 kHz PCM without USB DOA polling")

    base = base_url.rstrip("/")
    ws_base = base.replace("https://", "wss://").replace("http://", "ws://")
    _, login = sim.http_json(
        f"{base}/api/auth/login",
        method="POST",
        payload={"username": username, "password": password},
    )
    token = login["token"]
    space_qs = f"&space_id={space_id}" if space_id is not None else ""
    ws_url = (
        f"{ws_base}/v4/listen?source=conference&channels=1&codec=pcm16"
        f"&sample_rate=16000&language=zh&device_id={device_id}{space_qs}"
    )
    ws = sim.MinimalWebSocketClient(ws_url, headers={"Authorization": f"Bearer {token}"})
    print("Connected:", ws.recv_text(timeout=5.0))
    last_doa = None
    last_poll = 0.0

    def callback(indata, frames, time_info, status):
        nonlocal last_doa, last_poll
        now = time.time()
        if usb_dev is not None and now - last_poll >= 0.25:
            last_poll = now
            angle = read_xvf3800_doa(usb_dev)
            if angle is not None and angle != last_doa:
                last_doa = angle
                ws.send_text(json.dumps({"type": "doa", "angle_deg": angle}))
        ws.send_binary(bytes(indata))

    print("Streaming live 16 kHz mono PCM from USB array... Press Ctrl+C to finalize and stop.")
    try:
        with sd.RawInputStream(samplerate=16000, blocksize=1600, dtype="int16", channels=1, callback=callback):
            while True:
                time.sleep(0.2)
    except KeyboardInterrupt:
        print("\nFinalizing conference session...")
        ws.send_text(json.dumps({"type": "finalize"}))
        time.sleep(1.5)
        ws.close()


def main():
    parser = argparse.ArgumentParser(description="ReSpeaker XVF3800 360-degree DOA conference relay for omi-ai")
    parser.add_argument("--base-url", default="http://127.0.0.1:8080", help="Self-hosted omi-ai HTTP base URL")
    parser.add_argument("--username", default="admin", help="Local username")
    parser.add_argument("--password", default="omi123456", help="Local password")
    parser.add_argument("--space-id", type=int, default=None, help="Optional team space ID")
    parser.add_argument("--device-id", default="respeaker-xvf3800", help="Conference array device ID")
    parser.add_argument("--simulate-room", type=int, default=0, help="Simulate N seated speakers (2-10) without hardware")
    args = parser.parse_args()

    if args.simulate_room > 0:
        count = max(2, min(args.simulate_room, 10))
        run_simulated_room(args.base_url, args.username, args.password, count, args.space_id, args.device_id)
    else:
        run_live_hardware(args.base_url, args.username, args.password, args.space_id, args.device_id)


if __name__ == "__main__":
    main()

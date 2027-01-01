# omi-ai

<p align="center">
  <strong>Community / Independent Self-Hosted Edition for <a href="https://github.com/BasedHardware/omi">BasedHardware/omi</a> — Zero Firebase. Zero Pinecone. 1-Command Docker Self-Hosted Java 25 / ONNX Backend, Vue 3.5 3-Column Workspace &amp; Zero-Firebase Flutter BLE Companion for Omi Pendant &amp; Omi Glass.</strong>
</p>

<p align="center">
  <a href="README.md">English</a> | <a href="README_CN.md">简体中文</a>
</p>

<p align="center">
  <a href="https://github.com/joey-zhou/omi-ai/releases"><img alt="Release" src="https://img.shields.io/github/v/release/joey-zhou/omi-ai?include_prereleases&color=1d63ed" /></a>
  <a href="https://github.com/joey-zhou/omi-ai/actions"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/joey-zhou/omi-ai/ci.yml?branch=main&label=CI" /></a>
  <img alt="Java 25" src="https://img.shields.io/badge/Java-25-orange?logo=openjdk" />
  <img alt="Spring Boot 4.2" src="https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?logo=springboot" />
  <img alt="Vue 3.5" src="https://img.shields.io/badge/Web-Vue%203.5-4FC08D?logo=vuedotjs" />
  <img alt="Flutter" src="https://img.shields.io/badge/Companion-Flutter%20BLE-02569B?logo=flutter" />
  <img alt="Qdrant" src="https://img.shields.io/badge/Vector%20DB-Qdrant-DC244C" />
  <img alt="License MIT" src="https://img.shields.io/badge/License-MIT-blue" />
</p>

<p align="center">
  <img src="docs/assets/omi-ai-demo.gif" alt="omi-ai 15-second walkthrough: Docker Compose startup, Android BLE companion, Vue 3.5 three-column waveform workspace, and Qdrant cross-modal search" width="100%" />
</p>

---

> **Community Edition Notice**: `omi-ai` is an **independent, community-built self-hosted edition** compatible with [BasedHardware/omi](https://github.com/BasedHardware/omi) open-source wearables and protocols (not affiliated with or endorsed by BasedHardware).  
> **v0.5.0 Available Now**: Portable **Self-Hosted Profile** export (`GET /api/self-hosted/profile`) & **multi-device local rename/tags** (`/v1/devices`), **finish-first streaming incremental summaries** over WebSocket + SSE (`GET /v1/conversations/{id}/summary/stream`), and **pluggable Memory Sinks** (`/v1/memory-sinks`) with enriched Obsidian Vault export + **SSRF-guarded external webhooks** (retry backoff + HMAC signing). Also includes pure-CPU **Sherpa-ONNX ASR**, zero-GPU `--profile local-asr` sidecar, and Official Omi App Custom STT + Developer Webhooks.

## Why `omi-ai`?

[BasedHardware/omi](https://github.com/BasedHardware/omi) created an awesome open-source AI wearable hardware ecosystem (Omi Pendant, Omi Glass ESP32-S3, and DIY Seeed XIAO BLE hardware). However, running a truly private, self-hosted setup in homelabs, company LANs, or mainland China hits three recurring roadblocks:

1. **Cloud-Locked Core Dependencies**: The upstream Python backend depends heavily on **Firebase Auth / Firestore**, cloud-only **Pinecone**, and cloud ASR (**Deepgram**).
2. **Hardcoded Mobile Endpoints & Heavy Upstream Client**: Pointing the official app away from `api.omi.me` requires rebuilding and re-signing a large Firebase-bound Flutter tree.
3. **Missing Desktop Review & Local Voiceprint Workflow**: Power users and teams want local CPU speaker diarization, synchronized waveform playback, meeting PDF reference + semantic indexing, and reliable offline sync recovery without any external cloud accounts.

`omi-ai` solves all three in a **100% standalone, single-repository MIT stack**—zero private dependencies, zero Firebase, zero Pinecone, zero AGPL models.

### Comparison vs. Upstream Backend

| Dimension | Official Omi Python Backend | `omi-ai` (Community Self-Hosted Edition) |
|---|---|---|
| **Auth & Primary DB** | Firebase Auth + Firestore | **MySQL 8.4 + Local HS256 JWT** (zero Google Cloud) |
| **Vector Memory Store** | Pinecone (managed cloud only) | **Qdrant** (100% local Docker container) |
| **ASR & Speaker ID** | Deepgram / Speechmatics cloud | **Pure-CPU Sherpa-ONNX (Whisper-Tiny int8 / Zipformer zh-en) OR Zero-GPU `--profile local-asr` Sidecar (`speaches:latest-cpu`) + Local Speaker ID (`NeMo TitaNet-Small` / `Whiten + AS-Norm`)** |
| **LLM Providers** | OpenAI-centric | **OpenAI-compatible, DeepSeek, Aliyun Bailian (Qwen), Volcengine, Ollama / vLLM** |
| **Companion App** | Firebase-bound app hardcoded to `api.omi.me` | **Official Omi iOS/Android App Custom STT (`WS /v1/custom-stt`) + Developer Webhooks (`POST /v1/webhooks/omi/{transcript,memory}`) + Zero-Firebase Flutter BLE Companion (`mobile-ble/`)** |
| **Web Review Workspace** | Minimal companion UI | **Vue 3.5 Three-Column Workspace: Timeline/Search + WaveSurfer Click-to-Seek + Speaker Rename + Action Items + Apache PDFBox/PDF.js Preview** |
| **Omi Glass Vision** | Cloud-coupled image pipeline | **Local BLE `19b10005` / `19b10006` JPEG Reassembly + `POST /v1/vision/frames` + Qdrant Indexing** |
| **Conference & Team Ops** | Personal mobile-only focus | **ReSpeaker XVF3800 360° DOA + Voiceprint Fusion, Team Spaces RBAC (`OWNER/EDITOR/VIEWER`), WeCom/Feishu/DingTalk/Slack Cards & Obsidian Sync** |
| **AI Client Ecosystem** | Cloud API / proprietary apps | **Built-in Streamable HTTP MCP Server (`POST /mcp` · 5 voice-memory tools for Claude / Cursor / Antigravity / Cherry Studio)** |
| **Zero-Hardware Start** | Requires hardware or mobile app | **Browser Live Mic (`/v4/listen`) + Multi-Rate Audio File Upload + Hot Web LLM/ASR Config & Daily/Weekly Digests** |
| **Offline Sync & Air-Gap** | Can stall in `Uploaded · processing` | **Idempotent `(deviceId, sequenceId)` Redis Lease Queue + 15s GHCR Pull + Air-Gapped Offline Bundle Packager** |

---

## Live Screenshots

### Vue 3.5 Three-Column Memory, Waveform & Document Workspace

<p align="center">
  <img src="docs/assets/web-workspace.png" alt="Vue 3.5 three-column workspace with WaveSurfer waveform playback, colored speaker chips, Omi Glass frame strip, action items, and local PDF.js preview" width="100%" />
</p>

### Spatial Conference-Room Mode (360° DOA + Team Spaces + Obsidian Sync)

<p align="center">
  <img src="docs/assets/conference-workspace.png" alt="Spatial conference-room workspace with 6 speakers separated by 360-degree DOA azimuths, team space switcher, webhook notifications, and Obsidian bidirectional sync" width="100%" />
</p>

### Android-First Zero-Firebase Flutter BLE Companion (`mobile-ble/`)

<p align="center">
  <img src="docs/assets/mobile-companion.png" alt="Zero-Firebase Flutter BLE companion showing live /v4/listen streaming, Android foreground keep-alive, and conversation history" width="100%" />
</p>

---

## Quick Start (15 Seconds via GHCR or Build From Source)

**Option A — Instant Prebuilt GHCR Images (Fastest, zero build wait):**

```bash
git clone https://github.com/joey-zhou/omi-ai.git
cd omi-ai
cp .env.example .env
docker compose -f docker-compose.ghcr.yml up -d
```

**Option B — Multi-Stage Build From Source (no local JDK/Node needed):**

```bash
git clone https://github.com/joey-zhou/omi-ai.git
cd omi-ai
cp .env.example .env
docker compose up -d
```

**Option C — With Zero-GPU CPU Local ASR Sidecar (`speaches:latest-cpu`, OpenAI-compatible):**

```bash
OMI_ASR_PROVIDER=local-sidecar docker compose --profile local-asr up -d
```

Or pull clean-room ONNX weights (`Silero VAD v5`, `NeMo TitaNet-Small`, `Sherpa-ONNX Whisper-Tiny int8`) directly into `./models/` for in-process pure-CPU inference:

```bash
python scripts/download_clean_models.py --hf-endpoint https://hf-mirror.com
```

Once healthy:
- **Web Three-Column Workspace**: `http://localhost:3000` (default local account: `admin` / `omi123456`)
  - Click **Start Recording (开始录音)** in the topbar to stream live browser mic audio directly to `/v4/listen`, or **Import Audio (导入音频)** to upload `.wav` recordings with instant speaker diarization—zero wearable hardware required to try!
  - Open **Settings / MCP (设置 / MCP)** to hot-configure DeepSeek / Qwen / Volcengine / OpenAI / Ollama keys without restarting Docker, inspect clean-room ONNX status, or copy your one-click MCP config.
- **Self-Hosted Profile Export**: `http://localhost:3000/api/self-hosted/profile` (one-click JSON copy/download wizard with Custom STT WS URL, Developer Webhooks, auth header templates & paired device nicknames)
- **Streaming Summary SSE**: `http://localhost:3000/v1/conversations/{id}/summary/stream` (finish-first incremental `summary_title`, `summary_delta`, `action_item`, and `summary_done` events)
- **Standard MCP Endpoint**: `http://localhost:3000/mcp` (JSON-RPC 2.0 Streamable HTTP)
- **Official Omi App Custom STT Endpoint**: `ws://localhost:3000/v1/custom-stt` (works with official iOS & Android Omi App live transcription and saved-recordings offline sync)
- **Official Omi App Developer Webhooks**: `http://localhost:3000/v1/webhooks/omi/transcript` & `http://localhost:3000/v1/webhooks/omi/memory` (copyable with token inside **Settings / MCP**)
- **Backend REST & WebSocket `/v4/listen`**: `http://localhost:8080` (`ws://localhost:8080/v4/listen`)
- **Qdrant Vector Dashboard**: `http://localhost:6333/dashboard`

### Connect Your Voice Memory to Claude / Cursor / Antigravity (MCP)

Add `omi-ai` as a personal or team voice-memory MCP server (exposes `search_memories`, `list_conversations`, `get_conversation`, `list_action_items`, `ask_memories`):

```json
{
  "mcpServers": {
    "omi-ai-memory": {
      "type": "http",
      "url": "http://localhost:3000/mcp",
      "headers": {
        "Authorization": "Bearer <YOUR_LOCAL_JWT_TOKEN>"
      }
    }
  }
}
```

### Hardware-Free End-to-End Verification

Verify WebSocket streaming (`pcm16` / `pcm8` / `mulaw16` / `mulaw8` or any local WAV file), idempotent offline sync, and Qdrant retrieval using only Python's standard library:

```bash
# Personal wearable / WAV streaming verification
python scripts/simulate_omi_ws.py --base-url http://127.0.0.1:8080 --codec pcm16

# 6-person ReSpeaker XVF3800 360-degree DOA conference-room simulation (no hardware required)
python scripts/respeaker_xvf3800_relay.py --base-url http://127.0.0.1:3000 --simulate-room 6

# Clean-room ONNX model validation / download & air-gapped offline bundle export
python scripts/download_clean_models.py --dry-run
python scripts/package_offline_bundle.py --version v0.2.0
```

### Connect the Official Omi App (iOS & Android) via Custom STT

Already using the official Omi iOS or Android app? No need to recompile or sideload—point **Settings → Developer Settings → Transcription → Custom** directly at your self-hosted `omi-ai` node (copy-ready inside the Web UI's **Settings / MCP** modal):

- **WebSocket URL**: `ws://<your-host>:3000/v1/custom-stt?language=en` (or `wss://...` behind TLS)
- **Header**: `Authorization: Bearer <YOUR_LOCAL_JWT_TOKEN>` (also accepts `Authorization: Token <token>` or `X-API-Key`)
- **Wire Compatibility**: Emits upstream `{"type":"Results","segments":[...]}` objects, handles `{"type":"CloseStream"}`, and natively supports the Saved Recordings offline backlog protocol (`source=offline`, `recording_id` deduplication with fast `duplicate: true` acks, `recorded_at` original timestamp preservation, and `{"type":"Done"}` confirmation only after durable persistence).
- **Developer Webhooks (`POST /v1/webhooks/omi/transcript` & `/memory`)**: Paste copy-ready URLs from **Settings / MCP** into the official Omi App Developer Webhook settings. Supports `Authorization: Bearer <jwt>`, `?token=<jwt>`, or `OMI_WEBHOOK_SECRET` + `?uid=<userId|username>&secret=<secret>`. Transcript webhooks deduplicate retried segments per `session_id`; memory webhooks deduplicate by `id` and sync atomically into **MySQL + Qdrant + Obsidian Vault (`./data/obsidian`)**.

### Connect Android BLE Companion in 3 Steps

1. Download **`omi-ai-companion-v0.5.0.apk`** from [GitHub Releases](https://github.com/joey-zhou/omi-ai/releases) and install on Android.
2. Open the **Profile / Node** tab, enter your self-hosted LAN/domain URL (e.g. `http://192.168.x.x:8080`), and sign in with `admin` / `omi123456` (or register a new local user).
3. Switch to the **Device** tab to scan & pair any Omi Pendant / Omi Glass / ESP32-S3 device over BLE GATT (`19b10000-...`)—or tap **Simulate** to test without hardware.

---

## Architecture

```mermaid
flowchart LR
    subgraph Hardware["Omi Compatible Hardware"]
        P["Omi Pendant / CV1 (nRF)"]
        G["Omi Glass (ESP32-S3)"]
        DIY["DIY Seeed XIAO BLE Sense"]
    end

    subgraph Relay["Mobile / Edge Relay"]
        BLE["mobile-ble (Zero-Firebase Flutter BLE)\nAndroid Foreground Service + Custom WS URL"]
    end

    subgraph Backend["omi-ai (Java 25 + Spring Boot 4.2)"]
        WS["/v4/listen WebSocket Ingress\nPCM / Mu-law / Opus -> 16kHz PCM"]
        AUDIO["Local CPU ONNX Pipeline\nSilero VAD + ASR SPI + Speaker ID (Whiten + AS-Norm)"]
        MEM["Memory & Action Extractor\nSpring AI 2.1 (Cloud / Ollama) + Qdrant"]
        VIS["Omi Glass & PDF Pipeline\nJPEG Frames + Apache PDFBox (Apache-2.0)"]
        WEB["Vue 3.5 Three-Column Workspace (:3000)\nWaveSurfer + Speaker Rename + PDF.js"]
    end

    subgraph Storage["100% Local Storage"]
        DB[("MySQL 8.4")]
        RD[("Redis 7.4")]
        QD[("Qdrant")]
    end

    P & G & DIY -->|BLE GATT 19b10001 / 19b10005| BLE
    BLE -->|WS /v4/listen & REST| WS
    BLE -->|POST /v1/vision/frames| VIS
    WS --> AUDIO --> MEM
    VIS --> MEM
    MEM <--> DB & RD & QD
    WEB <--> Backend
```

For complete protocol documentation (BLE GATT UUIDs, audio codec IDs `0/1/10/11/20`, Omi Glass JPEG framing `0xFF 0xFF`, and `/v4/listen` contract), see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

---

## Implemented Capabilities (`v0.5.0`)

- [x] **Self-Hosted Profile & Multi-Device Local Rename**: `GET /api/self-hosted/profile` exports copy-ready Custom STT WS URLs, Developer Webhook URLs, auth header templates (zero leaked secrets), and paired device metadata. `/v1/devices` manages local nicknames (e.g. `办公吊坠`), default languages, and binding tags across timeline, headers, and exports.
- [x] **Finish-First Streaming Incremental Summaries**: Recording end persists transcript segments first, streams readable `summary_title` / `summary_delta` / `action_item` / `summary_done` fragments over WebSocket and SSE (`GET /v1/conversations/{id}/summary/stream`), and offloads WAV persistence, Qdrant indexing, Memory Sinks, and enterprise webhook cards to virtual threads.
- [x] **Pluggable Memory Sinks & SSRF-Guarded Webhooks**: `/v1/memory-sinks` dispatches completed memories to Obsidian Vaults (with `device_name` and custom tags in YAML frontmatter) or external memory webhooks using device/tag/segment rules, optional transcript inclusion, HMAC-SHA256 signing, exponential-backoff retries, and fail-closed SSRF + redirect protection (`OMI_MEMORY_SINK_ALLOW_PRIVATE_URLS=false` by default).
- [x] **Real Pure-CPU Sherpa-ONNX ASR & Zero-GPU Sidecar**: Replaced all placeholder stubs with real `com.k2fsa.sherpa.onnx` CPU inference (Whisper-Tiny int8 MIT / streaming Zipformer zh-en Apache-2.0), optional `docker compose --profile local-asr` OpenAI-compatible sidecar (`speaches:latest-cpu`), verified clean-room URLs in [docs/models.manifest.example.json](docs/models.manifest.example.json), and explicit Web UI warning banners when weights or keys are absent.
- [x] **Official Omi App Developer Webhooks**: `POST /v1/webhooks/omi/transcript` (incremental segment dedupe) and `POST /v1/webhooks/omi/memory` (MySQL + Qdrant + Obsidian disk vault sync), supporting JWT or constant-time `OMI_WEBHOOK_SECRET` + `uid` auth and one-click URL copying in **Settings / MCP**.

- [x] **Zero-Cloud Core Stack**: MySQL 8.4 + Flyway migrations + Redis 7.4 + Qdrant + local HS256 JWT (zero Firebase, zero Pinecone) + 15s GHCR prebuilt Docker images.
- [x] **Browser Live Mic & Audio Upload**: Stream microphone PCM directly from the browser to `/v4/listen` with live subtitles, or upload `.wav`/`.pcm`/`.mp3`/`.m4a` recordings (`POST /v1/conversations/upload-audio`) with pure-Java multi-rate resampling and speaker diarization.
- [x] **Standard MCP Server (`POST /mcp`)**: Native JSON-RPC 2.0 Streamable HTTP server exposing 5 personal/team memory tools (`search_memories`, `list_conversations`, `get_conversation`, `list_action_items`, `ask_memories`) for Claude Desktop, Cursor, Antigravity, and Cherry Studio.
- [x] **Runtime Hot Settings & Daily/Weekly Digests**: Switch LLM/ASR providers (OpenAI / DeepSeek / Aliyun Bailian / Volcengine / Ollama) live from the Web UI without restarting containers, and generate cross-session Daily/Weekly Markdown reviews with optional Webhook delivery.
- [x] **Omi `/v4/listen` Protocol Compatibility**: Real-time WebSocket ingestion normalizing `pcm16`, `pcm8`, `mulaw16`, `mulaw8`, and pure-Java `opus` (Concentus) to 16 kHz mono PCM.
- [x] **Clean-Room ONNX Audio Registry & Local CPU Speaker ID**: Strict permissive-license model registry (`Apache-2.0`/`MIT`/`CC0` only, rejecting NC-ND/AGPL packs; see [docs/MODELS.md](docs/MODELS.md)), optional ONNX speech separation + `ERes2NetV2` speaker embeddings + `Whiten + AS-Norm` scoring & retroactive rename.
- [x] **Spatial Conference-Room Mode (`ReSpeaker XVF3800`)**: Fuses 360° USB DOA azimuth angles (`{"type":"doa","angle_deg":...}`) with local voiceprints for 6–10 person conference rooms via [scripts/respeaker_xvf3800_relay.py](scripts/respeaker_xvf3800_relay.py).
- [x] **Enterprise Action-Item Webhook Cards**: Automatic meeting summary & checklist push to **WeCom (企业微信)**, **Feishu (飞书交互卡片 + HMAC)**, **DingTalk (钉钉)**, **Slack (Block Kit)**, and generic signed webhooks.
- [x] **Team Shared Knowledge Spaces RBAC & Obsidian Bidirectional Sync**: Multi-user shared spaces (`OWNER`/`EDITOR`/`VIEWER`) scoped across MySQL & Qdrant, full Obsidian Vault `.zip` / single `.md` export, edited Markdown write-back import, and 1-command air-gapped offline packaging (`scripts/package_offline_bundle.py`).
- [x] **Vue 3.5 Three-Column Workspace (`web/`)**: Timeline/search + space switcher, `wavesurfer.js` HTTP 206 click-to-seek, colored speaker chips + 360° DOA badges, Omi Glass lightbox, Qdrant Q&A, action items, and pure Apache-2.0 **Apache PDFBox + PDF.js** preview.
- [x] **Android-First Zero-Firebase Flutter BLE Companion (`mobile-ble/`)**: Direct `flutter_blue_plus` GATT audio & Omi Glass `19b10005`/`19b10006` JPEG reassembly, Android Foreground Service lock-screen keep-alive, offline ring-buffer sync, prebuilt Release APK, and iOS `--no-codesign` CI verification.

---

## Hardware Compatibility

| Device | Chipset | Transport | Status |
|---|---|---|---|
| **Omi Pendant / DevKit / CV1** | Nordic nRF52840 (Zephyr) | BLE GATT (`19b10000-...`, Opus / PCM / Mu-law) | Supported (`v0.1.0`) |
| **Omi Glass / ESP32-S3** | ESP32-S3 (+ Camera) | BLE Audio + JPEG (`19b10005` / `19b10006`) | Supported (`v0.1.0`) |
| **DIY Pendant (Seeed XIAO BLE Sense)** | nRF52840 | BLE GATT (`19b10000-...`) | Supported (`v0.1.0`) |
| **ReSpeaker XVF3800 USB Array** | XMOS XVF3800 (4-Mic) | USB 16 kHz PCM + 360° DOA (`respeaker_xvf3800_relay.py`) | Supported (`v0.2.0`) |
| **Hardware-Free Simulator / WAV Input** | Any OS | Direct WebSocket `/v4/listen` (`scripts/simulate_omi_ws.py`) | Verified (`v0.1.0`+) |

---

## Repository Structure

```text
omi-ai/
├── server/                 # Standalone Java 25 + Spring Boot 4.2 + Spring AI 2.1 backend
│   └── src/main/java/.../
│       ├── adapter/omi/    # Isolated /v4/listen WS, codec normalizer, Omi Glass vision APIs
│       ├── audio/          # VAD, ASR SPI, local CPU speaker ID (Whiten + AS-Norm)
│       ├── memory/         # MySQL/Qdrant persistence, RAG gateway, idempotent offline sync
│       ├── workspace/      # Filtered timeline, HTTP 206 Range WAV, Apache PDFBox attachments
│       └── security/       # Local HS256 JWT & per-user isolation
├── web/                    # Vue 3.5 + TypeScript + Ant Design Vue + WaveSurfer.js + PDF.js
├── mobile-ble/             # Android-first zero-Firebase Flutter BLE companion (MIT / BSD-3 deps)
├── scripts/                # Zero-dependency Python /v4/listen E2E audio simulator
├── docs/
│   ├── ARCHITECTURE.md     # Protocol specs, GATT UUIDs, and module boundaries
│   └── assets/             # Demo GIF & screenshots
├── docker-compose.yml      # Full self-hosted stack (MySQL + Redis + Qdrant + Backend + Web)
├── .env.example            # Configuration template
└── LICENSE                 # MIT License
```

---

## Roadmap

- **`v0.1.0` (Shipped)**: Standalone zero-cloud backend, `/v4/listen` multi-codec streaming, idempotent offline sync, local CPU speaker diarization + retroactive rename, Vue 3.5 three-column waveform/PDF workspace, Omi Glass JPEG pipeline, and zero-Firebase Android Release APK.
- **`v0.2.0` (Shipped)**: Clean-room ONNX model pack registry & HuggingFace guide ([docs/MODELS.md](docs/MODELS.md)), ReSpeaker XVF3800 360° DOA + voiceprint spatial conference mode, WeCom/Feishu/DingTalk/Slack webhook cards, Team Shared Knowledge Spaces RBAC, Obsidian bidirectional Markdown/Vault sync, and air-gapped offline bundle packager.
- **`v0.3.0` / `v0.3.1` (Shipped)**: Browser live microphone recording (`/v4/listen`) & audio file upload, standard Streamable HTTP MCP Server (`POST /mcp` · 5 voice-memory tools), hot-configurable LLM/ASR Web UI, Daily/Weekly Memory Digests, GHCR prebuilt Docker images, and Official Omi App Custom STT (`WS /v1/custom-stt`).
- **`v0.4.0` (Shipped)**: Real pure-CPU Sherpa-ONNX ASR (zero fake placeholder transcripts), zero-GPU `docker compose --profile local-asr` CPU sidecar, real verified clean-room model manifest (`Silero VAD v5`, `NeMo TitaNet-Small`, `Whisper-Tiny int8`), explicit Web UI ASR readiness banner, and Official Omi App Developer Webhooks (`POST /v1/webhooks/omi/{transcript,memory}`).
- **`v0.5.0` (Shipped)**: Self-Hosted Profile export (`GET /api/self-hosted/profile`), multi-device local rename/tags (`/v1/devices`), finish-first streaming incremental summaries (`WS` + `SSE /v1/conversations/{id}/summary/stream`), and pluggable Memory Sinks (`/v1/memory-sinks`) with enriched Obsidian Vault export and SSRF-guarded external webhooks.
- **`v0.6` (Next)**: Mobile team-space switcher, multi-language real-time translation overlay, and automated release packaging.

---

## Acknowledgments & License

- Built with deep respect for the upstream open-source wearable hardware & firmware community at [BasedHardware/omi](https://github.com/BasedHardware/omi).
- Released under the [MIT License](LICENSE).

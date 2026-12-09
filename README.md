# omi-ai

<p align="center">
  <strong>Community / Independent Self-Hosted Edition for <a href="https://github.com/BasedHardware/omi">BasedHardware/omi</a> — Zero Firebase. Zero Pinecone. 1-Command Docker Self-Hosted Java 25 / ONNX Backend &amp; Lightweight Flutter BLE Companion for Omi Pendant &amp; Omi Glass.</strong>
</p>

<p align="center">
  <a href="README.md">English</a> | <a href="README_CN.md">简体中文</a>
</p>

<p align="center">
  <img alt="Java 25" src="https://img.shields.io/badge/Java-25-orange?logo=openjdk" />
  <img alt="Spring Boot 4.2" src="https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F?logo=springboot" />
  <img alt="Flutter" src="https://img.shields.io/badge/Companion-Flutter%20BLE-02569B?logo=flutter" />
  <img alt="Qdrant" src="https://img.shields.io/badge/Vector%20DB-Qdrant-DC244C" />
  <img alt="License MIT" src="https://img.shields.io/badge/License-MIT-blue" />
</p>

---

> **Community Edition Notice**: `omi-ai` is an **independent, community-built self-hosted edition** compatible with [BasedHardware/omi](https://github.com/BasedHardware/omi) open-source hardware and protocols (not affiliated with or endorsed by BasedHardware).  
> **Project Status**: Early scaffold & protocol alignment stage. Interfaces, Flutter BLE companion, and Docker Compose templates are under active development. Star or watch this repo to follow upcoming releases.

## Why `omi-ai`?

[BasedHardware/omi](https://github.com/BasedHardware/omi) has built an extraordinary open-source AI wearable ecosystem (Omi Pendant, Omi Glass ESP32-S3, and DIY BLE hardware). However, self-hosting the upstream Python backend in private networks, homelabs, or mainland China hits three recurring friction points:

1. **Cloud-Locked Core Dependencies**: The default backend relies on **Firebase Auth / Firestore** and **Pinecone** (cloud-only vector database) plus third-party cloud ASR (**Deepgram**).
2. **Hardcoded Mobile Endpoints & Heavy Upstream Client**: Re-pointing the official mobile client away from `api.omi.me` requires compiling a heavy Firebase-bound Flutter tree and re-signing custom builds.
3. **Production Multi-User & Workspace Gaps**: Teams, privacy-focused power users, and hardware integrators need a single-command Docker stack with local ONNX speech pipelines, accurate speaker identification, and a rich web review workspace.

`omi-ai` provides a **100% standalone, self-contained, data-sovereign alternative** engineered on **Java 25 + Spring Boot 4.2 + ONNX Runtime + Qdrant + Vue 3** (zero private dependencies—clone and build directly), paired with an **Android-first, zero-Firebase Lightweight Flutter BLE Companion** (`mobile-ble/`) featuring lock-screen background BLE streaming keep-alive, custom backend URL configuration, and prebuilt Android APKs on GitHub Releases (with iOS maintained via open-source GitHub Actions CI compile checks).

### Comparison vs. Upstream Backend

| Dimension | Official Omi Python Backend | `omi-ai` (Community Self-Hosted Edition) |
|---|---|---|
| **Auth & Primary DB** | Firebase Auth + Firestore | **MySQL 8.4 / PostgreSQL + Self-Hosted JWT** (zero Google Cloud) |
| **Vector Memory Store** | Pinecone (managed cloud only) | **Qdrant** (fully local Docker container) |
| **ASR & Voiceprint** | Deepgram / Speechmatics cloud | **Local Sherpa-ONNX / Domestic & OpenAI-compatible Cloud ASR + Local ONNX Speaker ID** |
| **LLM Providers** | OpenAI-centric | **OpenAI-compatible, DeepSeek, Qwen/Bailian, Volcengine, Ollama / vLLM** |
| **Companion App** | Firebase-bound Flutter app hardcoded to `api.omi.me` | **Android-First Zero-Firebase Flutter BLE Companion (`mobile-ble/`, lock-screen keep-alive + Release APK; iOS CI compile-check)** |
| **Web Review Workspace** | Minimal companion UI | **3-Column Workspace: Timeline + Waveform Transcript + Document/Action-Item Panel** |
| **Deployment & Build** | Multi-cloud env + Firebase emulators | **100% Standalone Single-Repo Build + 1-Command `docker compose up -d` (air-gapped & China-network friendly)** |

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
        BLE["mobile-ble (Zero-Firebase Flutter BLE)\nBackground Keep-Alive + Custom WS URL"]
    end

    subgraph Backend["omi-ai (Java 25 + Spring Boot 4.2)"]
        WS["/v4/listen WebSocket Ingress\nOpus/PCM16 Decode + Buffer"]
        AUDIO["Local ONNX Audio Pipeline\nVAD + Streaming ASR + Speaker ID"]
        MEM["Memory & Action Extractor\nLLM (Cloud / Ollama) + Qdrant"]
        VIS["Omi Glass Frame Handler\nJPEG Reassembly + Vision Tagging"]
        WEB["Vue 3.5 3-Column Workspace\nWaveform + Search + Docs"]
    end

    subgraph Storage["100% Local Storage"]
        DB[("MySQL 8.4")]
        RD[("Redis 7.4")]
        QD[("Qdrant")]
    end

    P & G & DIY -->|BLE GATT Notify| BLE
    BLE -->|WSS /v4/listen & REST| WS
    BLE -->|JPEG Frames| VIS
    WS --> AUDIO --> MEM
    VIS --> MEM
    MEM <--> DB & RD & QD
    WEB <--> Backend
```

For full protocol details (BLE GATT UUIDs, audio codec IDs, background BLE keep-alive, Omi Glass JPEG framing, and `/v4/listen` contract), see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

---

## Planned Features

- [ ] **Zero-Cloud Core Stack**: Complete replacement of Firebase Auth, Firestore, and Pinecone with MySQL 8.4 + Redis 7.4 + Qdrant + JWT.
- [ ] **Omi `/v4/listen` Protocol Compatibility**: Native WebSocket audio ingestion supporting `pcm16`, `pcm8`, `mulaw`, and `opus` (16 kHz mono).
- [ ] **Android-First Zero-Firebase Flutter BLE Companion (`mobile-ble/`)**: Verified on real Android + ESP32-S3 hardware with Android Foreground Service lock-screen BLE keep-alive, custom backend URL, JWT login, offline ring-buffer retry, and prebuilt Android APK releases on GitHub (iOS kept verified via open-source GitHub Actions compile checks).
- [ ] **Local-First Speech & Voiceprint Pipeline**: Pure-CPU ONNX VAD, streaming ASR (Sherpa-ONNX / cloud providers), and speaker identification (`ERes2NetV2` + anonymous speaker clustering & one-click rename).
- [ ] **3-Column Memory & Meeting Workspace (`web/`)**: Timeline navigation, speaker-labeled transcripts with synchronized waveform playback (`wavesurfer.js`), cross-conversation Qdrant semantic Q&A, action items, and attached PDF viewing.
- [ ] **Omi Glass Vision Capture**: BLE photo stream reassembly (`19b10005` / `19b10006`) with multimodal scene memory indexing.
- [ ] **Reliable Offline Sync Recovery**: Idempotent upload queue designed to avoid stuck processing states after intermittent BLE/network dropouts.

---

## Hardware Compatibility

| Device | Chipset | Transport | Status |
|---|---|---|---|
| **Omi Pendant / DevKit / CV1** | Nordic nRF52840 (Zephyr) | BLE GATT (`19b10000-...`) | Target v0.1 |
| **Omi Glass / ESP32-S3** | ESP32-S3 (+ Camera optional) | BLE Audio + JPEG (`19b10005`) | Primary Test Target (v0.1/v0.2) |
| **DIY Pendant (Seeed XIAO BLE Sense)** | nRF52840 | BLE GATT (`19b10000-...`) | Target v0.1 |
| **Browser / Desktop Mic** | Any OS | Direct WebSocket `/v4/listen` | Target v0.1 |

---

## Quick Start (Docker Compose)

> Note: Service containers are wired via the template below; runnable Docker images and prebuilt Flutter companion APKs will be published starting with `v0.1.0`.

```bash
git clone https://github.com/joey-zhou/omi-ai.git
cd omi-ai
cp .env.example .env
# Edit .env to configure your LLM / ASR provider (or local Ollama / Sherpa-ONNX)
docker compose up -d
```

Once started:
- Web Workspace: `http://localhost:8080`
- WebSocket Ingestion Endpoint: `ws://localhost:8080/v4/listen`
- Qdrant Dashboard: `http://localhost:6333/dashboard`

---

## Repository Structure

```text
omi-ai/
├── server/                 # Self-contained Java 25 + Spring Boot 4.2 backend (zero private deps)
├── mobile-ble/             # Android-first zero-Firebase Flutter BLE companion (Release APK + iOS CI check)
├── web/                    # Vue 3.5 + TypeScript 3-column memory workspace
├── docs/
│   └── ARCHITECTURE.md     # Protocol specs, GATT UUIDs, and system design
├── docker-compose.yml      # All-in-one self-hosted stack (MySQL + Redis + Qdrant + omi-ai)
├── .env.example            # Configuration template
└── LICENSE                 # MIT License
```

---

## Roadmap

- **v0.1 (Core Loop)**: Standalone zero-cloud auth/DB/Qdrant stack, `/v4/listen` Opus/PCM streaming, local/cloud ASR, and Android-first zero-Firebase Flutter BLE companion APK (real Android + ESP32-S3 verified; iOS CI compile-check).
- **v0.2 (Speaker ID & Workspace)**: On-premise speaker identification & clustering, 3-column waveform workspace, action-item extraction, and Omi Glass JPEG vision pipeline.
- **v0.3 (Resilience & Conference Extension)**: Idempotent offline sync queue, multi-user team spaces, and optional USB spatial microphone array (e.g., ReSpeaker XVF3800) conference-room ingestion.

---

## Acknowledgments & License

- Built with deep respect for the upstream open-source hardware and firmware ecosystem at [BasedHardware/omi](https://github.com/BasedHardware/omi).
- Released under the [MIT License](LICENSE).

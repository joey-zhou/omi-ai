# Architecture & Protocol Specification

## 1. Design Goals

`omi-ai` is an independent, community-built **data-sovereign, self-hosted backend and Flutter companion stack** compatible with [BasedHardware/omi](https://github.com/BasedHardware/omi) wearables (Omi Pendant / CV1 and Omi Glass ESP32-S3).

Core architectural invariants:

1. **Zero Managed Cloud Lock-in**: Every stateful layer runs locally via Docker Compose (`MySQL 8.4` for relational entities, `Redis 7.4` for session state & idempotent job queues, `Qdrant` for semantic vector memory, and local filesystem/MinIO-compatible object storage for raw audio & frames).
2. **Protocol Fidelity Isolated in Adapters**: Upstream Omi BLE GATT and WebSocket `/v4/listen` framing stay encapsulated inside dedicated adapter packages so core domain logic (conversations, speaker profiles, vector memories, action items) stays decoupled from upstream transport changes.
3. **CPU-First Local ONNX Pipeline**: Real-time VAD, streaming ASR (optional cloud switch), and speaker embedding extraction run in bounded platform thread pools using ONNX Runtime without requiring a dedicated server GPU.
4. **Android-First Zero-Firebase Flutter BLE Relay**: The lightweight `mobile-ble/` Flutter companion app (primary target tested on real Android devices with background Foreground Service keep-alive and prebuilt GitHub Release APKs; iOS maintained via open-source GitHub Actions CI compile verification) eliminates the need to fork or re-sign the upstream client just to change the target backend URL.
5. **100% Standalone Single-Repository Build**: All backend, web, and mobile modules build directly from public registries (Maven Central, npm, pub.dev) with zero private dependencies, enabling reproducible `git clone` builds anywhere.

---

## 2. Upstream Hardware & BLE GATT Contract

`mobile-ble/` interacts directly with standard Omi wearable firmware over Bluetooth Low Energy (BLE) GATT via `flutter_blue_plus`:

### 2.1 Primary Omi Audio & Vision Service

- **Custom Service UUID**: `19b10000-e8f2-537e-4f6c-d104768a1214`

| Characteristic UUID | Direction | Purpose |
|---|---|---|
| `19b10001-e8f2-537e-4f6c-d104768a1214` | `Notify` | Live raw audio packet stream from wearable |
| `19b10002-e8f2-537e-4f6c-d104768a1214` | `Read` | Active audio codec identifier (`uint8`) |
| `19b10005-e8f2-537e-4f6c-d104768a1214` | `Notify` / `Read` | Omi Glass fragmented JPEG photo stream |
| `19b10006-e8f2-537e-4f6c-d104768a1214` | `Write` / `Read` | Omi Glass snapshot interval control (`uint8`, seconds; e.g., `0x05` = 5s) |

Standard BLE services also queried for telemetry:
- **Battery Service**: `0000180f-0000-1000-8000-00805f9b34fb` (Level characteristic `00002a19-...`)
- **Device Information Service**: `0000180a-0000-1000-8000-00805f9b34fb`

### 2.2 Supported Audio Codec IDs (`19b10002-...`)

| Codec ID | Format | Sample Rate | Channels / Bit Depth |
|---|---|---|---|
| `0` | PCM | 16 kHz | 16-bit mono |
| `1` | PCM | 8 kHz | 16-bit mono |
| `10` | Mu-law | 16 kHz | 8-bit mono |
| `11` | Mu-law | 8 kHz | 8-bit mono |
| `20` | **Opus** | 16 kHz | 16-bit mono (~32 kbps) |

### 2.3 Omi Glass JPEG Frame Reassembly (`19b10005-...`)

Each BLE notification carries a chunk of a compressed JPEG frame:
1. **Bytes `0..1`**: 2-byte packet sequence index (used for ordering & loss detection).
2. **Bytes `2..N`**: Binary JPEG slice (typically up to ~198–200 bytes depending on negotiated MTU).
3. **End-of-Frame Marker**: A terminal packet containing `0xFF 0xFF` signals frame completion.

`mobile-ble/` reassembles complete frames locally and uploads them to `POST /v1/vision/frames` with timestamp and active `sessionId`.

### 2.4 Background BLE Streaming Keep-Alive (Android-First)

- **Android (Primary / Real-Device Target)**: Runs a persistent Foreground Service (`flutter_foreground_task`) holding wake-lock while streaming BLE audio so OS Doze mode does not terminate WebSocket forwarding when the screen locks. Prebuilt `.apk` artifacts are published directly via GitHub Releases for zero-setup installation.
- **iOS (Community / CI Compile-Check Only)**: Retains `UIBackgroundModes` (`bluetooth-central`) configuration and open-source GitHub Actions build verification (`--no-codesign`) alongside local ring-buffer persistence, without dedicated App Store signing or distribution overhead.

---

## 3. Ingestion & Processing Pipeline

### 3.1 Real-Time WebSocket Audio Endpoint (`/v4/listen`)

Clients stream audio to the Java 25 WebSocket endpoint using Omi-compatible query parameters:

```text
wss://<your-host>/v4/listen?source=mobile&channels=1&codec=opus&sample_rate=16000&language=zh
```

- **Authentication**: Standard `Authorization: Bearer <jwt>` header (issued by local `POST /api/auth/login`), eliminating Firebase Auth.
- **Ingress Decoding**: Incoming `opus` / `mulaw` / `pcm8` frames are normalized to 16 kHz 16-bit mono PCM in an isolated virtual-thread session pipeline.
- **Audio Processing Stages**:
  1. **VAD Segmentation**: Silero VAD detects speech boundaries and emits utterances with accurate start/end offsets (`startMs`, `endMs`) for waveform playback synchronization.
  2. **Streaming ASR**: Pluggable provider interface supporting local pure-CPU Sherpa-ONNX streaming recognition (Paraformer/Zipformer) as well as cloud providers (Aliyun Bailian, Volcengine, OpenAI-compatible).
  3. **Local Speaker Identification**: On-premise speaker embedding extraction (`ERes2NetV2` + calibration) matches utterances against enrolled household/team voiceprints or assigns anonymous cluster IDs (`Speaker A`, `Speaker B`) that users can rename retroactively in the web console.
  4. **Conversation Finalization**: After configurable silence timeout or manual stop, an async worker persists raw audio, triggers structured summary + action-item extraction via the configured LLM (cloud or local Ollama/vLLM), and writes chunk embeddings into **Qdrant** with payload metadata (`userId`, `conversationId`, `speakerId`, `timestamp`).

### 3.2 Idempotent Offline Audio Sync Queue

To prevent offline recordings from getting permanently stuck in intermediate processing states during unstable connections:
- Every offline upload receives a deterministic `deviceId + sequenceId` idempotency key.
- Processing state transitions (`UPLOADED -> TRANSCRIBING -> EXTRACTING -> COMPLETED | FAILED`) are tracked in MySQL with lease timeouts in Redis so stale jobs automatically recover and retry without manual intervention.

---

## 4. Module Layout & Dependency Boundaries

```text
server/
  ├── adapter/omi/        # /v4/listen WS handler, REST parity endpoints, Omi Glass upload
  ├── audio/              # Codec normalization, VAD, ASR provider SPI, speaker embedding
  ├── memory/             # Conversation lifecycle, Qdrant vector repository, LLM extraction
  ├── workspace/          # 3-column workspace APIs, HTTP 206 audio range streaming, Apache PDFBox (Apache-2.0) attachments
  └── security/           # Local HS256 JWT auth, multi-user isolation

mobile-ble/               # Zero-Firebase Flutter BLE companion (Android-first APK + iOS CI compile-check)
web/                      # Vue 3.5 + TypeScript + Ant Design Vue + WaveSurfer.js + PDF.js (:3000)
```

### Standalone Self-Contained Modules

`omi-ai` is intentionally self-contained inside a single repository with **zero private external library dependencies**. Authentication (local JWT), multi-provider LLM routing (Spring AI + OpenAI-compatible / Ollama), virtual-thread audio pipelines, Omi protocol adapters, and the Vue 3.5 workspace are built directly from standard public dependencies (`Maven Central`, `npm`, `pub.dev`) so any contributor or self-hoster can clone, build, and deploy out of the box.

---

## 5. Spatial Conference-Room Mode, Team Spaces & Obsidian Sync (Implemented in v0.2.0)

Beyond personal wearables, the ingestion and memory core supports multi-participant conference rooms and team collaboration:

- **360° DOA + Voiceprint Fusion**: USB microphone array relays (such as `scripts/respeaker_xvf3800_relay.py` for the off-the-shelf 4-mic **ReSpeaker XVF3800**) send JSON azimuth telemetry (`{"type":"doa","angle_deg":120}`) alongside 16 kHz PCM on `/v4/listen`. `SpatialSpeakerFusion` fuses circular angular affinity with local CPU voiceprint cosine scores to separate 6–10 seated speakers cleanly.
- **Clean-Room Model Governance**: `CleanRoomModelRegistry` (`GET /v1/models/status`) enforces permissive-only licenses (`Apache-2.0`, `MIT`, `CC0-1.0`, `BSD-3-Clause`) and rejects NC-ND/AGPL packs. See [docs/MODELS.md](MODELS.md).
- **Team Shared Knowledge Spaces & Webhooks**: `omi_space` / `omi_space_member` (`OWNER` / `EDITOR` / `VIEWER`) scope both MySQL timelines and Qdrant semantic retrieval, while `WebhookDeliveryService` dispatches formatted summary & action-item cards to WeCom, Feishu (HMAC signed), DingTalk, Slack, and generic webhooks.
- **Obsidian Bidirectional Sync**: `GET /v1/conversations/{id}/markdown` and `GET /v1/export/obsidian` export structured YAML frontmatter + checklist notes, while `POST /v1/import/markdown` syncs edited summaries and `- [x]` action-item states back to MySQL and Qdrant.

## 6. Browser Capture, Standard MCP Server, Digests & Official Omi Custom STT (Implemented in v0.3.0 – v0.3.1)

- **Browser Live Mic & Audio Upload**: The Vue 3.5 workspace streams downsampled 16 kHz PCM directly from browser microphones to `WS /v4/listen` and accepts offline audio uploads via `POST /v1/conversations/upload-audio` (pure-Java multi-rate WAV/PCM decoder + optional ffmpeg transcode).
- **Model Context Protocol (`POST /mcp`)**: Native JSON-RPC 2.0 Streamable HTTP MCP server protected by the same local JWT auth, exposing `search_memories`, `list_conversations`, `get_conversation`, `list_action_items`, and `ask_memories` to Claude Desktop, Cursor, Antigravity, and Cherry Studio.
- **Hot Runtime Configuration & Digests**: `omi_runtime_setting` (`GET/PUT /v1/settings/runtime`) lets operators switch LLM/ASR providers live without container restarts, while `MemoryDigestService` (`POST /v1/digests/generate`) compiles daily/weekly cross-session summaries and open action-item reviews with optional webhook push.
- **Official Omi App Custom Live STT & Saved Recordings (`WS /v1/custom-stt`, v0.3.1)**: Speaks the upstream `BasedHardware/omi` Custom STT WebSocket contract (`Authorization: Bearer|Token` / `X-API-Key`, `{"type":"Results","segments":[...]}` envelope, `{"type":"CloseStream"}`) and the Saved Recordings backlog protocol (`source=offline`, `recording_id` deduplication backed by `omi_sync_job` + Redis lease locking, `recorded_at` capture timestamp preservation, mid-stream drop protection, and durable `{"type":"Done"}` acknowledgements).

## 7. Self-Hosted Profile, Device Metadata, Finish-First Streaming Summaries & Memory Sinks (Implemented in v0.5.0)

- **Multi-Device Metadata (`/v1/devices`) & Self-Hosted Profile (`GET /api/self-hosted/profile`)**: Extends `omi_device` with `custom_name`, `default_language`, and `tags_json` so users can rename wearables locally (auto-merged with devices discovered from historical recordings) and export a secret-free self-hosted integration profile JSON with sanitized reverse-proxy URLs (`X-Forwarded-Proto` / `X-Forwarded-Host`), auth header templates, and copy-ready setup snippets.
- **Finish-First Streaming Summary Pipeline**: On recording completion, `ConversationLifecycleService` persists the conversation and transcript segments first, emits `summary_started` with the new `conversation_id`, streams readable `summary_title` / `summary_delta` / `action_item` / `summary_done` events via `StructuredSummaryStreamParser` + `SummaryStreamHub` over both `WS /v4/listen` and `GET /v1/conversations/{id}/summary/stream` (SSE), marks the conversation `COMPLETED`, and then offloads WAV storage, Qdrant indexing, Memory Sinks, and enterprise webhook cards to virtual threads.
- **Pluggable Memory Sinks (`/v1/memory-sinks`)**: `MemorySinkDispatcher` routes completed memories by `device_uid`, `tag`, and `min_segments` rules to either `ObsidianVaultMemorySink` (YAML frontmatter enriched with `device_name` and custom tags) or `WebhookMemorySink` (HMAC-SHA256 signing, exponential backoff retries on `5xx`/`429`/IO errors, and fail-closed `SsrfGuard` blocking loopback, private LAN, CGNAT, link-local/cloud metadata, IPv4-mapped IPv6, embedded credentials, non-HTTP schemes, and redirects).

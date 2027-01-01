# Changelog

All notable changes to `omi-ai` are documented in this file.

## [0.5.0] - 2027-01-01

Aligned with popular upstream `BasedHardware/omi` PRs (`#27494` self-hosted backend config, `#14289` local device rename, `#27116` finish-first streaming summaries, `#26830` external memory plugins):

### Added
- **Self-Hosted Profile Export (`GET /api/self-hosted/profile`)**: Exports portable JSON integration settings including Custom STT WebSocket URL, Developer Webhook URLs, auth header templates (without leaking secrets), paired device metadata, runtime summary, and one-click copy/download wizard in the Web console.
- **Multi-Device Local Rename & Metadata (`/v1/devices`)**: Flyway `V5` extends `omi_device` with `custom_name`, `default_language`, and `tags_json` so users can assign nicknames (e.g. `办公吊坠`) and tags (e.g. `随身录音`) to each paired wearable, automatically surfaced in the timeline, headers, and Obsidian exports.
- **Finish-First Processing & Streaming Incremental Summaries**: Reorders `ConversationLifecycleService` to persist segments and stream structured `summary_title`, `summary_delta`, `action_item`, and `summary_done` events over both WebSocket (`/v4/listen`) and SSE (`GET /v1/conversations/{id}/summary/stream`) before offloading WAV disk writes, Qdrant vector indexing, Memory Sinks, and enterprise webhook cards to virtual threads.
- **Pluggable Memory Sinks (`/v1/memory-sinks`)**: Adds `MemorySink` plugin interface with built-in Obsidian Vault sync and external memory webhook dispatcher supporting device/tag/segment-count rules, optional transcript inclusion, HMAC-SHA256 signing, exponential-backoff retries on `5xx`/`429`/IO errors, and fail-closed `SsrfGuard` (blocks loopback, RFC1918 LAN, CGNAT, link-local/cloud metadata, IPv4-mapped IPv6, embedded credentials, non-HTTP schemes, and redirects).
- **Enriched Obsidian Export Bundle**: Adds `device_name` and custom device tags to YAML frontmatter plus optional `?device_id=...` filtering on `GET /v1/export/obsidian`.

### Changed
- Synced project versions across `server/pom.xml`, `web/package.json`, `web/package-lock.json`, and `mobile-ble/pubspec.yaml` to `0.5.0`.
- Protected `/api/self-hosted/**` via `JwtAuthFilter`.
- Updated `LiveMicRecorder.vue` to hold WebSocket open until `memory_created` arrives (30s cap) and render streamed summary chunks live.

## [0.4.0]

- Real pure-CPU Sherpa-ONNX ASR (`net.dreamlu:mica-sherpa-onnx`, zero placeholder transcripts), zero-GPU `docker compose --profile local-asr` sidecar (`ghcr.io/speaches-ai/speaches:latest-cpu`), verified clean-room model manifest, explicit Web UI ASR readiness banner, and Official Omi App Developer Webhooks (`POST /v1/webhooks/omi/{transcript,memory}`).

## [0.3.1]

- Official Omi App Custom STT WebSocket (`WS /v1/custom-stt`) with `{"type":"Results","segments":[...]}` contract, offline `recording_id` idempotency, `recorded_at` preservation, and durable `Done` acknowledgements.

## [0.3.0]

- Browser live microphone streaming (`/v4/listen`), audio file upload transcription, standard Streamable HTTP MCP Server (`POST /mcp`), hot runtime LLM/ASR settings, Daily/Weekly Memory Digests, and GHCR prebuilt images.

## [0.2.0]

- Clean-room ONNX model registry, ReSpeaker XVF3800 360-degree DOA conference mode, WeCom/Feishu/DingTalk/Slack webhook cards, Team Shared Knowledge Spaces RBAC, Obsidian bidirectional Markdown sync, and air-gapped offline bundle packager.

## [0.1.0]

- Initial standalone zero-cloud backend (`MySQL 8.4`, `Redis 7.4`, `Qdrant`, local JWT), `/v4/listen` multi-codec pipeline, local speaker diarization, Vue 3.5 three-column waveform/PDF workspace, Omi Glass vision frames, and zero-Firebase Flutter BLE companion.

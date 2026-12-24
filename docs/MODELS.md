# Clean-Room Audio ONNX Model Packs & Local CPU ASR

`omi-ai` runs 100% CPU-first without requiring any proprietary cloud speech APIs or GPU servers. Every optional ONNX model mounted into `./models/` must comply with our **Clean-Room Open-Source License Policy**:

- **Allowed Licenses**: `Apache-2.0`, `MIT`, `CC0-1.0`, `BSD-3-Clause`, `BSD-2-Clause`, `CC-BY-4.0` (commercial-permissive with attribution).
- **Strictly Rejected**: Any `CC-BY-NC-ND` / non-commercial corpora (such as `ST-CMDS` or `RAMC`) and any `AGPL-3.0` layout/OCR models.

## Model Slots

| Slot (`role`) | Default File Path | License | Source Repository |
|---|---|---|---|
| `vad` | `./models/silero_vad.onnx` | MIT | `onnx-community/silero-vad` |
| `speaker` | `./models/nemo_en_titanet_small.onnx` | CC-BY-4.0 | `csukuangfj/speaker-embedding-models` (NVIDIA NeMo TitaNet-Small) |
| `asr` (Whisper int8) | `./models/sherpa-asr/tiny-{encoder,decoder}.int8.onnx` + `tiny-tokens.txt` | MIT | `csukuangfj/sherpa-onnx-whisper-tiny` |
| `asr` (optional Zipformer zh-en) | `./models/sherpa-asr/{encoder,decoder,joiner}-epoch-99-avg-1.int8.onnx` + `tokens.txt` | Apache-2.0 | `csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20` |

> **Zero Fake Transcripts**: When no local Sherpa-ONNX ASR weights are mounted and no API key / local sidecar is configured, `omi-ai` returns empty speech output and shows an explicit warning banner in the Web UI — it never emits placeholder sentences.

Inspect active runtime status and license verification results anytime via `GET /v1/models/status` or `GET /v1/settings/runtime`.

## Downloading Verified Packs

```bash
# Validate manifest compliance without downloading
python scripts/download_clean_models.py --dry-run

# Download clean-room ONNX weights (supports HuggingFace mirrors)
python scripts/download_clean_models.py --hf-endpoint https://hf-mirror.com
```

## Optional Zero-GPU CPU ASR Sidecar (`docker compose --profile local-asr`)

If you prefer an OpenAI-compatible HTTP Whisper sidecar (`ghcr.io/speaches-ai/speaches:latest-cpu`, MIT) instead of mounting Sherpa-ONNX files directly into `./models/sherpa-asr/`:

```bash
OMI_ASR_PROVIDER=local-sidecar docker compose --profile local-asr up -d
```

The backend connects to `http://local-asr:8000/v1/audio/transcriptions` with zero API key and zero GPU required. You can also switch `ASR` provider hot from **Settings / MCP** in the Web UI.

## Bidirectional HuggingFace Model Card Template

When publishing clean-room ONNX packs on HuggingFace for `omi-ai`, include the following YAML frontmatter so model cards and the `omi-ai` repository link bidirectionally:

```yaml
---
license: apache-2.0
tags:
  - omi-ai
  - onnx
  - voice-ai
  - speaker-recognition
  - self-hosted
---
```

Link directly to `https://github.com/joey-zhou/omi-ai` in the model card's **Quick Start** section and register the HuggingFace repo + SHA256 digest in `models/manifest.json`.

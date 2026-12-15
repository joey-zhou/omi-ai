# Clean-Room Audio ONNX Model Packs & HuggingFace Integration

`omi-ai` runs 100% CPU-first without requiring any proprietary cloud speech APIs or GPU servers. Every optional ONNX model mounted into `./models/` must comply with our **Clean-Room Open-Source License Policy**:

- **Allowed Licenses**: `Apache-2.0`, `MIT`, `CC0-1.0`, `BSD-3-Clause`
- **Strictly Rejected**: Any `CC-BY-NC-ND` / non-commercial corpora (such as `ST-CMDS` or `RAMC`) and any `AGPL-3.0` layout/OCR models.

## Model Slots

| Slot (`role`) | Default File Path | Purpose | Runtime Fallback (Zero-Model Mode) |
|---|---|---|---|
| `vad` | `./models/silero_vad.onnx` | Speech boundary detection (MIT) | Adaptive RMS energy VAD |
| `endpoint` | `./models/endpoint_clean.onnx` | Bilingual acoustic turn/pause endpointing | Configurable silence-window endpointing |
| `separator` | `./models/separator_clean.onnx` | Target-speech separation & denoising | DC-offset removal + noise-floor cleanup |
| `speaker` | `./models/eres2netv2_clean.onnx` | 192-dim speaker voiceprint embedding | Deterministic CPU spectral/pitch embedding |

Inspect active runtime status and license verification results anytime via `GET /v1/models/status`.

## Downloading Verified Packs

```bash
# Validate manifest compliance without downloading
python scripts/download_clean_models.py --dry-run

# Download clean-room ONNX weights (supports HuggingFace mirrors)
python scripts/download_clean_models.py --hf-endpoint https://hf-mirror.com
```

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

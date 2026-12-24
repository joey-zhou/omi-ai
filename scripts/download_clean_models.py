#!/usr/bin/env python3
"""
Clean-Room ONNX model downloader and license verifier for omi-ai.

Strictly enforces permissive open-source licenses (Apache-2.0, MIT, CC0-1.0, BSD-3-Clause)
and rejects any manifest entry referencing NC/ND/AGPL/GPL or restricted datasets before download.
Supports HuggingFace mirror overrides (--hf-endpoint https://hf-mirror.com).
"""

import argparse
import hashlib
import json
import sys
import urllib.request
from pathlib import Path

ALLOWED_LICENSES = {"apache-2.0", "mit", "cc0-1.0", "bsd-3-clause", "bsd-2-clause", "cc-by-4.0"}
FORBIDDEN_TOKENS = ("cc-by-nc", "by-nc", "by-nd", "nc-nd", "agpl", "gpl", "st-cmds", "ramc", "non-commercial", "proprietary")


def is_clean_room(entry: dict) -> tuple[bool, str]:
    lic = str(entry.get("license", "")).strip().lower()
    if lic not in ALLOWED_LICENSES:
        return False, f"Disallowed license '{entry.get('license')}'"
    corpus = str(entry.get("training_data", "")).lower()
    for token in FORBIDDEN_TOKENS:
        if token in corpus:
            return False, f"Forbidden corpus/license token '{token}' detected"
    return True, "OK"


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    parser = argparse.ArgumentParser(description="Verify & download clean-room ONNX models for omi-ai")
    parser.add_argument(
        "--manifest",
        default="docs/models.manifest.example.json",
        help="Path to clean-room model manifest JSON",
    )
    parser.add_argument("--out-dir", default="models", help="Target models directory mounted into Docker")
    parser.add_argument("--hf-endpoint", default="https://huggingface.co", help="HuggingFace base endpoint or mirror")
    parser.add_argument("--dry-run", action="store_true", help="Validate manifest licenses without downloading")
    args = parser.parse_args()

    manifest_path = Path(args.manifest)
    data = json.loads(manifest_path.read_text(encoding="utf-8"))
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    for item in data.get("models", []):
        role = item.get("role", "unknown")
        name = item.get("name", role)
        ok, reason = is_clean_room(item)
        if not ok:
            print(f"[REJECTED] {name} ({role}): {reason}", file=sys.stderr)
            sys.exit(1)

        url = str(item.get("download_url", "")).strip()
        target = (out_dir / item["file"]).resolve()
        if not target.is_relative_to(out_dir.resolve()):
            print(f"[REJECTED] Unsafe target path in manifest: {item['file']}", file=sys.stderr)
            sys.exit(1)
        if not url:
            print(f"[SKIP]     {name} ({role}, {item['license']}): optional local slot ({target})")
            continue

        resolved_url = url.replace("https://huggingface.co", args.hf_endpoint.rstrip("/"))
        if args.dry_run:
            print(f"[VALID]    {name} ({role}, {item['license']}) -> {resolved_url}")
            continue

        print(f"[DOWNLOAD] {name} -> {target}")
        target.parent.mkdir(parents=True, exist_ok=True)
        req = urllib.request.Request(resolved_url, headers={"User-Agent": "omi-ai-model-loader/0.4"})
        with urllib.request.urlopen(req, timeout=180) as resp:
            target.write_bytes(resp.read())

        expected = str(item.get("sha256", "")).strip().lower()
        actual = sha256_file(target)
        if expected and actual != expected:
            target.unlink(missing_ok=True)
            print(f"[ERROR]    SHA256 mismatch for {target}: expected {expected}, got {actual}", file=sys.stderr)
            sys.exit(1)
        print(f"[OK]       {target} (sha256={actual[:16]}...)")

    if not args.dry_run:
        (out_dir / "manifest.json").write_text(manifest_path.read_text(encoding="utf-8"), encoding="utf-8")
        print(f"Wrote active clean-room manifest to {out_dir / 'manifest.json'}")


if __name__ == "__main__":
    main()

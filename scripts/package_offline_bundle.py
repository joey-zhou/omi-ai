#!/usr/bin/env python3
"""
One-command air-gapped offline deployment bundle packager for omi-ai.

Exports Docker images (mysql, redis, qdrant, omi-ai, omi-ai-web), compose templates,
clean-room model manifest, prebuilt Android APK (if present), and offline install scripts
into a self-contained directory ready for intranet or air-gapped servers.
"""

import argparse
import shutil
import subprocess
import sys
from pathlib import Path

DEFAULT_IMAGES = [
    "mysql:8.4",
    "redis:7.4-alpine",
    "qdrant/qdrant:v1.20.2",
    "omi-ai-omi-ai:latest",
    "omi-ai-omi-ai-web:latest",
]

INSTALL_SH = """#!/usr/bin/env bash
set -euo pipefail
echo "[1/3] Loading offline Docker images..."
docker load -i images/omi-ai-stack.tar
echo "[2/3] Preparing .env configuration..."
[ -f .env ] || cp .env.example .env
echo "[3/3] Starting self-hosted omi-ai stack..."
docker compose up -d --no-build
echo "Ready: Web Workspace http://localhost:3000 | Backend http://localhost:8080"
"""

INSTALL_PS1 = """$ErrorActionPreference = 'Stop'
Write-Host "[1/3] Loading offline Docker images..."
docker load -i images\\omi-ai-stack.tar
Write-Host "[2/3] Preparing .env configuration..."
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
Write-Host "[3/3] Starting self-hosted omi-ai stack..."
docker compose up -d --no-build
Write-Host "Ready: Web Workspace http://localhost:3000 | Backend http://localhost:8080"
"""


def main():
    parser = argparse.ArgumentParser(description="Package air-gapped offline deployment bundle for omi-ai")
    parser.add_argument("--version", default="v0.2.0", help="Bundle release version label")
    parser.add_argument("--out-dir", default="outputs/offline-bundle", help="Output directory")
    parser.add_argument("--skip-docker-save", action="store_true", help="Skip multi-GB docker save (dry layout test)")
    args = parser.parse_args()

    repo_root = Path(__file__).resolve().parents[1]
    bundle_dir = (repo_root / args.out_dir / f"omi-ai-offline-{args.version}").resolve()
    images_dir = bundle_dir / "images"
    apk_dir = bundle_dir / "mobile-apk"
    images_dir.mkdir(parents=True, exist_ok=True)
    apk_dir.mkdir(parents=True, exist_ok=True)

    for rel in ("docker-compose.yml", ".env.example", "README.md", "README_CN.md", "docs/models.manifest.example.json"):
        src = repo_root / rel
        if src.exists():
            dst = bundle_dir / Path(rel).name
            shutil.copy2(src, dst)

    apk_candidates = [
        repo_root / "outputs/release/omi-ai-companion-v0.1.0.apk",
        repo_root / "mobile-ble/build/app/outputs/flutter-apk/app-release.apk",
    ]
    for cand in apk_candidates:
        if cand.exists():
            shutil.copy2(cand, apk_dir / f"omi-ai-companion-{args.version}.apk")
            break

    (bundle_dir / "install.sh").write_text(INSTALL_SH, encoding="utf-8", newline="\n")
    (bundle_dir / "install.ps1").write_text(INSTALL_PS1, encoding="utf-8")

    if args.skip_docker_save:
        print(f"[DRY-RUN] Prepared offline bundle layout at {bundle_dir} (skipped docker save)")
        return

    tar_path = images_dir / "omi-ai-stack.tar"
    cmd = ["docker", "save", "-o", str(tar_path), *DEFAULT_IMAGES]
    print(f"Exporting {len(DEFAULT_IMAGES)} Docker images to {tar_path} ...")
    res = subprocess.run(cmd, check=False)
    if res.returncode != 0:
        print("docker save failed — ensure images are built locally (`docker compose build`)", file=sys.stderr)
        sys.exit(res.returncode)
    print(f"Offline bundle ready at {bundle_dir} ({tar_path.stat().st_size // (1024 * 1024)} MB tarball)")


if __name__ == "__main__":
    main()

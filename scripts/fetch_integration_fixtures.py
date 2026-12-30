#!/usr/bin/env python3
"""Fetch the seven catalog model folders and the two WAVs for make integration-test.

Reads URLs, sizes and SHA-256 values from app/src/test/resources/model_catalog.txt.
The WAVs are the Parakeet 0.6B test_wavs at the catalog commit.

    python3 scripts/fetch_integration_fixtures.py MODELS_DIR WAVS_DIR
    python3 scripts/fetch_integration_fixtures.py --check
"""

from __future__ import annotations

import argparse
import hashlib
import shutil
import tarfile
import tempfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CATALOG = ROOT / "app/src/test/resources/model_catalog.txt"
USER_AGENT = "Budgie-integration-fixtures"
PARAKEET_06B = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8"
# Hugging Face LFS SHA-256 of the pinned Parakeet 0.6B test WAVs.
WAVS = {
    "en.wav": (184608, "148b936b43ce7c546a866e64da059f0458aee2d65e617f16e9d94f06e8d99ed6"),
    "de.wav": (121388, "36d3c4845b9808a1656a2a2e92d884590e2db94389e6fe559643291ae0cd3710"),
}


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def matches(path: Path, size: int, digest: str) -> bool:
    return path.is_file() and path.stat().st_size == size and sha256_file(path) == digest


def download(url: str, dest: Path, size: int, digest: str) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if matches(dest, size, digest):
        print(f"have {dest}")
        return
    part = dest.with_name(dest.name + ".part")
    print(f"get {url}")
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req) as src, part.open("wb") as out:
        while True:
            chunk = src.read(1024 * 1024)
            if not chunk:
                break
            out.write(chunk)
    if not matches(part, size, digest):
        part.unlink(missing_ok=True)
        raise SystemExit(f"hash or size mismatch: {url}")
    part.replace(dest)


def parse_catalog(text: str) -> list[tuple[str, list[tuple[str, int, str]]]]:
    models: list[tuple[str, list[tuple[str, int, str]]]] = []
    current: tuple[str, list[tuple[str, int, str]]] | None = None
    for raw in text.splitlines():
        if not raw.strip():
            continue
        if raw.startswith("  "):
            if current is None:
                raise SystemExit("catalog file line before a model")
            url, size, digest = [part.strip() for part in raw.split("|")]
            current[1].append((url, int(size), digest))
            continue
        archive = raw.split("|", 1)[0].strip()
        current = (archive, [])
        models.append(current)
    if len(models) != 7:
        raise SystemExit(f"catalog has {len(models)} models, need 7")
    for archive, files in models:
        if not files:
            raise SystemExit(f"{archive} has no files")
    return models


def wav_base(models: list[tuple[str, list[tuple[str, int, str]]]]) -> str:
    for archive, files in models:
        if archive == PARAKEET_06B:
            # .../resolve/<commit>/encoder.int8.onnx -> .../resolve/<commit>/test_wavs
            return files[0][0].rsplit("/", 1)[0] + "/test_wavs"
    raise SystemExit(f"catalog has no {PARAKEET_06B}")


def safe_extract(archive: Path, dest: Path) -> None:
    dest.mkdir(parents=True, exist_ok=True)
    dest_root = dest.resolve()
    with tarfile.open(archive, "r:bz2") as tar:
        for member in tar.getmembers():
            target = (dest / member.name).resolve()
            if dest_root not in target.parents and target != dest_root:
                raise SystemExit(f"unsafe archive path: {member.name}")
        tar.extractall(dest, filter="data")


def fetch_models(models_dir: Path, models: list[tuple[str, list[tuple[str, int, str]]]]) -> None:
    models_dir.mkdir(parents=True, exist_ok=True)
    for archive, files in models:
        folder = models_dir / archive
        if len(files) == 1 and files[0][0].endswith(".tar.bz2"):
            url, size, digest = files[0]
            marker = folder / ".archive-sha256"
            if folder.is_dir() and marker.is_file() and marker.read_text().strip() == digest:
                print(f"have {folder}")
                continue
            with tempfile.TemporaryDirectory(prefix="budgie-archive-") as tmp:
                packed = Path(tmp) / f"{archive}.tar.bz2"
                download(url, packed, size, digest)
                if folder.exists():
                    shutil.rmtree(folder)
                safe_extract(packed, models_dir)
            if not folder.is_dir():
                raise SystemExit(f"archive did not unpack to {folder}")
            marker.write_text(digest + "\n")
            continue
        for url, size, digest in files:
            download(url, folder / Path(url).name, size, digest)


def fetch_wavs(wavs_dir: Path, models: list[tuple[str, list[tuple[str, int, str]]]]) -> None:
    wavs_dir.mkdir(parents=True, exist_ok=True)
    base = wav_base(models)
    for name, (size, digest) in WAVS.items():
        download(f"{base}/{name}", wavs_dir / name, size, digest)


def check() -> None:
    models = parse_catalog(CATALOG.read_text())
    wav_base(models)
    for name, (size, digest) in WAVS.items():
        if size <= 0 or len(digest) != 64:
            raise SystemExit(f"bad WAV pin: {name}")
    print(f"catalog {len(models)} models, WAV pins ok")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("models_dir", nargs="?")
    parser.add_argument("wavs_dir", nargs="?")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if args.check:
        check()
        return
    if not args.models_dir or not args.wavs_dir:
        parser.error("MODELS_DIR and WAVS_DIR are required")
    models = parse_catalog(CATALOG.read_text())
    fetch_models(Path(args.models_dir), models)
    fetch_wavs(Path(args.wavs_dir), models)


if __name__ == "__main__":
    main()

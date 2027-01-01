#!/usr/bin/env python3
"""Drop CodeQL SARIF results whose primary path is under third_party/.

The C++ CodeQL job traces the Android native build. CodeQL ignores paths-ignore
for that traced build, so third-party library results still appear in the SARIF.
This script removes those results before upload. First-party results stay.

Usage:
    python3 scripts/filter_codeql_sarif.py SARIF_DIR_OR_FILE
    python3 scripts/filter_codeql_sarif.py --check
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import tempfile
from pathlib import Path
from typing import Any
from urllib.parse import unquote, urlparse

THIRD_PARTY = "third_party"


def repo_relative(uri: str, workspace: str | None) -> str:
    """Return a slash-separated path relative to the repository root when possible."""
    raw = unquote(uri).replace("\\", "/")
    if raw.startswith("file:"):
        parsed = urlparse(raw)
        raw = unquote(parsed.path)
    if workspace:
        root = os.path.abspath(workspace).replace("\\", "/").rstrip("/")
        abs_raw = raw if raw.startswith("/") else None
        if abs_raw and (abs_raw == root or abs_raw.startswith(root + "/")):
            raw = abs_raw[len(root) :].lstrip("/")
    while raw.startswith("./"):
        raw = raw[2:]
    return raw.lstrip("/")


def is_third_party(uri: str | None, workspace: str | None) -> bool:
    if not uri:
        return False
    path = repo_relative(uri, workspace)
    return path == THIRD_PARTY or path.startswith(THIRD_PARTY + "/")


def artifact_uri(run: dict[str, Any], location: dict[str, Any]) -> str | None:
    artifact = (location.get("physicalLocation") or {}).get("artifactLocation") or {}
    uri = artifact.get("uri")
    if uri:
        return uri
    index = artifact.get("index")
    artifacts = run.get("artifacts") or []
    if isinstance(index, int) and 0 <= index < len(artifacts):
        return ((artifacts[index].get("location") or {}).get("uri"))
    return None


def primary_uri(run: dict[str, Any], result: dict[str, Any]) -> str | None:
    locations = result.get("locations") or []
    if not locations:
        return None
    return artifact_uri(run, locations[0])


def filter_sarif(data: dict[str, Any], workspace: str | None) -> tuple[dict[str, Any], int, int]:
    kept = 0
    dropped = 0
    for run in data.get("runs") or []:
        results = []
        for result in run.get("results") or []:
            if is_third_party(primary_uri(run, result), workspace):
                dropped += 1
            else:
                results.append(result)
                kept += 1
        run["results"] = results
    return data, kept, dropped


def sarif_files(path: Path) -> list[Path]:
    if path.is_file():
        return [path]
    if path.is_dir():
        files = sorted(p for p in path.iterdir() if p.suffix == ".sarif" and p.is_file())
        if files:
            return files
    raise FileNotFoundError(f"no SARIF file at {path}")


def filter_path(path: Path, workspace: str | None) -> tuple[int, int]:
    kept_total = 0
    dropped_total = 0
    for sarif_path in sarif_files(path):
        data = json.loads(sarif_path.read_text(encoding="utf-8"))
        data, kept, dropped = filter_sarif(data, workspace)
        sarif_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
        print(f"{sarif_path}: kept {kept}, dropped {dropped} third_party result(s)")
        kept_total += kept
        dropped_total += dropped
    return kept_total, dropped_total


def _result(uri: str, index: int | None = None) -> dict[str, Any]:
    artifact: dict[str, Any] = {"uri": uri}
    if index is not None:
        artifact["index"] = index
    return {
        "ruleId": "cpp/test",
        "locations": [{"physicalLocation": {"artifactLocation": artifact}}],
    }


def self_check() -> None:
    workspace = "/home/runner/work/Budgie/Budgie"
    sample = {
        "runs": [
            {
                "artifacts": [
                    {"location": {"uri": "third_party/sherpa-onnx/foo.cc"}},
                    {"location": {"uri": "app/src/main/cpp/cpu_affinity.c"}},
                ],
                "results": [
                    _result("third_party/kaldi-native-fbank/bar.cc", 0),
                    _result("app/src/main/cpp/cpu_affinity.c", 1),
                    _result(f"file://{workspace}/third_party/json/json.hpp"),
                    _result(f"{workspace}/app/src/main/cpp/cpu_affinity.c"),
                    {"ruleId": "cpp/no-location"},
                ],
            }
        ]
    }
    filtered, kept, dropped = filter_sarif(json.loads(json.dumps(sample)), workspace)
    uris = [primary_uri(filtered["runs"][0], r) for r in filtered["runs"][0]["results"]]
    assert dropped == 2, dropped
    assert kept == 3, kept
    assert uris == [
        "app/src/main/cpp/cpu_affinity.c",
        f"{workspace}/app/src/main/cpp/cpu_affinity.c",
        None,
    ], uris

    with tempfile.TemporaryDirectory() as tmp:
        sarif_dir = Path(tmp)
        sarif_path = sarif_dir / "cpp.sarif"
        sarif_path.write_text(json.dumps(sample), encoding="utf-8")
        kept, dropped = filter_path(sarif_dir, workspace)
        written = json.loads(sarif_path.read_text(encoding="utf-8"))
        assert kept == 3 and dropped == 2
        assert len(written["runs"][0]["results"]) == 3
    print("filter_codeql_sarif.py self-check passed")


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("path", nargs="?", help="SARIF file or directory")
    parser.add_argument("--check", action="store_true", help="run the self-check and exit")
    parser.add_argument(
        "--workspace",
        default=os.environ.get("GITHUB_WORKSPACE") or os.getcwd(),
        help="repository root used to relativize absolute SARIF paths",
    )
    args = parser.parse_args(argv)
    if args.check:
        self_check()
        return 0
    if not args.path:
        parser.error("SARIF path is required unless --check is set")
    try:
        filter_path(Path(args.path), args.workspace)
    except (OSError, json.JSONDecodeError, FileNotFoundError) as exc:
        print(f"filter_codeql_sarif.py: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

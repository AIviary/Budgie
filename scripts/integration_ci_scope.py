#!/usr/bin/env python3
"""Decide whether a pull request must run the integration-test CI job.

A push to main always runs the job. A pull request runs it only when a changed
path can affect local transcription, the catalog, sherpa-onnx, the desktop JNI
pin, or this CI job.

    python3 scripts/integration_ci_scope.py
    python3 scripts/integration_ci_scope.py --self-check

Reads BASE_SHA, HEAD_SHA and PR_NUMBER. Writes run_tests=true|false to
GITHUB_OUTPUT when that variable is set.
"""

from __future__ import annotations

import argparse
import os
import subprocess
import sys

EXACT = {
    ".github/workflows/ci.yml",
    "Makefile",
    "app/build.gradle.kts",
    "app/src/main/assets/silero_vad.onnx",
    "app/src/main/kotlin/io/github/oorgalorg/budgie/LiveSegmenter.kt",
    "app/src/main/kotlin/io/github/oorgalorg/budgie/LocalTranscriber.kt",
    "app/src/main/kotlin/io/github/oorgalorg/budgie/ModelCatalog.kt",
    "app/src/main/kotlin/io/github/oorgalorg/budgie/SilenceTrimmer.kt",
    "app/src/main/kotlin/io/github/oorgalorg/budgie/VoiceDetector.kt",
    "app/src/main/kotlin/io/github/oorgalorg/budgie/WhisperChunks.kt",
    "app/src/test/kotlin/io/github/oorgalorg/budgie/LocalTranscriberIntegrationTest.kt",
    "app/src/test/kotlin/io/github/oorgalorg/budgie/TestAudio.kt",
    "app/src/test/resources/model_catalog.txt",
    "scripts/fetch_integration_fixtures.py",
    "scripts/integration_ci_scope.py",
}


def relevant(path: str) -> bool:
    if path in EXACT:
        return True
    if path.startswith("app/src/main/kotlin/com/k2fsa/sherpa/onnx/"):
        return True
    return path == "third_party/sherpa-onnx" or path.startswith("third_party/sherpa-onnx/")


def should_run(files: list[str]) -> bool:
    if not files:
        return True
    return any(relevant(path) for path in files)


def set_run_tests(value: bool) -> None:
    output = os.environ.get("GITHUB_OUTPUT")
    if not output:
        return
    with open(output, "a", encoding="utf-8") as fh:
        fh.write(f"run_tests={'true' if value else 'false'}\n")


def ensure_commit(sha: str, pr_number: str, head: str) -> None:
    present = subprocess.run(["git", "cat-file", "-e", f"{sha}^{{commit}}"], check=False)
    if present.returncode == 0:
        return
    fetch = subprocess.run(["git", "fetch", "--no-tags", "origin", sha], check=False)
    if fetch.returncode != 0 and pr_number:
        ref = f"pull/{pr_number}/head" if sha == head else f"pull/{pr_number}/merge"
        fetch = subprocess.run(["git", "fetch", "--no-tags", "origin", ref], check=False)
    present = subprocess.run(["git", "cat-file", "-e", f"{sha}^{{commit}}"], check=False)
    if present.returncode != 0:
        raise SystemExit(f"Cannot read commit {sha}. Fail the job.")


def changed_files(base: str, head: str, pr_number: str) -> list[str]:
    for sha in (base, head):
        ensure_commit(sha, pr_number, head)
    diff = subprocess.run(
        ["git", "diff", "--name-only", "--no-renames", f"{base}...{head}"],
        check=False,
        capture_output=True,
        text=True,
    )
    if diff.returncode != 0:
        sys.stderr.write(diff.stderr)
        raise SystemExit("Cannot list changed files. Fail the job.")
    return [line for line in diff.stdout.splitlines() if line]


def self_check() -> None:
    assert should_run(["Makefile"])
    assert should_run(["app/src/main/kotlin/io/github/oorgalorg/budgie/LocalTranscriber.kt"])
    assert should_run(["third_party/sherpa-onnx"])
    assert should_run(["app/src/main/kotlin/com/k2fsa/sherpa/onnx/Vad.kt"])
    assert should_run([".github/workflows/ci.yml"])
    assert not should_run(["app/src/main/kotlin/io/github/oorgalorg/budgie/ButtonOverlay.kt"])
    assert not should_run(["README.md", "docs/build.md"])
    assert should_run([])
    print("integration CI scope self-check ok")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--self-check", action="store_true")
    args = parser.parse_args()
    if args.self_check:
        self_check()
        return

    base = os.environ.get("BASE_SHA", "").strip()
    head = os.environ.get("HEAD_SHA", "").strip()
    pr_number = os.environ.get("PR_NUMBER", "").strip()
    if not base or not head:
        print("Base or head commit is missing. Run the integration tests.")
        set_run_tests(True)
        return

    files = changed_files(base, head, pr_number)
    print("Changed files:")
    for path in files:
        print(path)
    run = should_run(files)
    if run:
        print("Relevant path changed. Run the integration tests.")
    else:
        print("No relevant path changed. Skip the integration tests.")
    set_run_tests(run)


if __name__ == "__main__":
    main()

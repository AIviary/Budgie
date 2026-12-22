#!/usr/bin/env python3
"""Count lines in the app code and tests that still come from the projects Budgie forked from.

A line counts as inherited when `git blame` says the commit that last wrote it belongs to
kafkasl/phone-whisper or to evilknivel/phone-whisper up to 1.3.0 (docs/rewrite-plan.md). Blank
lines, lone braces and brackets, comment delimiters, `package` and `import` lines are not
counted: they read the same in any rewrite. Lines listed in scripts/inherited_allowlist.txt
(kept on purpose, for compatibility) are not counted either.

Usage:
    python3 scripts/inherited_lines.py                  # summary per file
    python3 scripts/inherited_lines.py -v FILE...       # every inherited line in these files
    python3 scripts/inherited_lines.py --check [PATH...]  # exit 1 if any are left

Needs the full git history (`git fetch --unshallow`).
"""

import argparse
import collections
import re
import subprocess
import sys
from pathlib import Path
from typing import Optional

# Tips of the two projects: commits reachable from these are theirs.
# Full hashes: a short one could become ambiguous as the history grows.
PHONE_WHISPER_TIPS = [  # kafkasl/phone-whisper (code, then its LICENSE commit)
    "8356089931a6f771facc18796c8912460589ec2b",
    "e6518cda437ed2c266f36cf476db857fa2690d87",
]
EVILKNIVEL_TIP = "b3b2d7e360d92ce9880453c69bf5e9a3bbcafd36"  # evilknivel/phone-whisper 1.3.0

# The app code, the tests, and the one drawable the rewrite plan's goal names.
DEFAULT_PATHS = ["app/src/main/kotlin", "app/src/test", "app/src/main/res/drawable/ic_retry.xml"]
EXCLUDED = ["app/src/main/kotlin/com/k2fsa/"]  # vendored sherpa-onnx bindings
ALLOWLIST = Path(__file__).with_name("inherited_allowlist.txt")

TRIVIAL = re.compile(r"^[\s{}()\[\],;]*$|^\s*(/\*\*?|\*/|\*)\s*$|^\s*(package|import)\s")
DECLARATION = re.compile(
    r"^\s*(?:(?:private|internal|public|protected|override|open|abstract|data|sealed|enum|inline|"
    r"suspend|companion|inner|const|lateinit|@\w+(?:\([^)]*\))?)\s+)*(fun|class|object|interface)\s+([\w.<>]+)"
)


def git(*args: str) -> str:
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout


def commit_sets() -> tuple[set[str], set[str]]:
    if git("rev-parse", "--is-shallow-repository").strip() == "true":
        sys.exit("This clone is shallow: run `git fetch --unshallow` first.")
    phone_whisper = set(git("rev-list", *PHONE_WHISPER_TIPS).split())
    evilknivel = set(git("rev-list", EVILKNIVEL_TIP).split()) - phone_whisper
    return phone_whisper, evilknivel


def load_allowlist() -> list[tuple[str, re.Pattern[str]]]:
    """Lines of the form `path<TAB>regex`; '#' starts a comment."""
    entries = []
    if ALLOWLIST.exists():
        for raw in ALLOWLIST.read_text().splitlines():
            line = raw.split("#", 1)[0].rstrip() if not raw.lstrip().startswith("#") else ""
            if not line:
                continue
            path, _, pattern = line.partition("\t")
            entries.append((path.strip(), re.compile(pattern.strip())))
    return entries


def files(paths: list[str]) -> list[str]:
    # The files at HEAD, which is what blame reads: a file only staged so far isn't counted yet.
    out = git("ls-tree", "-r", "--name-only", "HEAD", "--", *paths).splitlines()
    return [f for f in out if not any(f.startswith(x) for x in EXCLUDED) and Path(f).is_file()]


def blame(path: str) -> Optional[list[tuple[str, str]]]:
    """(commit, line text) for every line of the file at HEAD; None when `git blame` fails."""
    out = subprocess.run(
        ["git", "blame", "-w", "-M", "-C", "--line-porcelain", "HEAD", "--", path],
        capture_output=True, text=True, errors="replace",
    )
    if out.returncode != 0:
        return None  # git failed
    lines, commit = [], ""
    for row in out.stdout.splitlines():
        if re.match(r"^[0-9a-f]{40} ", row):
            commit = row.split(" ", 1)[0]
        elif row.startswith("\t"):
            lines.append((commit, row[1:]))
    return lines


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("paths", nargs="*", default=DEFAULT_PATHS)
    parser.add_argument("-v", "--verbose", action="store_true", help="print every inherited line")
    parser.add_argument("--check", action="store_true", help="exit 1 if any inherited line is left")
    args = parser.parse_args()

    phone_whisper, evilknivel = commit_sets()
    allow = load_allowlist()
    totals = collections.Counter()
    per_file = {}
    unblamed = []
    for path in files(args.paths):
        lines = blame(path)
        if lines is None:
            # --check must not pass a file it couldn't read (deep review).
            unblamed.append(path)
            print(f"git blame failed for {path}", file=sys.stderr)
            continue
        found = []
        scope = "<top>"
        for number, (commit, text) in enumerate(lines, start=1):
            match = DECLARATION.match(text)
            if match:
                scope = match.group(2)
            if TRIVIAL.match(text):
                continue
            origin = "phone-whisper" if commit in phone_whisper else "evilknivel" if commit in evilknivel else None
            if origin is None:
                continue
            if any(path == p and r.search(text) for p, r in allow):
                totals["allowed"] += 1
                continue
            totals[origin] += 1
            found.append((number, origin, scope, text))
        if found:
            per_file[path] = found

    for path, found in sorted(per_file.items(), key=lambda item: -len(item[1])):
        scopes = collections.Counter(scope for _, _, scope, _ in found)
        print(f"{len(found):5}  {path}  ({', '.join(f'{s}: {n}' for s, n in scopes.most_common(8))})")
        if args.verbose:
            for number, origin, _, text in found:
                print(f"       {number:5} {origin:13} {text.strip()[:110]}")
    left = totals["phone-whisper"] + totals["evilknivel"]
    print(
        f"\nInherited lines left: {left} "
        f"(phone-whisper {totals['phone-whisper']}, evilknivel {totals['evilknivel']}; "
        f"{totals['allowed']} kept on purpose)"
    )
    if unblamed:
        print(f"Not checked, since git blame failed: {', '.join(unblamed)}", file=sys.stderr)
    return 1 if args.check and (left or unblamed) else 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Prepare the next Budgie release from a clean main checkout.

The script offers computed version choices, writes the release files, commits
them, and opens a pull request. It polls CI every 60 seconds. After CI fails,
it keeps polling, because a re-run can still pass. After CI passes it asks for
a yes. A yes merges the pull request, then creates and pushes the tag. A no
stops without a merge or a tag.

Use --resume when the release pull request is already open. Resume does not
create a second branch or a second pull request. It waits for CI the same way,
then asks for a yes.

Use --cloud-agent for a cloud agent. That path writes, commits, and pushes the
same files, then prints NEXT ACTION. It does not run gh, poll CI, ask for yes,
merge, or tag. A cloud agent opens the pull request with ManagePullRequest.

    python3 scripts/prepare_release.py
    python3 scripts/prepare_release.py --dry-run
    python3 scripts/prepare_release.py --self-check
    python3 scripts/prepare_release.py --choice 1 --dry-run
    python3 scripts/prepare_release.py --notes "Short store text."
    python3 scripts/prepare_release.py --resume
    python3 scripts/prepare_release.py --resume 2.2.0
    python3 scripts/prepare_release.py --cloud-agent --choice next-beta --notes "Short store text."

--choice accepts a printed number or a printed key (patch, minor, major,
patch-beta, minor-beta, next-beta). stdin that is not a terminal needs --choice.
--cloud-agent always needs --choice.

The store text (Fastlane) is made from the Unreleased items. It may have 500
characters; when the items are longer, pass a short text with --notes.

Needs git. The person path needs GitHub CLI (`gh`) with push rights.
--cloud-agent needs git push rights. The script does not request a review.
"""

from __future__ import annotations

import argparse
import io
import json
import re
import subprocess
import sys
import time
from contextlib import redirect_stderr, redirect_stdout
from dataclasses import dataclass
from datetime import date
from pathlib import Path
from typing import Callable, Iterable, Optional

ROOT = Path(__file__).resolve().parent.parent
GRADLE = Path("app/build.gradle.kts")
CHANGELOG = Path("CHANGELOG.md")
FASTLANE_DIR = Path("fastlane/metadata/android/en-US/changelogs")
FASTLANE_LIMIT = 500
CI_POLL_SECONDS = 60
VERSION_RE = re.compile(r"^(\d+)\.(\d+)\.(\d+)(?:-beta\.(\d+))?$")
UNRELEASED_RE = re.compile(r"^## \[?Unreleased\]?\s*$", re.M)
HEADING_RE = re.compile(r"^## ", re.M)
GRADLE_CODE_RE = re.compile(r"^(\s*versionCode = )(\d+)\s*$", re.M)
GRADLE_NAME_RE = re.compile(r'^(\s*versionName = ")([^"]+)(")\s*$', re.M)


@dataclass(frozen=True)
class Version:
    major: int
    minor: int
    patch: int
    beta: Optional[int] = None

    @property
    def core(self) -> str:
        return f"{self.major}.{self.minor}.{self.patch}"

    @property
    def name(self) -> str:
        if self.beta is None:
            return self.core
        return f"{self.core}-beta.{self.beta}"

    @property
    def is_beta(self) -> bool:
        return self.beta is not None


@dataclass(frozen=True)
class Choice:
    key: str
    label: str
    version: Version


def parse_version(name: str) -> Version:
    match = VERSION_RE.fullmatch(name.strip())
    if not match:
        raise ValueError(f"versionName {name!r} is not x.y.z or x.y.z-beta.n")
    major, minor, patch, beta = match.groups()
    return Version(int(major), int(minor), int(patch), int(beta) if beta else None)


def parse_tag(tag: str) -> Optional[Version]:
    if not tag.startswith("v"):
        return None
    try:
        return parse_version(tag[1:])
    except ValueError:
        return None


def unused_stable(start: Version, taken: set[str]) -> Version:
    major, minor, patch = start.major, start.minor, start.patch
    while f"{major}.{minor}.{patch}" in taken:
        patch += 1
    return Version(major, minor, patch)


def unused_beta(core: Version, start_n: int, taken: set[str]) -> Version:
    n = start_n
    while Version(core.major, core.minor, core.patch, n).name in taken:
        n += 1
    return Version(core.major, core.minor, core.patch, n)


def release_choices(current: Version, taken: Iterable[str]) -> list[Choice]:
    """Computed versionName choices for the current tree."""
    used = set(taken)
    if current.is_beta and current.core not in used:
        patch = unused_stable(Version(current.major, current.minor, current.patch), used)
    else:
        patch = unused_stable(Version(current.major, current.minor, current.patch + 1), used)
    minor = unused_stable(Version(current.major, current.minor + 1, 0), used)
    major = unused_stable(Version(current.major + 1, 0, 0), used)
    if current.is_beta:
        next_patch_line = unused_stable(Version(current.major, current.minor, current.patch + 1), used)
    else:
        next_patch_line = patch
    next_minor_line = unused_stable(Version(current.major, current.minor + 1, 0), used)
    choices = [
        Choice("patch", "Next patch", patch),
        Choice("minor", "Next minor", minor),
        Choice("major", "Next major", major),
        Choice("patch-beta", "Next beta of the next patch line", unused_beta(next_patch_line, 1, used)),
        Choice("minor-beta", "Next beta of the next minor line", unused_beta(next_minor_line, 1, used)),
    ]
    if current.is_beta:
        choices.append(
            Choice("next-beta", "Next beta number", unused_beta(Version(current.major, current.minor, current.patch), current.beta + 1, used))
        )
    return choices


def next_version_code(codes: Iterable[int]) -> int:
    values = list(codes)
    if not values:
        raise ValueError("no versionCode found on main or in released tags")
    return max(values) + 1


def read_gradle_versions(text: str) -> tuple[int, str]:
    code = GRADLE_CODE_RE.search(text)
    name = GRADLE_NAME_RE.search(text)
    if not code or not name:
        raise ValueError("app/build.gradle.kts has no versionCode or versionName")
    return int(code.group(2)), name.group(2)


def set_gradle_versions(text: str, code: int, name: str) -> str:
    if not GRADLE_CODE_RE.search(text) or not GRADLE_NAME_RE.search(text):
        raise ValueError("app/build.gradle.kts has no versionCode or versionName")
    text = GRADLE_CODE_RE.sub(rf"\g<1>{code}", text, count=1)
    return GRADLE_NAME_RE.sub(rf"\g<1>{name}\g<3>", text, count=1)


def unreleased_span(changelog: str) -> tuple[int, int, str]:
    match = UNRELEASED_RE.search(changelog)
    if not match:
        raise ValueError("CHANGELOG.md has no Unreleased section")
    start = match.end()
    nxt = HEADING_RE.search(changelog, start)
    end = nxt.start() if nxt else len(changelog)
    return match.start(), end, changelog[start:end]


def changelog_items(section: str) -> list[str]:
    items = []
    for line in section.splitlines():
        if line.startswith("- "):
            items.append(line[2:].strip())
        elif items and line.startswith("  ") and line.strip():
            items[-1] += " " + line.strip()
    return items


def plain_text(markdown: str) -> str:
    text = re.sub(r"\*\*(.+?)\*\*", r"\1", markdown)
    text = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", text)
    return text.replace("`", "").strip()


def fastlane_text(section: str, version: Version, notes: Optional[str] = None) -> str:
    items = [plain_text(item) for item in changelog_items(section)]
    items = [item for item in items if item]
    if not items:
        raise ValueError("Unreleased has no user-visible changelog items")
    body = " ".join(items) if notes is None else notes.strip()
    if not body:
        raise ValueError("--notes is empty")
    if version.is_beta and not body.lower().startswith("beta."):
        body = f"Beta. {body}"
    return body


def rename_changelog(changelog: str, version: Version, today: str) -> str:
    start, end, body = unreleased_span(changelog)
    items = changelog_items(body)
    if not items:
        raise ValueError("Unreleased has no user-visible changelog items")
    rest = body.lstrip("\n")
    if version.is_beta and "This is a beta of " not in rest.split("###", 1)[0]:
        rest = f"This is a beta of {version.core}.\n\n{rest}"
    heading = f"## {version.name} – {today}\n\n"
    new_unreleased = "## [Unreleased]\n\n"
    return changelog[:start] + new_unreleased + heading + rest + changelog[end:]


def git(root: Path, *args: str, check: bool = True) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        cwd=root,
        check=check,
        capture_output=True,
        text=True,
    )


def git_out(root: Path, *args: str) -> str:
    return git(root, *args).stdout


def die(message: str, code: int = 1) -> None:
    print(message, file=sys.stderr)
    raise SystemExit(code)


def tree_problems(root: Path) -> list[str]:
    problems = []
    branch = git_out(root, "rev-parse", "--abbrev-ref", "HEAD").strip()
    if branch != "main":
        problems.append(f"current branch is {branch}, not main")
    porcelain = git_out(root, "status", "--porcelain")
    if porcelain.strip():
        problems.append("the tree is not clean:")
        problems.extend(f"  {line}" for line in porcelain.splitlines())
        if any("third_party/" in line for line in porcelain.splitlines()):
            problems.append("Restore dirty submodule files:")
            problems.append("  git submodule foreach --recursive git restore .")
            problems.append("  git submodule update --init --recursive")
    return problems


def tag_names(root: Path) -> list[str]:
    return [line for line in git_out(root, "tag", "-l", "v*").splitlines() if line]


def version_code_at(root: Path, rev: str) -> Optional[int]:
    shown = git(root, "show", f"{rev}:app/build.gradle.kts", check=False)
    if shown.returncode != 0:
        return None
    try:
        code, _ = read_gradle_versions(shown.stdout)
    except ValueError:
        return None
    return code


def taken_names(tags: Iterable[str]) -> set[str]:
    names = set()
    for tag in tags:
        parsed = parse_tag(tag)
        if parsed:
            names.add(parsed.name)
    return names


def collect_codes(root: Path, tags: Iterable[str], main_code: int) -> list[int]:
    codes = [main_code]
    for tag in tags:
        code = version_code_at(root, tag)
        if code is not None:
            codes.append(code)
    return codes


def resolve_choice(choices: list[Choice], raw: str) -> Choice:
    text = raw.strip()
    if not text:
        die("choice is empty")
    if text.isdigit():
        number = int(text)
        if number < 1 or number > len(choices):
            die(f"--choice {text} is not one of 1..{len(choices)}")
        return choices[number - 1]
    for choice in choices:
        if choice.key == text:
            return choice
    keys = ", ".join(choice.key for choice in choices)
    die(f"--choice {text!r} is not a printed number or key ({keys})")
    raise AssertionError("unreachable")


def ask_choice(choices: list[Choice], preset: Optional[str]) -> Choice:
    print("Release choices:")
    for index, choice in enumerate(choices, start=1):
        print(f"  {index}. {choice.key}: {choice.label}: {choice.version.name}")
    if preset is not None:
        picked = resolve_choice(choices, preset)
        print(f"Using choice {picked.key}: {picked.version.name}")
        return picked
    if not sys.stdin.isatty():
        die("stdin is not a terminal: pass --choice N or --choice KEY")
    raw = input("Choice number or key: ").strip()
    return resolve_choice(choices, raw)


def ask_yes(prompt: str) -> bool:
    if not sys.stdin.isatty():
        die("stdin is not a terminal: cannot confirm the release")
    answer = input(prompt).strip().lower()
    return answer in {"y", "yes"}


def run_gh(root: Path, *args: str, check: bool = True) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["gh", *args],
        cwd=root,
        check=check,
        capture_output=True,
        text=True,
    )


def have_gh() -> bool:
    return subprocess.run(["gh", "--version"], capture_output=True).returncode == 0


def pr_checks(root: Path, pr: str) -> list[dict]:
    result = run_gh(root, "pr", "view", pr, "--json", "statusCheckRollup,url,state", check=False)
    if result.returncode != 0:
        die(result.stderr.strip() or "gh pr view failed")
    data = json.loads(result.stdout)
    return data.get("statusCheckRollup") or []


def check_state(item: dict) -> str:
    state = (item.get("conclusion") or item.get("state") or item.get("status") or "").upper()
    return state


def checks_finished(checks: list[dict]) -> tuple[bool, bool]:
    """Return (finished, passed). Empty means not finished."""
    if not checks:
        return False, False
    pending = {"", "PENDING", "QUEUED", "IN_PROGRESS", "EXPECTED", "WAITING"}
    failed = {"FAILURE", "FAILED", "CANCELLED", "CANCELED", "TIMED_OUT", "ACTION_REQUIRED", "STARTUP_FAILURE", "ERROR"}
    states = [check_state(item) for item in checks]
    if any(state in pending or state.endswith("PENDING") for state in states):
        return False, False
    if any(state in failed for state in states):
        return True, False
    success = {"SUCCESS", "NEUTRAL", "SKIPPED", "SUCCESSFUL"}
    if all(state in success for state in states):
        return True, True
    return False, False


def poll_ci(
    root: Path,
    pr: str,
    sleeper: Callable[[float], None] = time.sleep,
    fetch_checks: Optional[Callable[[], list[dict]]] = None,
) -> bool:
    """Wait until CI passes. A finished failure keeps the poll running."""
    print(f"Polling CI for {pr} every {CI_POLL_SECONDS} seconds.")
    load = fetch_checks if fetch_checks is not None else (lambda: pr_checks(root, pr))
    while True:
        checks = load()
        finished, passed = checks_finished(checks)
        summary = ", ".join(
            f"{item.get('name') or item.get('context') or 'check'}={check_state(item) or 'PENDING'}"
            for item in checks
        ) or "no checks yet"
        print(summary)
        if finished and passed:
            return True
        if finished:
            print("CI failed. A re-run can still pass.")
            print(f"The script keeps polling every {CI_POLL_SECONDS} seconds.")
        sleeper(CI_POLL_SECONDS)


def release_branch(version: str) -> str:
    return f"release/{version}"


def version_from_release_branch(branch: str) -> Optional[str]:
    prefix = "release/"
    if not branch.startswith(prefix):
        return None
    name = branch[len(prefix) :]
    try:
        parse_version(name)
    except ValueError:
        return None
    return name


def may_merge_and_tag(ci_passed: bool, confirmed: bool) -> bool:
    return ci_passed and confirmed


@dataclass(frozen=True)
class ResumePlan:
    version: str
    branch: str
    create_branch: bool
    create_pull_request: bool
    wait_for_ci: bool


def resume_plan(version: str) -> ResumePlan:
    parse_version(version)
    return ResumePlan(
        version=version,
        branch=release_branch(version),
        create_branch=False,
        create_pull_request=False,
        wait_for_ci=True,
    )


def resolve_resume_version(requested: Optional[str], current_branch: str) -> str:
    if requested:
        parse_version(requested)
        return requested
    found = version_from_release_branch(current_branch)
    if found:
        return found
    raise ValueError("pass --resume VERSION, or check out release/<version>")


def resume_tree_problems(root: Path) -> list[str]:
    problems = []
    branch = git_out(root, "rev-parse", "--abbrev-ref", "HEAD").strip()
    if branch != "main" and version_from_release_branch(branch) is None:
        problems.append(f"current branch is {branch}; resume needs main or release/<version>")
    porcelain = git_out(root, "status", "--porcelain")
    if porcelain.strip():
        problems.append("the tree is not clean:")
        problems.extend(f"  {line}" for line in porcelain.splitlines())
    return problems


def open_release_pr(root: Path, version: str) -> str:
    listed = run_gh(
        root,
        "pr",
        "list",
        "--head",
        release_branch(version),
        "--base",
        "main",
        "--state",
        "open",
        "--json",
        "url,number",
        check=False,
    )
    if listed.returncode != 0:
        die(listed.stderr.strip() or "gh pr list failed")
    items = json.loads(listed.stdout or "[]")
    if not items:
        die(f"no open pull request for {release_branch(version)}")
    if len(items) > 1:
        die(f"more than one open pull request for {release_branch(version)}")
    url = items[0].get("url") or ""
    if not url:
        die(f"the open pull request for {release_branch(version)} has no URL")
    return url


def finish_release(root: Path, pr_url: str, version_name: str) -> int:
    merged = run_gh(root, "pr", "merge", pr_url, "--merge", check=False)
    if merged.returncode != 0:
        print(merged.stderr.strip() or "gh pr merge failed")
        print("Do not tag until the pull request is on main.")
        return 1

    git(root, "checkout", "main")
    pulled = git(root, "pull", "origin", "main", check=False)
    if pulled.returncode != 0:
        print(pulled.stderr.strip() or "git pull failed")
        print("Merge the pull request onto main, then tag.")
        return 1
    # The merge commit itself: main may already hold a later merge that isn't part of this release.
    viewed = run_gh(root, "pr", "view", pr_url, "--json", "mergeCommit", "--jq", ".mergeCommit.oid", check=False)
    commit = viewed.stdout.strip()
    if viewed.returncode != 0 or not commit:
        die(f"Can't read the merge commit of {pr_url}. Tag it by hand.")
    _, tagged_name = read_gradle_versions(git_out(root, "show", f"{commit}:{GRADLE.as_posix()}"))
    if tagged_name != version_name:
        die(f"versionName at {commit} is {tagged_name}, not {version_name}. Do not tag.")
    git(root, "tag", "-a", f"v{version_name}", commit, "-m", f"Budgie {version_name}")
    pushed_tag = git(root, "push", "origin", f"v{version_name}", check=False)
    if pushed_tag.returncode != 0:
        print(pushed_tag.stderr.strip() or "git push of the tag failed")
        print(f"Push the tag with: git push origin v{version_name}")
        return 1
    print(f"Merged and tagged v{version_name}.")
    return 0


def wait_then_finish(root: Path, pr_url: str, version_name: str) -> int:
    poll_ci(root, pr_url)
    print("CI passed.")
    confirmed = ask_yes(f"Merge the pull request and tag v{version_name}? Type yes to confirm: ")
    if not may_merge_and_tag(True, confirmed):
        print("Stopped. The pull request stays open. No merge. No tag.")
        return 0
    return finish_release(root, pr_url, version_name)


def next_action_lines(branch: str, version: str, pushed: bool, version_code: Optional[int] = None) -> list[str]:
    lines = ["NEXT ACTION"]
    if not pushed:
        lines.append(f"Push the branch: git push -u origin {branch}")
        lines.append("Then do the steps below.")
    lines.extend(
        [
            "Open one pull request into main. Do not request reviewers.",
            "A cloud agent uses ManagePullRequest. A cloud agent does not use gh pr create.",
            "  action: create_pr",
            f"  branch_name: {branch}",
            "  base_branch: main",
            f"  title: Release {version}",
            f"  body: Release {version} with versionCode {version_code}."
            if version_code is not None
            else f"  body: Release {version}.",
            "Wait until every check on that pull request passes. Subscribe to CI. Do not poll in a loop.",
            "Do not merge while a check is pending or failed. A failed check can pass after a re-run.",
            "Merge with ManagePullRequest merge_pr. Set merge_method to merge. Never squash.",
            f"After that merge commit is on origin/main, tag that commit v{version} and push the tag.",
            f'  git tag -a v{version} <merge-commit> -m "Budgie {version}"',
            f"  git push origin v{version}",
            "Wait until the release workflow finishes.",
            "Report the pull request URL, the merge commit, the tag, and the GitHub Release URL.",
        ]
    )
    return lines


def print_next_action(
    branch: str, version: str, pushed: bool, version_code: Optional[int] = None
) -> None:
    for line in next_action_lines(branch, version, pushed, version_code):
        print(line)


def print_manual_finish(branch: str, version: str) -> None:
    print("Finish by hand:")
    print(f"  git push -u origin {branch}")
    print("  gh pr create --base main --fill")
    print("  wait until the pull request checks pass")
    print("  a failed check can still pass after a re-run")
    print(f"  python3 scripts/prepare_release.py --resume {version}")
    print("  gh pr merge --merge")
    print("  git checkout main && git pull origin main")
    print(f'  git tag -a v{version} -m "Budgie {version}"')
    print(f"  git push origin v{version}")


def prepare(args: argparse.Namespace, root: Path = ROOT) -> int:
    problems = tree_problems(root)
    if problems:
        die("Cannot prepare a release:\n" + "\n".join(problems))

    # Old tags or an old main would give a wrong version, versionCode or changelog.
    fetched = git(root, "fetch", "origin", "main", "--tags", check=False)
    if fetched.returncode != 0:
        die(f"git fetch failed:\n{fetched.stderr.strip()}")
    if git_out(root, "rev-parse", "HEAD") != git_out(root, "rev-parse", "FETCH_HEAD"):
        die("main is not the same as origin/main. Run git pull origin main, and keep no commits of your own on it.")
    gradle_text = (root / GRADLE).read_text(encoding="utf-8")
    changelog = (root / CHANGELOG).read_text(encoding="utf-8")
    main_code, current_name = read_gradle_versions(gradle_text)
    current = parse_version(current_name)
    tags = tag_names(root)
    taken = taken_names(tags)
    codes = collect_codes(root, tags, main_code)
    new_code = next_version_code(codes)
    choices = release_choices(current, taken)

    print(f"Current versionName: {current.name}")
    print(f"Current versionCode: {main_code}")
    print(f"Highest versionCode on main and tags: {max(codes)}")
    print(f"New versionCode: {new_code}")
    print(f"Tags: {', '.join(tags) if tags else '(none)'}")

    if args.cloud_agent and not args.choice:
        print("Release choices:")
        for index, choice in enumerate(choices, start=1):
            print(f"  {index}. {choice.key}: {choice.label}: {choice.version.name}")
        die("--cloud-agent needs --choice N or --choice KEY")
    choice = ask_choice(choices, args.choice)
    version = choice.version
    if version.name in taken:
        die(f"tag v{version.name} already exists")
    if f"v{version.name}" in tags:
        die(f"tag v{version.name} already exists")

    _, _, section = unreleased_span(changelog)
    try:
        notes = fastlane_text(section, version, args.notes)
        new_changelog = rename_changelog(changelog, version, date.today().isoformat())
    except ValueError as error:
        die(str(error))
    if len(notes) > FASTLANE_LIMIT:
        die(
            f"Fastlane changelog would have {len(notes)} characters; "
            f"the limit is {FASTLANE_LIMIT}. Run again with a short text: --notes \"...\""
        )

    new_gradle = set_gradle_versions(gradle_text, new_code, version.name)
    fastlane_path = FASTLANE_DIR / f"{new_code}.txt"
    print(f"Selected versionName: {version.name}")
    print(f"Fastlane file: {fastlane_path} ({len(notes)} characters)")
    print(notes)

    if args.dry_run:
        print("Dry run: no files written, no commit, no pull request, no merge, no tag.")
        if args.cloud_agent:
            print_next_action(release_branch(version.name), version.name, pushed=False, version_code=new_code)
        return 0

    branch = release_branch(version.name)
    existing = git(root, "rev-parse", "--verify", branch, check=False)
    remote = git(root, "ls-remote", "--heads", "origin", branch, check=False)
    remote_exists = remote.returncode == 0 and bool(remote.stdout.strip())
    if existing.returncode == 0 or remote_exists:
        if args.cloud_agent:
            print(f"branch {branch} already exists. Do not create a second release branch.")
            print_next_action(branch, version.name, pushed=remote_exists, version_code=new_code)
            return 1
        die(f"branch {branch} already exists. Resume with: python3 scripts/prepare_release.py --resume {version.name}")
    git(root, "checkout", "-b", branch)
    (root / GRADLE).write_text(new_gradle, encoding="utf-8")
    (root / CHANGELOG).write_text(new_changelog, encoding="utf-8")
    (root / fastlane_path).write_text(notes + "\n", encoding="utf-8")
    git(root, "add", str(GRADLE), str(CHANGELOG), str(fastlane_path))
    git(root, "commit", "-m", f"Release {version.name} (versionCode {new_code})")
    print(f"Committed release files on {branch}.")

    if args.cloud_agent:
        pushed = git(root, "push", "-u", "origin", branch, check=False)
        if pushed.returncode != 0:
            print(pushed.stderr.strip() or "git push failed")
            print_next_action(branch, version.name, pushed=False, version_code=new_code)
            return 1
        print(f"Pushed {branch}.")
        print_next_action(branch, version.name, pushed=True, version_code=new_code)
        return 0

    if not have_gh():
        print("GitHub CLI (gh) is missing. The script cannot open the pull request.")
        print_manual_finish(branch, version.name)
        return 0

    pushed = git(root, "push", "-u", "origin", branch, check=False)
    if pushed.returncode != 0:
        print(pushed.stderr.strip() or "git push failed")
        print("The script cannot open the pull request until the branch is on origin.")
        print_manual_finish(branch, version.name)
        return 1

    created = run_gh(
        root,
        "pr",
        "create",
        "--base",
        "main",
        "--head",
        branch,
        "--title",
        f"Release {version.name}",
        "--body",
        (
            f"Release {version.name} with versionCode {new_code}.\n\n"
            "The release script waits for CI, then asks before merge and tag."
        ),
        check=False,
    )
    if created.returncode != 0:
        print(created.stderr.strip() or "gh pr create failed")
        print("The script cannot finish the pull request.")
        print_manual_finish(branch, version.name)
        return 1
    pr_url = created.stdout.strip()
    print(pr_url)

    return wait_then_finish(root, pr_url, version.name)


def resume(args: argparse.Namespace, root: Path = ROOT) -> int:
    problems = resume_tree_problems(root)
    if problems:
        die("Cannot resume a release:\n" + "\n".join(problems))

    fetched = git(root, "fetch", "origin", "main", "--tags", check=False)
    if fetched.returncode != 0:
        die(f"git fetch failed:\n{fetched.stderr.strip()}")

    current_branch = git_out(root, "rev-parse", "--abbrev-ref", "HEAD").strip()
    try:
        version_name = resolve_resume_version(args.resume or None, current_branch)
    except ValueError as error:
        die(str(error))
    plan = resume_plan(version_name)
    branch_version = version_from_release_branch(current_branch)
    if branch_version and branch_version != plan.version:
        die(f"current branch is {current_branch}, not {plan.branch}")
    print(f"Resume {plan.version} from {plan.branch}.")
    print("Resume does not create a branch or a pull request.")

    if f"v{plan.version}" in tag_names(root):
        die(f"tag v{plan.version} already exists")

    fetched_branch = git(root, "fetch", "origin", plan.branch, check=False)
    if fetched_branch.returncode != 0:
        die(f"git fetch of {plan.branch} failed:\n{fetched_branch.stderr.strip()}")
    shown = git(root, "show", f"FETCH_HEAD:{GRADLE.as_posix()}", check=False)
    if shown.returncode != 0:
        die(f"cannot read {GRADLE} on {plan.branch}")
    try:
        _, head_name = read_gradle_versions(shown.stdout)
    except ValueError as error:
        die(str(error))
    if head_name != plan.version:
        die(f"versionName on {plan.branch} is {head_name}, not {plan.version}. Do not merge. Do not tag.")

    if args.dry_run:
        print("Dry run: no wait, no merge, no tag.")
        return 0

    if not have_gh():
        die("GitHub CLI (gh) is missing. Resume needs gh.")

    pr_url = open_release_pr(root, plan.version)
    print(pr_url)
    return wait_then_finish(root, pr_url, plan.version)


def self_check() -> None:
    taken = {"2.0.2", "2.0.2-beta.1", "2.0.2-beta.2", "2.0.2-beta.3"}
    beta = parse_version("2.0.2-beta.3")
    names = [choice.version.name for choice in release_choices(beta, taken)]
    assert names == ["2.0.3", "2.1.0", "3.0.0", "2.0.3-beta.1", "2.1.0-beta.1", "2.0.2-beta.4"], names

    promote = [choice.version.name for choice in release_choices(beta, {"2.0.2-beta.3"})]
    assert promote[0] == "2.0.2", promote

    stable = parse_version("1.13.2")
    stable_names = [choice.version.name for choice in release_choices(stable, {"1.13.2"})]
    assert stable_names == ["1.13.3", "1.14.0", "2.0.0", "1.13.3-beta.1", "1.14.0-beta.1"], stable_names

    skipped = [choice.version.name for choice in release_choices(stable, {"1.13.2", "1.13.3", "1.13.3-beta.1"})]
    assert skipped[0] == "1.13.4", skipped
    assert skipped[3] == "1.13.4-beta.1", skipped

    assert next_version_code([51, 52, 49]) == 53
    gradle = '        versionCode = 51\n        versionName = "2.0.2-beta.3"\n'
    assert read_gradle_versions(gradle) == (51, "2.0.2-beta.3")
    assert 'versionName = "2.0.3"' in set_gradle_versions(gradle, 53, "2.0.3")

    sample = (
        "# Changelog\n\n## [Unreleased]\n\n### Added\n- **One** thing.\n- Two things.\n\n"
        "## 1.0.0 – 2026-01-01\n\nOld.\n"
    )
    renamed = rename_changelog(sample, parse_version("1.0.1-beta.1"), "2026-12-24")
    assert "## [Unreleased]\n\n## 1.0.1-beta.1 – 2026-12-24\n" in renamed
    assert "This is a beta of 1.0.1." in renamed
    _, _, section = unreleased_span(sample)
    notes = fastlane_text(section, parse_version("1.0.1-beta.1"))
    assert notes.startswith("Beta. One thing.")
    long_section = "- " + ("word " * 200)
    long_notes = fastlane_text(long_section, parse_version("1.0.1"))
    assert len(long_notes) > FASTLANE_LIMIT
    assert fastlane_text(long_section, parse_version("1.0.1-beta.1"), "Short.") == "Beta. Short."
    assert changelog_items("- One\n  goes on.\n- Two.\n\n### Fixed\n") == ["One goes on.", "Two."]

    pending = [{"name": "build", "status": "IN_PROGRESS"}]
    assert checks_finished(pending) == (False, False)
    assert checks_finished([]) == (False, False)
    assert checks_finished([{"name": "build", "conclusion": "SUCCESS"}]) == (True, True)
    assert checks_finished([{"name": "build", "conclusion": "FAILURE"}]) == (True, False)
    assert checks_finished(
        [{"name": "build", "conclusion": "FAILURE"}, {"name": "other", "status": "IN_PROGRESS"}]
    ) == (False, False)

    snapshots = [
        [{"name": "build", "conclusion": "FAILURE"}],
        [{"name": "build", "status": "IN_PROGRESS"}],
        [{"name": "build", "conclusion": "SUCCESS"}],
    ]
    index = {"n": 0}

    def fetch_checks() -> list[dict]:
        item = snapshots[index["n"]]
        index["n"] += 1
        return item

    sleeps: list[float] = []
    printed = io.StringIO()
    with redirect_stdout(printed):
        assert poll_ci(ROOT, "self-check", sleeper=sleeps.append, fetch_checks=fetch_checks) is True
    assert sleeps == [CI_POLL_SECONDS, CI_POLL_SECONDS], sleeps
    assert index["n"] == 3
    assert "A re-run can still pass." in printed.getvalue()

    assert version_from_release_branch("release/2.2.0") == "2.2.0"
    assert version_from_release_branch("main") is None
    assert release_branch("2.2.0") == "release/2.2.0"
    assert resolve_resume_version("2.2.0", "main") == "2.2.0"
    assert resolve_resume_version(None, "release/2.2.0") == "2.2.0"
    try:
        resolve_resume_version(None, "main")
        raise AssertionError("resume on main without a version must fail")
    except ValueError:
        pass
    plan = resume_plan("2.2.0")
    assert plan.create_branch is False
    assert plan.create_pull_request is False
    assert plan.wait_for_ci is True
    assert plan.branch == "release/2.2.0"
    assert may_merge_and_tag(True, True) is True
    assert may_merge_and_tag(True, False) is False
    assert may_merge_and_tag(False, True) is False

    beta_choices = release_choices(beta, taken)
    assert resolve_choice(beta_choices, "6").key == "next-beta"
    assert resolve_choice(beta_choices, "next-beta").version.name == "2.0.2-beta.4"
    assert resolve_choice(beta_choices, "patch-beta").version.name == "2.0.3-beta.1"
    try:
        with redirect_stderr(io.StringIO()):
            resolve_choice(beta_choices, "no-such-key")
        raise AssertionError("unknown choice key must fail")
    except SystemExit:
        pass

    action = "\n".join(
        next_action_lines("release/2.0.2-beta.4", "2.0.2-beta.4", pushed=True, version_code=53)
    )
    assert "versionCode 53" in action
    assert "ManagePullRequest" in action
    assert "does not use gh pr create" in action
    assert "gh pr create --base" not in action
    assert "branch_name: release/2.0.2-beta.4" in action
    assert "base_branch: main" in action
    assert "Never squash" in action
    assert "v2.0.2-beta.4" in action
    unpushed = "\n".join(next_action_lines("release/2.0.2-beta.4", "2.0.2-beta.4", pushed=False))
    assert "git push -u origin release/2.0.2-beta.4" in unpushed
    parser_help = main_parser().format_help()
    assert "--cloud-agent" in parser_help
    print("self-check passed")


def main_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="Prepare the next Budgie release.")
    parser.add_argument("--dry-run", action="store_true", help="print the plan and write nothing")
    parser.add_argument("--choice", help="choice number or key from the printed list")
    parser.add_argument("--notes", help=f"store text, at most {FASTLANE_LIMIT} characters, instead of the Unreleased items")
    parser.add_argument("--self-check", action="store_true", help="run the version-choice checks")
    parser.add_argument(
        "--cloud-agent",
        action="store_true",
        help="write, commit, and push, then print NEXT ACTION; skip gh, CI poll, merge, and tag",
    )
    parser.add_argument(
        "--resume",
        nargs="?",
        const="",
        default=None,
        metavar="VERSION",
        help="wait on an open release pull request, then ask before merge and tag",
    )
    return parser


def main(argv: Optional[list[str]] = None) -> int:
    parser = main_parser()
    args = parser.parse_args(argv)
    if args.self_check:
        self_check()
        return 0
    if args.resume is not None:
        if args.cloud_agent:
            die("--cloud-agent cannot use --resume")
        return resume(args)
    return prepare(args)


if __name__ == "__main__":
    sys.exit(main())

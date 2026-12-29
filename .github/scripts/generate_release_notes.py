#!/usr/bin/env python3
"""
Deterministic commit-grouped release notes generator for Ilay for X APK releases.

Produces a clean Markdown body with:
  1. Optional custom highlight banner (from manual workflow_dispatch input)
  2. Categorized changelog from git commits since the previous v* tag:
     - New Features
     - Improvements & Polish
     - Bug Fixes
     - Other Changes
  3. Explicit `<!-- ilay-downloads -->` delimiter (used by the Android in-app updater
     to keep the mobile changelog card focused on user-facing changes)
  4. Split-ABI APK Downloads table with exact built file sizes, signing mode,
     SHA-256 checksums, and a GitHub Full Changelog compare link.
"""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
from pathlib import Path

CONVENTIONAL_PREFIX_RE = re.compile(
    r"^(?P<type>[a-zA-Z]+)(?:\((?P<scope>[^)]+)\))?(?P<bang>!)?:\s*(?P<rest>.+)$"
)
MERGE_SUBJECT_RE = re.compile(
    r"^(Merge (pull request|branch|remote-tracking branch|tag)|Revert \"Merge )",
    re.IGNORECASE,
)
NOISE_SUBJECT_RE = re.compile(
    r"^(bump version|release v?\d+\.\d+|chore\(release\):|update changelog|ci: trigger)",
    re.IGNORECASE,
)

FEATURE_TYPES = {"feat", "feature"}
IMPROVEMENT_TYPES = {"perf", "refactor", "style", "ui", "ux", "polish", "enhance", "docs"}
FIX_TYPES = {"fix", "bugfix", "hotfix"}

FEATURE_VERBS = ("add ", "implement ", "introduce ", "support ", "enable ", "create ", "build ")
IMPROVEMENT_VERBS = (
    "improve ",
    "optimize ",
    "polish ",
    "upgrade ",
    "refine ",
    "enhance ",
    "speed up ",
    "update ",
    "streamline ",
    "redesign ",
    "harden ",
)
FIX_VERBS = ("fix ", "resolve ", "repair ", "prevent ", "handle ", "recover ", "correct ", "patch ")

ABI_DESCRIPTIONS = [
    ("arm64-v8a", "Recommended for almost all modern Android phones and tablets"),
    ("armeabi-v7a", "Older 32-bit ARM Android devices"),
    ("x86_64", "Android emulators and x86_64 Chromebooks"),
    ("universal", "Works on any Android device if you are unsure which ABI to pick"),
]


def run_git(args: list[str], cwd: str | None = None) -> str:
    proc = subprocess.run(
        ["git", *args],
        cwd=cwd,
        capture_output=True,
        text=True,
        check=False,
    )
    return proc.stdout.strip() if proc.returncode == 0 else ""


def find_previous_tag(current_tag: str, cwd: str | None = None) -> str | None:
    """Return the latest v* tag strictly preceding current_tag (safe on re-runs and first release)."""
    raw = run_git(["tag", "--list", "v*", "--sort=-v:refname"], cwd=cwd)
    tags = [t.strip() for t in raw.splitlines() if t.strip()]
    if not tags:
        return None
    if current_tag in tags:
        idx = tags.index(current_tag)
        return tags[idx + 1] if idx + 1 < len(tags) else None
    return tags[0]


def collect_commits(prev_tag: str | None, cwd: str | None = None, max_fallback: int = 30) -> list[tuple[str, str]]:
    """Return list of (short_sha, subject) for non-merge commits since prev_tag."""
    if prev_tag:
        rev_range = f"{prev_tag}..HEAD"
        raw = run_git(["log", rev_range, "--no-merges", "--pretty=format:%h%x09%s"], cwd=cwd)
    else:
        raw = run_git(
            ["log", f"-n{max_fallback}", "--no-merges", "--pretty=format:%h%x09%s"],
            cwd=cwd,
        )
    commits: list[tuple[str, str]] = []
    for line in raw.splitlines():
        if "\t" not in line:
            continue
        sha, subject = line.split("\t", 1)
        sha = sha.strip()
        subject = subject.strip()
        if sha and subject:
            commits.append((sha, subject))
    return commits


def classify_and_clean(subject: str) -> tuple[str | None, str]:
    """
    Classify a commit subject into one of:
      'features', 'improvements', 'fixes', 'other', or None (skip noise).
    Returns (bucket, cleaned_human_text).
    """
    text = subject.strip()
    if not text or MERGE_SUBJECT_RE.match(text) or NOISE_SUBJECT_RE.match(text):
        return None, ""

    bucket = "other"
    cleaned = text
    m = CONVENTIONAL_PREFIX_RE.match(text)
    if m:
        ctype = m.group("type").lower()
        scope = (m.group("scope") or "").strip()
        rest = m.group("rest").strip()
        if ctype in FEATURE_TYPES:
            bucket = "features"
        elif ctype in IMPROVEMENT_TYPES:
            bucket = "improvements"
        elif ctype in FIX_TYPES:
            bucket = "fixes"
        elif ctype in {"chore", "ci", "build", "test", "tests"}:
            bucket = "other"
        cleaned = f"{scope}: {rest}" if scope else rest
    else:
        lower = text.lower()
        if any(lower.startswith(v) for v in FIX_VERBS) or "crash" in lower or "bug" in lower:
            bucket = "fixes"
        elif any(lower.startswith(v) for v in FEATURE_VERBS):
            bucket = "features"
        elif any(lower.startswith(v) for v in IMPROVEMENT_VERBS):
            bucket = "improvements"

    if cleaned:
        cleaned = cleaned[0].upper() + cleaned[1:]
    return bucket, cleaned


def format_size(size_bytes: int) -> str:
    if size_bytes <= 0:
        return "—"
    mb = size_bytes / (1024.0 * 1024.0)
    if mb >= 1.0:
        return f"{mb:.1f} MB"
    kb = size_bytes / 1024.0
    return f"{kb:.0f} KB"


def generate_markdown(
    tag_name: str,
    prev_tag: str | None,
    commits: list[tuple[str, str]],
    repo_url: str,
    signing_mode: str,
    dist_dir: Path | None = None,
    custom_highlight: str = "",
) -> str:
    buckets: dict[str, list[tuple[str, str]]] = {
        "features": [],
        "improvements": [],
        "fixes": [],
        "other": [],
    }
    seen_messages: set[str] = set()

    for sha, subject in commits:
        bucket, cleaned = classify_and_clean(subject)
        if not bucket or not cleaned:
            continue
        dedupe_key = cleaned.lower().rstrip(".")
        if dedupe_key in seen_messages:
            continue
        seen_messages.add(dedupe_key)
        buckets[bucket].append((sha, cleaned))

    lines: list[str] = []

    highlight = custom_highlight.strip()
    if highlight:
        lines.append("## Highlights")
        lines.append(highlight)
        lines.append("")

    section_defs = [
        ("features", "### New Features"),
        ("improvements", "### Improvements & Polish"),
        ("fixes", "### Bug Fixes"),
        ("other", "### Other Changes"),
    ]

    has_entries = any(buckets[k] for k, _ in section_defs)
    if has_entries:
        for key, heading in section_defs:
            items = buckets[key]
            if not items:
                continue
            lines.append(heading)
            for sha, msg in items:
                if repo_url:
                    lines.append(f"- {msg} ([`{sha}`]({repo_url}/commit/{sha}))")
                else:
                    lines.append(f"- {msg} (`{sha}`)")
            lines.append("")
    else:
        lines.append("### Changes")
        lines.append("- Stability improvements, build updates, and under-the-hood refinements.")
        lines.append("")

    # Explicit delimiter consumed by the Android in-app updater to trim GitHub-only footer info
    lines.append("<!-- ilay-downloads -->")
    lines.append("---")
    lines.append("")
    lines.append("### Downloads")

    apk_rows: list[str] = []
    if dist_dir and dist_dir.is_dir():
        for abi, desc in ABI_DESCRIPTIONS:
            apk_name = f"Ilay-for-X-{tag_name}-{abi}.apk"
            apk_path = dist_dir / apk_name
            size_label = format_size(apk_path.stat().st_size) if apk_path.is_file() else "—"
            apk_rows.append(f"| **`{abi}`** | `{apk_name}` | {size_label} | {desc} |")
        lines.append("| ABI | File | Size | Best For |")
        lines.append("| --- | --- | ---: | --- |")
        lines.extend(apk_rows)
    else:
        for abi, desc in ABI_DESCRIPTIONS:
            lines.append(f"- **`{abi}`** — {desc}")

    lines.append("")
    lines.append(f"**Signing:** {signing_mode} — verify downloads against `SHA256SUMS.txt`.")

    if dist_dir and (dist_dir / "SHA256SUMS.txt").is_file():
        sums_text = (dist_dir / "SHA256SUMS.txt").read_text(encoding="utf-8").strip()
        if sums_text:
            lines.append("")
            lines.append("<details>")
            lines.append("<summary>SHA-256 Checksums</summary>")
            lines.append("")
            lines.append("```text")
            lines.append(sums_text)
            lines.append("```")
            lines.append("</details>")

    if prev_tag and repo_url:
        lines.append("")
        lines.append(f"**Full Changelog**: {repo_url}/compare/{prev_tag}...{tag_name}")

    return "\n".join(lines).strip() + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate grouped Markdown release notes for Ilay for X.")
    parser.add_argument("--tag", required=True, help="Target release tag (e.g. v3.1.0)")
    parser.add_argument("--prev-tag", default="", help="Optional explicit previous tag")
    parser.add_argument("--repo-url", default="", help="GitHub repository HTTPS URL")
    parser.add_argument("--signing-mode", default="Release Keystore", help="Signing summary label")
    parser.add_argument("--dist-dir", default="", help="Directory containing staged APKs and SHA256SUMS.txt")
    parser.add_argument("--highlight", default="", help="Optional custom release highlight text")
    parser.add_argument("--output", required=True, help="Path to write generated Markdown notes")
    args = parser.parse_args()

    repo_url = args.repo_url.rstrip("/")
    prev_tag = args.prev_tag.strip() or find_previous_tag(args.tag)
    commits = collect_commits(prev_tag)
    dist_dir = Path(args.dist_dir) if args.dist_dir else None

    markdown = generate_markdown(
        tag_name=args.tag,
        prev_tag=prev_tag,
        commits=commits,
        repo_url=repo_url,
        signing_mode=args.signing_mode,
        dist_dir=dist_dir,
        custom_highlight=args.highlight,
    )

    out_path = Path(args.output)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(markdown, encoding="utf-8")
    print(f"Generated release notes ({len(commits)} commits since {prev_tag or 'repo start'}) -> {out_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

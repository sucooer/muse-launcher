#!/usr/bin/env python3
"""Generate GitHub Release notes from the commits in a version.

Usage:
    generate-changelog.py v1.8.3 [--repo owner/name] [--previous v1.8.2]

The range is the previous version tag (nearest vX.Y.Z tag merged into
this one) up to this tag; with no previous tag it is the whole history.
Commits are grouped by their Conventional Commit prefix; commits without
a recognised prefix are kept under 其他更改, never dropped. Merge commits
are skipped because the commits they brought in are listed themselves.

Nobody has to hand-write a changelog section before tagging: write a
clear commit subject (ideally "feat: ...", "fix: ...", "perf: ...") and
the Release body follows from it.
"""

import argparse
import os
import re
import subprocess
import sys

VERSION_TAG = re.compile(r"^v(\d+)\.(\d+)\.(\d+)$")
CONVENTIONAL = re.compile(
    r"^(feat|fix|perf|refactor|docs|test|ci|build|chore|style|revert)"
    r"(?:\(([^)]*)\))?(!)?:\s*(.+)$",
    re.IGNORECASE,
)

# Display order and the commit types that land in each section.
SECTIONS = [
    ("新功能", {"feat"}),
    ("修复", {"fix", "revert"}),
    ("优化", {"perf"}),
    ("其他更改", {"refactor", "docs", "test", "ci", "build", "chore", "style", None}),
]


def git(*args):
    return subprocess.run(
        ["git", *args], check=True, capture_output=True, text=True
    ).stdout


def version_key(tag):
    return tuple(int(part) for part in VERSION_TAG.match(tag).groups())


def previous_tag(tag):
    """Nearest other vX.Y.Z tag merged into `tag`, or None."""
    candidates = []
    for name in git("tag", "--list", "v*.*.*", "--merged", tag).split():
        if name == tag or not VERSION_TAG.match(name):
            continue
        distance = int(git("rev-list", "--count", f"{name}..{tag}").strip())
        candidates.append((distance, name))
    if not candidates:
        return None
    nearest = min(distance for distance, _ in candidates)
    tied = [name for distance, name in candidates if distance == nearest]
    return max(tied, key=version_key)


def escape_markdown(text):
    # Backslash first, then the characters that could turn a commit
    # subject into emphasis, code, a link or raw HTML in the Release body.
    text = text.replace("\\", "\\\\")
    for char in "`*_[]<>|":
        text = text.replace(char, "\\" + char)
    return text


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag", help="version tag being released, e.g. v1.8.3")
    parser.add_argument(
        "--repo",
        default=os.environ.get("GITHUB_REPOSITORY", ""),
        help="owner/name, for commit and compare links",
    )
    parser.add_argument(
        "--previous",
        default=None,
        help="previous tag (default: nearest merged vX.Y.Z tag)",
    )
    args = parser.parse_args()

    tag = args.tag
    if not VERSION_TAG.match(tag):
        sys.exit(f"::error::Release tag must look like v1.8.3, got {tag}")
    git("rev-parse", "--verify", f"{tag}^{{commit}}")

    previous = args.previous if args.previous is not None else previous_tag(tag)
    revision = f"{previous}..{tag}" if previous else tag
    base = f"https://github.com/{args.repo}" if args.repo else ""

    raw = git("log", "--no-merges", "--reverse", "--format=%H%x1f%s%x1e", revision)
    grouped = {title: [] for title, _ in SECTIONS}
    for record in raw.split("\x1e"):
        record = record.strip("\n")
        if not record:
            continue
        commit, _, subject = record.partition("\x1f")
        subject = subject.strip()
        match = CONVENTIONAL.match(subject)
        if match:
            kind = match.group(1).lower()
            scope, breaking, text = match.group(2), match.group(3), match.group(4).strip()
            if scope:
                text = f"{scope}: {text}"
            if breaking:
                text = f"⚠️ 破坏性变更：{text}"
        else:
            kind, text = None, subject
        line = f"- {escape_markdown(text)}"
        if base:
            line += f" ([{commit[:7]}]({base}/commit/{commit}))"
        else:
            line += f" ({commit[:7]})"
        for title, kinds in SECTIONS:
            if kind in kinds:
                grouped[title].append(line)
                break

    out = [f"## {tag} 更新日志", ""]
    if any(grouped.values()):
        for title, _ in SECTIONS:
            if grouped[title]:
                out += [f"### {title}", "", *grouped[title], ""]
    else:
        out += ["本版无新的非合并提交。", ""]
    if base and previous:
        out.append(f"完整变更：{base}/compare/{previous}...{tag}")
    elif base:
        out.append(f"完整提交记录：{base}/commits/{tag}")
    print("\n".join(out).rstrip())


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Fail CI when QazTer release/version metadata drifts or an app update skips a version."""

from __future__ import annotations

import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def fail(message: str) -> None:
    print(f"::error::{message}")
    raise SystemExit(1)


def git(*args: str, check: bool = True) -> str:
    result = subprocess.run(
        ["git", *args], cwd=ROOT, text=True, capture_output=True
    )
    if check and result.returncode != 0:
        fail(f"Git command failed: git {' '.join(args)}\n{result.stderr.strip()}")
    return result.stdout.strip()


def read_properties(text: str) -> dict[str, str]:
    values: dict[str, str] = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        values[key.strip()] = value.strip()
    return values


def parse_version(value: str) -> tuple[int, int, int]:
    match = re.fullmatch(r"(\d+)\.(\d+)\.(\d+)", value)
    if not match:
        fail(f"Invalid versionName '{value}'. Expected MAJOR.MINOR.PATCH.")
    return tuple(int(part) for part in match.groups())


def property_from_git(revision: str, name: str) -> str:
    source = git("show", f"{revision}:version.properties", check=False)
    if not source:
        fail(f"Could not read version.properties from previous commit/tag {revision}.")
    values = read_properties(source)
    if name not in values:
        fail(f"{revision}:version.properties is missing {name}.")
    return values[name]


def validate_release_history(version: str, version_code: int, reject_reused_tag: bool) -> None:
    current = parse_version(version)
    versions: list[tuple[tuple[int, int, int], str]] = []
    for tag in git("tag", "--list", "v*").splitlines():
        candidate = tag[1:] if tag.startswith("v") else ""
        if re.fullmatch(r"\d+\.\d+\.\d+", candidate):
            versions.append((parse_version(candidate), tag))

    older = [(v, tag) for v, tag in versions if v < current]
    if older:
        _, previous_tag = max(older)
        previous_code = int(property_from_git(previous_tag, "versionCode"))
        if version_code != previous_code + 1:
            fail(
                f"versionCode must increase by exactly 1 from {previous_tag} "
                f"({previous_code}) to {version_code}."
            )
    if reject_reused_tag and any(v == current for v, _ in versions):
        fail(f"Release tag v{version} already exists. Never reuse a published version.")


def main() -> None:
    props_path = ROOT / "version.properties"
    if not props_path.is_file():
        fail("version.properties is missing.")

    props = read_properties(props_path.read_text(encoding="utf-8"))
    version = props.get("versionName", "")
    code_text = props.get("versionCode", "")
    version_tuple = parse_version(version)
    try:
        version_code = int(code_text)
    except ValueError:
        fail(f"Invalid versionCode '{code_text}'. It must be an integer.")
    if version_code < 1:
        fail("versionCode must be a positive integer.")

    readme = (ROOT / "README.md").read_text(encoding="utf-8")
    changelog = (ROOT / "CHANGELOG.md").read_text(encoding="utf-8")
    versioning = (ROOT / "VERSIONING.md").read_text(encoding="utf-8")
    gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")

    checks = [
        (re.search(rf"^## Нұсқа — {re.escape(version)}$", readme, re.M),
         f"README.md must show current version {version}."),
        (re.search(rf"^### {re.escape(version)} жаңартуы$", readme, re.M),
         f"README.md must contain a {version} update section."),
        (re.search(rf"^## {re.escape(version)} — \d{{4}}-\d{{2}}-\d{{2}}$", changelog, re.M),
         f"CHANGELOG.md must contain dated heading '## {version} — YYYY-MM-DD'."),
        (f"Ағымдағы шығарылым: **{version}**" in versioning,
         f"VERSIONING.md must mark {version} as the current release."),
        (f"- {version} Android `versionCode`: **{version_code}**" in versioning,
         f"VERSIONING.md must map {version} to versionCode {version_code}."),
        ('rootProject.file("version.properties")' in gradle,
         "Gradle must read versionName/versionCode from version.properties."),
    ]
    for ok, message in checks:
        if not ok:
            fail(message)

    branch = os.environ.get("QAZTER_BRANCH", "")
    if branch.startswith("release/"):
        branch_version = branch.removeprefix("release/")
        if branch_version != version:
            fail(
                f"Release branch is {branch}, but version.properties says {version}. "
                f"Use branch release/{version}."
            )

    before = os.environ.get("QAZTER_BEFORE", "")
    head = os.environ.get("QAZTER_SHA", "HEAD")
    branch_previous: tuple[str, int] | None = None

    if branch.startswith("release/") and before and re.fullmatch(r"0+", before):
        # A newly-created release branch has no previous push SHA. Compare it
        # with the greatest older release branch already present on the remote.
        candidates: list[tuple[tuple[int, int, int], str]] = []
        for remote_branch in git("branch", "-r", "--list", "origin/release/*").splitlines():
            ref = remote_branch.strip()
            candidate = ref.removeprefix("origin/release/")
            if re.fullmatch(r"\d+\.\d+\.\d+", candidate):
                candidate_tuple = parse_version(candidate)
                if candidate_tuple < version_tuple:
                    candidates.append((candidate_tuple, ref))
        if candidates:
            _, previous_ref = max(candidates)
            previous_values = read_properties(
                git("show", f"{previous_ref}:version.properties")
            )
            branch_previous = (
                previous_values.get("versionName", ""),
                int(previous_values.get("versionCode", "0")),
            )

    if before and not re.fullmatch(r"0+", before):
        changed = set(git("diff", "--name-only", before, head).splitlines())
        product_changed = {
            path for path in changed
            if path.startswith("app/")
            or path in {
                "qazterm.html", "build.gradle.kts", "settings.gradle.kts",
                "gradle.properties", "логатип qazter.jpg",
            }
            or path.startswith("qazter_logo")
        }
        version_changed = "version.properties" in changed

        if product_changed and not version_changed:
            fail(
                "App/source files changed on a release branch without changing "
                "version.properties. Every app update must bump versionName and "
                "versionCode in the same push."
            )

        if version_changed:
            previous_version = property_from_git(before, "versionName")
            previous_code = int(property_from_git(before, "versionCode"))
            # A comment/format-only edit must not be mistaken for another
            # version bump. Compare the actual Android version values.
            if previous_version != version or previous_code != version_code:
                branch_previous = (previous_version, previous_code)

    if branch_previous:
        previous_version, previous_code = branch_previous
        old_tuple = parse_version(previous_version)
        expected = (old_tuple[0], old_tuple[1], old_tuple[2] + 1)
        if version_tuple != expected:
            fail(
                f"Version must advance one patch step from {previous_version} "
                f"to {expected[0]}.{expected[1]}.{expected[2]}; got {version}."
            )
        if version_code != previous_code + 1:
            fail(
                f"versionCode must advance from {previous_code} "
                f"to {previous_code + 1}; got {version_code}."
            )

    validate_release_history(version, version_code, branch.startswith("release/"))
    print(
        f"QazTer version metadata is consistent: versionName={version}, "
        f"versionCode={version_code}."
    )


if __name__ == "__main__":
    main()

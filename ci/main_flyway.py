"""Replay the protected main first-parent chain using only today's Flyway checker."""

import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path

from project import REPOSITORY

CHECKER = Path(__file__).resolve().parents[1] / "scripts/check-flyway-files.py"
COMMON = "common/persistence/src/main/resources/db/common/"
MIGRATIONS = ":(glob)services/*/src/main/resources/db/migration/**"
BUILDS = ":(glob)services/*/build.gradle.kts"
INPUTS = (BUILDS, MIGRATIONS, COMMON, ":(glob)services/*/src/main/resources/application.yaml")


def git(*args):
    return subprocess.check_output(["git", *args], text=True).rstrip("\n")


def validate_change(base, revision, directory):
    # Do not execute historical scripts or check out untrusted links.
    for filters, paths in (("DT", [BUILDS]), ("MDT", [MIGRATIONS, COMMON])):
        if git("diff", "--no-renames", "--name-only", "--diff-filter=" + filters, base, revision, "--", *paths):
            return False
    listing = git("ls-tree", "-rz", revision, "--", "services", COMMON)
    for item in listing.split("\0"):
        if not item:
            continue
        metadata, name = item.split("\t", 1)
        if not name.startswith(COMMON) and not re.fullmatch(
            r"services/[^/]+/(?:build\.gradle\.kts|src/main/resources/(?:application\.yaml|db/migration/.+))",
            name,
        ):
            continue
        mode, kind, blob = metadata.split()
        if mode not in ("100644", "100755") or kind != "blob" or ".." in Path(name).parts:
            return False
        path = directory / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(subprocess.check_output(["git", "cat-file", "blob", blob]))
    result = subprocess.run(
        [sys.executable, "-B", str(CHECKER), base],
        cwd=directory,
        env=dict(os.environ, GIT_DIR=git("rev-parse", "--absolute-git-dir"), GIT_WORK_TREE=str(directory)),
        text=True,
        capture_output=True,
    )
    # Distinguish policy rejection from a broken Git lookup or missing evidence.
    summary = re.match(r"폴더 \d+개, 파일 \d+개, 문제 (\d+)개", result.stdout)
    if not summary or result.stderr or result.returncode != int(int(summary[1]) > 0):
        raise RuntimeError(f"Flyway validation unavailable for {revision}")
    print(revision, summary[0])
    return result.returncode == 0


def main():
    env = os.environ
    before, after = env["BEFORE"], env["AFTER"]
    if not (
        env["GITHUB_EVENT_NAME"] == "push"
        and env["GITHUB_REPOSITORY"] == REPOSITORY
        and env["GITHUB_REF"] == "refs/heads/main"
        and re.fullmatch("[0-9a-f]{40}", before)
        and after == env["GITHUB_SHA"] == git("rev-parse", "HEAD")
        and git("rev-parse", "--is-shallow-repository") == "false"
    ):
        sys.exit("unknown main push or incomplete checkout")
    history = git("rev-list", "--first-parent", "--reverse", after).splitlines()
    if before not in history[:-1]:
        sys.exit("previous main tip is not on the first-parent chain")
    baseline = history[0]
    if git("ls-tree", "-r", baseline, "--", "services", COMMON):
        sys.exit("no service-free root for replay")
    # Transitions that do not change any checker inputs preserve the previous verdict.
    changes = set(git("rev-list", "--first-parent", after, "--", *INPUTS).splitlines())
    accepted = False
    for revision in history[1:]:
        if revision not in changes:
            continue
        with tempfile.TemporaryDirectory() as folder:
            accepted = validate_change(baseline, revision, Path(folder))
        if accepted:
            baseline = revision
        else:
            print("Rejected snapshot; retaining", baseline)
    if not accepted:
        sys.exit("main has no valid current Flyway snapshot")
    print("Verified main Flyway baseline", baseline)


if __name__ == "__main__":
    main()

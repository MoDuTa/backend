"""Compare a tested merge/main revision with the last healthy image of each DB deployment unit."""

import argparse
from collections import Counter, defaultdict
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import subprocess
import time

from deployment_baseline import NONE, context, deployments, validate_window
from migration_tree import MODULES, SHA, Snapshot, git, require
from previous_tests import run_batch


def now():
    return datetime.now(timezone.utc).replace(microsecond=0)


def compare(candidate, units):
    deadline = time.monotonic() + 32 * 60
    groups = defaultdict(dict)
    for entry in units:
        module, sha = entry["target"], entry.get("sha")
        result = groups[sha].setdefault(module, {
            "target": module, "units": [], "baselineSha": sha, "candidateSha": candidate.sha,
            "tests": {"executed": 0, "failed": 0, "skipped": 0},
            "failedTests": [], "omittedFailedTests": 0,
            "status": "FAILED", "reason": "not run", "added": [], "applied": [],
        })
        result["units"].append(entry)

    for sha, batch in groups.items():
        if sha is None:
            for result in batch.values():
                result.update(status=NONE, reason="no verified previous deployment for these units")
            continue
        jobs = {}
        try:
            previous = Snapshot(sha, historical=True)
            for name, result in batch.items():
                try:
                    result["added"] = [item.path for item in candidate.added(previous, name)]
                    if result["added"]:
                        jobs[name] = result
                    else:
                        result.update(status="NO_NEW_SQL", reason="production migration inputs unchanged")
                except ValueError as exc:
                    result["reason"] = str(exc)
            if jobs:
                remaining = deadline - time.monotonic()
                require(remaining > 0, "compatibility budget exhausted")
                run_batch(previous, candidate, jobs, remaining)
        except (ValueError, KeyError, OSError, subprocess.SubprocessError) as exc:
            for result in batch.values():
                if result["reason"] == "not run":
                    result["reason"] = f"{type(exc).__name__}: {exc}"
    return [result for batch in groups.values() for result in batch.values()]


def evaluate(env, local=None):
    report = {
        "schemaVersion": 1, "repository": "MoDuTa/backend", "mode": "LOCAL" if local else "UNKNOWN",
        "candidateSha": env.get("GITHUB_SHA"), "runId": env.get("GITHUB_RUN_ID"),
        "attempt": env.get("GITHUB_RUN_ATTEMPT"), "results": [], "error": None,
        "repositoryRetentionDays": env.get("GITHUB_RETENTION_DAYS"),
    }
    finished = None
    try:
        if local:
            require(not env.get("GITHUB_ACTIONS"), "local inputs are not allowed on Actions")
            module, sha = local
            require(module in MODULES and SHA.fullmatch(sha), "provide a DB module and full previous SHA")
            require(subprocess.run(["git", "--no-replace-objects", "merge-base", "--is-ancestor", sha, "HEAD"]
                                   ).returncode == 0, "local comparison must use an ancestor")
            units = [{"unit": "local", "target": module, "sha": sha, "status": "LOCAL"}]
            report.update(candidateSha=git("rev-parse", "HEAD"), runId=None, attempt=None,
                          inventory={"source": "local test", "revision": sha})
        else:
            mode, anchor, bootstrap = context(env, json.loads(Path(env["GITHUB_EVENT_PATH"]).read_bytes()))
            report["mode"] = mode
            require(all(re.fullmatch("[1-9][0-9]*", report[key]) for key in ("runId", "attempt")),
                    "missing run identity")
            source, units = deployments(env["DEPLOYMENT_INVENTORY"], anchor, bootstrap, now())
            report["inventory"] = source

        candidate = Snapshot(report["candidateSha"])
        # main_flyway replays accepted snapshots, allowing a repair of a rejected main tip.
        if report["mode"] in ("PR_PREVIEW", "LOCAL") and git("ls-tree", "HEAD^1", "--", "services"):
            base = Snapshot(git("rev-parse", "HEAD^1"), historical=True)
            for module in base.modules:
                candidate.added(base, module)
        report["results"] = compare(candidate, units)
        finished = now()
        if "expiresAt" in report.get("inventory", {}):
            validate_window(report["inventory"], finished)
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError) as exc:
        report["error"] = f"{type(exc).__name__}: {exc}"

    report["checkedAt"] = (finished or now()).isoformat().replace("+00:00", "Z")
    results = report["results"]
    report["counts"] = dict(Counter(row["status"] for row in results))
    report["unitCounts"] = dict(Counter(row["status"] for row in results for _ in row["units"]))
    failed = bool(report["error"] or not results or report["counts"].get("FAILED"))
    report["outcome"] = "FAILED" if failed else ("TESTED" if "PASSED" in report["counts"] else "NOT_TESTED")
    for row in results:
        row["evidenceCandidate"] = not failed and report["mode"] == "MAIN_PUSH" and row["status"] == "PASSED"
    return report


def summary(report):
    lines = [
        "## Flyway 호환성 · " + report["mode"],
        f"후보 `{report['candidateSha']}` · 실행 {report['runId'] or '—'} / 시도 {report['attempt'] or '—'} "
        f"· {report['checkedAt']}",
        f"결과 `{report['outcome']}` · 배포 단위 {sum(len(r['units']) for r in report['results'])}개 · "
        f"사전 증빙 후보 {sum(r['evidenceCandidate'] for r in report['results'])}건",
        "기준 " + (" · ".join(str(v) for v in report.get("inventory", {}).values()) or "확인 실패"),
        "",
        "| 모듈 | 배포 단위 | 기준 SHA | 추가 SQL | 실행 / 실패 / 생략 | 결과와 사유 |",
        "|---|---|---|---:|---|---|",
    ]
    for row in report["results"]:
        units = ", ".join(unit["unit"] if row["baselineSha"] else f"{unit['unit']} (`{unit['recordId']}`)"
                          for unit in row["units"])
        counts = row["tests"]
        lines.append(f"| {row['target']} | {units} | {row['baselineSha'] or '—'} | {len(row['added'])} | "
                     f"{counts['executed']} / {counts['failed']} / {counts['skipped']} | "
                     f"{row['status']} · {row['reason']} |")
    for row in report["results"]:
        if not row["baselineSha"]:
            continue
        lines += ["", f"### {row['target']} · `{row['baselineSha']}`", ""]
        for unit in row["units"]:
            lines.append(f"- {unit['unit']} · `{unit.get('recordId', 'local')}` · `{unit.get('digest', '—')}`")
        for test in row["failedTests"]:
            lines.append(f"- 실패 시험 `{test['classname']}#{test['name']}`")
        if row["omittedFailedTests"]:
            lines.append(f"- 추가 실패 시험 {row['omittedFailedTests']}건은 표시 한도로 생략")
        if row["applied"]:
            lines += [
                f"- 이전 {row['previousLastVersion']} · `{row['previousHistorySha256']}`",
                f"- 후보 {row['lastVersion']} · `{row['historySha256']}`",
                "", "| 버전 | 파일 | 유형 | Flyway 체크섬 | 파일 SHA-256 |", "|---|---|---|---:|---|",
            ]
            for file in row["applied"]:
                lines.append(f"| {file['version']} | `{file['script']}` | {file['type']} | "
                             f"{file['checksum']} | `{file['sha256']}` |")
    if report["error"]:
        lines.append("\n검증 실패 — " + report["error"])
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--local", nargs=2, metavar=("MODULE", "PREVIOUS_SHA"))
    args = parser.parse_args()
    report = evaluate(os.environ, args.local)
    text = summary(report)
    print(text)
    if args.local:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        output = Path(os.environ["RUNNER_TEMP"]) / "flyway-compatibility.json"
        with output.open("x") as file:
            json.dump(report, file, ensure_ascii=False, indent=2)
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as file:
            file.write(text)
    return int(report["outcome"] == "FAILED")


if __name__ == "__main__":
    raise SystemExit(main())

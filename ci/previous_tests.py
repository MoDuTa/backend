"""Run unchanged integration tests from a deployed commit, with isolated reports per service."""

import hashlib
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time
import xml.etree.ElementTree as ET

from migration_tree import REGIONAL, extract, require

HERE = Path(__file__).resolve().parent


def junit(directory, started):
    executed = failed = skipped = 0
    for path in sorted(directory.glob("TEST-*.xml")):
        require(path.is_file() and not path.is_symlink() and path.stat().st_mtime_ns >= started,
                "stale or invalid JUnit report")
        suite = ET.parse(path).getroot()
        cases = suite.findall("testcase")
        require(suite.tag == "testsuite" and len(cases) == int(suite.attrib["tests"]),
                "inconsistent JUnit report")
        for tag, attr in (("failure", "failures"), ("error", "errors"), ("skipped", "skipped")):
            require(len(suite.findall("testcase/" + tag)) == int(suite.attrib[attr]), "invalid JUnit counts")
        for case in cases:
            if case.find("failure") is not None or case.find("error") is not None:
                failed += 1
            elif case.find("skipped") is not None:
                skipped += 1
                continue
            executed += 1
    return {"executed": executed, "failed": failed, "skipped": skipped}


def history_hash(rows):
    data = "".join(f"{row['version']}\t{row['checksum']}\n" for row in rows)
    return hashlib.sha256(data.encode("ascii")).hexdigest()


def observed(path, module, previous, candidate):
    require(path.is_file() and not path.is_symlink(), "no Flyway observation from test JVM")
    schema = ("r001_" if module in REGIONAL else "central_") + (
        "rental" if module.startswith("rental-") else module.replace("-", "_")
    )
    # Only the old test resources may supply test data. Verify them, then remove them
    # before computing either production hash (including notification's upgrade tests).
    production = candidate.ordered(module)
    fixtures = previous.test[module]
    expected = sorted([*production, *fixtures.values()], key=lambda f: f.number)
    require(len({f.number for f in expected}) == len(expected), "test and production SQL collide")
    rows = []
    actual = path.read_text().splitlines()
    require(len(actual) == len(expected), "missing or unexpected Flyway history row")
    for record, migration in zip(actual, expected, strict=True):
        db, version, script, checksum, digest = record.split("\t")
        require((db, version, script, digest) == (schema, migration.version, migration.name, migration.digest),
                "Flyway schema, version, order or resource mismatch: " + migration.name)
        migration.verify_checksum(int(checksum))
        if script not in fixtures:
            rows.append({
                "version": version, "script": script, "type": "SQL", "checksum": int(checksum),
                "sha256": digest, "path": migration.path,
                "configSha256": hashlib.sha256(migration.config).hexdigest() if migration.config else None,
            })
    count = len(previous.ordered(module))
    return {
        "source": "integrationTest/PostgreSQL16/flyway_schema_history", "testSchema": schema,
        "applied": rows, "lastVersion": rows[-1]["version"], "previousLastVersion": rows[count - 1]["version"],
        "previousHistorySha256": history_hash(rows[:count]), "historySha256": history_hash(rows),
    }


def verify_run(result, module, previous, candidate, checkout, output, log, started, code):
    result["gradleExit"] = code
    directory = checkout / "services" / module / "build/test-results/integrationTest"
    counts = result["tests"] = junit(directory, started)
    problems = []
    if not counts["executed"]:
        problems.append("missing, empty or all-skipped integrationTest")
    if counts["failed"]:
        problems.append("JUnit failures/errors")
    if not re.search(r"^> Task :services:" + re.escape(module) + r":integrationTest$", log, re.M):
        problems.append("integrationTest did not complete successfully")
    if code:
        problems.append(f"Gradle batch exit {code}")
    try:
        result.update(observed(output / module / "history.tsv", module, previous, candidate))
    except (ValueError, OSError) as exc:
        problems.append(str(exc))
    require(not problems, ", ".join(problems))


def run_batch(previous, candidate, jobs, seconds):
    """One Gradle invocation per baseline. Distinct integrationTest JVMs, schemas and JUnit paths."""
    with tempfile.TemporaryDirectory(prefix="flyway-compat-") as tmp:
        checkout = Path(tmp) / "previous"
        output = Path(tmp) / "observations"
        additions = [f for module in jobs for f in candidate.added(previous, module)]
        extract(previous, additions, checkout)
        args = [
            "./gradlew", *(f":services:{module}:integrationTest" for module in jobs),
            "--no-daemon", "--max-workers=3", "--no-build-cache", "--no-configuration-cache",
            "--rerun-tasks", "--console=plain", "--continue",
            "--init-script", str(HERE / "history.init.gradle"),
            "-Dcompat.output=" + str(output), "-Dcompat.observer=" + str(HERE / "HistoryObserver.java"),
        ]
        # The previous build does not need the snapshot, CI command files or publication credentials.
        env = {key: os.environ[key] for key in (
            "HOME", "PATH", "USER", "JAVA_HOME", "LANG", "LC_ALL", "TMPDIR", "GRADLE_USER_HOME",
            "DOCKER_HOST", "TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE",
        ) if key in os.environ}
        started = time.time_ns()
        proc = subprocess.run(args, cwd=checkout, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              text=True, errors="replace", timeout=seconds)
        for module, result in jobs.items():
            try:
                verify_run(result, module, previous, candidate, checkout, output, proc.stdout, started,
                           proc.returncode)
                result.update(status="PASSED", reason="previous integrationTest and Flyway history verified")
            except (OSError, ValueError, KeyError, ET.ParseError) as exc:
                result.update(status="FAILED", reason=str(exc))
        if proc.returncode:
            # Avoid dumping application logs or request bodies into the summary.
            for line in proc.stdout.splitlines():
                if re.fullmatch(r"> Task :[\w:-]+ FAILED", line):
                    print(line)

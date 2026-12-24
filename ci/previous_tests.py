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
MAX_FAILED_TESTS = 10
SENSITIVE = re.compile(r"gh[pousr]_|github_pat_|(?:token|password|secret|bearer|api_?key)_|"
                       r"(?:AKIA|ASIA)[A-Z0-9]{16}|[a-f0-9]{32}", re.I)


def failed_test(case, sources):
    """Publish static identifiers from the previous test sources, never dynamic argument values."""
    unknown = {"classname": "unknown", "name": "unknown"}
    classname = case.get("classname", "")
    if (not sources or len(classname) > 120 or SENSITIVE.search(classname)
            or not re.fullmatch(r"[A-Za-z_]\w*(?:[.$][A-Za-z_]\w*)*", classname, re.ASCII)):
        return unknown
    outer, *nested = classname.split("$")
    try:
        source = (sources / (outer.replace(".", "/") + ".java")).read_text(encoding="utf-8")
    except (OSError, UnicodeError):
        return unknown
    if any(not re.search(r"\bclass\s+" + re.escape(part) + r"\b", source) for part in nested):
        return unknown

    label = case.get("name", "")
    name = "unknown"
    if index := re.match(r"\[([0-9]{1,6})\]", label):
        name = "invocation " + index[1]
    elif re.fullmatch(r"repetition [0-9]{1,6} of [0-9]{1,6}", label):
        name = label
    elif method := re.fullmatch(r"([A-Za-z_]\w{0,119})(?:\(.*\))?", label, re.ASCII):
        if re.search(r"\bvoid\s+" + method[1] + r"\s*\(", source):
            name = method[1]
    elif label and '"' not in label:
        # Gradle often emits @DisplayName instead of the method. Never echo free-form text.
        source = re.sub(r"@DisplayName\(\s+", "@DisplayName(", source)
        annotation = f'@DisplayName("{label}")'
        if source.count(annotation) == 1:
            following = source.partition(annotation)[2]
            method = re.match(r"(?:\s*@[^\n]+)*\s*(?:public\s+)?void\s+([A-Za-z_]\w{0,119})\s*\(",
                              following, re.ASCII)
            if method:
                name = method[1]
    return {"classname": classname, "name": "unknown" if SENSITIVE.search(name) else name}


def junit(directory, started, sources=None):
    failures = []
    executed = failed = skipped = 0
    for path in sorted(directory.glob("TEST-*.xml")):
        require(path.is_file() and not path.is_symlink() and path.stat().st_mtime_ns >= started,
                "stale or invalid JUnit report")
        suite = ET.parse(path).getroot()
        cases = suite.findall("testcase")
        require(suite.tag == "testsuite" and str(len(cases)) == suite.get("tests"),
                "inconsistent JUnit report")
        for tag, attr in (("failure", "failures"), ("error", "errors"), ("skipped", "skipped")):
            require(str(len(suite.findall("testcase/" + tag))) == suite.get(attr), "invalid JUnit counts")
        for case in cases:
            if case.find("failure") is not None or case.find("error") is not None:
                failed += 1
                if len(failures) < MAX_FAILED_TESTS:
                    failures.append(failed_test(case, sources))
            elif case.find("skipped") is not None:
                skipped += 1
                continue
            executed += 1
    return {"executed": executed, "failed": failed, "skipped": skipped}, failures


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
        require(re.fullmatch(r"-?[0-9]{1,10}", checksum), "invalid Flyway checksum")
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
    service = checkout / "services" / module
    counts, failures = junit(service / "build/test-results/integrationTest", started, service / "src/test/java")
    result.update(tests=counts, failedTests=failures, omittedFailedTests=counts["failed"] - len(failures))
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
            except (OSError, UnicodeError, ET.ParseError):
                result.update(status="FAILED", reason="unreadable or invalid test report")
            except (ValueError, KeyError) as exc:
                result.update(status="FAILED", reason=str(exc))
        if proc.returncode:
            # Avoid dumping application logs or request bodies into the summary.
            for line in proc.stdout.splitlines():
                if re.fullmatch(r"> Task :[\w:-]+ FAILED", line):
                    print(line)

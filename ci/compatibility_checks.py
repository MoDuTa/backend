"""Offline regression tests for the deployment boundary, cumulative SQL and publication gate."""

from datetime import datetime, timedelta, timezone
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import time
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
import zlib

import compatibility
import deployment_baseline as baseline
from migration_tree import COMMON, MODULES, SERVICE, TEST, Migration, Snapshot, extract, git
from previous_tests import history_hash, junit, observed, verify_run
from project import REPOSITORY, REPOSITORY_ID

ROOT = Path(__file__).resolve().parents[1]
NOW = datetime(2026, 1, 2, 1, tzinfo=timezone.utc)
SQL = "V202601010101__add_note.sql"
SHARED = COMMON + "V202601010102__alter_shedlock_note.sql"


def inventory(sha=None, overrides=None):
    units = []
    for unit, target in baseline.UNITS.items():
        entry = {"unit": unit, "target": target, "recordId": "record-" + unit,
                 "verifiedAt": "2026-01-02T00:00:00Z", "status": baseline.NONE}
        commit = (overrides or {}).get(unit, sha)
        if commit:
            digest = hashlib.sha256((target + commit).encode()).hexdigest()
            entry.update(status="HEALTHY", sha=commit, digest="sha256:" + digest)
        units.append(entry)
    return {"schemaVersion": 1, "environment": "demo", "revision": "fixture-1", "source": "MoDuTa/infra",
            "issuedAt": "2026-01-02T00:00:00Z", "expiresAt": "2026-01-02T03:00:00Z", "units": units}


class InventoryTest(unittest.TestCase):
    def test_reject_invalid_inventory(self):
        commit = "a" * 40
        for change in (
            {"environment": "prod"}, {"source": "releases.json"}, {"schemaVersion": True},
            {"issuedAt": "2026-1-2T00:00:00Z"}, {"issuedAt": "2026-01-02T01:00:01Z"},
            {"expiresAt": "2026-01-02T01:00:00Z"}, {"expiresAt": "2026-01-04T01:00:00Z"},
            {"units": []}, {"units": inventory()["units"][:-1]},
        ):
            with self.subTest(change=next(iter(change))), self.assertRaises(ValueError):
                baseline.parse_snapshot(json.dumps(inventory(commit) | change), NOW, {commit})

    def test_reject_unverified_conflicting_or_stale_unit(self):
        commit = "a" * 40
        for change in (
            {"sha": "HEAD"}, {"sha": "b" * 40}, {"sha": "0" * 40}, {"status": "REQUESTED"},
            {"verifiedAt": "2026-01-01T00:00:00Z"}, {"status": baseline.NONE}, {"digest": "missing"},
            {"unit": "seoul-bike"}, {"target": "rental-central"}, {"recordId": "record-central-billing"},
            {"digest": "sha256:" + "7" * 64},
        ):
            data = inventory(commit)
            next(row for row in data["units"] if row["unit"] == "daejeon-bike").update(change)
            with self.subTest(change=change), self.assertRaises(ValueError):
                baseline.parse_snapshot(json.dumps(data), NOW, {commit, "0" * 40})

    def test_duplicate_keys_and_image_claims(self):
        commit = "a" * 40
        data = inventory(commit)
        data["units"][1]["digest"] = data["units"][0]["digest"]
        for raw in (json.dumps(data), '{"revision":"a","revision":"b"}', " ", "null"):
            with self.assertRaises(ValueError):
                baseline.parse_snapshot(raw, NOW, {commit})


def revision(parent=None, changes=None, second=None):
    """Create Git objects in a disposable repository only, without changing the user's checkout."""
    if parent:
        git("read-tree", parent)
    for path, data in (changes or {}).items():
        if data is None:
            git("update-index", "--force-remove", path)
            continue
        mode, content = data if isinstance(data, tuple) else ("100644", data)
        oid = subprocess.check_output(["git", "hash-object", "-w", "--stdin"], input=content.encode()).decode().strip()
        git("update-index", "--add", "--cacheinfo", mode, oid, path)
    parents = [arg for sha in (parent, second) if sha for arg in ("-p", sha)]
    return git("-c", "user.name=Fixture", "-c", "user.email=test@example.invalid", "-c", "commit.gpgsign=false",
               "commit-tree", git("write-tree"), *parents, "-m", "fixture")


class TemporaryHistory(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        directory = tempfile.TemporaryDirectory()
        cls.addClassCleanup(directory.cleanup)
        cls.tmp = Path(directory.name)
        cls.addClassCleanup(os.chdir, Path.cwd())
        (cls.tmp / "repo").mkdir()
        os.chdir(cls.tmp / "repo")
        git("init", "-q")
        cls.empty = revision()
        tree = {
            "settings.gradle.kts": '":gateway"\n' + "\n".join(f'":services:{m}"' for m in MODULES),
            COMMON + "V0_1__create_shedlock.sql": "shared",
            TEST.format("notification") + "V1_1__legacy.sql": "fixture",
            "build.gradle.kts": "old build", "local/init-schemas.sql": "old init",
        }
        for module in MODULES:
            tree[f"services/{module}/build.gradle.kts"] = "old"
            tree[SERVICE.format(module) + "V1__init.sql"] = "original"
        cls.old = revision(cls.empty, tree)
        cls.other = revision(cls.old, {"README.md": "second verified release"})
        cls.single = revision(cls.other, {SERVICE.format("simulator") + SQL: "new SQL"})
        cls.multi = revision(cls.single, {SERVICE.format("bike") + SQL: "bike SQL"})
        cls.head = revision(cls.multi, {"build.gradle.kts": "new build"})
        cls.merge = revision(cls.multi, {"build.gradle.kts": "new build"}, cls.head)
        cls.common = revision(cls.other, {SHARED: "shared SQL"})

    def compare(self, sha, overrides=None):
        rows = inventory(self.old, overrides)["units"]
        with patch.object(compatibility, "run_batch") as runner:
            result = compatibility.compare(Snapshot(sha), rows)
        self.assertFalse(any(row["reason"].startswith("ValueError") for row in result))
        return result, [(call.args[0].sha, set(call.args[2])) for call in runner.call_args_list]

    def test_none_single_and_cumulative_merge_without_sql_diff(self):
        result, calls = self.compare(self.other)
        self.assertEqual(calls, [])
        self.assertEqual({row["status"] for row in result}, {"NO_NEW_SQL"})
        self.assertEqual(self.compare(self.single)[1], [(self.old, {"simulator"})])
        result, calls = self.compare(self.merge)
        self.assertEqual(calls, [(self.old, {"simulator", "bike"})])
        self.assertEqual(len(next(row for row in result if row["target"] == "bike")["units"]), 2)

    def test_common_impacts_all_and_distinct_regional_deployments(self):
        result, calls = self.compare(self.common)
        self.assertEqual(calls, [(self.old, set(MODULES))])
        self.assertEqual((len(result), sum(len(row["units"]) for row in result)), (18, 25))
        self.assertEqual({row["target"] for row in result if row["target"].startswith("rental")},
                         {"rental-central", "rental-regional"})
        _, calls = self.compare(self.multi, {"seoul-bike": self.other})
        self.assertCountEqual(calls, [(self.old, {"simulator", "bike"}), (self.other, {"bike"})])

    def test_extract_only_new_sql_and_supported_sidecar(self):
        path = SERVICE.format("simulator") + SQL
        new = Snapshot(revision(self.multi, {
            "build.gradle.kts": "new build", "local/init-schemas.sql": "new init",
            "services/simulator/src/main/App.java": "new",
            TEST.format("simulator") + "V1_1__new.sql": "new",
            path + ".conf": "executeInTransaction=false\n",
        }))
        old = Snapshot(self.old)
        dest = self.tmp / "old"
        extract(old, new.added(old, "simulator"), dest)
        self.assertEqual({str(p.relative_to(dest)) for p in dest.rglob("*") if p.is_file()} - old.entries.keys(),
                         {path, path + ".conf"})
        self.assertEqual((dest / path).read_text(), "new SQL")
        self.assertEqual((dest / "build.gradle.kts").read_text(), "old build")
        self.assertEqual((dest / "local/init-schemas.sql").read_text(), "old init")
        with self.assertRaises(ValueError):
            extract(old, [Migration("../outside.sql", b"new", None)], self.tmp / "outside")

    def test_invalid_trees_and_changed_history(self):
        folder = SERVICE.format("simulator")
        path = folder + SQL
        old = Snapshot(self.single)
        for changes in (
            {path: None}, {path: "edited"}, {path: None, SERVICE.format("account") + SQL: "new SQL"},
            {path + ".conf": "executeInTransaction=false"}, {folder + "V0.sql.conf": "unknown"},
            {path: ("120000", "/tmp/invalid")}, {path: ("100755", "exec")},
            {"db/migration/" + SQL: "outside"}, {folder + "nested/" + SQL: "nested"},
            {folder + "V202601010100__add_older.sql": "old"}, {folder + "V202613010101__add_bad.sql": "bad"},
            {COMMON + "V202601010101__alter_shedlock_note.sql": "conflict"},
            {"settings.gradle.kts": "missing"}, {"services/account/build.gradle.kts": None},
        ):
            with self.subTest(path=next(iter(changes))), self.assertRaises(ValueError):
                Snapshot(revision(self.single, changes)).added(old, "simulator")

    def event(self, candidate, main, raw, *, branch=None, attempt="1", protected="true"):
        git("update-ref", "HEAD", candidate)
        git("update-ref", "refs/remotes/origin/main", main if branch else candidate)
        event = self.tmp / "event.json"
        payload = {"repository": {"full_name": REPOSITORY, "fork": False}, "number": 10,
                   "pull_request": {"base": {"ref": branch}, "head": {"sha": self.head}},
                   "ref": "refs/heads/main", "before": main, "after": candidate, "deleted": False, "forced": False}
        event.write_text(json.dumps(payload))
        return {
            "GITHUB_ACTIONS": "true", "GITHUB_REPOSITORY": REPOSITORY, "GITHUB_REPOSITORY_ID": REPOSITORY_ID,
            "GITHUB_REPOSITORY_OWNER_ID": "356139991", "GITHUB_SHA": candidate,
            "GITHUB_EVENT_NAME": "pull_request" if branch else "push", "GITHUB_EVENT_PATH": str(event),
            "GITHUB_REF": "refs/pull/10/merge" if branch else "refs/heads/main",
            "GITHUB_REF_PROTECTED": protected, "GITHUB_RUN_ID": "123", "GITHUB_RUN_ATTEMPT": attempt,
            "DEPLOYMENT_INVENTORY": raw,
        }

    def test_bootstrap_only_exact_pre_service_main_and_first_push(self):
        with patch.object(baseline, "PRE_SERVICE", self.empty):
            for branch in ("develop", "main", None):
                sha = self.merge if branch else self.single
                report = compatibility.evaluate(self.event(sha, self.empty, "", branch=branch))
                self.assertEqual(report["outcome"], "NOT_TESTED", report["error"])
                self.assertEqual(report["unitCounts"], {baseline.NONE: 25})
                self.assertFalse(any(row["evidenceCandidate"] for row in report["results"]))
                self.assertIn(self.empty, compatibility.summary(report))
            for before, raw, attempt in ((self.empty, "", "2"), (self.old, "", "1"), (self.empty, "{}", "1")):
                env = self.event(self.single, before, raw, attempt=attempt)
                self.assertEqual(compatibility.evaluate(env)["outcome"], "FAILED")
            env = self.event(self.merge, self.old, "", branch="develop")
            self.assertEqual(compatibility.evaluate(env)["outcome"], "FAILED")

    def test_failure_to_read_and_non_main_commits(self):
        for raw in ("", "null", json.dumps(inventory(self.head)), json.dumps(inventory(self.single))):
            env = self.event(self.merge, self.other, raw, branch="main")
            with patch.object(compatibility, "now", return_value=NOW):
                self.assertEqual(compatibility.evaluate(env)["outcome"], "FAILED")
        del env["DEPLOYMENT_INVENTORY"]
        self.assertEqual(compatibility.evaluate(env)["outcome"], "FAILED")
        with patch.object(baseline, "git", side_effect=PermissionError("unavailable")):
            self.assertEqual(compatibility.evaluate(env)["outcome"], "FAILED")
        self.assertEqual(compatibility.evaluate(env, ("bike", self.old))["outcome"], "FAILED")

    def test_explicit_absence_no_delta_and_invalid_event(self):
        raw = json.dumps(inventory(overrides={"central-account": self.old}))
        env = self.event(self.merge, self.other, raw, branch="develop")
        with patch.object(compatibility, "now", return_value=NOW):
            report = compatibility.evaluate(env)
            self.assertEqual(report["unitCounts"], {"NO_NEW_SQL": 1, baseline.NONE: 24})
            self.assertEqual(report["outcome"], "NOT_TESTED")
            for change in ({"GITHUB_REPOSITORY_ID": "1"}, {"GITHUB_REF": "refs/heads/main"},
                           {"GITHUB_SHA": self.head}, {"GITHUB_RUN_ATTEMPT": "0"}):
                self.assertEqual(compatibility.evaluate(env | change)["outcome"], "FAILED")

    def test_preview_is_not_main_evidence_and_failure_invalidates_batch(self):
        raw = json.dumps(inventory(self.old))
        for branch, protected, failure, eligible in (
            ("develop", "true", False, 0), ("main", "true", False, 0),
            (None, "false", False, 0), (None, "true", True, 0), (None, "true", False, 2),
        ):
            def fake_run(previous, candidate, jobs, budget):
                self.assertEqual(previous.sha, self.old)
                self.assertEqual(candidate.sha, self.merge if branch else self.multi)
                self.assertEqual(set(jobs), {"simulator", "bike"})
                self.assertGreater(budget, 0)
                for key, result in jobs.items():
                    bad = failure and key == "bike"
                    result.update(status="FAILED" if bad else "PASSED", reason="fixture",
                                  tests={"executed": 1, "failed": int(bad), "skipped": 0})

            env = self.event(self.merge if branch else self.multi, self.other, raw, branch=branch,
                             attempt="2", protected=protected)
            with patch.object(compatibility, "now", return_value=NOW), \
                    patch.object(compatibility, "run_batch", side_effect=fake_run):
                report = compatibility.evaluate(env)
            self.assertEqual(report["attempt"], "2")
            self.assertEqual(report["outcome"], "FAILED" if failure else "TESTED", report["error"])
            self.assertEqual(sum(row["evidenceCandidate"] for row in report["results"]), eligible)
            self.assertIn("record-central-simulator", compatibility.summary(report))

    def test_expiry_during_comparison_fails_closed(self):
        env = self.event(self.other, self.old, json.dumps(inventory(self.old)))
        with patch.object(compatibility, "now", side_effect=[NOW, NOW + timedelta(hours=3), NOW + timedelta(hours=3)]):
            report = compatibility.evaluate(env)
        self.assertEqual(report["outcome"], "FAILED")
        self.assertIn("expired during verification", report["error"])
        self.assertFalse(any(row["evidenceCandidate"] for row in report["results"]))

    def test_wrong_parent_or_forced_push_cannot_enter_comparison(self):
        for branch, sha in (("develop", self.merge), (None, self.single)):
            env = self.event(sha, self.old, json.dumps(inventory(self.old)), branch=branch)
            path = Path(env["GITHUB_EVENT_PATH"])
            payload = json.loads(path.read_text())
            payload["forced"] = True
            payload["pull_request"]["head"]["sha"] = self.other
            path.write_text(json.dumps(payload))
            with patch.object(compatibility, "now", return_value=NOW):
                report = compatibility.evaluate(env)
            self.assertEqual(report["outcome"], "FAILED")
            self.assertNotIn("inventory", report)

    def test_actual_observation_contract_excludes_test_rows_from_both_hashes(self):
        old, new = Snapshot(self.old), Snapshot(self.common)
        path = self.tmp / "history.tsv"
        entries = sorted(new.ordered("notification") + list(old.test["notification"].values()),
                         key=lambda f: f.number)
        lines = []
        for item in entries:
            crc = zlib.crc32(item.data)
            signed = crc if crc < 2**31 else crc - 2**32
            lines.append(f"central_notification\t{item.version}\t{item.name}\t{signed}\t{item.digest}\n")
        path.write_text("".join(lines))
        result = observed(path, "notification", old, new)
        self.assertEqual([row["version"] for row in result["applied"]], ["0.1", "1", "202601010102"])
        self.assertEqual(result["previousHistorySha256"], history_hash(result["applied"][:2]))
        self.assertNotEqual(result["previousHistorySha256"], result["historySha256"])
        for bad in (lines[:-1], lines[::-1], lines + lines[-1:],
                    [lines[0].replace(entries[0].digest, "bad")] + lines[1:],
                    [lines[0].replace("\t" + entries[0].digest, "0\t" + entries[0].digest)] + lines[1:]):
            path.write_text("".join(bad))
            with self.assertRaises(ValueError):
                observed(path, "notification", old, new)


class ReportsTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.folder = self.root / "services/bike/build/test-results/integrationTest"
        self.folder.mkdir(parents=True)
        self.xml = self.folder / "TEST-fresh.xml"
        self.task = "> Task :services:bike:integrationTest"

    def write_case(self, tag=""):
        self.xml.write_text(f'<testsuite tests="1" failures="{int(tag == "failure")}" '
                            f'errors="{int(tag == "error")}" skipped="{int(tag == "skipped")}">'
                            '<testcase>' + (f"<{tag}/>" if tag else "") + "</testcase></testsuite>")

    def verify(self, suffix="", code=0):
        result = {}
        with patch("previous_tests.observed", return_value={}):
            verify_run(result, "bike", None, None, self.root, self.root, self.task + suffix, 0, code)
        return result

    def test_no_results_no_source_reuse_and_exit_status(self):
        with self.assertRaises(ValueError):
            self.verify()
        self.xml.write_text('<testsuite tests="0" failures="0" errors="0" skipped="0"/>')
        with self.assertRaises(ValueError):
            self.verify()
        for tag in ("skipped", "error", "failure"):
            self.write_case(tag)
            with self.assertRaises(ValueError):
                self.verify()
        self.write_case()
        self.assertEqual(self.verify()["tests"], {"executed": 1, "failed": 0, "skipped": 0})
        for suffix in (" NO-SOURCE", " SKIPPED", " UP-TO-DATE", " FROM-CACHE"):
            with self.assertRaises(ValueError):
                self.verify(suffix)
        with self.assertRaises(ValueError):
            self.verify(code=1)

    def test_stale_invalid_and_inconsistent_reports(self):
        self.write_case()
        os.utime(self.xml, (1, 1))
        with self.assertRaises(ValueError):
            junit(self.folder, time.time_ns())
        self.xml.write_text("<invalid>")
        with self.assertRaises(ET.ParseError):
            junit(self.folder, 0)
        self.xml.write_text('<testsuite tests="1" failures="0" errors="0" skipped="0"/>')
        with self.assertRaises(ValueError):
            junit(self.folder, 0)

    def test_signed_checksum_is_not_the_file_digest(self):
        plain = Migration("db/example.sql", b"demo", None)
        formatted = Migration("db/example.sql", b"\xef\xbb\xbfde\r\nmo\n", None)
        for item in (plain, formatted):
            item.verify_checksum(-700260448)
        self.assertNotEqual(plain.digest, formatted.digest)
        self.assertEqual(history_hash([{"version": "1", "checksum": -700260448}]),
                         "bfc183ca109dbb783ce7cf6c4e0de530b2d3ceb3f55f40a7c6c3e38e2647224a")

    def test_real_gate_and_attempt_specific_upload(self):
        workflow = ROOT / ".github/workflows/backend-ci.yml"
        jobs = json.loads(subprocess.check_output([
            "ruby", "-ryaml", "-rjson", "-e", "puts JSON.generate(YAML.safe_load(File.read(ARGV[0])))",
            str(workflow),
        ]))["jobs"]
        build = jobs["build-test"]
        steps = build["steps"]
        commands = [s.get("run") for s in steps]
        policy = commands.index("python3 -B ci/compatibility_checks.py")
        check = commands.index("python3 -B ci/compatibility.py")
        self.assertLess(policy, check)
        self.assertLess(check, commands.index("python3 -B ci/images.py"))
        for step in (steps[policy], steps[check], steps[commands.index("python3 -B ci/images.py")]):
            self.assertNotIn("if", step)
            self.assertNotIn("continue-on-error", step)
        self.assertEqual(steps[check]["env"], {"DEPLOYMENT_INVENTORY": "${{ vars.FLYWAY_DEPLOYMENTS }}"})
        self.assertNotIn("id-token", build["permissions"])
        upload = steps[check + 1]
        self.assertIn("steps.compatibility.outcome != 'skipped'", upload["if"])
        self.assertEqual(upload["with"]["retention-days"], 14)
        for identity in ("event_name", "sha", "run_id", "run_attempt"):
            self.assertIn("github." + identity, upload["with"]["name"])
        self.assertEqual(jobs["publish"]["needs"], ["build-test"])
        self.assertIn("needs.build-test.result == 'success'", jobs["publish"]["if"])


if __name__ == "__main__":
    unittest.main(verbosity=2)

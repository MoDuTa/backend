"""Deployment inventory boundary. No PR file, event body field or release request selects a deployment."""

from datetime import datetime, timezone
import json
import re

from migration_tree import MODULES, REGIONAL, SHA, git, require
from project import REPOSITORY, REPOSITORY_ID

# Confirmed service-free main tip. Remove this exception when the first image is published.
PRE_SERVICE = "0e024d1d92509e4f93a5fb46ecef89a7dc022129"
UNITS = {
    region + "-" + ("rental" if target in ("rental-central", "rental-regional") else target): target
    for target in MODULES
    for region in (("seoul", "daejeon") if target in REGIONAL else ("central",))
}
NONE = "NO_PREVIOUS_DEPLOYMENT"
ID = re.compile(r"[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
# Each regional target must contribute two distinct units, all others exactly one.
require(set(REGIONAL) <= set(MODULES) and len(UNITS) == len(MODULES) + len(REGIONAL)
        and set(UNITS.values()) == set(MODULES), "ambiguous CI deployment unit mapping")


def unique(pairs):
    obj = dict(pairs)
    require(len(obj) == len(pairs), "duplicate snapshot field")
    return obj


def instant(value):
    require(re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z", value),
            "expected a UTC timestamp")
    return datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)


def validate_window(data, now):
    # Reissuing the inventory must not change a unit's last known healthy deployment.
    issued = instant(data["issuedAt"])
    require(issued <= now < instant(data["expiresAt"]), "expired or future deployment inventory")
    return issued


def parse_snapshot(raw, now, trusted):
    data = json.loads(raw, object_pairs_hook=unique)
    require(isinstance(data, dict) and set(data) == {
        "schemaVersion", "source", "environment", "revision", "issuedAt", "expiresAt", "units",
    }, "invalid deployment inventory")
    require(type(data["schemaVersion"]) is int and data["schemaVersion"] == 1
            and data["source"] == "MoDuTa/infra" and data["environment"] == "demo"
            and ID.fullmatch(data["revision"]), "wrong deployment inventory provenance")
    issued = validate_window(data, now)
    units = data.pop("units")
    require(isinstance(units, list) and len(units) == len(UNITS), "incomplete deployment inventory")
    seen, records, images, digests = set(), set(), {}, {}
    for item in units:
        keys = {"unit", "target", "status", "recordId", "verifiedAt"}
        require(isinstance(item, dict) and keys <= set(item), "invalid deployment entry")
        unit, target, record = item["unit"], item["target"], item["recordId"]
        require(unit in UNITS and UNITS[unit] == target and unit not in seen, "unknown or repeated deployment unit")
        require(ID.fullmatch(record) and record not in records, "invalid or duplicate verification record")
        require(instant(item["verifiedAt"]) <= issued, "verification after inventory issue")
        seen.add(unit)
        records.add(record)
        if item["status"] == NONE:
            require(set(item) == keys, "undeployed unit has an image")
            continue
        require(item["status"] == "HEALTHY" and set(item) == keys | {"sha", "digest"},
                "missing confirmation of healthy deployment")
        sha, digest = item["sha"], item["digest"]
        require(SHA.fullmatch(sha) and sha != "0" * 40 and sha in trusted, "deployment not on verified backend main history")
        require(re.fullmatch("sha256:[0-9a-f]{64}", digest) and digest != "sha256:" + "0" * 64,
                "invalid image digest")
        identity = (target, sha)
        require(images.setdefault(identity, digest) == digest and digests.setdefault(digest, identity) == identity,
                "inconsistent image/commit mapping")
    require(seen == set(UNITS), "missing deployment unit")
    return data, units


def context(env, payload):
    sha = env["GITHUB_SHA"]
    require(env["GITHUB_ACTIONS"] == "true" and env["GITHUB_REPOSITORY"] == REPOSITORY
            and env["GITHUB_REPOSITORY_ID"] == REPOSITORY_ID and env["GITHUB_REPOSITORY_OWNER_ID"] == "356139991"
            and payload["repository"]["full_name"] == REPOSITORY and payload["repository"]["fork"] is False,
            "unknown repository")
    require(SHA.fullmatch(sha) and git("rev-parse", "HEAD") == sha
            and git("rev-parse", "--is-shallow-repository") == "false", "wrong or incomplete checkout")
    main = git("rev-parse", "--verify", "refs/remotes/origin/main^{commit}")
    event = env["GITHUB_EVENT_NAME"]
    if event == "pull_request":
        pr = payload["pull_request"]
        parents = git("rev-list", "-1", "--parents", sha).split()
        require(env["GITHUB_REF"] == f"refs/pull/{payload['number']}/merge"
                and pr["base"]["ref"] in ("develop", "main") and len(parents) == 3
                and parents[2] == pr["head"]["sha"], "candidate is not the tested PR merge")
        return "PR_PREVIEW", main, main == PRE_SERVICE
    require(event == "push" and env["GITHUB_REF"] == payload["ref"] == "refs/heads/main"
            and payload["deleted"] is False and payload["forced"] is False
            and payload["after"] == sha == main, "not the current main push")
    before = payload["before"]
    require(before in git("rev-list", "--first-parent", sha).splitlines()[1:], "invalid main predecessor")
    initial = before == PRE_SERVICE and env["GITHUB_RUN_ATTEMPT"] == "1"
    mode = "MAIN_PUSH" if env["GITHUB_REF_PROTECTED"] == "true" else "UNPROTECTED_PREVIEW"
    return mode, before, initial


def deployments(raw, anchor, bootstrap, now):
    if raw == "" and bootstrap:
        require(anchor == PRE_SERVICE and not git("ls-tree", anchor, "--", "services", "gateway", "common"),
                "first deployment condition not met")
        return {"source": "pre-service-main", "revision": anchor, "environment": "demo"}, [
            {"unit": unit, "target": target, "status": NONE, "recordId": anchor}
            for unit, target in UNITS.items()
        ]
    require(raw, "deployment verifier snapshot unavailable")
    return parse_snapshot(raw, now, set(git("rev-list", "--first-parent", anchor).splitlines()))

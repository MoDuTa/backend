"""Use Git blobs, never the PR worktree, as migration inputs and historical sources."""

from dataclasses import dataclass
from datetime import datetime
from hashlib import sha256
from pathlib import Path
import re
import runpy
import subprocess
import zlib

from project import REGIONAL, TARGETS

CHECK = runpy.run_path(str(Path(__file__).resolve().parents[1] / "scripts/check-flyway-files.py"))
COMMON = CHECK["COMMON"].as_posix() + "/"
MODULES = tuple(name for name in TARGETS if name != "gateway")
SERVICE = "services/{}/src/main/resources/db/migration/"
TEST = "services/{}/src/test/resources/db/migration/"
SHA = re.compile("[0-9a-f]{40}")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def git(*args):
    return subprocess.check_output(["git", "--no-replace-objects", *args], text=True).rstrip("\n")


def blobs(entries):
    # Keep checkout byte-exact even with export-ignore, smudge filters or platform EOL rules.
    with subprocess.Popen(
        ["git", "--no-replace-objects", "cat-file", "--batch"],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE,
    ) as reader:
        for name, (_, oid) in entries.items():
            reader.stdin.write((oid + "\n").encode())
            reader.stdin.flush()
            actual, kind, size = reader.stdout.readline().decode().split()
            require((actual, kind) == (oid, "blob"), "unexpected Git object")
            data = reader.stdout.read(int(size))
            require(len(data) == int(size) and reader.stdout.read(1) == b"\n", "incomplete Git blob")
            yield name, data
        reader.stdin.close()
        require(reader.wait() == 0, "Git blob read failed")


def inventory(sha):
    require(SHA.fullmatch(sha) and git("cat-file", "-t", sha) == "commit", "expected a commit")
    entries = {}
    for entry in git("ls-tree", "-rz", sha).split("\0"):
        if not entry:
            continue
        meta, path = entry.split("\t", 1)
        mode, kind, oid = meta.split()
        parts = path.split("/")
        require(kind == "blob" and mode in ("100644", "100755"), "link or non-file in snapshot")
        require(not set(path.lower().split("/")) & {"", ".", "..", ".git", ".gradle", "bak", ".idea"},
                "unsafe tree path")
        require("\\" not in path and path.isprintable() and "build" not in parts, "invalid or generated file")
        entries[path] = (mode, oid)
    return entries


@dataclass(frozen=True)
class Migration:
    path: str
    data: bytes
    config: bytes | None

    @property
    def name(self):
        return self.path.rsplit("/", 1)[1]

    @property
    def number(self):
        return CHECK["version"](self.name)

    @property
    def version(self):
        return ".".join(map(str, self.number))

    @property
    def digest(self):
        return sha256(self.data).hexdigest()

    def verify_checksum(self, observed):
        # Flyway versioned SQL: signed CRC32 of UTF-8 lines without BOM or line terminators.
        content = self.data.removeprefix(b"\xef\xbb\xbf").replace(b"\r", b"").replace(b"\n", b"")
        crc = zlib.crc32(content)
        require(observed == (crc if crc < 2**31 else crc - 2**32), "Flyway checksum mismatch: " + self.name)


class Snapshot:
    def __init__(self, sha, *, historical=False):
        self.sha = sha
        self.entries = inventory(sha)
        # Read the commit's own build inventory without executing historical CI or Gradle code.
        self.modules = tuple(path.split("/")[1] for path in self.entries
                             if re.fullmatch(r"services/[^/]+/build\.gradle\.kts", path))
        self.sql = {m: {} for m in (*self.modules, "common")}
        self.test = {m: {} for m in self.modules}
        prefixes = {SERVICE.format(m): m for m in self.modules} | {COMMON: "common"}
        inputs = {"settings.gradle.kts": self.entries["settings.gradle.kts"]}
        for path, entry in self.entries.items():
            lower = "/" + path.lower()
            # Common library fixtures run in their own tests, outside the service classpath.
            if re.fullmatch(r"common/[^/]+/src/test/resources/db/migration/[^/]+\.sql", path):
                continue
            if re.fullmatch(r"services/[^/]+/src/test/resources/db/migration/.*", path):
                require(entry[0] == "100644", "unexpected test SQL mode")
                inputs[path] = entry
            elif ("/db/migration/" in lower or "/db/common/" in lower
                  or re.search(r"/[vr][0-9_][^/]*\.sql(?:\.conf)?$", lower)
                  or ("/src/main/" in lower and ("/resources/db/" in lower
                                                 or lower.endswith((".sql", ".sql.conf"))))):
                folder, _, name = path.rpartition("/")
                require(folder + "/" in prefixes and entry[0] == "100644", "unexpected SQL path or mode")
                inputs[path] = entry
        content = dict(blobs(inputs))
        settings = content.pop("settings.gradle.kts").decode()
        settings = re.sub(r"/\*.*?\*/|//[^\n]*", "", settings, flags=re.S)
        declared = re.findall(r'":services:([^"]+)"', settings)
        require(self.modules and sorted(self.modules) == sorted(declared)
                and not {"common", "gateway"}.intersection(self.modules)
                and settings.count('":gateway"') == 1, "Gradle declarations and service builds disagree")
        if not historical:
            require(sorted(self.modules) == sorted(MODULES), "Gradle/CI service inventory mismatch")
        for path, data in content.items():
            parent, _, name = path.rpartition("/")
            folder = parent + "/"
            if "/src/test/" in path:
                module = path.split("/")[1]
                require(module in self.modules and folder == TEST.format(module)
                        and re.fullmatch(r"V\d+(?:_\d+)*__[a-z0-9_]+\.sql", name), "unsupported test migration")
                self.test[module][name] = Migration(path, data, None)
                continue
            module = prefixes[folder]
            if name.endswith(".sql.conf"):
                require(path[:-5] in content and data.strip() == b"executeInTransaction=false",
                        "orphan or unsupported Flyway sidecar")
                continue
            rule = CHECK["COMMON_NAME" if module == "common" else "NAME"]
            require(rule.fullmatch(name) and data.strip() and b"\x00" not in data, "invalid migration: " + path)
            text = data.decode("utf-8-sig")
            migration = Migration(path, data, content.get(path + ".conf"))
            if len(name.split("__")[0]) == 13:
                datetime.strptime(name[1:13], "%Y%m%d%H%M")
            if module in REGIONAL:
                require(not any(CHECK["leftovers"](text)), "hard-coded regional id: " + path)
            self.sql[module][name] = migration
        require("V0_1__create_shedlock.sql" in self.sql["common"], "missing common migration")
        for module in self.modules:
            require("V1__init.sql" in self.sql[module], "missing initial migration: " + module)
            self.ordered(module)

    def ordered(self, module):
        require(module in self.modules, "module absent from snapshot: " + module)
        files = [*self.sql["common"].values(), *self.sql[module].values()]
        require(len({f.number for f in files}) == len(files), "migration version conflict: " + module)
        return sorted(files, key=lambda f: f.number)

    def added(self, previous, module):
        require(set(previous.modules).issubset(self.modules), "existing service removed or moved")
        require(module in previous.modules, "module absent from previous deployment: " + module)
        old = previous.ordered(module)
        current = self.ordered(module)
        require(current[:len(old)] == old, "migration changed, removed, moved or inserted out of order")
        extra = current[len(old):]
        for migration in extra:
            if migration.path.startswith(COMMON):
                require(all(migration.number > previous.ordered(m)[-1].number for m in previous.modules),
                        "common migration not newer than existing service migrations")
        return extra


def extract(previous, additions, root):
    """Write a fresh baseline plus only reviewed new SQL and explicitly supported sidecars."""
    require(not root.exists() and not root.resolve().is_relative_to(Path.cwd().resolve()), "unsafe checkout")
    overlay = {}
    for migration in additions:
        folder = migration.path.rpartition("/")[0] + "/"
        is_common = folder == COMMON
        require(is_common or folder in {SERVICE.format(m) for m in previous.modules}, "unsafe migration path")
        rule = CHECK["COMMON_NAME" if is_common else "NAME"]
        require(rule.fullmatch(migration.name), "unexpected overlay file")
        overlay[migration.path] = migration.data
        if migration.config is not None:
            overlay[migration.path + ".conf"] = migration.config
    require(previous.entries.keys().isdisjoint(overlay), "cannot overwrite baseline")
    root.mkdir()
    for name, data in blobs(previous.entries):
        file = root / name
        file.parent.mkdir(parents=True, exist_ok=True)
        with file.open("xb") as stream:
            stream.write(data)
        file.chmod(int(previous.entries[name][0], 8) & 0o777)
    for name, data in overlay.items():
        with (root / name).open("xb") as stream:
            stream.write(data)
    actual = {p.relative_to(root).as_posix() for p in root.rglob("*") if p.is_file()}
    require(actual == previous.entries.keys() | overlay.keys(), "unexpected checkout files")
    require(all((root / name).read_bytes() == data for name, data in overlay.items()), "SQL copy mismatch")

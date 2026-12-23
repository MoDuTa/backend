"""Build all targets once and inspect the same image IDs that we export."""

import json
import os
import re
import signal
import subprocess
import tempfile
import uuid
from contextlib import contextmanager
from pathlib import Path
from zipfile import ZipFile

import oci
from oci import require
from project import TARGETS


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True).strip()


@contextmanager
def container(image, *options, network="none", command=()):
    cid = docker("create", "--platform", oci.PLATFORM, "--network", network, *options, image, *command)
    try:
        yield cid
    finally:
        docker("rm", "-f", "-v", cid)


def module_dir(name):
    return Path("gateway") if name == "gateway" else Path("services", name)


def inventory():
    modules = re.findall(
        r'"(:gateway|:services:[^"]+|:common:[^"]+)"', Path("settings.gradle.kts").read_text()
    )
    apps = [m.split(":")[-1] for m in modules if not m.startswith(":common:")]
    require(sorted(apps) == sorted(TARGETS), "Gradle executable inventory changed")
    expected = {module_dir(n) / "build/libs/app.jar" for n in TARGETS}
    actual = set(Path(".").glob("**/build/libs/app.jar"))
    require(actual == expected and len(actual) == 19, "expected exactly 19 bootJars")
    for name in TARGETS:
        with ZipFile(module_dir(name) / "build/libs/app.jar") as jar:
            manifest = jar.read("META-INF/MANIFEST.MF").decode().splitlines()
            require(f"Implementation-Title: {name}" in manifest, f"{name} bootJar mismatch")
            require("Build-Jdk-Spec: 21" in manifest, "JDK 21 required")


def build_args(name):
    return ["--build-arg", f"MODULE_DIR={module_dir(name)}"]


def smoke(name, image, cfg):
    require(
        cfg["User"] == "10001"
        and cfg["Entrypoint"]
        == ["java", "-XX:MaxRAMPercentage=75", "org.springframework.boot.loader.launch.JarLauncher"],
        "unexpected JVM entrypoint or user",
    )
    with container(image) as cid, tempfile.TemporaryDirectory() as folder:
        with ZipFile(module_dir(name) / "build/libs/app.jar") as jar:
            manifest = jar.read("META-INF/MANIFEST.MF").decode()
            start = re.search(r"^Start-Class: ([\w.]+)", manifest, re.MULTILINE)[1]
            for relative in ("application.yaml", start.replace(".", "/") + ".class"):
                filename = "BOOT-INF/classes/" + relative
                dest = Path(folder, Path(relative).name)
                docker("cp", f"{cid}:/app/{filename}", str(dest))
                require(dest.read_bytes() == jar.read(filename), f"{name}: {relative} mismatch")
        require(dest.stat().st_size > 0, "empty application class")


def build(name, sha, layout):
    tag = f"moduta-check-{uuid.uuid4().hex}/{name}:{sha}"
    try:
        subprocess.run(
            [
                "docker",
                "build",
                "--platform",
                oci.PLATFORM,
                "--label",
                f"{oci.REV}={sha}",
                "--label",
                f"{oci.TARGET}={name}",
                *build_args(name),
                "-t",
                tag,
                ".",
            ],
            check=True,
        )
        [image] = json.loads(docker("image", "inspect", tag))
        require(image["Os"] == "linux" and image["Architecture"] == "amd64", "wrong platform")
        smoke(name, image["Id"], image["Config"])
        with tempfile.TemporaryDirectory() as folder:
            archive = Path(folder, "image.tar")
            docker("image", "save", "-o", str(archive), image["Id"])
            desc = oci.export_image(archive, layout, name, sha, image["Id"])
        print(f"PASS {name} {sha} {oci.PLATFORM} {desc['digest']}", flush=True)
        return desc
    finally:
        subprocess.run(["docker", "image", "rm", tag], check=False, stdout=subprocess.DEVNULL)


def main():
    sha = os.environ["GITHUB_SHA"]
    require(re.fullmatch("[0-9a-f]{40}", sha), "full commit SHA required")
    if os.environ.get("GITHUB_ACTIONS") == "true":
        head = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
        require(head == sha, "checkout SHA mismatch")
    inventory()
    selected = {}
    if os.environ.get("PREPARE_ECR") == "true":
        from ecr import plan

        job = plan()
        require(
            os.environ["PRODUCER_ATTEMPT"] == os.environ["GITHUB_RUN_ATTEMPT"],
            "producer did not validate this attempt",
        )
        selected = job.targets
        bundle = Path(os.environ["RUNNER_TEMP"], "verified-oci")
        bundle.mkdir()
    descriptors = []
    # An unapproved target is still tested, but never included in the transfer.
    for name in TARGETS:
        with tempfile.TemporaryDirectory() as tmp:
            root = bundle if name in selected else Path(tmp)
            desc = build(name, sha, root)
            if name in selected:
                descriptors.append(desc)
            else:
                oci.verify(root, oci.seal(root, [desc]), [name], sha)
    if selected:
        index = oci.seal(bundle, descriptors, job.binding)
        oci.verify(bundle, index, selected, sha, job.binding)
        with open(os.environ["GITHUB_OUTPUT"], "a") as output:
            print(f"index={index}", file=output)


if __name__ == "__main__":

    def stop(*_):
        raise SystemExit(1)

    signal.signal(signal.SIGTERM, stop)
    main()

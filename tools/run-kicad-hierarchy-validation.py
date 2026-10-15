#!/usr/bin/env python3
"""Rebuild hierarchy fixtures and compare their exact pin graph with native KiCad.

Requires the pinned validation Python environment, cached JTS/JUnit jars, a Java
development kit and an official KiCad CLI. Nothing from this tooling is packaged
in the application. Every report identifies the exact source and generated files.
"""
import argparse
import datetime
import hashlib
import importlib.metadata
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

project = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--kicad-cli", required=True, type=Path)
parser.add_argument("--java-home", type=Path)
parser.add_argument("--jts", type=Path)
parser.add_argument("--junit", type=Path)
options = parser.parse_args()


def cached(group, module, version):
    directory = Path.home() / ".gradle/caches/modules-2/files-2.1" / group / module / version
    candidates = sorted(directory.glob(f"*/{module}-{version}.jar"))
    if len(candidates) != 1:
        raise SystemExit(f"Expected one cached {module} {version} jar; pass its path explicitly.")
    return candidates[0]


jts = options.jts.resolve() if options.jts else cached("org.locationtech.jts", "jts-core", "1.20.0")
junit = options.junit.resolve() if options.junit else cached("junit", "junit", "4.13.2")
cli = options.kicad_cli.resolve()
if not cli.is_file():
    raise SystemExit("An installed official KiCad CLI is required.")
java_home = options.java_home or (Path(os.environ["JAVA_HOME"]) if os.environ.get("JAVA_HOME") else None)
java = str(java_home / "bin/java") if java_home else shutil.which("java")
javac = str(java_home / "bin/javac") if java_home else shutil.which("javac")
if not java or not javac:
    raise SystemExit("A Java development kit is required.")

output = project / "build/kicad-hierarchy-validation"
output.mkdir(parents=True, exist_ok=True)
run = Path(tempfile.mkdtemp(prefix="checked-", dir=output))
classes, fixtures = run / "classes", run / "fixtures"
classes.mkdir()
source = sorted((project / "core/src/main/java").rglob("*.java"))
source.append(project / "core/src/test/java/com/ccs/pcbcreator/core/KiCadHierarchyTest.java")
tooling = [Path(__file__).resolve(), project / "tools/validate-kicad-hierarchy.py", project / "tools/validation-requirements.txt"]
sha = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()
fingerprint = lambda: {str(p.relative_to(project)): sha(p) for p in source + tooling}
before = fingerprint()
subprocess.run([javac, "--release", "11", "-cp", os.pathsep.join([str(jts), str(junit)]),
                "-d", str(classes)] + [str(p) for p in source], check=True)
if before != fingerprint():
    raise SystemExit("Source changed during compilation; rerun validation.")
subprocess.run([java, "-cp", os.pathsep.join([str(classes), str(jts), str(junit)]),
                "com.ccs.pcbcreator.core.KiCadHierarchyTest", str(fixtures)], check=True)
environment = os.environ.copy()
environment["KICAD_CONFIG_HOME"] = str(run / "kicad-config")
version = subprocess.run([str(cli), "version"], env=environment, text=True,
                         capture_output=True, check=True).stdout.strip()
parsed = subprocess.run([sys.executable, str(project / "tools/validate-kicad-hierarchy.py"),
                         str(fixtures), "--kicad-cli", str(cli)], env=environment,
                        text=True, capture_output=True)
if parsed.returncode:
    print(parsed.stdout, end="")
    print(parsed.stderr, end="", file=sys.stderr)
    raise SystemExit(parsed.returncode)
if before != fingerprint():
    raise SystemExit("Source changed during native validation; rerun validation.")

manifest = {
    "checkedUtc": datetime.datetime.now(datetime.timezone.utc).isoformat(),
    "python": sys.version,
    "gerbonara": importlib.metadata.version("gerbonara"),
    "kicadVersion": version,
    "kicadCliSha256": sha(cli),
    "jtsSha256": sha(jts),
    "junitSha256": sha(junit),
    "sourceSha256": before,
    "fixtureSha256": {str(p.relative_to(fixtures)): sha(p) for p in sorted(fixtures.rglob("*")) if p.is_file()},
}
(run / "source-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
report = (f"Checked UTC: {manifest['checkedUtc']}\n"
          f"KiCad: {version}\nGerbonara: {manifest['gerbonara']}\n"
          f"Source and fixture manifest: {run / 'source-manifest.json'}\n\n" + parsed.stdout)
(run / "validation.txt").write_text(report, encoding="utf-8")
(project / "docs/kicad-hierarchy-native-validation.txt").write_text(report, encoding="utf-8")
print(report, end="")

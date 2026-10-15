#!/usr/bin/env python3
"""Rebuild independent assembly fixtures, parse them, and save dated evidence.

Run with the Python environment from validation-requirements.txt. This tooling is
excluded from the Android runtime. An already cached JTS 1.20.0 jar is required;
--jts can point at the official Maven artifact explicitly.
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
parser = argparse.ArgumentParser()
parser.add_argument("--jts", type=Path)
parser.add_argument("--java-home", type=Path)
options = parser.parse_args()
if options.jts:
    jts = options.jts.resolve()
else:
    candidates = list((Path.home() / ".gradle/caches/modules-2/files-2.1/org.locationtech.jts/jts-core/1.20.0").glob("*/*.jar"))
    if len(candidates) != 1:
        raise SystemExit("Expected a cached JTS 1.20.0 jar; pass --jts explicitly.")
    jts = candidates[0]
java_home = options.java_home or (Path(os.environ["JAVA_HOME"]) if os.environ.get("JAVA_HOME") else None)
java = str(java_home / "bin/java") if java_home else shutil.which("java")
javac = str(java_home / "bin/javac") if java_home else shutil.which("javac")
if not java or not javac:
    raise SystemExit("A Java development kit is required.")
output = project / "build/assembly-validation"
output.mkdir(parents=True, exist_ok=True)
run = Path(tempfile.mkdtemp(prefix="checked-", dir=output))
classes = run / "classes"
classes.mkdir()
fixtures = run / "fixtures"
source = sorted((project / "core/src/main/java").rglob("*.java")) + [project / "tools/AssemblyFixtures.java"]
tooling = [Path(__file__).resolve(), project / "tools/validate-assembly.py", project / "tools/validation-requirements.txt"]
sha = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()
fingerprint = lambda: {str(p.relative_to(project)): sha(p) for p in source + tooling}
before = fingerprint()
subprocess.run([javac, "--release", "11", "-cp", str(jts), "-d", str(classes)] + [str(p) for p in source], check=True)
if before != fingerprint():
    raise SystemExit("Source changed during compilation; rerun validation.")
subprocess.run([java, "-cp", os.pathsep.join([str(classes), str(jts)]), "AssemblyFixtures", str(fixtures)], check=True)
parsed = subprocess.run([sys.executable, str(project / "tools/validate-assembly.py"), str(fixtures)], text=True, capture_output=True)
if parsed.returncode:
    print(parsed.stdout, end="")
    print(parsed.stderr, end="", file=sys.stderr)
    raise SystemExit(parsed.returncode)
if before != fingerprint():
    raise SystemExit("Source changed during validation; rerun validation.")
checked = datetime.datetime.now(datetime.timezone.utc).isoformat()
java_version = subprocess.run([java, "-version"], text=True, capture_output=True, check=True).stderr.strip()
manifest = {"checkedUtc": checked, "python": sys.version, "gerbonara": importlib.metadata.version("gerbonara"), "java": java_version, "jtsSha256": sha(jts), "sourceSha256": before, "fixtureDirectory": str(fixtures)}
manifest["fixtureSha256"] = {str(p.relative_to(fixtures)): sha(p) for p in fixtures.rglob("*") if p.is_file()}
(run / "source-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
report = "Checked UTC: " + checked + "\nPython: " + sys.version.split()[0] + "\nGerbonara: " + manifest["gerbonara"] + "\n" + java_version + "\nJTS 1.20.0 SHA256: " + manifest["jtsSha256"] + "\nSource manifest: " + str(run / "source-manifest.json") + "\n\n" + parsed.stdout
(project / "docs/assembly-independent-validation.txt").write_text(report)
(run / "validation.txt").write_text(report)
print(report, end="")

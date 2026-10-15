#!/usr/bin/env python3
"""Compile the complete isolated Java core and save immutable, dated JUnit evidence."""
import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

project = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument("--java-home", type=Path)
options = parser.parse_args()
java_home = options.java_home or (Path(os.environ["JAVA_HOME"]) if os.environ.get("JAVA_HOME") else None)
java = str(java_home / "bin/java") if java_home else shutil.which("java")
javac = str(java_home / "bin/javac") if java_home else shutil.which("javac")
if not java or not javac:
    raise SystemExit("A Java development kit is required.")
cache = Path.home() / ".gradle/caches/modules-2/files-2.1"
def jar(group, name, version):
    matches = list((cache / group / name / version).glob("*/" + name + "-" + version + ".jar"))
    if len(matches) != 1:
        raise SystemExit("Expected a cached official artifact: " + name + " " + version)
    return matches[0]
jts = jar("org.locationtech.jts", "jts-core", "1.20.0")
junit = jar("junit", "junit", "4.13.2")
hamcrest = jar("org.hamcrest", "hamcrest-core", "1.3")
sha = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()
main_source = sorted((project / "core/src/main/java").rglob("*.java"))
test_source = sorted((project / "core/src/test/java").rglob("*.java"))
sources = main_source + test_source + [Path(__file__).resolve()]
fingerprint = lambda: {str(p.relative_to(project)): sha(p) for p in sources}
before = fingerprint()
output = project / "build/differential-routing-core"
output.mkdir(parents=True, exist_ok=True)
run = Path(tempfile.mkdtemp(prefix="checked-", dir=output))
main, tests = run / "classes", run / "test-classes"
main.mkdir()
tests.mkdir()
subprocess.run([javac, "--release", "11", "-cp", str(jts), "-d", str(main)] + list(map(str, main_source)), check=True)
classpath = os.pathsep.join(map(str, [main, jts, junit, hamcrest]))
subprocess.run([javac, "--release", "11", "-cp", classpath, "-d", str(tests)] + list(map(str, test_source)), check=True)
if before != fingerprint():
    raise SystemExit("Sources changed during compilation; rerun verification.")
test_classes = ["com.ccs.pcbcreator.core." + p.stem for p in test_source if p.name.endswith("Test.java")]
command = [java, "-Xmx1g", "-cp", os.pathsep.join([str(tests), classpath]), "org.junit.runner.JUnitCore"] + test_classes
result = subprocess.run(command, capture_output=True, text=True)
if before != fingerprint():
    raise SystemExit("Sources changed during verification; rerun verification.")
checked = datetime.datetime.now(datetime.timezone.utc).isoformat()
report = "Checked UTC: " + checked + "\nJava javac --release 11; JTS 1.20.0; JUnit 4.13.2\n" + result.stdout + result.stderr
report += "\nSource manifest: " + str(run / "source-manifest.json") + "\n"
(project / "docs/differential-routing-core-validation.txt").write_text(report)
manifest = {"checkedUtc": checked, "sourceSha256": before, "testClasses": test_classes,
            "jarsSha256": {str(p): sha(p) for p in [jts, junit, hamcrest]}, "command": command,
            "java": subprocess.run([java, "-version"], capture_output=True, text=True, check=True).stderr.strip(),
            "exitCode": result.returncode, "reportSha256": sha(project / "docs/differential-routing-core-validation.txt")}
(run / "source-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
print(report)
raise SystemExit(result.returncode)

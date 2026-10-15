#!/usr/bin/env python3
"""Rebuild independent manufacturing fixtures, parse them, and save dated evidence.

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
output = project / "build/differential-routing-validation"
output.mkdir(parents=True, exist_ok=True)
run = Path(tempfile.mkdtemp(prefix="checked-", dir=output))
classes = run / "classes"
classes.mkdir()
fixtures = run / "fixtures"
source = sorted((project / "core/src/main/java").rglob("*.java")) + [project / "tools/DifferentialRoutingFixtures.java"]
tooling = [Path(__file__).resolve(), project / "tools/validate-differential-routing.py", project / "tools/run-differential-routing-native-validation.py", project / "tools/validation-requirements.txt"]
sha = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()
fingerprint = lambda: {str(p.relative_to(project)): sha(p) for p in source + tooling}
before = fingerprint()
subprocess.run([javac, "--release", "11", "-cp", str(jts), "-d", str(classes)] + [str(p) for p in source], check=True)
if before != fingerprint():
    raise SystemExit("Source changed during compilation; rerun validation.")
subprocess.run([java, "-cp", os.pathsep.join([str(classes), str(jts)]), "com.ccs.pcbcreator.core.DifferentialRoutingFixtures", str(fixtures)], check=True)
manifest = {"checkedUtc":datetime.datetime.now(datetime.timezone.utc).isoformat(),"jtsSha256":sha(jts),"sourceSha256":before,"fixtureDirectory":str(fixtures),"java":subprocess.run([java,"-version"],capture_output=True,text=True,check=True).stderr.strip(),"python":sys.version,"gerbonara":importlib.metadata.version("gerbonara")}
(run / "source-manifest.json").write_text(json.dumps(manifest,indent=2)+"\n")
print(fixtures)

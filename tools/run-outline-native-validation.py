#!/usr/bin/env python3
"""Export a prepared fixture with official KiCad CLI, then independently verify its CAM.

Run manufacturing validation first. This tool does not install KiCad or change a
user's configuration: KICAD_CONFIG_HOME and all outputs stay in this project's
build directory. Python/Gerbonara/KiCad are developer tools, not app dependencies.
"""
import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile

project = Path(__file__).resolve().parents[1]
args = argparse.ArgumentParser()
args.add_argument("--kicad-cli", required=True, type=Path)
args.add_argument("--fixture-dir", required=True, type=Path)
options = args.parse_args()
fixture = options.fixture_dir.resolve()
cli = options.kicad_cli.resolve()
if not cli.is_file() or not (fixture / "design.kicad_pcb").is_file():
    raise SystemExit("Provide an installed KiCad CLI and the freshly generated outline fixture.")
sha = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()
before = {p.name: sha(p) for p in fixture.iterdir() if p.is_file()}
output = project / "build/native-kicad"
output.mkdir(parents=True, exist_ok=True)
run = Path(tempfile.mkdtemp(prefix="checked-", dir=output))
config = run / "config"
config.mkdir()
environment = os.environ.copy()
environment["KICAD_CONFIG_HOME"] = str(config)
command = [str(cli), "pcb", "export", "gerbers", "--layers", "F.Cu,B.Cu,Edge.Cuts",
           "--check-zones", "--output", str(run / "gerbers") + os.sep,
           str(fixture / "design.kicad_pcb")]
exported = subprocess.run(command, env=environment, capture_output=True, text=True)
(run / "command-output.txt").write_text(exported.stdout + exported.stderr)
if exported.returncode:
    print(exported.stdout + exported.stderr)
    raise SystemExit(exported.returncode)
verifier = project / "tools/validate-outline-kicad.py"
parsed = subprocess.run([sys.executable, str(verifier), str(fixture), str(run / "gerbers")],
                        capture_output=True, text=True)
print(parsed.stdout + parsed.stderr, end="")
if parsed.returncode:
    raise SystemExit(parsed.returncode)
if before != {p.name: sha(p) for p in fixture.iterdir() if p.is_file()}:
    raise SystemExit("Fixture changed during native export; rebuild and rerun validation.")
manifest = {"checkedUtc": datetime.datetime.now(datetime.timezone.utc).isoformat(),
            "command": command, "kicadSha256": sha(cli), "configPath": str(config),
            "fixtureSha256": before, "verifierSha256": sha(verifier),
            "nativeLayerSha256": {p.name: sha(p) for p in (run / "gerbers").iterdir()
                                  if p.suffix in [".gtl", ".gbl", ".gm1"]}}
source_manifest = fixture.parent.parent / "source-manifest.json"
if source_manifest.is_file():
    manifest["sourceManifest"] = str(source_manifest)
    manifest["sourceManifestSha256"] = sha(source_manifest)
(run / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
report = parsed.stdout + "\nNative manifest: " + str(run / "manifest.json") + "\n\n" + exported.stdout + exported.stderr
(project / "docs/outline-native-validation.txt").write_text(report)
(run / "validation.txt").write_text(report)
print("Native manifest: " + str(run / "manifest.json"))

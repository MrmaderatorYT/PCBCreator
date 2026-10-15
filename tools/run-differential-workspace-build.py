#!/usr/bin/env python3
"""Freeze source closure and build native pair/length APKs without touching a device."""
from __future__ import annotations

import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = Path('/Users/dmitroparhomenko/Library/Java/JavaVirtualMachines/openjdk-23.0.1/Contents/Home')


def sha(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def closure() -> dict:
    paths = []
    for directory in ['core/src', 'app/src', 'gradle']:
        paths.extend(p for p in (ROOT / directory).rglob('*') if p.is_file())
    paths.extend(p for p in ROOT.glob('*') if p.is_file()
                 and (p.suffix in {'.gradle', '.properties'} or p.name == 'gradlew'))
    return {str(p.relative_to(ROOT)): {'sha256': sha(p), 'bytes': p.stat().st_size}
            for p in sorted(set(paths))}


def main() -> None:
    destination = ROOT / '.build' / 'differential-workspace-build'
    destination.mkdir(parents=True, exist_ok=True)
    checked = Path(tempfile.mkdtemp(prefix='checked-', dir=destination))
    source = closure()
    (checked / 'source-manifest.json').write_text(json.dumps(source, indent=2) + '\n')
    command = ['./gradlew', '--offline', ':app:assembleDebug',
               ':app:assembleDebugAndroidTest', '--no-daemon', '--max-workers=2']
    environment = dict(os.environ, JAVA_HOME=str(JAVA))
    with (checked / 'build.log').open('w') as log:
        process = subprocess.Popen(command, cwd=ROOT, env=environment,
                                   stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                   text=True, bufsize=1)
        assert process.stdout is not None
        for line in process.stdout:
            log.write(line)
            print(line, end='', flush=True)
        status = process.wait()
    source_unchanged = closure() == source
    own_tests = [ROOT / 'app/src/androidTest/java/com/ccs/pcbcreator/workspace/DifferentialRoutingControllerTest.java',
                 ROOT / 'app/src/androidTest/java/com/ccs/pcbcreator/DifferentialRoutingWorkflowTest.java']
    report = {
        'checkedUtc': datetime.datetime.now(datetime.timezone.utc).isoformat(),
        'scope': 'Compilation and APK packaging only; no device tests executed by this runner',
        'root': str(ROOT), 'command': command, 'exitCode': status,
        'sourceUnchanged': source_unchanged,
        'javaHome': str(JAVA), 'javaVersion': subprocess.check_output(
            [str(JAVA / 'bin/java'), '-version'], stderr=subprocess.STDOUT, text=True).strip(),
        'ownNativeTestCount': sum(len(re.findall(r'@Test\b', p.read_text())) for p in own_tests),
        'apks': {str(p.relative_to(ROOT)): {'sha256': sha(p), 'bytes': p.stat().st_size}
                 for p in sorted((ROOT / 'app/build/outputs/apk').rglob('*.apk'))},
        'sourceManifestSha256': sha(checked / 'source-manifest.json'),
    }
    (checked / 'manifest.json').write_text(json.dumps(report, indent=2) + '\n')
    print(json.dumps({'proof': str(checked), **report}, indent=2), flush=True)
    if status != 0 or not source_unchanged:
        raise SystemExit(status if status else 2)


if __name__ == '__main__':
    main()

#!/usr/bin/env python3
"""Authorized exclusive Samsung pair-UI test lease; no system settings or performance work."""
import datetime
import hashlib
import json
from pathlib import Path
import re
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
ADB = '/Users/dmitroparhomenko/Library/Android/sdk/platform-tools/adb'
SERIAL = 'R52N60FM4ZK'
PACKAGE = 'com.ccs.pcbcreator'
TEST_PACKAGE = PACKAGE + '.test'
CHECKED = max((ROOT / '.build/differential-workspace-build').glob('checked-*'), key=lambda p: p.stat().st_mtime)
APP = ROOT / 'app/build/outputs/apk/debug/app-debug.apk'
TEST = ROOT / 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
OUT = ROOT / '.build/differential-workspace-native/physical-api30-24'


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def now():
    return datetime.datetime.now(datetime.timezone.utc).isoformat()


def main():
    OUT.mkdir(parents=True, exist_ok=False)
    commands = []
    report = {'startedUtc': now(), 'serial': SERIAL, 'scope': '24 pair/length UI tests; no performance claims'}
    saved_prefs = None

    def run(name, args, binary=False, check=True):
        command = [ADB, '-s', SERIAL, *args]
        result = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        (OUT / (name + ('.bin' if binary else '.log'))).write_bytes(result.stdout)
        (OUT / (name + '.stderr.log')).write_bytes(result.stderr)
        commands.append({'name': name, 'argv': command, 'exitCode': result.returncode})
        if check and result.returncode:
            raise RuntimeError(name + ' failed: ' + result.stderr.decode(errors='replace'))
        return result.stdout if binary else result.stdout.decode().strip()

    def installed(name, package):
        value = run(name + '-path', ['shell', 'pm', 'path', package])
        rows = value.splitlines()
        assert len(rows) == 1 and rows[0].startswith('package:'), value
        target = OUT / (name + '.apk')
        run(name + '-pull', ['pull', rows[0][8:], str(target)])
        return sha(target)

    try:
        build = json.loads((CHECKED / 'manifest.json').read_text())
        source = json.loads((CHECKED / 'source-manifest.json').read_text())
        for path, metadata in source.items():
            assert sha(ROOT / path) == metadata['sha256'], 'Changed compiled source: ' + path
        assert sha(APP) == build['apks']['app/build/outputs/apk/debug/app-debug.apk']['sha256']
        assert sha(TEST) == build['apks']['app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk']['sha256']
        report.update(sourceManifest=str(CHECKED / 'source-manifest.json'),
                      sourceManifestSha256=sha(CHECKED / 'source-manifest.json'),
                      apkInputs={'app': sha(APP), 'test': sha(TEST)})
        report['sdk'] = run('sdk', ['shell', 'getprop', 'ro.build.version.sdk'])
        report['model'] = run('model', ['shell', 'getprop', 'ro.product.model'])
        assert report['sdk'] == '30' and report['model'] == 'SM-T720'
        report['before'] = {'app': installed('before-app', PACKAGE),
                            'test': installed('before-test', TEST_PACKAGE)}
        assert report['before']['app'] == '30ca4de7422ab1dbcca96f09fef9ca98dda2c26f78b9ff77a4d215198376965c'
        assert report['before']['test'] == '38e38143b949a1c2f8705ce2d2302863bafa1047cba336a26d00728857426809'
        run('stop-before-pref-snapshot', ['shell', 'am', 'force-stop', PACKAGE])
        saved_prefs = run('before-workspace-prefs', ['exec-out', 'run-as', PACKAGE,
                                                  'cat', 'shared_prefs/workspace.xml'], binary=True)
        report['originalWorkspacePrefsSha256'] = hashlib.sha256(saved_prefs).hexdigest()
        run('install-app', ['install', '-r', str(APP)])
        run('install-test', ['install', '-r', str(TEST)])
        report['deviceEpochBeforeTests'] = run('device-log-time', ['shell', 'date', '+%s'])
        classes = 'com.ccs.pcbcreator.workspace.DifferentialRoutingControllerTest,com.ccs.pcbcreator.DifferentialRoutingWorkflowTest'
        command = [ADB, '-s', SERIAL, 'shell', 'am', 'instrument', '-w', '-r', '-e', 'class', classes,
                   TEST_PACKAGE + '/androidx.test.runner.AndroidJUnitRunner']
        process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                   text=True, bufsize=1)
        target_pid = None
        deadline = time.monotonic() + 20
        while time.monotonic() < deadline:
            value = run('running-target-pid', ['shell', 'pidof', PACKAGE], check=False)
            if value.isdigit():
                target_pid = value
                break
            if process.poll() is not None:
                break
            time.sleep(.2)
        report['targetPid'] = target_pid
        with (OUT / 'instrumentation.log').open('w') as log:
            for line in process.stdout:
                log.write(line); log.flush(); print(line, end='', flush=True)
        status = process.wait()
        commands.append({'name': 'native24', 'argv': command, 'exitCode': status})
        log = (OUT / 'instrumentation.log').read_text()
        assert target_pid is not None, 'Target instrumentation process was not observed'
        run('target-logcat', ['logcat', '-d', '-v', 'threadtime', '--pid=' + target_pid])
        report['after'] = {'app': installed('after-app', PACKAGE),
                           'test': installed('after-test', TEST_PACKAGE)}
        assert report['after'] == report['apkInputs'], 'Installed binaries changed'
        for path, metadata in source.items():
            assert sha(ROOT / path) == metadata['sha256'], 'Source changed during native run: ' + path
        passed = status == 0 and re.search(r'\bOK \(24 tests\)', log) is not None
        report['status'] = 'PASS' if passed else 'NATIVE_TEST_FAILURE'
        report['nativeTests'] = 24
        report['completeInstrumentationFooter'] = log[-4000:]
        report['sourceUnchanged'] = True
    finally:
        if saved_prefs is not None:
            run('stop-before-pref-restore', ['shell', 'am', 'force-stop', PACKAGE])
            remote = '/data/local/tmp/pcbcreator-pair-lease-workspace.xml'
            (OUT / 'restore-workspace.xml').write_bytes(saved_prefs)
            run('push-owned-prefs-restore', ['push', str(OUT / 'restore-workspace.xml'), remote])
            run('restore-owned-prefs', ['shell', 'run-as', PACKAGE, 'cp', remote,
                                       'shared_prefs/workspace.xml'])
            run('remove-owned-pref-backup', ['shell', 'run-as', PACKAGE, 'rm', '-f',
                                            'shared_prefs/workspace.xml.bak'])
            restored = run('after-workspace-prefs', ['exec-out', 'run-as', PACKAGE,
                                                    'cat', 'shared_prefs/workspace.xml'], binary=True)
            report['prefsRestoredExactly'] = restored == saved_prefs
            assert report['prefsRestoredExactly']
            run('remove-owned-transfer-file', ['shell', 'rm', remote])
        report['finishedUtc'] = now()
        report['commands'] = commands
        (OUT / 'proof.json').write_text(json.dumps(report, indent=2) + '\n')
        print(json.dumps({'proofDirectory': str(OUT), **report}, indent=2), flush=True)
    if report.get('status') != 'PASS':
        raise SystemExit(1)


if __name__ == '__main__':
    main()

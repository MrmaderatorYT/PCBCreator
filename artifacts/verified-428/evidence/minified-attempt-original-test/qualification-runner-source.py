#!/usr/bin/env python3
"""Retain one exact-artifact native QA attempt on the explicitly leased emulator-5560.

This tool NEVER boots a device, discovers other devices, clears app data, changes device settings,
weakens test assertions, or edits production. An explicit --lease-note is required. Do not invoke
it until root assigns the lease and freezes the AAB, universal QA APK and instrumentation APK.
Each invocation creates a fresh attempt directory; failed attempts and their provider bytes stay.
"""
import argparse
from datetime import datetime, timezone
from decimal import Decimal
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import traceback
import uuid
import zipfile

PACKAGE = 'com.ccs.pcbcreator'
TEST_PACKAGE = PACKAGE+'.test'
ADVANCED = PACKAGE+'.releaseqa.MinifiedAdvancedWorkflowTest'
HISTORICAL = PACKAGE+'.releaseqa.MinifiedReleaseWorkflowTest'
SEED = PACKAGE+'.releaseqa.DebugReleaseFixtureSeed'
PROBES = ('PCBCreator-minified-advanced-before.zip', 'PCBCreator-minified-advanced-after.zip')
EXPECTED_NAMES = {'README.txt', 'project.kicad_sch', 'project.kicad_pcb', 'project.kicad_pro',
                  'project.kicad_dru', 'project.pcbcreator', 'pcbcreator-manifest.json'}


def now():
    return datetime.now(timezone.utc).isoformat()


def sha(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024*1024), b''):
            digest.update(block)
    return digest.hexdigest()


def artifact(path):
    return {'file': str(path.resolve()), 'bytes': path.stat().st_size, 'sha256': sha(path)}


def no_duplicate_keys(rows):
    out = {}
    for key, value in rows:
        if key in out:
            raise AssertionError('Duplicate JSON key: '+key)
        out[key] = value
    return out


def read_provider_zip(path):
    documents = {}
    total = 0
    with zipfile.ZipFile(path) as archive:
        for entry in archive.infolist():
            name = entry.filename
            if entry.is_dir() or not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]{0,159}', name):
                raise AssertionError('Unexpected provider ZIP name: '+name)
            if name in documents or len(documents) >= 128:
                raise AssertionError('Duplicate filename/file count budget: '+name)
            if not 0 <= entry.file_size <= 16*1024*1024:
                raise AssertionError('Per-file byte budget: '+name)
            total += entry.file_size
            if total > 32*1024*1024:
                raise AssertionError('Total file budget')
            value = archive.read(entry)  # Python independently checks the entry CRC.
            if len(value) != entry.file_size:
                raise AssertionError('Declared/read ZIP size mismatch: '+name)
            text = value.decode('utf-8', errors='strict')
            if text.encode('utf-8') != value:
                raise AssertionError('UTF-8 byte mismatch: '+name)
            documents[name] = value
    if set(documents) != EXPECTED_NAMES:
        raise AssertionError('Provider ZIP exact root-only file set mismatch')
    manifest = json.loads(documents['pcbcreator-manifest.json'].decode('utf-8'), object_pairs_hook=no_duplicate_keys)
    if set(manifest) != {'format', 'source', 'sha256'}:
        raise AssertionError('Manifest fields mismatch')
    if manifest['format'] != 'pcbcreator-kicad-project-v1' or manifest['source'] != 'project.pcbcreator':
        raise AssertionError('Manifest format/source mismatch')
    if not isinstance(manifest['sha256'], dict) or set(manifest['sha256']) != set(documents)-{'pcbcreator-manifest.json'}:
        raise AssertionError('Manifest exact file coverage mismatch')
    for name, expected in manifest['sha256'].items():
        if not isinstance(expected, str) or not re.fullmatch('[0-9a-f]{64}', expected):
            raise AssertionError('Malformed SHA-256')
        if hashlib.sha256(documents[name]).hexdigest() != expected:
            raise AssertionError('Saved provider SHA mismatch: '+name)
    source = json.loads(documents['project.pcbcreator'].decode('utf-8'),
                        object_pairs_hook=no_duplicate_keys, parse_float=Decimal)
    return source, {'artifact': artifact(path), 'documents': [
        {'name': name, 'bytes': len(value), 'sha256': hashlib.sha256(value).hexdigest()}
        for name, value in sorted(documents.items())]}


def canonical(value):
    # Explicit types preserve false vs 0, strings vs numbers and authored array order.
    if isinstance(value, dict):
        return ('object', tuple((key, canonical(item)) for key, item in sorted(value.items())))
    if isinstance(value, list):
        return ('array', tuple(canonical(item) for item in value))
    if type(value) is bool:
        return ('boolean', value)
    if isinstance(value, (int, Decimal)):
        return ('number', Decimal(value).normalize())
    if value is None:
        return ('null',)
    if isinstance(value, str):
        return ('string', value)
    raise AssertionError('Unexpected source JSON type')


def compare_provider_pair(before, after):
    a, proof_a = read_provider_zip(before)
    b, proof_b = read_provider_zip(after)
    if not isinstance(a.get('id'), str) or not isinstance(b.get('id'), str) or a['id'] == b['id']:
        raise AssertionError('Restore must generate a new local project ID')
    a = dict(a); b = dict(b)
    for key in ('id', 'modified'):
        a.pop(key, None); b.pop(key, None)
    if canonical(a) != canonical(b):
        raise AssertionError('Saved/re-exported authored identities or semantic fields changed')
    return {'status': 'HOST_PROVIDER_PAIR_PASS', 'comparisonExclusions': ['id', 'modified'],
            'scope': 'Independent saved bytes/coherence/source identity comparison; no native KiCad graph claim',
            'before': proof_a, 'after': proof_b}


class Attempt:
    def __init__(self, args, folder):
        self.args = args
        self.folder = folder
        self.commands = []

    def command(self, name, arguments, timeout=90, required=True):
        record = {'name': name, 'argv': [str(x) for x in arguments], 'startedUtc': now(),
                  'timeoutSeconds': timeout}
        log = self.folder/(name+'.log')
        record['outputFile'] = str(log)
        self.commands.append(record)
        (self.folder/'commands.json').write_text(json.dumps(self.commands, indent=2)+'\n')
        with log.open('wb') as output:
            process = subprocess.Popen(record['argv'], stdout=output, stderr=subprocess.STDOUT)
            try:
                record['exitCode'] = process.wait(timeout=timeout)
            except subprocess.TimeoutExpired:
                process.kill(); process.wait()
                record['status'] = 'CLIENT_TIMEOUT_NATIVE_INSTRUMENTATION_MAY_STILL_BE_ACTIVE'
                record['finishedUtc'] = now()
                (self.folder/'commands.json').write_text(json.dumps(self.commands, indent=2)+'\n')
                raise
        record['finishedUtc'] = now()
        (self.folder/'commands.json').write_text(json.dumps(self.commands, indent=2)+'\n')
        text = log.read_text(errors='replace')
        if required and record['exitCode']:
            raise RuntimeError('Command failed: '+name+'; see '+str(log))
        return text

    def adb(self, name, *arguments, timeout=90, required=True):
        # There is deliberately no generic adb/device-discovery or configurable device serial.
        return self.command(name, [self.args.sdk/'platform-tools/adb', '-s', 'emulator-5560', *arguments],
                            timeout, required)

    def pull_installed(self, phase, package, required=True):
        output = self.adb(phase+'-'+package+'-path', 'shell', 'pm', 'path', package, required=required)
        paths = [line.removeprefix('package:').strip() for line in output.splitlines()
                 if line.startswith('package:')]
        if len(paths) != 1 or not paths[0].startswith('/data/app/') or not paths[0].endswith('/base.apk'):
            if required:
                raise AssertionError('Expected one installed universal/base APK for '+package)
            return None
        captured = self.folder/(phase+'-'+package+'.apk')
        self.adb(phase+'-'+package+'-pull', 'pull', paths[0], captured, required=required)
        return artifact(captured) if captured.is_file() else None

    def instrument(self, phase, clazz, count, expected=None):
        arguments = ['shell', 'am', 'instrument', '-w', '-e', 'class', clazz]
        if expected:
            arguments += ['-e', 'expected_release_sha256', expected]
        arguments += [TEST_PACKAGE+'/androidx.test.runner.AndroidJUnitRunner']
        output = self.adb(phase, *arguments, timeout=900)
        valid = re.search(r'(?m)^OK \('+str(count)+r' tests?\)\s*$', output)
        forbidden = ('FAILURES!!!', 'INSTRUMENTATION_FAILED', 'Process crashed')
        if not valid or any(item in output for item in forbidden):
            raise AssertionError(phase+' did not pass every expected native test; preserve/diagnose '+phase+'.log')
        time = re.search(r'(?m)^Time:\s*([0-9.]+)\s*$', output)
        return {'class': clazz, 'tests': count, 'status': 'PASS', 'seconds': float(time.group(1)) if time else None,
                'runnerLog': str(self.folder/(phase+'.log'))}

    def capture_diagnostics(self, phase):
        self.adb(phase+'-logcat', 'logcat', '-d', '-v', 'threadtime', '-t', '10000',
                 'PCBCreatorReleaseQA:V', 'TestRunner:V', 'AndroidRuntime:E', 'System.err:V', '*:S', required=False)
        self.adb(phase+'-provider-proof-directory', 'pull',
                 '/sdcard/Android/data/'+PACKAGE+'/files/minified-advanced-proof',
                 self.folder/(phase+'-provider-proof-directory'), required=False)
        for filename in PROBES:
            self.adb(phase+'-'+filename, 'pull', '/sdcard/Download/'+filename,
                     self.folder/(phase+'-'+filename), required=False)


def production_paths(root):
    paths = {path for base in (root/'app/src/main', root/'core/src/main')
             for path in base.rglob('*') if path.is_file()}
    paths.update(path for path in (root/name for name in (
        'settings.gradle', 'build.gradle', 'app/build.gradle', 'core/build.gradle',
        'gradle/libs.versions.toml', 'gradle.properties', 'gradle/wrapper/gradle-wrapper.properties'))
        if path.is_file())
    return sorted(paths)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sdk', type=Path, required=True)
    parser.add_argument('--aab', type=Path, required=True)
    parser.add_argument('--aab-sha256', required=True)
    parser.add_argument('--qa-apk', type=Path, required=True)
    parser.add_argument('--qa-apk-sha256', required=True)
    parser.add_argument('--test-apk', type=Path, required=True)
    parser.add_argument('--test-apk-sha256', required=True)
    parser.add_argument('--debug-apk', type=Path, required=True)
    parser.add_argument('--debug-apk-sha256', required=True)
    parser.add_argument('--test-project', type=Path, required=True)
    parser.add_argument('--production-project', type=Path, required=True)
    parser.add_argument('--lease-note', required=True)
    parser.add_argument('--out', type=Path)
    args = parser.parse_args()
    if not args.lease_note.strip():
        parser.error('The current root authorization and explicit emulator-5560 lease must be recorded')
    for path, expected in ((args.aab, args.aab_sha256), (args.qa_apk, args.qa_apk_sha256),
                           (args.test_apk, args.test_apk_sha256), (args.debug_apk, args.debug_apk_sha256)):
        if not re.fullmatch('[0-9a-f]{64}', expected) or sha(path) != expected:
            parser.error('Frozen host artifact SHA mismatch: '+str(path))
    folder = args.out or args.test_project/'build/native-minified-qualification'/(
        'attempt-'+datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')+'-'+uuid.uuid4().hex[:8])
    folder.mkdir(parents=True, exist_ok=False)
    own = args.test_project/'app/src/androidTest/java/com/ccs/pcbcreator/releaseqa'
    source_files = [own/name for name in ('MinifiedAdvancedWorkflowTest.java', 'SavedKiCadZipEvidence.java',
                                          'MinifiedReleaseWorkflowTest.java', 'DebugReleaseFixtureSeed.java')]
    for path in source_files:
        shutil.copyfile(path, folder/path.name)
    production_files = production_paths(args.production_project)
    source_before = {'testSources': [artifact(path) for path in source_files],
                     'productionBuildSource': [artifact(path) for path in production_files]}
    (folder/'source-before.json').write_text(json.dumps(source_before, indent=2)+'\n')
    shutil.copyfile(Path(__file__), folder/'qualification-runner-source.py')
    proof = {'status': 'RUNNING', 'startedUtc': now(), 'serial': 'emulator-5560', 'leaseNote': args.lease_note,
             'frozenInputs': {'aab': artifact(args.aab), 'qaApk': artifact(args.qa_apk),
                              'testApk': artifact(args.test_apk), 'seedDebugApk': artifact(args.debug_apk)},
             'runner': artifact(Path(__file__)), 'phases': []}
    target = folder/'qualification.json'
    target.write_text(json.dumps(proof, indent=2)+'\n')
    attempt = Attempt(args, folder)
    try:
        production_archive = folder/'production-source-snapshot.zip'
        with zipfile.ZipFile(production_archive, 'w', zipfile.ZIP_DEFLATED) as archive:
            for path, expected in zip(production_files, source_before['productionBuildSource']):
                value = path.read_bytes()
                if hashlib.sha256(value).hexdigest() != expected['sha256']:
                    raise AssertionError('Production source changed while taking snapshot: '+str(path))
                archive.writestr(path.relative_to(args.production_project).as_posix(), value)
        proof['productionSourceArchive'] = artifact(production_archive)
        # Code/assets are identical to the supplied AAB. Binary resource conversion/signing is
        # bundletool/root provenance; the comparison here supplements that external build proof.
        with zipfile.ZipFile(args.aab) as bundle, zipfile.ZipFile(args.qa_apk) as apk:
            dex = {Path(name).name: bundle.read(name) for name in bundle.namelist()
                   if name.startswith('base/dex/') and name.endswith('.dex')}
            apk_dex = {name: apk.read(name) for name in apk.namelist() if re.fullmatch(r'classes(?:\d+)?\.dex', name)}
            if not dex or dex != apk_dex:
                raise AssertionError('QA APK code must exactly match frozen AAB base DEX')
            for prefix in ('assets/', 'lib/'):
                bundle_files = {name.removeprefix('base/'): bundle.read(name) for name in bundle.namelist()
                                if name.startswith('base/'+prefix) and not name.endswith('/')}
                apk_files = {name: apk.read(name) for name in apk.namelist()
                             if name.startswith(prefix) and not name.endswith('/')}
                if bundle_files != apk_files:
                    raise AssertionError('AAB/QA exact asset/native library set or bytes mismatch: '+prefix)
            proof['aabToQaCodeAssets'] = {'status': 'PASS', 'dexFiles': [
                {'name': name, 'bytes': len(value), 'sha256': hashlib.sha256(value).hexdigest()}
                for name, value in sorted(dex.items())]}
        if attempt.adb('device-state', 'get-state').strip() != 'device':
            raise AssertionError('Explicitly leased emulator-5560 is not ready')
        for name, arguments in (
                ('platform-properties', ('shell', 'getprop')),
                ('display-size', ('shell', 'wm', 'size')),
                ('display-density', ('shell', 'wm', 'density')),
                ('font-scale', ('shell', 'settings', 'get', 'system', 'font_scale')),
                ('user-rotation', ('shell', 'settings', 'get', 'system', 'user_rotation'))):
            attempt.adb(name, *arguments)
        proof['originalInstalled'] = {package: attempt.pull_installed('original', package, required=False)
                                      for package in (PACKAGE, TEST_PACKAGE)}
        attempt.adb('install-exact-seed-debug', 'install', '-r', args.debug_apk)
        attempt.adb('install-exact-test', 'install', '-r', args.test_apk)
        proof['installedSeedBefore'] = {package: attempt.pull_installed('seed-before', package)
                                       for package in (PACKAGE, TEST_PACKAGE)}
        if proof['installedSeedBefore'][PACKAGE]['sha256'] != args.debug_apk_sha256 or \
           proof['installedSeedBefore'][TEST_PACKAGE]['sha256'] != args.test_apk_sha256:
            raise AssertionError('Installed debug/test seed bytes mismatch')
        proof['phases'].append(attempt.instrument('native-debug-seed', SEED, 1))
        attempt.adb('install-frozen-universal-release', 'install', '-r', args.qa_apk)
        proof['installedBefore'] = {package: attempt.pull_installed('release-before', package)
                                   for package in (PACKAGE, TEST_PACKAGE)}
        if proof['installedBefore'][PACKAGE]['sha256'] != args.qa_apk_sha256 or \
           proof['installedBefore'][TEST_PACKAGE]['sha256'] != args.test_apk_sha256:
            raise AssertionError('Installed release/test bytes mismatch before execution')
        proof['phases'].append(attempt.instrument('native-advanced-five', ADVANCED, 5, args.qa_apk_sha256))
        attempt.capture_diagnostics('after-advanced')
        proof['providerPair'] = compare_provider_pair(folder/('after-advanced-'+PROBES[0]),
                                                      folder/('after-advanced-'+PROBES[1]))
        proof['installedBeforeHistorical'] = {package: attempt.pull_installed('historical-before', package)
                                              for package in (PACKAGE, TEST_PACKAGE)}
        if proof['installedBeforeHistorical'][PACKAGE]['sha256'] != args.qa_apk_sha256 or \
           proof['installedBeforeHistorical'][TEST_PACKAGE]['sha256'] != args.test_apk_sha256:
            raise AssertionError('Historical suite must use the same frozen release/test bytes')
        proof['phases'].append(attempt.instrument('native-historical-four', HISTORICAL, 4))
        proof['status'] = 'NATIVE_NINE_PASS_SEED_ONE_PASS_PENDING_FINAL_INVARIANTS'
    except Exception as error:
        proof['status'] = 'FAILED_DIAGNOSIS_REQUIRED'
        proof['failure'] = {'type': type(error).__name__, 'message': str(error), 'traceback': traceback.format_exc()}
        (folder/'failure.txt').write_text(traceback.format_exc())
    finally:
        try:
            attempt.capture_diagnostics('after-final')
            proof['installedAfter'] = {package: attempt.pull_installed('release-after', package, required=False)
                                      for package in (PACKAGE, TEST_PACKAGE)}
            proof['testSourcesUnchanged'] = all(sha(path) == item['sha256']
                                                for path, item in zip(source_files, source_before['testSources']))
            proof['productionBuildSourceUnchanged'] = production_paths(args.production_project) == production_files and all(path.is_file() and sha(path) == item['sha256']
                                        for path, item in zip(production_files, source_before['productionBuildSource']))
            proof['installedReleaseUnchanged'] = proof['installedAfter'][PACKAGE] is not None and \
                proof['installedAfter'][PACKAGE]['sha256'] == args.qa_apk_sha256
            proof['installedTestUnchanged'] = proof['installedAfter'][TEST_PACKAGE] is not None and \
                proof['installedAfter'][TEST_PACKAGE]['sha256'] == args.test_apk_sha256
            valid = all(proof.get(field) for field in ('testSourcesUnchanged', 'productionBuildSourceUnchanged',
                                                      'installedReleaseUnchanged', 'installedTestUnchanged'))
            if proof['status'] == 'NATIVE_NINE_PASS_SEED_ONE_PASS_PENDING_FINAL_INVARIANTS':
                proof['status'] = 'QUALIFIED_NINE_RELEASE_PASS_SEPARATE_SEED_ONE_PASS' if valid else 'FAILED_FINAL_INVARIANTS'
        except Exception as error:
            proof['finalEvidenceFailure'] = {'type': type(error).__name__, 'message': str(error)}
            proof['status'] = 'FAILED_FINAL_EVIDENCE'
        proof['finishedUtc'] = now()
        proof['evidenceFiles'] = [artifact(path) for path in sorted(folder.rglob('*'))
                                  if path.is_file() and path != target]
        target.write_text(json.dumps(proof, indent=2)+'\n')
        print('Attempt retained:', folder)
        print('Status:', proof['status'])
    return 0 if proof['status'] == 'QUALIFIED_NINE_RELEASE_PASS_SEPARATE_SEED_ONE_PASS' else 1


if __name__ == '__main__':
    sys.exit(main())

#!/usr/bin/env python3
"""Compile two release-safe sources without application/core bytecode, then audit class symbols.

Optional --golden validates the independent ZIP evidence reader against a previously qualified
native root-only bundle and eight deliberately damaged containers; this is a host verifier check,
not Android UI or minified-release qualification. All generated files stay under project/build.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import warnings
import zipfile


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(command, log):
    result = subprocess.run([str(x) for x in command], text=True, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT)
    log.write_text(result.stdout)
    if result.returncode:
        raise RuntimeError(f"Command failed ({result.returncode}); see {log}")
    return result.stdout


def select(paths, evidence):
    values = sorted(path for path in paths if not path.name.endswith(("-sources.jar", "-javadoc.jar")))
    if not values:
        raise RuntimeError(f"Missing cached dependency: {evidence}")
    return values[0]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--project', type=Path, default=Path(__file__).resolve().parent.parent)
    parser.add_argument('--sdk', type=Path, required=True)
    parser.add_argument('--gradle-cache', type=Path, default=Path.home()/'.gradle/caches/modules-2/files-2.1')
    parser.add_argument('--java-home', type=Path, required=True)
    parser.add_argument('--golden', type=Path)
    args = parser.parse_args()
    project = args.project.resolve()
    out = project/'build/minified-advanced-proof'
    out.mkdir(parents=True, exist_ok=True)
    dependencies = out/'standalone-classpath'
    dependencies.mkdir(exist_ok=True)
    android = args.sdk/'platforms/android-37.0/android.jar'
    if not android.is_file():
        raise RuntimeError('Android API 37.0 SDK jar missing')
    classpath = [android]
    input_aars = []
    # Only AndroidX SDK/testing artifacts are eligible. No project outputs, application jars,
    # model classes, Gradle transforms or private target APK are added to this classpath.
    for aar in sorted(args.gradle_cache.glob('androidx.*/*/*/*/*.aar')):
        target = dependencies/(aar.parent.parent.parent.name+'-'+aar.parent.parent.name+'-'+sha(aar)[:12]+'.jar')
        with zipfile.ZipFile(aar) as archive:
            if 'classes.jar' not in archive.namelist():
                continue
            target.write_bytes(archive.read('classes.jar'))
        classpath.append(target)
        input_aars.append({'file': str(aar), 'sha256': sha(aar)})
    classpath += sorted(path for path in args.gradle_cache.glob('androidx.*/*/*/*/*.jar')
                        if not path.name.endswith(('-sources.jar', '-javadoc.jar')))
    junit = select(args.gradle_cache.glob('junit/junit/4.13.2/*/*.jar'), 'JUnit 4.13.2')
    hamcrest = select(args.gradle_cache.glob('org.hamcrest/hamcrest-core/1.3/*/*.jar'), 'Hamcrest 1.3')
    classpath += [junit, hamcrest]
    sources = [project/'app/src/androidTest/java/com/ccs/pcbcreator/releaseqa'/name
               for name in ('MinifiedAdvancedWorkflowTest.java', 'SavedKiCadZipEvidence.java')]
    classes = out/'standalone-classes'
    classes.mkdir(exist_ok=True)
    javac = args.java_home/'bin/javac'
    javap = args.java_home/'bin/javap'
    cp = os.pathsep.join(str(path) for path in classpath)
    run([javac, '--release', '11', '-classpath', cp, '-d', classes, *sources], out/'standalone-javac.log')
    own = ('com/ccs/pcbcreator/releaseqa/MinifiedAdvancedWorkflowTest',
           'com/ccs/pcbcreator/releaseqa/SavedKiCadZipEvidence')
    evidence = ['Java 11 sources compile WITHOUT app/core classpath.\n']
    symbols = set()
    for path in sorted(classes.rglob('*.class')):
        relative = path.relative_to(classes).with_suffix('').as_posix()
        if not any(relative == allowed or relative.startswith(allowed+'$') for allowed in own):
            continue
        listing = run([javap, '-v', '-p', path], out/(path.stem+'.javap.txt'))
        if 'major version: 55' not in listing:
            raise RuntimeError('Source bytecode is not Java 11: '+str(path))
        evidence.append(relative+'\nmajor version: 55\n')
        for line in listing.splitlines():
            match = re.search(r'= Class\s+.*// (.+)$', line)
            if not match:
                continue
            symbol = match.group(1).strip('"')
            if 'com/ccs/pcbcreator/' in symbol:
                stripped = symbol.lstrip('[L').rstrip(';')
                if not any(stripped == allowed or stripped.startswith(allowed+'$') for allowed in own):
                    raise RuntimeError('Forbidden target class symbol: '+symbol)
            symbols.add(symbol)
            evidence.append(line+'\n')
    (out/'compiled-symbol-audit.txt').write_text(''.join(evidence))
    proof = {'status': 'STANDALONE_COMPILE_AND_SYMBOL_AUDIT_PASS', 'nativeUiQualification': 'PENDING',
             'instrumentationArgument': 'expected_release_sha256', 'testCount': 5,
             'productionClasspath': [], 'androidSdk': {'file': str(android), 'sha256': sha(android)},
             'sourceFiles': [{'file': str(path.relative_to(project)), 'sha256': sha(path)} for path in sources],
             'classpathFiles': [{'file': str(path), 'sha256': sha(path)} for path in classpath],
             'cachedAars': input_aars, 'classSymbols': sorted(symbols)}
    if args.golden:
        golden = args.golden.resolve()
        names = ['README.txt', 'project.kicad_sch', 'project.kicad_pcb', 'project.kicad_pro',
                 'project.kicad_dru', 'project.pcbcreator', 'pcbcreator-manifest.json']
        payload = {name: (golden/name).read_bytes() for name in names}
        probes = out/'zip-host-probes'
        probes.mkdir(exist_ok=True)
        def zipped(filename, rows):
            target = probes/filename
            with warnings.catch_warnings():
                warnings.simplefilter('ignore', UserWarning)
                with zipfile.ZipFile(target, 'w', zipfile.ZIP_DEFLATED) as archive:
                    for name, value in rows:
                        archive.writestr(name, value)
            return target
        good = zipped('good.zip', payload.items())
        changed = dict(payload); changed['README.txt'] += b'changed native bundle\n'
        zipped('changed-sha.zip', changed.items())
        changed = dict(payload); changed['README.txt'] = b'\xffinvalid UTF-8'
        zipped('invalid-utf8.zip', changed.items())
        changed = dict(payload); changed['unexpected.txt'] = b'EXTRA'
        zipped('extra-file.zip', changed.items())
        zipped('missing-file.zip', ((k, v) for k, v in payload.items() if k != 'project.kicad_dru'))
        zipped('duplicate-file.zip', [*payload.items(), ('README.txt', payload['README.txt'])])
        crc = bytearray(good.read_bytes()); index = crc.index(b'PK\x01\x02'); crc[index+16] ^= 1
        (probes/'bad-crc.zip').write_bytes(crc)
        (probes/'missing-central-directory.zip').write_bytes(good.read_bytes()[:-22])
        host = out/'SavedZipHostProbe.java'
        host.write_text('''package com.ccs.pcbcreator.releaseqa;
import java.io.File;
import java.nio.file.Files;
public final class SavedZipHostProbe {
  public static void main(String[] args) throws Exception {
    File root = new File(args[0]);
    File good = new File(root, "good.zip");
    SavedKiCadZipEvidence evidence = new SavedKiCadZipEvidence(good, Files.readAllBytes(good.toPath()));
    if (evidence.names().size() != 7) throw new AssertionError("Positive exact file set");
    System.out.println("GOOD_ZIP_PASS SHA256=" + evidence.zipSha256);
    for (String name : new String[] {"changed-sha", "invalid-utf8", "extra-file", "missing-file",
        "duplicate-file", "bad-crc", "missing-central-directory"}) {
      File file = new File(root, name+".zip");
      boolean rejected = false;
      try { new SavedKiCadZipEvidence(file, Files.readAllBytes(file.toPath())); }
      catch (Exception | AssertionError expected) {
        rejected = true;
        System.out.println("REJECTED " + name + " : " + expected.getClass().getSimpleName()
            + " : " + expected.getMessage());
      }
      if (!rejected) throw new AssertionError("False verifier pass: " + name);
    }
    boolean mismatched = false;
    try { new SavedKiCadZipEvidence(good, Files.readAllBytes(new File(root, "bad-crc.zip").toPath())); }
    catch (AssertionError expected) {
      mismatched = true;
      System.out.println("REJECTED mismatched-captured-bytes : " + expected.getMessage());
    }
    if (!mismatched) throw new AssertionError("False verifier pass: unrelated provider byte hash");
    System.out.println("HOST_VERIFIER_PASS: 1 valid bundle, 8 distinct corrupt inputs rejected");
  }
}
''')
        json_jar = select(args.gradle_cache.glob('org.json/json/20231013/*/*.jar'), 'JSON Java host runtime')
        host_cp = os.pathsep.join(str(path) for path in [classes, junit, hamcrest, json_jar])
        run([javac, '--release', '11', '-cp', host_cp, '-d', classes, host], out/'zip-host-javac.log')
        run([args.java_home/'bin/java', '-cp', host_cp,
             'com.ccs.pcbcreator.releaseqa.SavedZipHostProbe', probes], out/'zip-host-verifier.log')
        proof['hostVerifier'] = {'status': '1_VALID_8_CORRUPT_PASS', 'goldenSource': str(golden),
                'goldenFiles': [{'file': name, 'sha256': hashlib.sha256(value).hexdigest()}
                                for name, value in payload.items()],
                'jsonRuntime': {'file': str(json_jar), 'sha256': sha(json_jar)}}
    (out/'compile-proof.json').write_text(json.dumps(proof, indent=2)+'\n')
    print('Standalone Java 11 / source symbol audit PASS; native UI remains pending.')
    if args.golden:
        print('Independent host ZIP evidence verifier PASS: 1 valid, 8 corrupt inputs.')


if __name__ == '__main__':
    main()

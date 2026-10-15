#!/usr/bin/env python3
"""Qualify two actual process deaths on the explicitly root-owned API36 emulator5560.

Run only after the final ordinary debug/native invocation releases that device. Exact minified
production/test hashes and source closure are mandatory. Each attempt is immutable and failures
remain visible. No other device, guest setting, app-data clear or production edit is permitted.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import time
import traceback
import uuid

PACKAGE = "com.ccs.pcbcreator"
TEST = PACKAGE + ".test"
PROBE = PACKAGE + ".releaseqa.NativeProcessDeathProbe"


def now():
    return datetime.now(timezone.utc).isoformat()


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def artifact(path):
    return {"file": str(path.resolve()), "bytes": path.stat().st_size, "sha256": sha(path)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--qualification", type=Path, required=True)
    parser.add_argument("--lease-note", required=True)
    args = parser.parse_args()
    assert args.lease_note.strip()
    qualification = args.qualification.resolve()
    manifest_path = qualification / "selector-repair2/source-artifact-manifest.json"
    manifest = json.loads(manifest_path.read_text())
    release = json.loads((qualification / "release-artifact-proof.json").read_text())
    root = Path(manifest["sourceRoot"])
    qa = Path(release["qaApk"]["file"])
    test = Path(manifest["artifacts"][1]["path"])
    assert sha(qa) == release["qaApk"]["sha256"]
    assert sha(test) == manifest["artifacts"][1]["sha256"]
    nonce = uuid.uuid4().hex[:16]
    out = qualification / ("process-death-attempt-" + datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ") + "-" + nonce)
    out.mkdir(exist_ok=False)
    prefix = ["/Users/dmitroparhomenko/Library/Android/sdk/platform-tools/adb", "-s", "emulator-5560"]
    commands = []
    proof = {"status": "RUNNING", "startedUtc": now(), "serial": "emulator-5560", "nonce": nonce,
             "leaseNote": args.lease_note, "sourceManifestSha256": sha(manifest_path),
             "frozenQa": artifact(qa), "frozenTest": artifact(test), "phases": [],
             "scope": "Two Android force-stop deaths; saved public document and committed export spool/restarted picker; no power-loss, LMK or provider-write claim"}
    target = out / "qualification.json"
    shutil.copyfile(Path(__file__), out / "runner-source.py")
    shutil.copyfile(root / "app/src/androidTest/java/com/ccs/pcbcreator/releaseqa/NativeProcessDeathProbe.java", out / "NativeProcessDeathProbe.java")

    def save():
        target.write_text(json.dumps(proof, indent=2) + "\n")
        (out / "commands.json").write_text(json.dumps(commands, indent=2) + "\n")

    def command(label, arguments, required=True, timeout=60):
        record = {"name": label, "argv": prefix + [str(x) for x in arguments], "startedUtc": now()}
        commands.append(record)
        save()
        result = subprocess.run(record["argv"], capture_output=True, timeout=timeout)
        (out / (label + ".log")).write_bytes(result.stdout + result.stderr)
        record.update(exitCode=result.returncode, finishedUtc=now())
        save()
        if required and result.returncode:
            raise AssertionError("Command failed: " + label)
        return result.stdout.decode("utf-8", "replace")

    def source_check():
        assert all((root / key).is_file() and sha(root / key) == value for key, value in manifest["sourceSha256"].items())

    def installed(label, package, expected):
        value = command(label + "-path", ["shell", "pm", "path", package])
        paths = [line.removeprefix("package:").strip() for line in value.splitlines() if line.startswith("package:")]
        assert len(paths) == 1 and paths[0].startswith("/data/app/") and paths[0].endswith("/base.apk")
        path = out / (label + ".apk")
        command(label + "-pull", ["pull", paths[0], path])
        assert sha(path) == expected
        return artifact(path)

    def instrumentation(phase):
        return ["shell", "am", "instrument", "-w", "-e", "class", PROBE,
                "-e", "probe_phase", phase, "-e", "probe_nonce", nonce,
                "-e", "expected_release_sha256", release["qaApk"]["sha256"],
                TEST + "/androidx.test.runner.AndroidJUnitRunner"]

    save()
    try:
        source_check()
        assert command("device-state", ["get-state"]).strip() == "device"
        assert command("device-sdk", ["shell", "getprop", "ro.build.version.sdk"]).strip() == "36"
        command("install-frozen-minified", ["install", "-r", qa])
        command("install-frozen-test", ["install", "-r", test])
        proof["installedBefore"] = [installed("before-app", PACKAGE, release["qaApk"]["sha256"]),
                                    installed("before-test", TEST, manifest["artifacts"][1]["sha256"])]
        command("clear-owned-device-log", ["logcat", "-c"])
        for kind in ("saved", "export"):
            phase = kind + "-seed"
            record = {"phase": phase, "argv": prefix + instrumentation(phase), "startedUtc": now()}
            commands.append(record)
            save()
            with (out / (phase + ".log")).open("wb") as stream:
                process = subprocess.Popen(record["argv"], stdout=stream, stderr=subprocess.STDOUT)
                try:
                    deadline = time.monotonic() + 90
                    pid = None
                    while time.monotonic() < deadline:
                        log = command(phase + "-ready-log", ["logcat", "-d", "-s", "PCBCreatorDeathProbe:I", "*:S"])
                        match = re.search(r"READY " + nonce + " " + phase + r" (\d+)", log)
                        if match:
                            pid = match.group(1)
                            break
                        if process.poll() is not None:
                            raise AssertionError("Seed ended before READY: " + phase)
                        time.sleep(0.5)
                    if pid is None:
                        raise AssertionError("No positive native seed before timeout: " + phase)
                    live = command(phase + "-pid-before", ["shell", "pidof", PACKAGE]).split()
                    assert live == [pid], (live, pid)
                    command(phase + "-capture-before", ["pull", "/sdcard/Android/data/" + PACKAGE + "/files/process-death-" + nonce, out / (phase + "-evidence")])
                    command(phase + "-force-stop", ["shell", "am", "force-stop", PACKAGE])
                    for _ in range(20):
                        dead = command(phase + "-pid-after", ["shell", "pidof", PACKAGE], required=False).strip()
                        if not dead:
                            break
                        time.sleep(0.1)
                    assert not dead, "Owned process survived force-stop"
                    process.wait(timeout=30)
                    record.update(exitCode=process.returncode, finishedUtc=now(), expectedTermination=True)
                    seed_log = (out / (phase + ".log")).read_text(errors="replace")
                    assert not re.search(r"(?m)^OK \(", seed_log), "A seed must be killed before test completion"
                    proof["phases"].append({"phase": phase, "status": "POSITIVE_READY_THEN_HOST_CONFIRMED_PROCESS_DEATH", "killedPid": int(pid)})
                finally:
                    if process.poll() is None:
                        # Client timeout: terminate only our still-running target, never another device.
                        command(phase + "-failed-seed-cleanup", ["shell", "am", "force-stop", PACKAGE], required=False)
                        process.wait(timeout=30)
            phase = kind + "-verify"
            verified = command(phase, instrumentation(phase), timeout=90)
            assert re.search(r"(?m)^OK \(1 test\)\s*$", verified), "Cold verification failed: " + phase
            assert not any(s in verified for s in ("FAILURES!!!", "INSTRUMENTATION_FAILED", "Process crashed"))
            command(phase + "-capture-after", ["pull", "/sdcard/Android/data/" + PACKAGE + "/files/process-death-" + nonce, out / (phase + "-evidence")])
            after = json.loads((out / (phase + "-evidence") / (phase + ".json")).read_text())
            assert after["nonce"] == nonce and after["phase"] == phase and after["pid"] != int(pid)
            proof["phases"].append({"phase": phase, "status": "ONE_NATIVE_COLD_VERIFICATION_PASS", "newPid": after["pid"]})
        source_check()
        proof["status"] = "TWO_ACTUAL_PROCESS_DEATHS_AND_TWO_NATIVE_COLD_VERIFICATIONS_PASS"
    except Exception as error:
        proof["status"] = "FAILED_DIAGNOSIS_REQUIRED"
        proof["failure"] = {"type": type(error).__name__, "message": str(error), "traceback": traceback.format_exc()}
        (out / "failure.txt").write_text(traceback.format_exc())
    finally:
        try:
            command("final-logcat", ["logcat", "-d", "-v", "threadtime", "-t", "10000"], required=False)
            proof["installedAfter"] = [installed("after-app", PACKAGE, release["qaApk"]["sha256"]),
                                       installed("after-test", TEST, manifest["artifacts"][1]["sha256"])]
            source_check()
            proof["sourceUnchanged"] = True
        except Exception as error:
            proof["status"] = "FAILED_FINAL_EVIDENCE"
            proof["finalEvidenceFailure"] = str(error)
        proof["finishedUtc"] = now()
        proof["evidenceFiles"] = [artifact(path) for path in sorted(out.rglob("*")) if path.is_file() and path != target]
        save()
        print("Attempt:", out)
        print("Status:", proof["status"])
    return 0 if proof["status"] == "TWO_ACTUAL_PROCESS_DEATHS_AND_TWO_NATIVE_COLD_VERIFICATIONS_PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())

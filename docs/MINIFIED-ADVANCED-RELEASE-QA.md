# Advanced native workflows against a frozen minified release

`MinifiedAdvancedWorkflowTest` is a separate five-test class. It resolves the manifest launcher
through the package manager and launches `ActivityScenario<Activity>`. Its only dependencies are
public Android/AndroidX native controls, platform accessibility, JDK file/ZIP/hash APIs,
JUnit/Hamcrest, and the independent `SavedKiCadZipEvidence` test helper. Neither file imports,
loads, reflects over, or links an application/core class or private target field. The existing
four-test `MinifiedReleaseWorkflowTest` and its separate debug seed remain unchanged.

Before each test, the suite requires the `expected_release_sha256` instrumentation argument,
reads the installed target's public `ApplicationInfo.sourceDir` APK bytes, and compares their
SHA-256 exactly. It also requires `FLAG_DEBUGGABLE == 0`. Supply the hash of the **final frozen
universal QA APK produced from the final AAB**, not a debug APK or the historical 209-test release.
A passing run against an older artifact does not qualify a new artifact. The suite currently has
**no native qualification result**; compilation and host verifier checks below do not establish
that platform picker navigation or the new public workflows passed on a device.

## Five authored public workflows

1. **Physical stack:** author a nominal four-layer, 1.8 mm stack through Commands; require four
   actual native layer rows, select `In1.Cu · Inner 1`, recreate the activity and require the
   selected layer in the workspace status. One Undo returns the layer list to two and active
   selection to F.Cu; Redo returns four. Open the physical stack form and require its native
   inner-layer label.
2. **Net classes:** create `Release fine` with minimum track 0.35 mm and clearance 0.3 mm;
   assign GND explicitly, recreate, and read `GND · Release fine` in the native assignment list.
   Delete the class through its explicit confirmation. GND must return to Default; one Undo
   must restore both the class row and assignment. UI selection never writes a hidden fixture.
3. **Assembly:** create `Release procurement` and its Unicode description, choose R1 by its
   actual native reference row, explicitly choose DNP, and author only Value=2k and
   MPN=`QA-µΩ-42` overrides. Require the effective native `R1 · 2k · DNP` row and header-parsed
   BOM columns. Selecting Base must show R1=1k/fitted with no variant MPN. Re-select and recreate
   to prove retained selection and values. The CSV reader uses column names and accepts added
   columns; exact authored reference identity is additionally verified in raw saved JSON below.
4. **Real SAF provider round trip:** author the stack, class assignment and assembly data above;
   invoke complete KiCad ZIP export, require the actual DocumentsUI package/window, navigate
   its observed public Downloads root, edit the visible filename and press the enabled native
   Save control. Independently read the resulting test-owned Download bytes. Replace the
   workspace with a new bundled demo and require its variant list contains only Base. Restore
   the saved file through the actual OPEN_DOCUMENT picker, require the application's explicit
   complete-bundle review with three components/one variant, and confirm opening. Require three
   components, four layers, the GND class and exact R1 variant/BOM data. Recreate, re-export through
   the provider, and independently compare **all authored source fields and object/variant IDs**
   between the two saved archives. Local project ID must differ by the import contract;
   project `id` and `modified` are the only comparison exclusions. Component, variant, wire,
   pin, track, layer and class identities and nullable override fields must remain exact.
5. **Public interactive routing:** use the bundled demo PCB/Fit/Interactive route commands,
   normal canvas fractions in a clear lower-board region, the explicit free-start GND picker,
   and the actual native routing draft. Its initial width must parse as a finite positive
   number. Choose 90°; a checked engine proposal must enable Apply while the public Undo button
   remains disabled. Changing width to 0.6 invalidates Apply; a new checked preview is required.
   Apply creates history, activity recreation preserves it, one Undo disables Undo/enables Redo,
   and Redo restores it. This public smoke proves preview/commit/one-edit history through the
   actual workspace; separate 14-test controller qualification and engine geometry tests prove
   stale callbacks, cancellation, physical terminal identity, obstacle modes and graph details.

The route's canvas fractions use public view screen bounds, not the application's transform or
model. Their behavior still needs observation on the assigned frozen-release device. A failing
fixture/action must be repaired in this separate test source with its failed run and old source
hash retained; do not change a frozen production APK during qualification.

## Independent saved-byte evidence

`SavedKiCadZipEvidence` first compares the parsed capture file’s length and independently streamed
SHA-256 with the original provider byte stream. It then opens the capture through JDK `ZipFile`,
requiring a real central
directory. Every entry must have a flat controlled filename, a declared bounded length matching
its independently read length, and a CRC matching independent `CRC32`. Directory and duplicate
entries fail. The limits are 128 files, 16 MiB per entry and 32 MiB uncompressed total. The root-only
UI-authored fixture must have exactly these seven files:

- `project.kicad_sch`
- `project.kicad_pcb`
- `project.kicad_pro`
- `project.kicad_dru`
- `project.pcbcreator`
- `pcbcreator-manifest.json`
- `README.txt`

Each entry is decoded with a strict UTF-8 decoder configured to REPORT malformed/unmappable
bytes and must re-encode to the identical byte sequence. The manifest must have exactly
`format`, `source`, `sha256`, the literal supported format/source, and a SHA table covering every
other entry exactly once. Each digest is independently recomputed from the actual saved UTF-8
bytes. The raw authored JSON, parsed only through the platform JSON API, must contain the exact
three components/wires/tracks, four-layer stack, class assignment, variant/override ID mapping,
Unicode description, and explicit DNP/value/MPN fields. Native schematic/PCB text must carry the
named variant, DNP and Unicode procurement records. Digests establish file coherence, not a
signature, external trust, or independent native electrical-graph equivalence. The official
KiCad native export/netlist qualification remains separately documented in
`KICAD-PROJECT-DOCUMENTS.md` and the assembly/hierarchy source-scoped proof artifacts.

After restore, comparison recursively sorts JSON object keys, preserves authored array order and
exact strings/booleans, and normalizes numeric representation. It excludes only the deliberate
new local project ID and modification time. Thus a visible matching name alone cannot pass the
restore test; a re-exported file must retain the source's complete authored objects and semantics.

## Files, failures and device ownership

Only these two fixed test-owned external probes may be read/replaced through
`UiAutomation.executeShellCommand`:

- `/sdcard/Download/PCBCreator-minified-advanced-before.zip`
- `/sdcard/Download/PCBCreator-minified-advanced-after.zip`

Before replacement, any existing nonempty probe is copied into the target application's uniquely owned external
`getTargetContext().getExternalFilesDir(null)/minified-advanced-proof` QA evidence directory. Current captured ZIPs
also receive timestamped copies there. Instrumentation executes with the target UID; this public external QA directory avoids the
separate test package’s scoped-storage UID restriction. Neither unrelated Download files nor
private target repository files are read or removed. Picker actions inspect the active package and actual
accessibility text/class/description; public ACTION_CLICK/ACTION_SET_TEXT and bounded list
scrolling operate observed nodes, never fixed screen coordinates. Expected English/Ukrainian
Save/Downloads/Show-roots labels are explicit; an unrecognized localized control fails with
retained evidence and requires a separate observed test repair.

Readiness waits are bounded to 15 seconds and save the actual window's package, class, text,
content description, resource ID, bounds and action state before a timeout fails. The final
window is also saved before owned Activity/windows are closed. `PCBCreatorReleaseQA` logcat
records installed APK hash, saved ZIP names/bytes/hash/exact file set, and successful round-trip
hashes. Preserve the full native runner log, logcat, timestamped provider captures, source and
built/installed APK hashes from **every failed and passing attempt**. A failed wait is not
converted into an optional skip or a pass.

No system locale, font, animation, input security, storage permission or rotation setting is
changed. A standard injected ACTION_CANCEL clears test-owned stale pointer state; owned external
pickers are dismissed only while their DocumentsUI package is active. Activity orientation and
listeners are restored. The fixture is authored through ordinary UI in the assigned isolated QA
device. `emulator-5556` belongs to another task and must not be used. This tranche did not boot,
install to or operate any emulator; execution requires an explicit available device lease from
root after its production artifact is frozen.

## Build and execution protocol

The isolated snapshot is `.pcbcreator-recovery/minified-advanced-expansion`. Merge only the two
new Java test files, this new document and the standalone compile tool; production Main/controller/
Canvas/core files and the historical four-test class are outside this tranche's ownership.

Compile these two sources without application/core classpath using:

```text
python3 tools/compile-release-ui-tests.py \
  --sdk <Android SDK> --java-home <JDK> \
  --golden <qualified root-only KiCad fixture directory>
```

The tool uses only the Android API 37.0 SDK, cached AndroidX/JUnit/Hamcrest artifacts and Java 11
source/bytecode. It writes its dependency/source SHA list, compiler log and constant-pool class
symbol audit under `build/minified-advanced-proof`. No target class is accepted outside these two
test classes and their nested classes. Optional `--golden` runs the independent ZIP verifier on
an unchanged previously qualified native fixture and eight damaged inputs; its JVM-only
runtime uses cached JSON Java 20231013, not application/core classes. This host check does not
execute Android UI or qualify the current minified release.

Build the instrumentation APK from the merged Java tests, then freeze the unsigned production
AAB and universal minified QA APK through the normal root release process. Instrumentation and
QA target must use the same local QA signing key for Android authorization. Wait for confirmed
build completion and compare built/installed APK bytes before executing. With the assigned
serial and the actual frozen artifact hash, run **only**:

```text
adb -s <assigned-serial> shell am instrument -w \
  -e class com.ccs.pcbcreator.releaseqa.MinifiedAdvancedWorkflowTest \
  -e expected_release_sha256 <frozen-universal-QA-APK-SHA256> \
  com.ccs.pcbcreator.test/androidx.test.runner.AndroidJUnitRunner
```

Exclude both `MinifiedAdvancedWorkflowTest` and the historical `MinifiedReleaseWorkflowTest`
from ordinary debug test discovery. Do not run the debug seed or classes linking application/core
symbols against a minified target. Preserve before/after installed-byte proofs and source hashes;
report native results only for their exact qualified production artifact and API/layout.

## Current evidence and historical scope

Standalone Java 11 compilation and constant-pool auditing of the two new sources passed with
**no app/core classpath or class symbols**. The independent host verifier accepted one unchanged
qualified root-only bundle and rejected all eight distinct corrupt inputs: changed SHA content,
malformed UTF-8, extra file, missing file, duplicate filename, bad central-directory CRC and
missing ZIP end/central directory, and a parsed file paired with an unrelated provider byte stream. Proofs are in `build/minified-advanced-proof/compile-proof.json`,
`compiled-symbol-audit.txt` and `zip-host-verifier.log`. The instrumentation APK build passed.
**Final 400-test release qualification passed on API 36 ARM64, 1080×1920, density 420,
font scale 1.0, English UI with authored Ukrainian/µΩ metadata.** The retained final attempt is
`attempt-20261002T174834Z-e4a52731` under the native qualification directory below.

| Final frozen-artifact phase | Explicit native result |
| --- | --- |
| Debug-only thermal fixture seed | 1 PASS, 0.023 s, separate debug target |
| Five source-independent advanced workflows | 5 PASS, 146.732 s, minified target |
| Unchanged historical four workflows rerun | 4 PASS, 77.246 s, same minified target |

The final runner status is `QUALIFIED_NINE_RELEASE_PASS_SEPARATE_SEED_ONE_PASS`.
Before advanced execution, before the historical group, and after both groups, installed target
APK bytes matched `949c7ddde2295db2b6a3ec99a7c5f2882c913fee253dfe520cc249eb645d3e6b` and test
APK bytes matched `895c74365bf91f399bfd062e884824920bd9af37bd00d36a4118a78dd4f27f97`.
All four copied release-test sources and all 131 captured production/build source files remained
unchanged during the run. QA DEX, assets and native library sets/bytes exactly matched the frozen
AAB; resource conversion and signing remain covered by Root's separate bundletool build proof.

The actual Downloads provider ZIP before restore is 7,623 bytes, SHA-256
`9df8c83f9f526c16427673b7a71e51932dd24c5850fb16bbafe387aa127eaf07`; its re-export after real
OPEN_DOCUMENT restore is 7,626 bytes, SHA-256
`b82f1d598779757fa0bc03f2cc2e66ac932225bbe34c85d6d19a35aad86b8799`.
Both passed independent UTF-8/CRC/exact seven-file/manifest SHA checks. The complete authored
source trees match with array order and explicit JSON types preserved, excluding only the new
local project `id` and `modified` timestamp. Component and variant IDs, stack, class assignment,
DNP, procurement fields and Unicode text survive actual restore, visible UI checks, recreation
and re-export. These are source/coherence/provider proofs; they do not claim an independent
native KiCad graph proof for these specific saved ZIPs.

The authoritative `qualification.json` SHA-256 is
`01d045aa08fa3d47ad81ad085fe1ef77c1f57f022c144405626703719e6f50f8`.
A final host audit rehashed all 122 retained evidence files, rechecked the provider pair, and
confirmed the final provider copies match the after-advanced captures. The compact handoff
summary is `.pcbcreator-recovery/minified-400-final-proof.json`. The production source archive
SHA-256 is `1b628b871e10d13679936b97feccd4c35c2c9962aad4cf567527ebbfbbc9a681`.
All four failed attempts and test-only repair checkpoints remain retained below.

This final400 proof qualifies this API-36 phone layout and these nine explicit public workflows.
API24/physical/tablet final400 minified qualification and process-death durability require their
own exact-artifact runs. The emulator lease was returned to Root with emulator5560 left running;
no device settings were changed and no other device was accessed.

The unchanged historical 209-test production QA APK has SHA-256
`ab54cc54664d90694611e8fa22a0dd511739a18a3fe777218e85e0b902c4085e`.
Its earlier proofs are retained separately:

| Historical run | Source-scoped result | Log |
| --- | --- | --- |
| API 36 ARM64 phone, original four flows | 4 PASS, 110.341 s | `.pcbcreator-recovery/minified-qa/native-minified-release-qualified.log` |
| Genuine API 24 ARM64, same exact 209 APK/four flows | 4 PASS, 60.824 s | `.pcbcreator-recovery/min-api-qa/native-api24-minified-release.log` |
| API 24 debug thermal fixture seed | Separate 1 PASS, 0.022 s | `.pcbcreator-recovery/min-api-qa/native-api24-release-seed.log` |

The old API-36-only limitation paragraph in the historical document described that earlier run;
the later API 24 log adds an independently scoped proof for the **same historical artifact**.
Neither historical run qualifies the later 350/400-core-test production changes, new stack/classes/
assembly/routing flows, successful provider writes, or this five-test class. Physical-device,
tablet, process-death, other API and actual provider claims require their own exact-artifact runs.


## Frozen 400-test release attempts and retained fixture repairs

The final unsigned AAB SHA-256 is
`946a4256e9922b2260705da26d856c78245a9fa1920dab37952d9ec530afae45`; its universal minified
QA APK SHA-256 is `949c7ddde2295db2b6a3ec99a7c5f2882c913fee253dfe520cc249eb645d3e6b`.
Both remain immutable throughout these attempts. The separate debug-only seed APK SHA-256 is
`e1876e869ca274d29adb9963ad1d6fadc7a9c5b140d73804012869a195ebd711`.
The original ordinary 126-test debug run belongs to instrumentation APK
`3d924424598618acad16cee0ea223ffa384955a5fd3f4bd57fc637f2fdf82bbd` and its own source snapshot;
none of the later test repairs retroactively qualify that source/artifact checkpoint.

Every native attempt is retained under
`.pcbcreator-recovery/integrated-next/build/native-minified-qualification/` with installed target
and test APK pulls, four copied release-test sources, a production source archive, commands,
runner logs, public accessibility-window evidence, and any actual provider ZIP bytes. The host
runner is `tools/qualify-minified-ui.py`; it can operate only on the explicitly leased
`emulator-5560`, does not discover devices or change device settings, and stops before the
historical group if the complete advanced group fails.

| Attempt | Native result | Diagnosis and evidence scope |
| --- | --- | --- |
| `attempt-20261002T165308Z-61cd569f` | Advanced: 5 run, 7 failures; historical not run | Five teardown failures from instrumentation-package external storage context, plus an ambiguous command selector matching both BOM and BOM CSV. No complete release qualification. |
| `attempt-20261002T171334Z-c515dfa4` | Advanced: 5 run, 1 failure, 350.671 s; historical not run | Actual Save through CREATE_DOCUMENT produced a 7,621-byte ZIP, SHA-256 `17f51b0f876ecb7217feb1c1751e42c0fa9f6b3c5099601e2e01195004aae099`. Independent host UTF-8/CRC/file-set/manifest checks passed. OPEN_DOCUMENT root selection incorrectly selected a same-named Downloads breadcrumb instead of the drawer root. Restore round trip remains pending. |
| `attempt-20261002T172439Z-4d2ccbb2` | Advanced: 5 run, 1 failure, 505.088 s; historical not run | Actual saved ZIP passed independent host coherence checks; OPEN_DOCUMENT returned the verified unchanged-bundle review with 3 components and 1 variant. The readiness matcher expected mixed-case button text while native accessibility exposed `OPEN RESTORED PROJECT`. Opening and re-export comparison remain pending. |
| `attempt-20261002T174040Z-87070f41` | Advanced: 5 run, 1 failure, 183.817 s; historical not run | Review readiness succeeded. Default Espresso message read selected an unfocused main Activity root although the visible AlertDialog contained the exact verified-bundle review. A single explicit `isDialog()` root scope fixes these three dialog message reads; actual opening and re-export expectations remain mandatory. |

The first repair moved uniquely owned evidence files into the target app's **public external**
QA directory and matched the exact command leaf suffix. The second repair requires the visible
Downloads label to have the observed public DocumentsUI `roots_list` ancestor and waits for that
drawer to close. A third repair accepts only the exact original confirmation label or its observed native uppercase
transformation. A fourth one-line repair scopes dialog TextView message reads to `isDialog()`
instead of the default root picker after the external activity return. These are test-only fixture corrections, preserve previous failures and provider
bytes, and retain the mandatory actual write/read/restore/re-export assertions. Reaching teardown
alone is never treated as a test-body PASS; complete qualification requires explicit native
`OK (5 tests)` and `OK (4 tests)` footers plus all installed-byte/source/provider-pair invariants.

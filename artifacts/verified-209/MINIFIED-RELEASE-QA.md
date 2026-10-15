# Native smoke against the actual minified release APK

`MinifiedReleaseWorkflowTest` launches the manifest activity through the package manager's
launcher Intent and `ActivityScenario<Activity>`. It has no dependency on MainActivity, app/core
classes, model objects, private fields, reflection or a production QA hook. Compilation uses only
the Android API 37 SDK, AndroidX instrumentation/Espresso and JUnit/Hamcrest, with Java 11 source
and bytecode. The test asserts the target is not debuggable; a debug APK cannot masquerade as this
release check. Launcher readiness/window focus, explicit native dialog roots and bounded waits
prevent test-owned focus races.

On the software-rendered API 36 emulator, a dialog's surface dim layer can outlive the Activity's
window-focus callback. The test waits for a bounded accessibility idle after focus returns before
tapping the canvas. A standard injected `ACTION_CANCEL` clears an unfinished test-owned touch
sequence at setup/teardown; this prevents a failed Espresso DOWN from poisoning later input. No
input-security setting or animation setting is changed.

The debug fixture helper is a separate test class. Its one test requires `FLAG_DEBUGGABLE` and
writes a normal repository project named **Release thermal fixture** with one round plated pad,
GLOBAL GND port and an initially solid zone. Run it before installing the minified target. The
release workflow class never references or loads this helper. Use explicit class filters at every
phase; unrestricted discovery against either target would mix incompatible tests.

## Execution order

1. Copy these two test files into `app/src/androidTest/java/com/ccs/pcbcreator/releaseqa/` and build
   `:app:assembleDebugAndroidTest` against the current debug app sources. Wait for confirmed build
   completion before installation, then compare built and installed APK bytes/hash before running.
   The production sources and R8 rules are unchanged. Install the current debug app and this
   instrumentation APK.
2. Run only `com.ccs.pcbcreator.releaseqa.DebugReleaseFixtureSeed` through AndroidJUnitRunner.
   It prepares the persisted thermal fixture without launching or modifying production UI.
3. Record SHA-256 for the unsigned AAB, the universal minified QA APK and the instrumentation APK.
   The QA APK must come from this exact AAB through bundletool universal mode. Sign that APK with
   the same local debug QA key as the instrumentation APK; this is necessary for instrumentation
   authorization. The full AAB remains unsigned. This signature is QA evidence, not store upload
   signing configuration.
4. Install the minified APK with replacement (`install -r`), retaining the app's normal repository
   data and the already installed instrumentation APK. Do not uninstall or clear app data between
   seeding and the release run.
5. Run only `com.ccs.pcbcreator.releaseqa.MinifiedReleaseWorkflowTest`. Save the full runner log and
   report failures before changing production code. Test fixture/focus repairs may be applied to
   this separate instrumentation APK while the minified production APK stays fixed.
6. Restore the debug APK only if a later debug test phase requires it. Device ownership and the
   unsigned release artifact remain with the root agent after the lease is returned.

The full debug suite must exclude `MinifiedReleaseWorkflowTest` after it is added. Against release,
do not run existing tests that link app/core symbols or the debug fixture helper. The instrumentation
APK can contain them; explicit test class loading confines execution to the release-safe class.

For the current API 36 device, the runner target is
`com.ccs.pcbcreator.test/androidx.test.runner.AndroidJUnitRunner` on `emulator-5556`. The exact
production QA artifact provided by root is `.pcbcreator-recovery/PCBCreator-minified-209-qa.apk`,
329121 bytes, expected SHA-256
`ab54cc54664d90694611e8fa22a0dd511739a18a3fe777218e85e0b902c4085e`.

## Required positive UI evidence

- **Demo / modes / checking / DC:** load the bundled LED demo through Commands and count three
  native component rows. Verify visible SCH, PCB, 3D and bottom-side controls via content
  descriptions. ERC/DRC requires either an actual named diagnostic list without errors/budget
  failure or the explicit no-issues accessibility announcement. Absence of a dialog alone is
  never a passing check. DC result text must contain measured VCC=5 V, GND=0 V, LED between
  1.5–2.5 V, resistor current 2–4 mA and its generic-diode model note. Rotate the actual activity,
  recreate it and verify the restored visible document mode.
- **Hierarchy / editing:** create a child sheet and place a component with native controls and a
  normal canvas tap. Count four rows, undo component and page creation, redo both, and recreate
  the activity. The active child identity is shown in the sheet button. Run ERC and require an
  actual `UNCONNECTED_PIN` diagnostic for the added disconnected part.
- **Thermal properties:** open the seeded project from the normal project picker and select its
  pour with a user-visible canvas tap. A width of 0.1 mm must show the explicit minimum-track
  error while preserving the entered field and dialog. Commit width 0.3, gap 0.4, angle 17°,
  minimum four spokes and thermal mode. Recreate and reopen properties; checkbox and saved
  numeric values must match through the native UI.
- **SAF lifecycle:** prepare a KiCad project ZIP and require the platform DocumentsUI package plus
  visible `LED current limiter-kicad.zip` filename. Keep the picker outstanding, reorder the existing
  launcher activity to the foreground using public Intent flags, recreate and Resume; the same
  actual platform picker filename must appear. Cancel that picker, then Resume must explicitly
  announce `No prepared export`: cancellation clears the spool by the current production contract.
  Prepare a fresh ZIP, foreground the app without cancelling the picker, Discard and Resume; require
  the same explicit empty-export announcement. The check verifies preparation/resume/discard and
  activity recreation. It does not claim process-death recovery, a provider write or ZIP contents;
  separate KiCad/CAM qualification supplies interchange evidence.

Tests leave system locale/font/rotation settings unchanged. The requested activity orientation is
restored and owned activities/windows close after each test. Native toolbar controls are revealed
through their public parent scrolling API before use. Bounded external Back events dismiss the
picker's IME and its window only while the DocumentsUI package remains active. Outstanding external
pickers are also cleaned after the owned activity closes. Accessibility listeners are removed.
The deterministic thermal fixture stays in the isolated QA device's normal project repository.

## Results

Standalone Java 11 compilation of both test classes passed. The release class and its nested classes
were recompiled without any app/core classpath, with bytecode major version 55. Constant-pool class
auditing found no app/core symbols; the proof is saved in
`.pcbcreator-recovery/minified-qa/compiled-symbol-audit.txt`.

The separate debug seed passed **one native test**. The final combined release runner passed
**all four tests in 110.341 seconds** on 2026-10-02. Its log is
`.pcbcreator-recovery/minified-qa/native-minified-release-qualified.log`; the seed log is
`native-debug-seed.log` in the same directory. All four workflows executed through the real native
controls against the unchanged minified production APK.

The final instrumentation APK was pulled from the device before execution and matched the built
APK byte for byte. The installed production APK was pulled after the passing runner and matched
the supplied QA APK byte for byte. `installed-artifact-proof.txt` records both comparisons;
`artifact-sha256.txt` records artifact hashes. System font scale was 1.0 and user rotation was 0
after the run; no system settings were changed.

Earlier failed runner logs remain in this directory. Fixture repairs affected only instrumentation:
correct native picker closure, public toolbar and repository-list scrolling, external-window
Back/IME handling, production cancellation semantics, launcher/window readiness and cancellation
of an unfinished test-owned touch. `logcat-input.txt` captures the emulator's temporary dim-layer
occlusion and stale-pointer rejection. One redundant run was stopped after hash verification
showed it had installed the previous test APK while Gradle packaging was still running; the final
run waited for build completion and verified installed bytes first. Production code, R8 rules,
the AAB and the universal minified APK remained unchanged throughout qualification.

| Artifact | Bytes | SHA-256 |
| --- | ---: | --- |
| Unsigned release AAB | 712168 | `4b992e704edd2133ce7a71670af752ec56acea341748a2892891b5d1aebe1990` |
| Universal minified QA APK | 329121 | `ab54cc54664d90694611e8fa22a0dd511739a18a3fe777218e85e0b902c4085e` |
| Final instrumentation APK | 1598265 | `629709ddddee62cdc7c88d6fb8050e2b384889c7bb79714d293b0c87a213d9de` |

Qualification uses the API 36 ARM64 phone emulator `emulator-5556` with software rendering. It is
not evidence for a physical device, other Android API levels, tablet layout, process-death recovery
or a successful document-provider write. Those claims require their own qualification runs.

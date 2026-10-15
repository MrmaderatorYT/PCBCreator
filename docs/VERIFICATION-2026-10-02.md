# Development verification checkpoint, 2026-10-02

This checkpoint follows recovery of a lost temporary workspace. The persistent
source project has been restored and changes are saved after coherent milestones.
Two history records had20,000-character display limits: the KiCad outline-parser
tail and the library-editor helper/preview tail were reconstructed and then
verified with new regression and native interaction tests.

- Core:134Java11JUnit tests passed in Gradle after the KiCad8/9 layer-ID correction.
- Android: debug APK, instrumentation APK, lint and optimized unsigned releaseAAB build passed. Lint had no errors; existing warnings are documented by the report.
- NativeAndroid36:8 main/document scenarios,18canvas scenarios,6library-editor scenarios,2locale/large-font/landscape scenarios and1ART/frame measurement passed across targeted runs.
- Manufacturing: fresh-source independent Gerbonara1.5 validation passed63Gerber/Excellon files with no syntax warnings, plus SVG/XML/JSON/CSV checks.
- Kotlin is disabled in the app and absent from the production AAB. JTS1.20.0 is the only added production Java library; its license texts are in app assets and docs.
- Before/after display measurements and raw reports are in `PERFORMANCE.md`.

These are development proofs for the recorded sources, not final feature-parity or
GooglePlay qualification. The release bundle remains unsigned without the actual
owner upload key. New schematic hierarchy and thermal-relief tranches are being
verified separately before integration; they are not counted in this checkpoint.

## Integrated hierarchy, thermals and mechanical board checkpoint

The later integrated source passes **209 Java 11 core tests**. It adds hierarchical
schematic pages, explicit junctions and scoped naming, atomic connected-group
transfers between sheets, multi-file native KiCad hierarchy export, thermal reliefs,
straight-edge polygonal board outlines, unplated milling cutouts and native contour
draft editors. One authoritative geometry drives checking, routing, fills and exports.

Debug and instrumentation APKs, Android lint and the optimized unsigned release AAB
build passed. Lint reports zero errors and eleven warnings. The production runtime
dependency report contains only the core module and JTS 1.20.0. The AAB has 370
defined DEX classes, no Kotlin/KotlinX class definitions and no upload signature.

The API 36 full native run executed 61 checks. Fifty-nine passed initially; two
test-owned dialogs opened before their Activity window focus settled. Explicit dialog
roots and an Activity focus wait repaired the tests. The affected contour/transfer
classes were rerun together and all seven passed against the unchanged production
APK. This qualifies **61 distinct native scenarios across the full and repair runs**;
it does not describe the original full runner as an uninterrupted all-pass run.
The raw runner logs, hashes and ART measurements are retained with the checkpoint.

Independent fresh-source Gerbonara validation passed **81 Gerber/Excellon files**
across nine fixtures, including concave material, two milling cutouts, NPTH and exact
thermal spokes. Official KiCad 10.0.6 and independent geometric reconstruction both
passed all seven hierarchical graph fixtures: **86 pins, 20 pages, 69 partitions**,
including exact schematic-to-PCB instance paths. Reproducible runners record source
and generated-file hashes in the dated reports.

The checkpoint AAB SHA-256 is
`4b992e704edd2133ce7a71670af752ec56acea341748a2892891b5d1aebe1990`.
Its universal minified QA APK is signed only with the local Android debug test key
for instrumentation, SHA-256
`ab54cc54664d90694611e8fa22a0dd511739a18a3fe777218e85e0b902c4085e`.
The independent release UI workflow qualification is being completed against that
exact APK; its final status belongs in `MINIFIED-RELEASE-QA.md` and the checkpoint
evidence rather than being inferred from debug tests.

Layer stacks/net classes, buses and assembly variants are separate active tranches.
They are not included in this 209-test artifact. Full Altium parity, physical-device
and fabrication qualification and owner signing/Google Play account gates remain
open. This remains an unsigned development checkpoint.

## Later combined model checkpoint: 350 core regressions

The integrated development source now passes **350 Java 11 core tests** with JTS 1.20.0.
It combines physical 2–32-layer stacks, complete net classes, explicit schematic buses/taps,
base procurement and named assembly variants, atomic 45/90-degree routing/simple-chain shove,
native KiCad 10 variants and complete authored project restoration. Eleven additional ZIP-read
regressions prove strict flat UTF-8 transport, duplicate/path/directory/CRC rejection, compressed
and expanded bounds, cancellation, closure and exact complete-bundle restoration.

Fresh compilation/fixture fingerprints tie the following independent runs to this combined
core source; these are not inferred from older tranche outputs:

- Legacy manufacturing: **81 CAM files** across nine fixtures.
- Layer stacks: **78 core CAM files** for 4/6/8/32 copper layers; official KiCad 10.0.6
  produced **62 native CAM files**. Six native rule fixtures confirmed the expected passing
  class minima and deliberately failing width/drill/edge/symmetric-clearance cases.
- Assembly: **four fixtures and 27 CAM files**; base/variant physical CAM bytes agree.
  Four SVG outputs were rendered to PNG and visually inspected, with renderer and pixel hashes.
- Interactive routing: **65 core CAM files** and **37 native CAM files** across seven
  workloads. Official KiCad reports zero DRC errors and zero unconnected items for all seven.
- Native assembly: **eight flat/hierarchical selections**, each comparing effective fit,
  procurement, BOM, placement coordinates/rotation/side and exact logical pin partitions.

The reproducible tools and source/command/output hashes are in the corresponding subsystem
reports. Current build folders are `assembly-validation/checked-fkf_xmi3`,
`kicad-assembly-validation/checked-5uk52joq`, `interactive-routing-validation/checked-pcwfzf8t`,
`interactive-routing-native/checked-daze0lsw`, `layer-stack-validation/checked-z4mezifw`
and `layer-stack-native/checked-ccnqx9i0`. These folders are under the integrated source's
`build/` directory; they are qualification data, absent from the Android runtime.

Device proofs remain explicitly scoped. The earlier integrated 282-source APK passed all
**28 policy/bus/assembly-controller scenarios** in one isolated API36 run. The new interactive
controller passed **14 native scenarios in 55.201 seconds** with the real off-main engine and
EditorSession Host. Its first native run found the production width value/hint reversal; the
controller was corrected and a numeric-initial-value assertion now pins that behavior. The
failed run and diagnostic are retained. That controller fixture uses an earlier MainActivity
snapshot and does not qualify the latest pointer/SAF/footer integration.

The exact historical209 minified QA APK also passed the same **four black-box workflows in
60.824 seconds on genuine Android7/API24**; its debug fixture seed passed separately. API24
visual/platform qualification passed **50 scenarios**. These qualify those frozen historical
sources, not every new feature in the 350-source checkpoint. The API24 tablet/font2 library
dialog exposed clipped validation text and its measured-layout repair remains under independent
native qualification. The complete latest-source native suite and expanded minified provider
save/restore workflows are still pending. Differential pairs/length tuning remain an isolated
future tranche until their handoff and integrated qualification succeed.

## Combined 400-core development checkpoint

This later checkpoint integrates the differential-pair/length core and an exact BOM
reference-list correction. A fresh Java 11 compilation passes **400 core regressions**;
debug, instrumentation, lint and optimized unsigned release AAB builds pass. The dedicated
pair/length native controller remains a separate source tranche until its own device
qualification and integration are complete.

The exact frozen debug APK passes **126 native scenarios in one uninterrupted API36 run**
on the private qualification emulator. Its source/artifact manifest and installed APK
hashes were checked before and after. The original 126-test instrumentation APK is retained
separately from subsequent release-workflow selector repairs and the added physical frame
measurement class; those later test-source changes do not rewrite this proof.

Fresh-source independent checks additionally cover:

- Legacy manufacturing: **81 CAM files** across nine fixtures.
- Assembly: **four fixtures and 27 CAM files**, with unchanged base/variant physical copper.
- Exact BOM references: **seven deliberately difficult references in two groups**, including
  whitespace, quotes, Unicode and formula-like text. Python CSV/JSON parsing proves the
  additive `ReferenceListJSON` column preserves the exact ordered identifiers; the human
  `References` column is a spreadsheet-neutralized display field.
- Differential routing and length tuning: **123 core CAM files** across thirteen workloads.
  Independent geometry reconstruction checks finite swept gaps, full centreline paths,
  via copper-centre heights, fixed terminals and layer roles.
- Official KiCad10.0.6: **thirteen boards with zero DRC errors and zero unconnected items**,
  four deliberately failing native width/gap/skew/target rule fixtures and **71 native CAM
  files**. A separate via-height probe records the native/core measurement convention
  difference, and unsupported authored pair constraints reject explicitly.

The production AAB has **451 defined DEX classes**, no Kotlin/KotlinX definitions and no
upload signature. Its SHA-256 is
`946a4256e9922b2260705da26d856c78245a9fa1920dab37952d9ec530afae45`.
The universal minified QA APK uses only the existing Android debug test key, SHA-256
`949c7ddde2295db2b6a3ec99a7c5f2882c913fee253dfe520cc249eb645d3e6b`.
The same minified artifact passes **five expanded public native workflows in146.732s** and
**four baseline workflows in77.246s** on API36. A debug-only fixture seed passes separately
and is not counted as a release scenario. The actual Downloads ZIP is saved, restored
through OPEN_DOCUMENT and exported again; independent strict ZIP and typed JSON comparison
confirms all authored fields, ordering and identities except the new local project ID and
modification time. Four earlier fixture failures and their unchanged production fingerprints
remain preserved. All installed-byte and production/test-source invariants pass. This proof
is scoped to the API36 phone; final400 API24, minified physical/tablet and process-death
qualification remain open. See MINIFIED-ADVANCED-RELEASE-QA.md.

On an actual Samsung SM-T720/API30 tablet, the unchanged production debug APK passes the
ART transaction benchmark and a separate frame-stage capture. For the controlled 1000-part
fixture, edit median/p95 is **75.038/85.573ms**. After actual persistence and analysis finish,
the frame capture retains all **83 raw frames**: two startup, twenty warmup and sixty-one
settled frames. Settled total median/p95 is **28.029/47.087ms**; no callbacks were dropped.
Window command submission is the largest measured stage in this fixture, and it is not a
GPU-execution measurement. See PERFORMANCE.md for raw stage values and source limitations.
These results do not pass a 60fps gate or qualify arbitrary mixed boards.

The genuine API24 large-font library and assembly-footer results are separately scoped to
their frozen native snapshots. Their reports preserve the initial layout failures, measured
repairs, English/Ukrainian reruns and restored emulator configuration. They do not qualify
every feature added after those sources.

Three deterministic document-loss paths are confirmed in this checkpoint and remain release
blockers while a process-owned persistence service is implemented. The focused sequential
audit and an independent root replay both reproduce five failing interleavings and three
protective controls. These are controlled real-Java queue/filesystem proofs, not Android
AtomicFile crash tests. See DOCUMENT-DURABILITY-AUDIT.md for exact scope and reproduction.

The checkpoint remains a development artifact. Final-source native/minified qualification,
process-death recovery, remaining engineering parity, physical fabrication review, owner
upload signing and the actual Google Play account gates remain open.

## Source-bound428 checkpoint evidence

The unchanged134 production/build inputs passed428 core tests and the complete159 Android scenarios on private API36 emulator5560 (796.946s). Original full159 ran157 pass/2 failures because the pair fixture wrote pre-API33 language preferences; the test-only repair selects actual LocaleManager locales on33+, preserves both Ukrainian assertions and restores the prior locale. The repaired full159 passed against debug3fbf50be… and instrumentation7a5ceb5b…, exact installed APK bytes checked before/after. The same production source produced unsignedAAB639aa5c6… / debug-key QA APKd225e4d1…; five advanced public flows passed151.522s and four historical flows76.998s, with independent actual saved ZIP semantic comparison. The one debug fixture seed is separate.

Actual process death remains unqualified: the first staged probe stopped before READY because its exact canvas description omitted the tool/gesture suffix; its failed logs/bytes are retained. A test-only selector repair has compiled, with source ownership and production inputs unchanged. Two separately reproduced provider-preparation lifecycle defects affect prepared-export reachability and filename/MIME/content binding; no project-save loss is demonstrated for those findings. The process export repair is isolated pending integration/runtime verification. Native artwork sources and authoritative multi-unit core are separate pending tranches. Full release qualification remains incomplete.

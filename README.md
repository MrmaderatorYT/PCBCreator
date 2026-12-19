# PCBCreator

Native Android PCB CAD written in Java. The project started as an empty Android template; its domain, geometry and fabrication code live in a Java 11 `core` module, independently testable from Android. Robust copper polygon operations use JTS1.20.0 under its EDL license option; the remaining domain and analysis code uses the Java standard library. The `app` module contains the native canvas, workspace, atomic project repository and Storage Access Framework import/export.

Current preview version: **0.1.0-preview**. The project is under active implementation. It is not yet an Altium feature-parity implementation or a qualified Google Play release.

## Working workflows

- Native schematic and PCB editors with independent symbol/footprint positions, 132 built-in parts organized into 16 sections with component and footprint previews, project-embedded custom symbols/footprints, a native pin/pad editor, component values, references, rotation, bottom-side mirroring and position locking.
- Explicit pin/junction identities, global and sheet-local named ports, hierarchical schematic pages with explicit parent/child interfaces, buses with authored members/taps and preserved rule assignments, orthogonal wire vertices, shared schematic/PCB components, physical layer-aware connectivity and missing-connection display.
- Physical 2–32-layer copper stacks with explicit materials/thicknesses, full net classes, plated through vias, non-plated mounting holes, board outlines/milling cutouts, separate outer silkscreen roles and measurements.
- Interactive 45/90-degree copper routing with obstacle walk-around and atomic shove of supported simple chains. Real previews stay detached until Apply, retain exact existing terminal identities/connected groups and commit as one undo action. Manual waypoints and atomic layer transitions remain available.
- Clearance-aware bounded A* routing with exact off-grid endpoint connections. Partial results retain unrouted counts and do not imply completion.
- ERC/DRC including incompatible outputs, named-net conflicts, actual rotated copper shapes, board edges, track widths, drills, annular rings, drill walls and unrouted connections.
- Gated multilayer X2 Gerber, Excellon PTH/NPTH, BOM, placement, netlist, SVG and fabrication ZIP. Solid and configurable thermal-relief copper pours retain islands, foreign-copper clearances and drilled voids; blocked or insufficient thermal connections are reported. Failed/unsupported geometry blocks fabrication.
- Named assembly variants with fit/DNP, value/procurement overrides, complete BOM fields, fit-filtered placements, assembly drawings and variant-aware passive simulation. All variants retain the same physical copper and pads.
- Self-contained hierarchical KiCad project export, native KiCad 10 variants and strict supported multilayer PCB/rule/stack import. Complete unchanged authored ZIPs restore exact objects/overrides after file-set/hash/source-regeneration verification; edited native PCB import is a separately reviewed adaptation. Project backups and standalone custom-part interchange remain available. Unsupported electrical/board geometry fails with diagnostics.
- Actual DC and fixed-step transient analysis of supported R/C/diode/LED circuits, node voltages/currents, native waveform plotting and CSV.
- Interactive orthographic board preview with footprint-envelope component bodies; this does not replace vendor STEP models.
- Transactional undo/redo, atomic local autosave, project backups via system document picker and retained history through configuration changes.
- Native English/Ukrainian workspace text, keyboard/mouse input, phone landscape controls, accessible controls and no network/analytics/advertising permissions.

## Build and verify

Requirements: Android SDK platform 37, target platform behavior 36, supported JDK 17+ and the checked-in Gradle wrapper. Set `sdk.dir` in your own `local.properties`; do not commit machine paths.

```sh
./gradlew :core:test :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:bundleRelease
```

When Android UTP artifacts are unavailable locally, a built test APK can run directly with the official runner:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w \
  -e notClass com.ccs.pcbcreator.releaseqa.MinifiedReleaseWorkflowTest,com.ccs.pcbcreator.releaseqa.DebugReleaseFixtureSeed,com.ccs.pcbcreator.releaseqa.MinifiedAdvancedWorkflowTest,com.ccs.pcbcreator.releaseqa.NativePlatformCompatibilityTest,com.ccs.pcbcreator.NativeFrameProfileTest \
  com.ccs.pcbcreator.test/androidx.test.runner.AndroidJUnitRunner
```

Use an explicitly assigned device serial (`adb -s …`) when more than one device is connected.
The ordinary debug suite excludes release-only black-box classes and the separate fixture seed.
Run release checks against the exact universal minified QA APK from the final AAB as described in
[minified release qualification](docs/MINIFIED-RELEASE-QA.md); compilation or debug success does
not establish release behavior. Preserve failed logs before repairing code or test fixtures.

`app-release.aab` is **unsigned** until an upload key is supplied. The optimized production artifact depends on `:core` and its JTS geometry library. Kotlin compilation is disabled in the application module, and Kotlin source/runtime are absent from the production bundle. AndroidX test tools use Kotlin internally only inside the separately installed instrumentation APK.

## Engineering documentation

- [Architecture and patterns](docs/ARCHITECTURE.md)
- [Core implementation and safety limits](docs/CORE-IMPLEMENTATION.md)
- [Fabrication formats and independent parser validation](docs/MANUFACTURING.md)
- [Custom library editor](docs/LIBRARY-EDITOR.md)
- [Interactive routing guard](docs/ROUTING-GUARD.md)
- [Interactive routing and physical preservation](docs/INTERACTIVE-ROUTING.md)
- [Physical layer stacks and complete net classes](docs/LAYER-STACK-AND-NET-RULES.md)
- [Schematic buses and member identities](docs/SCHEMATIC-BUSES.md)
- [Assembly variants and procurement](docs/ASSEMBLY-VARIANTS.md)
- [Native schematic pages and interfaces](docs/SCHEMATIC-WORKSPACE.md)
- [Schematic graph contracts](docs/SCHEMATIC-HIERARCHY.md)
- [Thermal relief geometry](docs/THERMAL-RELIEF.md)
- [KiCad interchange](docs/KICAD-INTERCHANGE.md)
- [Complete authored KiCad project restoration](docs/KICAD-PROJECT-DOCUMENTS.md)
- [Memory and editing performance](docs/PERFORMANCE.md)
- [Circuit models and equations](docs/CIRCUIT-SIMULATION.md)
- [Release qualification and feature parity](docs/RELEASE-QUALIFICATION.md)
- [Third-party notices](THIRD_PARTY_NOTICES.md)

Built-in footprints use nominal engineering dimensions. Check the actual purchased part's drawing and your fabricator's process before production. Unsupported model/geometry features must be reported explicitly rather than silently discarded.

The current integrated Java core includes joint differential pair routing and physical length measurement/tuning; read `docs/DIFFERENTIAL-PAIRS-AND-LENGTHS.md` for supported geometry and export boundaries. The dedicated native pair/length controller is being implemented separately. BOM machine consumers must use `ReferenceListJSON` for exact authored reference identities. The full release gate remains open in `docs/RELEASE-QUALIFICATION.md`.

## Verified428 development checkpoint

The combined Java source now includes the process-owned document store/navigation barrier and the native differential pair/length workspace. The source-bound core428 suite, full159 debug native suite and nine public R8 release workflows passed. The historical400 artifact remains retained as an earlier checkpoint with its documented defects. Verified428 is development evidence, not a passed Google Play release gate. Actual process-death qualification is being repaired at the test-selector level; provider preparation-in-flight lifecycle repair, artwork integration, multi-unit UI/export and the remaining engineering/device/signing/store gates are open. See artifacts/verified-428 and docs/RELEASE-QUALIFICATION.md.

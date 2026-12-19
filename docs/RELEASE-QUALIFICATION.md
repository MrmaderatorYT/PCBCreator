# Release qualification and Altium parity

Status: **active development; release gate is not passed**. An APK/AAB that compiles is not sufficient evidence of a production-ready engineering tool.

## Implemented and under validation

Native editing, 132 built-in symbols/footprints, embedded user libraries and native pin/pad editing, global/sheet-local named net ports, explicit junctions and hierarchical pages with parent/child interfaces are implemented. Explicit schematic buses retain stable tap identities, page scope and member net classes; visual crossings do not join buses.

The physical model supports 2–32 ordered copper layers with explicit dielectric/copper thicknesses and materials, complete per-net rule classes, layer-aware pads/vias, PTH/NPTH holes, solid/thermal copper pours and exact logical/physical connectivity. Interactive routing supports 45/90-degree paths, obstacle walk-around and atomic shove of supported simple chains. Detached proposals preserve existing physical terminal partitions, respect board/cutout material and the effective net rules, and commit as one undo action. Arbitrary branched shove, pair shove and impedance/delay certification remain separate expansion work. Joint differential routing and physical centreline length measurement/tuning are implemented in the core. The dedicated pair/length native controller is integrated in the 428-test source after 24 isolated physical API30 scenarios passed; the combined binary and minimum-API paths are being qualified.

Assembly supports base fit/procurement fields, named variants with nullable overrides, DNP, fit-filtered placements, complete BOM fields, assembly drawings and variant-aware passive simulation. DNP retains all physical pads and copper. Canvas and orbit previews use the same effective assembly snapshot; the native footer retains the chosen variant during pointer movement.

Memory-bounded undo/autosave, geometric ERC/DRC, gated fabrication export, bounded autorouting, simple circuit analysis, both-side native orbit preview, document backup and two offline UI languages are implemented. KiCad interchange includes the supported multilayer PCB/rules/stack subset, hierarchical schematics and native KiCad 10 assembly variants. The complete authored KiCad ZIP restores exact identities and overrides only after strict source/native regeneration and file-set verification. The Android ZIP import/export actions pass a complete actual Downloads save/restore/re-export workflow in the frozen400 minified APK on API36, with independent authored-data comparison. This does not qualify process-death recovery or every device/API. See the subsystem documents for explicit support boundaries and source-scoped evidence.

## Required engineering expansion

- Advanced symbol graphics, multi-unit components, pad stacks and reliable vendor footprint qualification. Basic user libraries and pin/pad editing are implemented.
- Multi-unit symbols and richer schematic constraints. Explicit buses, taps, junctions, hierarchical pages and scoped ports are implemented.
- Zone priorities and more flexible material geometry. Configurable 2–32-layer stackups, full net classes and multilayer manufacturing are implemented. Straight-edge arbitrary outlines, unplated polygonal milling cutouts, circular mechanical holes and certified solid/thermal copper fill with clearance are implemented; overlapping same-net thermal moats currently fail explicitly. Curved edges, plated cutouts and separate board islands remain unsupported.
- Arbitrary branched/cascading shove, pair shove, automatic pair layer transitions and calibrated high-speed constraints. Joint 45/90-degree differential routing, finite swept gap checks, declared terminal fanouts, unique physical path measurement and analytic length tuning are implemented in this 400-test core checkpoint. The dedicated pair/length native UI is integrated in the 428-test source; its isolated physical qualification does not qualify every combined release artifact. Via-bearing authored pairs cannot be exported with misleading KiCad native length/skew limits: its convention differs from copper-centre measurements. See DIFFERENTIAL-PAIRS-AND-LENGTHS.md.
- Alternate physical components/footprints and more detailed assembly documents. Named assembly variants, procurement overrides, DNP, fit-filtered BOM/placements and assembly drawings are implemented.
- Broader import/export compatibility beyond the implemented strict KiCad PCB/project subset. Unsupported objects produce explicit diagnostics. Proprietary Altium native files are not supported.
- Calibrated SPICE models, more active-device models, AC analysis and full circuit model library. The current diode/LED model is generic and cannot certify component operating limits.
- Actual 3D models and MCAD interchange, mechanical interference checks. Bottom viewing and shared footprint geometry are implemented. Current preview uses component envelopes.

These capabilities must not be marked complete because the reference product offers them or because a button can be displayed.

## Durability repair and remaining qualification

The focused audit of the historical 400-test checkpoint confirmed three data-loss paths: source-save cancellation/failure after immediate document replacement, stale writes from a destroyed Activity after recreation, and reopening the active project from a stale disk snapshot. Their original deterministic reproductions remain preserved. The repair is now integrated in the 428-test source: a bounded process-level persistence service, provider isolation, exact saved tokens and a source-save navigation barrier. All 428 core regressions and nine isolated API36 native workflows passed; the combined debug build/lint also passed. Full combined UI, rebuilt minified release and genuine API24 qualification are in progress. The old frozen400 artifact still contains the original defects. Actual process death, low-RAM peak allocation and power-loss behavior require additional qualification. See DOCUMENT-DURABILITY-AUDIT.md and DOCUMENT-DURABILITY-FIX.md.

## Qualification gates

- [ ] All subsystem tests pass against the final sources and minified release artifact.
- [ ] Native phone/tablet portrait/landscape, large font, keyboard/mouse, accessibility and minimum supported API scenarios verified.
- [ ] Autosave, rotation, interrupted export, process death, project recovery and malformed-input scenarios verified.
- [ ] Independent Gerber/Excellon parsing and geometry checks for every supported pad/layer/outline feature, followed by manufacturer CAM review and physical fabrication sample.
- [ ] Large-board interaction benchmarks, frame timings, bounded-memory history and device startup/idle-energy measurements recorded.
- [ ] Feature parity gaps above resolved or release scope explicitly accepted by the owner. No unsupported engineering feature is silently exported.
- [ ] Final upload signing key, immutable application ID/version, signed AAB and certificate verified.
- [ ] Store title/description/screenshots, developer contact, hosted privacy policy, Data safety, content rating and device coverage finalized.
- [ ] Google Play testing/production track requirements checked against the actual developer account.

No signing key has been invented and no developer account actions have been taken. Store publication needs the owner's actual credentials/identity and final reviewable artifact.

## Source-bound428 checkpoint evidence

The unchanged134 production/build inputs passed428 core tests and the complete159 Android scenarios on private API36 emulator5560 (796.946s). Original full159 ran157 pass/2 failures because the pair fixture wrote pre-API33 language preferences; the test-only repair selects actual LocaleManager locales on33+, preserves both Ukrainian assertions and restores the prior locale. The repaired full159 passed against debug3fbf50be… and instrumentation7a5ceb5b…, exact installed APK bytes checked before/after. The same production source produced unsignedAAB639aa5c6… / debug-key QA APKd225e4d1…; five advanced public flows passed151.522s and four historical flows76.998s, with independent actual saved ZIP semantic comparison. The one debug fixture seed is separate.

Actual process death remains unqualified: the first staged probe stopped before READY because its exact canvas description omitted the tool/gesture suffix; its failed logs/bytes are retained. A test-only selector repair has compiled, with source ownership and production inputs unchanged. Two separately reproduced provider-preparation lifecycle defects affect prepared-export reachability and filename/MIME/content binding; no project-save loss is demonstrated for those findings. The process export repair is isolated pending integration/runtime verification. Native artwork sources and authoritative multi-unit core are separate pending tranches. Full release qualification remains incomplete.

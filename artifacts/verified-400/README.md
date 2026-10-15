# Verified development checkpoint400

This frozen checkpoint passes400 Java11 core tests,126 native debug scenarios and nine public minified release workflows on API36. The debug fixture seed passes separately. A physical Samsung/API30 ART benchmark and an all-frame stage capture are recorded. The production runtime contains no Kotlin/KotlinX definitions.

**This is not a Play-ready release.** Three deterministic document-durability defects remain in this binary; their separately verified process-service repair is awaiting integration. Native pair/length UI, renderer changes and authored symbol artwork are later tranches and are absent here. Final feature parity, process-death/minimum-API/device/fabrication qualification and owner signing/Play identity gates remain open.

`source-manifest.json` binds131 exact production/build inputs to the frozen APK/AAB. `working-source-manifest.json` records the synchronized developer source, tests, tools and docs. The original126-scenario instrumentation APK and source snapshot are in `evidence/`; the later fixture-repair4 test APK qualifies minified9 and does not replace the earlier test proof. `minified-api36/` retains the complete passing system-provider run, exact installed APKs, source snapshots and actual before/after ZIPs. Earlier failed fixture runs remain in the persistent recovery workspace referenced by the QA document.

The release AAB is unsigned. The universal minified QA APK uses the existing Android debug test key for qualification only. No upload key or owner credentials are included. See checkpoint.json, evidence/release-artifact-proof.json and the subsystem reports for exact hashes and scope.

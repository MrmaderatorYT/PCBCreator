# Process-death qualification — 428-source checkpoint

This later evidence supplements the immutable verified-428 record; it does not
replace its original checkpoint metadata, source manifests or earlier failed run.

On 2026-10-13 UTC (2026-10-14 Kyiv), private Android API36 emulator5560 passed two
actual host force-stop deaths and two separate cold native verifications against
the exact minified QA APK `d225e4d1ff5c2e43df302ef38c70da9f72f345e0055b224b5b35b45b515ab287`.
The instrumentation APK is the test-only canvas-selector repair
`c8fa575c64d1caf0febbeefadda301ef2d3cb8aba489fc4ef67c558fd399f04f`.

The saved-project seed reached a positive saved marker before PID2040 was killed;
PID2217 then verified the public project title and component rows. The export seed
reached a committed spool and actual Android document picker before PID2301 was
killed; PID2440 verified the persisted descriptor and spool digest and reopened
the public Resume picker action. Killed seed phases are readiness proofs, not
completed JUnit tests. Each cold verification completed one native test.

All57 recorded evidence files were independently rehashed before this copy. The
198-source closure is retained in a complete source ZIP and matches its selector
manifest. Installed production and test APKs match before and after. Original
failed October2 logs remain in the earlier checkpoint.

Scope: Android force-stop and public cold recovery of a saved document/committed
prepared export. This does not qualify OS low-memory killing, power loss, an
interrupted provider write, API24, or the newer process-owned export coordinator,
symbol artwork or multi-unit sources. Those require their own combined artifacts.
The full Altium-level goal and Google Play release gates remain open.

Evidence: `../artifacts/verified-428-process-death-supplement/manifest.json`.

# Assembly fitting and value presentation

Both native views expose `setAssembly(Assembly.Snapshot)`. The workspace resolves the selected assembly once per refresh and calls `setProject` followed by `setAssembly`. The view builds a detached component-ID index during that call and never runs `Assembly.resolve` in a draw callback.

A null snapshot explicitly selects the authored Base assembly. Every `setProject` clears the transient projection, including replacement snapshots of the same project. A foreign project or a snapshot with stale/missing component identities is rejected before changing the current projection. Base fitting/value fields remain the fallback when no projection is selected.

On SCH and PCB, DNP adds an explicit reference suffix and a gray crossed body. The effective variant value appears in the usual value label and in component selection announcements. Selection, wire terminals, route snap coordinates, pad geometry, holes and copper are unchanged. This is a display choice over one physical design, not a component deletion.

In 3D, DNP omits the generic fitted footprint-envelope body. Pads, plated drills, mechanical holes and authored board material remain. Fitted envelopes show a cached reference/effective-value label when readable; the label is built at snapshot refresh, not once per frame. The preview remains an opaque external view with generic envelopes; procurement strings and imported mechanical models are outside this visual patch.

`BoardAssemblyVisualTest` adds seven native raster/gesture regressions: DNP PCB pads/selection/exact route snap; DNP schematic mark and wire terminal; top and bottom body omission with surviving pads/drills on an actual 8 mm board; detached effective values versus an explicitly materialized expected view; foreign/stale snapshot atomic rejection; and clearing transient selections on document replacement while respecting authored Base DNP. Final emulator results and source/artifact hashes are recorded in the visual handoff, with original failed test logs retained if a fixture needs repair.

## Final qualified run

The combined isolated visual sources passed **49 native tests in 4.559 seconds** on emulator-5556 / Android API 36: Assembly 7, bus/stack 10, Canvas 18, sheets 6, thermal 2 and outline 6. The explicit-filter result is `.pcbcreator-recovery/native-visual-assembly-qualified.log`; the earlier 42-case bus/stack result is `native-bus-stack-qualified.log`. Both installed app/test APKs were pulled after the final PASS and matched the completed build byte for byte. SHA-256 values and sizes are in `visual-bus-stack/qualified-artifacts.json`. This is debug visual qualification in an isolated fork, not fresh qualification of the root combined minified release. No emulator settings were changed.

The initial Assembly fixtures used uppercase `PASSIVE`, which the core validator correctly rejected before rendering assertions. The supported lowercase `passive` type fixed the fixture. Production rendering did not change. Original evidence remains at `.pcbcreator-recovery/native-assembly-visual-first.log`.

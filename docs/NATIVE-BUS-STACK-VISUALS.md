# Native bus and physical layer visuals

`BoardCanvas` caches bus polyline bounds, explicit tap endpoints and the configured copper stack when `setProject` receives a detached document. It never edits connectivity while drawing or hit testing. The existing per-sheet schematic viewport state remains bounded; PCB geometry is common to every sheet.

A bus has its stable bus ID, blue strokes and an optional readable name/member-count label. A tap has its own stable ID, a green lead to its actual pin/junction endpoint, a diamond at its authored bus anchor and its member name when readable. Drag previews follow the existing endpoint offset. Only buses/taps owned by the active schematic page enter drawing, selection and Fit. The `bus-tap` tool invokes `Listener.onBus(busId)` for a deliberate nearby bundle; the controller still chooses a specific member/terminal and authors the exact anchor. Crossings with scalar wires, other buses or unrelated drawings never create a junction or graph edge. Normal selection and long-press inspection use stable object IDs.

The editor accepts only configured copper IDs: top 0, bottom 1, inner 2–31. Each has a non-repeating color; the legend gives the KiCad-native name, physical position and total laminate thickness. Replacing a document after reducing its layer count clears a stale active layer to top. Copper on other configured layers remains a faint, selectable overlay, with the active layer preferred by hit testing. Surface pads are excluded on an inner active layer, while through pads and vias remain physical. On either outside layer the opposite side's surface pads are faint. Legacy free-text layers 2/3 keep their silk namespace; those numbers do not turn silk into inner copper.

`BoardPreview3D` caches the cumulative copper/dielectric elevations and wall faces for the actual stack. Bottom mirroring, cutout walls, body placement and Fit use that thickness, including legacy 1.6 mm two-layer documents. Readable exposed foil edges use the actual physical order. The board stays opaque: outside tracks/zones and outside or through pads are visible; buried copper is not displayed through the laminate. Body envelopes are still generic footprint-based shapes rather than imported mechanical models.

## Scope and limitations

- Bus translation/editing and explicit hierarchy bindings belong to the controller; Canvas has no independent bus drag transaction or binding glyph.
- The tap tool provides a deliberate bus ID. Its existing controller dialog owns member, endpoint and exact anchor selection rather than inferring scalar connectivity from a screen crossing.
- Layer visibility currently has an active layer plus faint other configured layers, without a per-layer visibility panel.
- The physical model supports through vias, through pads and surface pads. Blind/buried via depth and per-layer pad stacks need a separate authored model.
- 3D uses an opaque external preview, cached physical walls and readable exposed foil bands. It is not an X-ray or mechanical-model viewer.

## Verification

`BoardBusStackTest` contains ten Android raster/gesture regressions covering separate bus/tap identities, crossing semantics, page-aware Fit/hits, snapshot replacement, inner-layer pad/route behavior, 32-layer identity/colors, stale-layer rejection, silk namespace and actual 8 mm walls on both sides. It compiles at Java 11 together with the core and own Canvas/Preview classes. Runtime results are recorded by the agent after the exclusive emulator run; do not infer success from compilation alone.

The first runtime run passed nine tests. The bottom-wall sample was corrected from the wall hidden behind the near material surface to the visible y=20 cutout wall; production rendering did not change. Its original failure log is preserved at `.pcbcreator-recovery/native-bus-stack-first.log`.

## Final qualified run

The combined isolated visual sources passed **49 native tests in 4.559 seconds** on emulator-5556 / Android API 36: Assembly 7, bus/stack 10, Canvas 18, sheets 6, thermal 2 and outline 6. The explicit-filter result is `.pcbcreator-recovery/native-visual-assembly-qualified.log`; the earlier 42-case bus/stack result is `native-bus-stack-qualified.log`. Both installed app/test APKs were pulled after the final PASS and matched the completed build byte for byte. SHA-256 values and sizes are in `visual-bus-stack/qualified-artifacts.json`. This is debug visual qualification in an isolated fork, not fresh qualification of the root combined minified release. No emulator settings were changed.

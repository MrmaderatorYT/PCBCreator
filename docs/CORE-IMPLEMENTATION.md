# Java core implementation

The `core` module contains no Android, Kotlin or third-party runtime dependencies. It compiles with Java 11 and keeps geometry, project transactions, persistence and logical/physical connectivity independent of the UI. Lengths use millimetres as finite doubles; the supported board is rectangular with a top-left origin, positive Y down and clockwise rotations. This is an independently authored implementation informed by the controller/registry/workspace organization in DroidEditorArchitecture, without copying its IDE/compiler sources or Fritzing artwork.

## Ownership and transactions

`Project` is the aggregate root. Components hold independent schematic and board coordinates. Tracks, wires, vias, labels and unfilled zone boundaries have collision-resistant UUID identifiers. Library definitions and points are immutable. Every list and map is copied when making a project snapshot; immutable points can be shared safely.

`EditorSession` implements the Command history pattern using validated aggregate snapshots. `edit(label, mutation)` copies the current document, runs the mutation, validates structure, rebuilds nets and wire endpoints, validates again, then commits a second defensive copy. An exception leaves the current project and history untouched. Keeping the callback argument after the transaction cannot mutate the committed document. `project()` returns a detached snapshot; the UI should cache one snapshot for a frame or background operation. Selection and viewport state belong to the UI, outside project undo.

The history contains at most 100 previous states. A new successful edit discards redo states. A no-op edit creates no history item. Saved-state tokens make dirty state follow undo/redo correctly, including an undo to the exact saved revision. The `modified` timestamp changes only after a committed content edit.

## Geometry

`Geometry.padPosition` mirrors a bottom footprint's local X before clockwise rotation, then applies its board translation. `Geometry.pinPosition` uses only schematic rotation and translation. Board bottom placement never mirrors the schematic symbol. The manufacturing exporter converts Y-down board coordinates to its manufacturing coordinate convention separately.

Pad geometry supports circles, round-ended obrounds and rotated rectangles. `padDistance` is signed and negative inside copper. `segmentPadDistance` returns an unsigned minimum distance to pad copper. Point/segment and segment/segment distance support zero-length and collinear geometry. Geometry helpers perform no Android allocations or drawing calls.

## Logical and physical nets

Wire component/pin endpoints are the authoritative logical topology. Merely crossing the geometric drawing of two wires does not create a junction. Named wires on disconnected drawing sections establish the same global named net. Unnamed nets receive a deterministic `N$` name based on a SHA-256 digest of their minimum endpoint key. Rebuilding clears and derives component pin assignments from wires, leaving unwired pins blank.

Merging wires with different explicit net names records a derived `Project.netConflicts` entry. Their explicit wire names are retained so the conflict cannot disappear after another rebuild. Manufacturing ERC blocks these conflicts. When one previously generated net splits into multiple nets, ambiguous old copper names are not reassigned arbitrarily; DRC reports copper referencing a net without component pins, and the designer must reassign or reroute it.

Rebuild also normalizes the first and last drawing point of every wire to its current symbol pin positions. Empty drawing lists become visible two-point wires. Existing interior bend points survive component movement and rotation.

Physical connectivity includes actual copper contact, track widths, rotated pad geometry and via diameters. SMD pads conduct on their component's side only; PTH pads and through vias conduct across copper layers. Track intersections on different layers never connect without a PTH/via. Unfilled polygons never conduct. Logical net equality alone is insufficient to treat disconnected pads as routed.

A swept bounding-box broad phase rejects distant copper before exact contact calculations. Ratsnest generation applies Prim's minimum spanning tree algorithm to physically connected pin groups, using linear temporary memory instead of allocating all possible edges. Pair comparisons, track segment comparisons and spanning-tree calculations share a deterministic 2,000,000-operation budget per request. Exceeding it throws an explicit error rather than falsely reporting a completed connectivity check. A pathological-density regression test verifies the bound.

## Persistence and input bounds

`ProjectCodec` serializes a versioned JSON document with every model field. It uses an internal RFC 8259 parser/writer and has no JSON library dependency. The decoder requires v1, correct field types and every schema field, rejects duplicate object keys, invalid number syntax, overflow/nonfinite numbers, trailing bytes and invalid references/pins. The parser is bounded to 8 MiB of actual UTF-8 data (checked without allocating an encoded copy), 8 MiB of input characters, 40 nesting levels, 1,000,000 parsed values and 65,536 characters in a JSON string. Validation rejects unpaired UTF-16 surrogates in document text.

Structural bounds are 2,000 components, 10,000 total objects and 200,000 polyline points. Board dimensions range from 1 to 10,000 mm, coordinates are finite within ±1,000,000 mm, and widths/drills/rules have explicit positive limits. Component references are unique case-insensitively and every part/pin must exist in the library. Track layers must exist in the declared stackup. Vias require a positive drill smaller than copper diameter. Text is currently restricted to top and bottom silkscreen. Copper-zone boundaries are persisted as unsupported/unfilled data and manufacturing refuses to export them.

Input validation establishes structural correctness, not manufacturing compliance. ERC/DRC and fabrication export remain separate passes. The project codec derives pin nets and normalizes endpoint positions after decoding; intentionally stale derived fields are replaced with the authoritative wire topology. Atomic durable local file writes are implemented by the Android repository, outside this core module.

## Library

There are 28 immutable definitions with matching pin and pad identifiers: axial/0603/0805 resistors, ceramic/electrolytic capacitors, DO-41/SOD-123 diodes, LEDs, HC49 crystal, fuse holder, headers, terminal block, NE555, LM358, ATmega328P, 74HC595, TO-92 transistors, TO-220 regulator, SOT-23 MOSFET, Arduino Nano and a tactile switch. Pad dimensions and pin types are nominal engineering defaults. They are not vendor-qualified production footprints; verify the actual manufacturer's package drawing and drill/annular-ring requirements before making boards. The Arduino Nano has 30 header pins, 2.54 mm vertical pitch and 15.24 mm row spacing. Internal electrical links within modules/switches are not implicitly generated; explicit schematic wiring is required.

`Project.demo()` is a fully wired and routed LED current limiter. The current supported checker finds no errors and the exporter creates its fabrication package. It is a validation fixture, not evidence that all possible circuits or fabrication processes have been qualified.

## Validation

`CoreModelTest` covers library identifier consistency, bottom mirroring/rotation, collinear/degenerate distances, same-coordinate tracks on different layers, via bridging, unfilled zone isolation, persistent net-name conflicts, history saved-state transitions and transaction isolation, 100-entry history bounds, complete codec round trips and malformed inputs, minimum ratsnest edge counts, normalized schematic endpoints and explicit physical-computation limits. Java 11 `javac` compilation and JUnit 4 execution pass.

Remaining engineering work includes vendor-specific library qualification, intrinsic internal pin groups, custom symbols/footprints and library editing, bus/hierarchical schematic junction semantics, obstacle-aware interactive routing, verified copper-zone filling, multilayer stackup rules, native format interchange and independent CAM validation of fabrication output. None of these are represented as completed features by the core API.

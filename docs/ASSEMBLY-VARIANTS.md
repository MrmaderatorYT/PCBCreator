# Assembly variants and procurement

Every variant uses one physical board: stable component/pad identities, footprint, pin map, holes,
routes and poured copper remain unchanged. A variant defines only fit, value, manufacturer, MPN,
supplier, supplier part number and assembly notes. Alternate packages/pin mappings are outside this
model and cannot be submitted as a silently ignored override.

The base assembly lives in Component. Project.variants contains named stable-ID options with
per-component rows. A null field inherits base; an authored empty string deliberately clears a
text field. False is an authored DNP choice. A row with all fields inherited is removed. Names are
unique after trim/case folding and the base name is reserved. At most64 variants and10000 combined
override rows are accepted; component, object, Unicode/text and8MiB persistence limits also apply.

Assembly.resolve returns immutable sorted effective items. It rejects a missing/unknown selection.
Assembly.simulationProject creates a detached electrical projection using the effective fit/value;
unfitted device stamps are omitted, while physical net assignments remain. Procurement data never
serves as an unvalidated active-device/SPICE model. The passive SPICE exporter omits DNP devices;
fitted devices without a supported model still fail explicitly.

AssemblyController owns native drafts behind a small Host boundary. Each save is one EditorSession
transaction and validates its opening document revision. Native checkboxes specify whether each
field is authored; disabling a checkbox restores inheritance. Selection is navigation state, stored
per project and retained across configuration changes; it is shown in the workspace status. It is
not a document/history mutation. Component deletion removes associated rows, and duplication copies
all explicit rows with new component identity in the same transaction. Undo restores choices.

AssemblyExporter creates BOM.csv, placement.csv, assembly-manifest.json and top/bottom assembly SVGs.
The BOM groups complete procurement/fit data and includes explicit DNP rows. Quantity is the count
of references; DNP quantities are not fitted. Placement contains fitted components only, in mm from
the board coordinate field's bottom-left origin, viewed from top, with counter-clockwise rotations
and an explicit Side column. Confirm the assembler's bottom-side angle convention. CSV quotes all
fields and neutralizes spreadsheet formula prefixes even following leading whitespace. The JSON
manifest retains raw authored/effective text and the exact selected identity.

ManufacturingExporter.export(project, variantId) keeps every CAM byte physical and adds the selected
assembly outputs. The one-argument export and BOM methods explicitly select Base. The workspace
captures the selection before queued export so later navigation cannot change that output.
Fabrication still requires the supported ERC/DRC checks, including all DNP physical copper.

The SVGs show actual pad shapes, pin1 marks, drilled openings and exact board/cutout material. Bottom
view mirrors X while keeping labels readable. DNP pads remain with gray geometry and a red cross.
No body/courtyard outlines are invented. The viewBox includes off-board draft geometry and bounded
label extents. At most100000 repeated pads and4Mi characters per drawing are rendered; cancellation,
XML1.0 code points and UTF8/archive budgets are enforced. Native application display uses transient
effective items; selection must never replace the physical Project.

## Evidence

The current combined core has282 passing regressions including inheritance/explicit empty, codec
type rejection, stable IDs, history/copy isolation, formula fields, DNP simulation, XML Unicode,
pad budgets, out-of-board bounds and exact CAM-byte equality. Independent Python CSV/JSON/XML
interpretation checked four fixtures and27 CAM files without Gerbonara syntax warnings. The81-file
previous manufacturing regression also passed against the combined source. Dated tool/source
fingerprints are in assembly-independent-validation.txt and manufacturing-parser-validation.txt.

Use tools/run-assembly-validation.py with validation-requirements.txt and a Java11+ JDK. The runner
compiles current source, verifies hashes before/after, and saves fixtures/source evidence. Render
fixtures with tools/render-assembly-fixtures.cjs and Sharp for visual inspection; four checked PNGs
and renderer/source/output hashes are retained in that run folder. Native controller and display
qualification are tracked separately; successful core/CAM checks do not establish device behavior.
Native KiCad serialization of fit/procurement/variants remains a separately qualified integration.

## Exact BOM reference identities

The 400-test checkpoint adds `ReferenceListJSON` to BOM.csv. `References` remains the readable, spreadsheet-safe display. Machine consumers use the JSON array because authored references can contain spaces, tabs, line breaks, quotes or Unicode. The array preserves their exact order and values; `Quantity` equals its size. Two regressions and an independent CSV/JSON interpretation cover grouped whitespace, punctuation, formula-like references and DNP. This field is additive and does not alter fit, procurement grouping or placement geometry.

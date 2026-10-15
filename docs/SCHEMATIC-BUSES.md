# Explicit schematic buses

This core extension represents electrical bundles as ordered scalar members. Drawing strokes and
entry anchors carry no connection identity. `Connectivity.rebuild` joins typed member nodes only
through their LOCAL/GLOBAL aliases, explicit `BusTap` terminals and complete `BusBinding` pairs.
The drawing name is display metadata and cannot join nets by itself. Crossing bus lines remain
independent. This follows the same explicit endpoint rule as selected wire junctions.

## Aggregate API

- `Project.buses`: `SchematicBus.id`, `sheetId`, display `name`, ordered `members`, drawing `points`.
- `BusMember`: globally unique stable `id`, scalar `name`, `scope` (LOCAL or GLOBAL), derived `net`.
- `Project.busTaps`: `BusTap.id`, `busId`, `memberId`, either `componentId` + numbered `pin` or
  `junctionId`; drawing `x`,`y` must lie on the selected bundle's own polyline.
- `Project.busBindings`: `BusBinding.id`, `name`, `parentBusId`, `childBusId`, `direction`, ordered
  `MemberPair` entries with explicit `parentMemberId` and `childMemberId`.
- `BusTopology.Index`: per-operation unmodifiable lookup maps; referenced model objects belong to
  the caller's detached project. Discard the index when that project's revision changes.
- `BusTopology.range("DATA[7..0]", sheetId, scope)` expands `DATA7` ... `DATA0` in that exact order.
  `alias(name, sheetId, scope, scalarNames)` makes an explicit expanded list. Both return fresh IDs;
  the caller supplies drawing points before committing through `EditorSession.edit`.
- `BusTopology.renameMember` follows the selected member's scope. Matching LOCAL labels/members
  rename on one page, matching GLOBAL labels/members rename across the tree. A repeated name in
  any affected bundle fails before mutation. Wire-inspector renames recognize bus owners too.

Member IDs survive reordering; taps and bindings address IDs, never list indices. A binding needs
an equal-width bundle on the direct child page, a complete bijection and an allowed direction
(input/output/bidirectional/passive). It cannot skip an ancestor, connect sibling pages or guess a
mapping from position. Different member names across an explicit hierarchical link are allowed.
Identical LOCAL scalar names on different pages remain separate unless explicitly bound. Identical
GLOBAL scalar names connect throughout the project, just as ordinary global net ports do.

Width is 1..256. Range indices are canonical non-negative integers 0..65535; leading zeros,
negative values, recursive expressions and oversized ranges fail. Alias names and scalar names
follow existing bounded project text validation. Names cannot repeat within one bundle, including
members with different scopes. Bundle/member/tap/binding IDs share the aggregate's global ID set.
Every member and pair counts against the 10,000-object budget; all drawing vertices count against
200,000 polyline points. Tap anchors use a per-operation STRtree with a bounded exact-contact
work limit. This avoids scanning every bus segment for each tap.

## Persistence, history and checks

The version-1 JSON extension has optional `buses`, `busTaps` and `busBindings` arrays; their absence
preserves older projects. Every new object's fields are type-checked, required fields are required,
and unknown fields are rejected rather than silently lost. Decoding runs structural validation,
connectivity rebuild and validation again. Member scopes, IDs, order, drawing points, associations,
interface pairs and derived net names participate in deep copy, exact content comparison,
conservative retained-heap accounting and serialization bounds. One edit makes one undo step.

Existing junction merge commands migrate tapped junction IDs together with wire/net-port/interface
attachments. A bus tap contributes to the junction attachment degree. Untapped and unbound members
produce `UNUSED_BUS_MEMBER` warnings; ordinary pin-type ERC and contradictory alias errors use the
same resolved scalar nets as the rest of the schematic. Member previous assignments participate in
unambiguous copper remapping; a split does not guess ownership for copper. Schematic SVG shows each
page separately, bus names/widths, typed tap markers and interface information.

## Native KiCad export

Use `KiCadExporter.schematicDocuments(Project)` and retain all fixed filenames. Single-page
`schematic(Project)` delegates bus projects to this writer; it rejects a sheet tree, preventing
accidental loss of child files. The native output contains real `bus_alias`, `bus`, `bus_entry`
objects and LOCAL group bus labels. Unprefixed alias groups preserve scalar member names. Every
member retains a separate scalar LOCAL or GLOBAL label, so a mixed-scope bundle never turns local
members into global nets. Private alias names are unique across the project and cannot shadow an
existing member/net/interface alias. The authored drawing name is also emitted as graphical text.

Export operates on a detached scalar projection: each member gets an isolated named seed terminal;
each tap attaches the original scalar name/scope to its exact source endpoint and a safe native
entry end. Every explicit parent/child pair becomes one native scalar sheet pin and matching child
hierarchical label. This scalar expansion preserves arbitrary member ordering and renaming without
assuming KiCad's bus-member positional matching. Source components, pins, wires and junctions keep
their original identities and geometry; embedded symbols and instance paths follow the existing
self-contained hierarchy writer. Before document emission, the projection must retain every
original pin/junction assignment and every member's exact internal net identity. Native label/path
and scalar-contact checks then run for the whole tree. Internal hashed LOCAL net IDs may have
KiCad's human-readable sheet-path net names; their electrical partitions and scopes are preserved.

Unsupported cases fail atomically with a specific diagnostic: scalar members containing KiCad bus
syntax/whitespace; native LOCAL/GLOBAL/interface name collisions; ambiguous physical path names;
bus drawing contact with scalar pin/junction/wire vertices; two independent bus drawings touching
at an endpoint; no isolated entry position; coordinates outside native bounds; zero-length native
bus segments; bounded contact-proof work exhaustion; or a scalar projection exceeding the existing
aggregate budget. A valid very large bus project may therefore need simplification before native
export. No partially returned map or original-project mutation occurs. The project JSON retains the
full model. Proprietary Altium formats and general KiCad schematic/bus import remain unsupported.

## Independent verification

`SchematicBusTest` contains 22 behavior regressions covering ranges, scope, ordered IDs, explicit
mapping, width/stale-reference/repeated-name/repeated-pair/object budgets, rename failure atomicity,
selected-wire scope, junction merge/undo, strict codec/copy/history, unused-member ERC, SVG and native
export refusal. All 202 core tests passed against the isolated baseline (180 existing + 22 new). A narrow merge
onto the current outline-enabled stage passed all 231 tests (209 existing + 22 new), with
the integrator applied twice to prove idempotence.

`tools/validate-kicad-buses.py` consumes persisted fixtures and imports no PCBCreator implementation.
It independently reconstructs geometric scalar contacts, LOCAL/GLOBAL aliases and parent/child
edges, then compares exact pin/member electrical partitions. Raw S-expression checks verify all
ordered alias definitions, original bus spans/entry anchors, member scalar-label kinds and one
native interface per explicit pair. Gerbonara 1.5.0 lacks a `bus_alias` schema and mishandles some
bare numeric-leading UUID tokens: its in-memory input removes only separately checked alias
metadata and quotes UUID tokens. Original exported files are never rewritten. The official native
CLI reads those exact originals, validating actual electrical pin partitions, page counts,
unique physical net names, symbol instance paths and PCB footprint links.

The six fixtures cover descending ranges, mixed LOCAL/GLOBAL members, explicit hierarchy,
reordered mappings, unrelated graphic crossings and untapped bindings: 12 pages, 26 original pins,
26 ordered members and 8 explicit pairs. All parser and native pin partitions matched KiCad 10.0.6.
Untapped members have no component nodes in KiCad's XML netlist; their complete member/interface
graph is checked by the independent parser, while native XML proves original pins remain separate.
This is graph evidence for the supported writer, not a claim of complete KiCad/Altium parity or
an inference from syntax parsing alone.

Validation command (local verified CLI, isolated configuration set by the validator):

```sh
.pcbcreator-recovery/tool-venv/bin/python tools/validate-kicad-buses.py \
  .pcbcreator-recovery/bus-fixtures --kicad-cli \
  .pcbcreator-recovery/tools/kicad-image/KiCad/KiCad.app/Contents/MacOS/kicad-cli
```

Native validation uses the officially downloaded and notarized KiCad 10.0.6 tool only; it is not
embedded in the application. Its archive SHA-256 is
`ef4dcd4278c46d3efcd28c8db273d5957d68efda028f6bf79b4811fc5302dc68`; tool provenance, license and exact
fixture/source hashes are retained in `.pcbcreator-recovery/tools/kicad-validation-provenance.json`
and `.pcbcreator-recovery/bus-check/fixture-sha256.json`.

Primary references: [KiCad 10 schematic bus semantics](https://docs.kicad.org/10.0/en/eeschema/eeschema.html#buses),
[official S-expression schematic format](https://dev-docs.kicad.org/en/file-formats/sexpr-schematic/),
and [official 10.0.6 bus-alias parser specification](https://github.com/KiCad/kicad-source-mirror/blob/10.0.6/eeschema/sch_io/kicad_sexpr/sch_io_kicad_sexpr_parser.cpp#L4748).

# KiCad assembly interoperability design

This tranche adds fit/procurement and named assembly variants to the existing KiCad schematic and
PCB writers/importer. The baseline is the root's stable combined 281-test Java core. MainActivity,
Canvas and the assembly domain model remain owned by the root. Connections, footprints, pads,
tracks, vias, zone fills and board outlines retain their existing identities and geometry.

## Native representation

Base fitting maps to KiCad DNP attributes while physical pads and logical terminals remain present.
Manufacturer, MPN, supplier, supplier part number and assembly notes become hidden native properties;
field names are fixed and language-neutral. The native representation stores authored strings,
including Unicode, escaped quotes, tabs, newlines and explicit empty values. It never substitutes a
component or changes footprint/pin geometry.

KiCad 10.0.6 stores PCB variant names/descriptions in a top-level `variants` section and each
footprint's DNP/field overrides in a `variant` section. The parser initializes unspecified attributes
from the base footprint. Supported fields map to Value and the same fixed procurement properties.
[Native PCB parser](https://github.com/KiCad/kicad-source-mirror/blob/10.0.6/pcbnew/pcb_io/kicad_sexpr/pcb_io_kicad_sexpr_parser.cpp#L478),
[native PCB writer](https://github.com/KiCad/kicad-source-mirror/blob/10.0.6/pcbnew/pcb_io/kicad_sexpr/pcb_io_kicad_sexpr.cpp#L1351).

Schematic variants belong to a symbol's exact `instances/project/path` record. Each override is
associated with the same complete instance path used by the existing hierarchy and PCB links.
Project settings hold the complete variant roster and descriptions in `schematic.variants`, allowing
named variants with no differing rows to remain selectable. SCH and PCB documents must receive
consistent project settings, even when bus projection adds scalar virtual endpoints.
[Native schematic writer](https://github.com/KiCad/kicad-source-mirror/blob/10.0.6/eeschema/sch_io/kicad_sexpr/sch_io_kicad_sexpr.cpp#L879),
[project settings](https://github.com/KiCad/kicad-source-mirror/blob/10.0.6/eeschema/schematic_settings.cpp#L266).

Files using new variant syntax declare the verified KiCad 10 format version and canonical modern
layer ordinals. Existing documents with no new assembly features keep their compatibility path.
A standalone schematic cannot retain the full named roster/description without project settings;
it must return a precise bundle-required diagnostic instead of dropping data.

## Import and authored round trip

Native PCB import resolves overrides against actual footprint/component references and preserves
supported fit/procurement data, named variants and supported override fields. Duplicate variant,
field or footprint identities, stale references, contradictory attributes, oversized values and
unsupported footprint/geometry or exclusion semantics fail explicitly. The existing importer
continues to describe its generic symbol/display adaptations; assembly data is never discarded.

Native KiCad writers deliberately prune differential-free rows and fields equal to the base.
Consequently, native re-saving cannot preserve every authored null/inherit versus explicit empty or
equal override, stable PCBCreator variant ID, or the original explicit bus/hierarchy drawing graph.
An exact authored round trip therefore uses a complete project bundle with the ordinary native
files, a strict ProjectCodec source companion and a versioned SHA-256 manifest binding every file.
The reader validates the complete file set, text/size budgets, every digest and source structure
before returning the fresh authored source project. Edited, missing, extra or contradictory files
reject exact restoration with an actionable diagnostic; no stale source is silently applied to an
edited native design. A reviewed native PCB import is a separate supported path.
[Native persistence regression](https://github.com/KiCad/kicad-source-mirror/blob/10.0.6/qa/tests/eeschema/test_issue24858_variant_persistence.cpp).

## Verification contract

Core tests cover fitted and DNP bases, per-variant overrides, null/inherit and explicit empty/equal
values, no-override named variants, independent sheet paths, Unicode, deterministic output, strict
native parse/import, unsupported attribute refusal, provenance tampering and exact source round trip.
The official portable KiCad CLI 10.0.6 reads original generated files in an isolated config/output
folder. Base and named-variant BOM/position output is compared by reference with Assembly.resolve;
DNP masks and effective procurement/value fields must agree. Independent parsed native records and
netlist partitions prove that pin/copper ownership is unchanged across all assembly selections.
Syntax parsing alone does not qualify variant interoperability. Version/commands/fixture/source
hashes and native logs accompany the final handoff.

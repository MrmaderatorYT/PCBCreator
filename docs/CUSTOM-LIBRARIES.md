# Project-authored symbols and footprints

`Project.customParts` stores immutable `Part` definitions inside each design. `Project.part(id)` resolves a built-in or embedded definition; built-ins retain their original identity. `Project.allParts()` and `Project.searchParts(query)` return immutable snapshots for library browsing. Copying a project copies the custom-definition list while safely sharing the immutable definitions. Every core geometry, connectivity, DRC, routing, BOM, manufacturing, SVG and KiCad consumer resolves definitions against its project.

`PartValidator.validate(part)` checks authored definitions before they enter the document. Custom identifiers start with `custom_`, contain safe ASCII identifier characters, and are at most 128 characters. Each project allows at most 128 authored parts; each part contains 1–128 pins and exactly matching pad numbers. Duplicate identifiers or terminal numbers, unsupported electrical types, unknown dimensions, nonfinite coordinates, malformed Unicode and drills equal to or wider than a pad are rejected. Relative coordinates are limited to ±1000 mm; body and pad dimensions are 0.01–1000 mm. Reference prefixes start with a letter and contain at most 16 letters/digits. `PartValidator.electricalTypes()` exposes the supported immutable type set.

Symbol pins contain a number, name, electrical type and relative X/Y terminal position. Footprint pads contain the matching number, relative X/Y, width, height, drill and a round-shape flag. A round pad with equal dimensions is circular; one with unequal dimensions is obround. A nonround pad is rectangular. A positive drill creates a circular plated through hole; zero creates an SMD pad on the placed component's side. Mechanical NPTHs are board `Hole` objects. This model supports one pad per pin and generic horizontal symbol pin lines; it does not yet represent multiple pads with one number, slotted pads, independently rotated pads, custom pad polygons, courtyard layers or arbitrary symbol drawing primitives.

`PartCodec.encode(part)` and `PartCodec.decode(json)` exchange a standalone, data-only `.pcbpart` document:

```json
{
  "version": 1,
  "part": {
    "id": "custom_sensor",
    "name": "Sensor header",
    "category": "Connector",
    "prefix": "J",
    "defaultValue": "Sensor",
    "width": 3,
    "height": 3,
    "pins": [{"number": "1", "name": "SIG", "type": "passive", "x": -6, "y": 0}],
    "pads": [{"number": "1", "x": 0, "y": 0, "width": 1.8, "height": 1.8, "drill": 0.8, "round": true}]
  }
}
```

The project v1 JSON format adds an optional `customParts` array containing the same part objects without individual version wrappers. The codec loads those definitions before validating placed components. Old v1 documents without this field remain readable, and empty custom libraries are omitted when saving. The shared JSON codec enforces an 8 MiB UTF-8 byte cap, bounded depth, node/string limits, numeric finiteness and duplicate-key rejection. Library imports contain no scripts or evaluated expressions.

Library changes belong in `EditorSession.edit`, just like geometry changes. Replacing a definition with a new immutable `Part` retains its ID. Removing a definition that is still used, or removing a pin number still referenced by a wire, rejects the transaction and preserves the previous document. Compatible geometry edits retain component references and numbered logical connections; rebuilding updates visible wire endpoints and recalculates routing. Changing pad geometry can create physical rule violations, so rerun DRC after editing the definition. The editor's structural no-op comparison, retained-memory budget and serialization bounds include every authored field.

Authoring a part does not supply an electrical simulation model. Custom parts categorized as connectors are inert terminals. Other custom parts require a supported model before circuit analysis; unsupported devices fail explicitly. Vendor package dimensions and electrical pin mappings remain the author's responsibility.

Tests cover standalone and embedded roundtrips without external library files, legacy v1 decoding, immutable lists and snapshot isolation, malformed imported geometry/types/numbers, duplicate definitions, failed removal rollback, history restoration of altered pad geometry, and an authored footprint used by connectivity, DRC, Gerber, BOM, SVG and KiCad export. Independent KiCad parser fixtures verify rotated bottom SMD and obround plated geometry from the authored definition.

# Native schematic workspace

## Page navigation

Open **Place → Schematic sheets**, or search for **Schematic sheets** in Commands. The implicit root page always exists. Select a row to open a page. **New child sheet** creates a child of the currently open page and opens it after a successful transaction. Long-press a page row to open, rename or remove it. Removal requires an empty page with no child pages, components, connections or interfaces. Validation leaves the existing document and history untouched.

New components are placed on the active schematic page and retain one physical footprint in the PCB document. Component cross-probing opens the component's page before focusing its position. Switching pages clears an unfinished drawing gesture. Each page has its own remembered viewport; the physical board has a separate viewport. View state survives configuration recreation, while undo/redo affects the electrical document. Undoing creation of the currently open page returns the view to the root.

## Explicit connections

The Wire tool accepts numbered component pins and explicit junctions as terminals. Tap the first terminal, optionally add orthogonal bends, then tap the destination terminal. Both terminals must belong to the same page. A failed transaction retains the wire draft. A successful wire is one undo step.

Use **Place → Explicit wire junction** to place a junction. A tap over a wire splits that wire into branches attached to one new electrical node; a tap over multiple wires explicitly joins those selected drawings. Ordinary visual crossings stay electrically separate until this operation is requested. The joining tolerance follows the grid and is capped at 1 mm. On a fine grid, use a precise intersection coordinate. A tap away from wires places a free junction that can later receive wires. Dragging a junction previews connected wire endpoints and commits its position once on release.

**Named net / power port** creates a global label: equal global names connect across pages. **Sheet-local net port** connects equal names only on its own page. Either label may attach to a component pin or junction. Local visible names remain readable in the schematic, while the physical board uses a deterministic generated identity so identically named signals on separate pages cannot silently short.

Select a port or wire, then open **Properties**. Port renaming preserves its scope. Wire renaming uses a local owner label on that wire's page when the net is local. A local name inherited from another page without an owner label on the current page must be edited on the owner page, or given an explicit local label first. A rejected name retains the input text and causes no undo entry. Valid renaming also updates physical track, via and zone assignments. An explicitly typed global `N$` name receives an authoritative global label instead of relying on a generated wire identity.

## Parent/child interfaces

Open **Place → Sheet interfaces** to create an explicit connection between a parent page and one of its direct children. Choose the child, interface name and direction, then select the parent's terminal and the child's terminal. Terminal selection first chooses a component and then a numbered pin, or chooses an existing junction. The final Apply commits the complete binding in one undo step. Equal interface names alone never connect separate page pairs.

The interface list can open either endpoint page or remove the binding. Removing the binding recomputes local identities and physical assignments through the standard connectivity transaction. Direction is interface metadata; current ERC uses the real component pin types and named-net conflicts. Bus expansion, multi-unit symbols and page placement of already connected component groups remain separate engineering work.

## Implementation boundaries

`SchematicController` owns native navigation and interface dialogs. Its `Host` supplies detached snapshots, executes validated edits and owns active page state. Dialogs own only their drafts; the controller never mutates the aggregate outside a host transaction. `BoardCanvas` owns drawing, hit testing, gesture previews and saved viewport state. `SchematicTopology.Index` resolves authoritative terminals, while `Connectivity` derives electrical identity.

`SchematicWorkflowTest` verifies actual Android dialogs, page creation/placement/recreation/undo, explicit junction and terminal wires, interface final-commit semantics, thermal property validation and local wire renaming. `BoardCanvasSheetTest` separately verifies drawing, selection, gestures and viewport isolation. Run these against the current debug APK and separately installed instrumentation APK. JVM tests cover malformed graphs, crossing semantics, hierarchy scope, limits and codec/history behavior.

## KiCad project export

Use **Export → KiCad project ZIP** for a complete root/child schematic tree and its physical board. Extract all files into one directory. Open `project.kicad_sch`; the companion PCB is `project.kicad_pcb`. Preserve these basenames and every generated child basename because native sheet instances and relative paths use them. A standalone schematic export remains available for a root-only project. The archive transport preflights flat filenames, strict UTF-8, a 16 MiB per-file budget, a 32 MiB total budget and at most 128 files; it streams text into the ZIP without one large UTF-8 byte allocation per document. Electrical correctness is checked by the exporter, rather than inferred from ZIP success.

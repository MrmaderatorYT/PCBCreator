# Native bus controller

`workspace.BusController` is a Java-only native Android controller. It reuses the existing
`SchematicController.Host` contract: detached `project()`, active `sheetId()`, one validated `edit`,
`activateSheet`, and `error`. The controller owns dialog drafts, while the host owns persistence,
revision refresh, connectivity and undo/redo. It does not edit MainActivity, Canvas or core APIs.

Public hooks are `showBuses()`, `manage(busId)`, `createBus()`, `createTap(busId)`,
`createBinding(parentBusId)`, `showMembers(busId)`, and `deleteBus(busId)`. The manager lists the
active page's bundles and provides sheet navigation, display-name editing, drawing translation,
ordered member management, tap management, parent/child interfaces and deletion.

Creation chooses a bounded scalar range or explicit comma-separated alias list, LOCAL/GLOBAL
scope and two drawing endpoints. The drawing name is independent display metadata. Drawing
translation preserves every polyline vertex and attached tap anchor; it never moves components
or chooses connections. Member operations preserve stable IDs when reordering. Rename follows
actual LOCAL/GLOBAL ownership, and the form explains the scope of the rename. Scope changes are
explicit. Adding members to a bound bundle requires removing the complete binding first rather
than guessing new pairs. Removing a member removes its taps and every complete width-dependent
binding in the same transaction. Removing a bus removes its taps and bindings atomically. Both
operations present counts for review and remain undoable. A bus cannot lose its last member except
through reviewed bus deletion.

A tap first selects one actual member ID. Its terminal picker chooses either a component on that
same page followed by one numbered pin, or one actual junction ID. It uses no nearest-geometry
inference. The final form shows the signal and chosen endpoint, accepts a bounded drawing anchor,
and submits exactly one transaction. Core validation verifies that the anchor lies on the bus,
that the member still belongs to it and that the selected endpoint still exists on the page.

A binding starts from the selected parent bus. Its child chooser includes only equal-width bundles
on direct child pages. After name and direction selection, the wizard asks for an explicit unused
child member ID for each stable parent member ID. The complete mapping review shows names and
scopes, allows metadata correction and can restart member selection. No net connection is committed
before the final Apply. Cancelling any step submits no edit. A missing/stale object, changed width,
invalid field or rejected Host transaction reports an error and retains the open form/review for
correction. All callback exceptions pass through Host.error. Coordinate drafts remain finite and
within the core bounds; alias text has a bounded maximum before list splitting.

## Root integration hooks

Extract the existing anonymous `SchematicController.Host` into a shared local/field; its methods
continue delegating to MainActivity's existing session/edit/activate/error implementation. Construct
both controllers with that same host:

```java
schematicController = new SchematicController(this, schematicHost);
busController = new BusController(this, schematicHost);
```

Add a native schematic action with the existing translated action helper:

```java
action(place, t("Schematic buses", "Шини схеми"), () -> busController.showBuses());
```

Canvas can call `manage(busId)` for a selected bus or `createTap(busId)` for a deliberate tap action.
It must pass the selected stable object ID. Terminal choice remains in this controller until a
canvas picker provides the same explicit typed endpoint contract. Rendering a crossing does not
submit a tap or binding. All root integration changes are intentionally left to the root owner.

## Verification

The unchanged production controller compiled as Java 11 against Android 37.0. Both debug and
instrumentation APKs assembled offline. Android lintDebug passed for this exact controller source;
there is no Kotlin production source or production task.

The final complete `BusControllerTest` class passed on Android 16 / API 36, emulator-5556:
`OK (14 tests)` in 38.4 seconds. Its Host uses a real EditorSession and the latest combined
assembly, bus, outline and layer core. All 281 core tests passed with no failures, errors or skips.
The native scenarios cover range correction, ordered GLOBAL alias creation, cancellation, typed
pin and junction taps, stale terminal refusal, reviewed member bijection, mapping cancellation,
atomic bus/member removal, reordering, LOCAL alias and wire-inspector rename, GLOBAL shared alias
rename, untapped member policy ownership, and rejected policy merge with retained native draft.

The integration checks assert actual stable IDs and electrical ownership. They verify that LOCAL
renames leave matching child-page aliases distinct, GLOBAL renames update shared owners, and
net classes, tracks, vias and zones migrate together. An untapped Default target cannot inherit an
assigned source's policy during an accidental merge. A junction's derived name moves before the
connectivity rebuild so a valid global rename remaps its class exactly once. Direct and EditorSession
regressions are in `BusNetClassIntegrationTest`; rejected edits retain exact encoded graph, maps and
copper, and successful one-edit operations restore the full source document on Undo.

Exact commands, fixture provenance, APK hashes, Java source hashes and the final device log are
retained in `build/bus-controller-proof` in the isolated implementation copy. Two small canonical
net fixes are supplied as separate exact patches and have already been applied to the root's core.
Controller sources are passed separately from MainActivity and Canvas integration; the latter
remain owned by the root. These Host-boundary tests establish the dialogs and transactions, while
the application's final integrated minified release flow is verified separately by the root.

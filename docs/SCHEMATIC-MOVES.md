# Reviewed schematic group transfers

`SchematicMoves.plan(project, selectedId, targetSheetId)` calculates a movable drawing closure
without changing the document. Selection may be a component, wire, junction or attached net
label. Components are indivisible: every pin's wire and port belongs to the same moving node.
Explicit wires connect these nodes. Matching source-page LOCAL labels add alias edges, so distant
branches transfer together; discovering another label on a newly included component recursively
extends that closure. Independent GLOBAL-labelled drawings stay on their pages because global
net identity survives a page change. Other pages never enter this drawing closure.

A plan exposes immutable document-ordered object IDs and counts, source/destination identities,
and the sorted names of matching LOCAL labels already on the destination. Those names are
explicit electrical joins, shown before final Apply. A transfer keeps every label's scope/name,
all schematic coordinates, component reference/pin identity and all PCB positions/rotation/side.
`Connectivity.rebuild` remaps source-local derived net identities to the destination and carries
tracks, vias and zones to the resolved physical net. Matching LOCAL names on a third page remain
separate. Transferred labels are not converted into GLOBAL labels.

Hierarchy interfaces have fixed parent/child sheets and numbered endpoints. A drawing node
attached to such an interface cannot move to another page without invalidating that relationship.
The planner names the blocking interface and asks for its removal or reassignment. A destination
alias join that introduces conflicting GLOBAL owners is also rejected before mutation.

`SchematicMoves.move(project, reviewedPlan)` prepares a detached candidate, recomputes closure and
destination aliases, validates it and rebuilds connectivity before publishing any fields. A stale
document revision, changed closure, endpoint, port scope/name or destination alias requires a new
review. Source object identities and copper geometric objects survive the publish. Put the one
move call inside `EditorSession.edit`; session copying, dirty state, persistence and one undo/redo
boundary then remain authoritative.

`SchematicController.moveSelection` uses its existing `Host`. The destination chooser is followed
by a bounded scrollable review containing counts and every destination LOCAL join name. Only
final Apply calls `Host.edit`, then activates the destination on success. Cancel and preflight
errors never edit or navigate. Rejected commits leave the review open through the existing
validated-dialog behavior. MainActivity command registration belongs to the host integration.

Eight JVM domain regressions pass: complete-component drawing closure, recursive LOCAL aliases,
GLOBAL isolation, immutable join review/copper remap, hierarchy rejection, atomic and stale-plan
failure, one-step undo/redo, and conflicting destination owners. Three native controller fixtures
compile for Android: final review/one edit, Cancel isolation and hierarchy preflight failure. Their
device execution is pending root integration/build and a separate emulator lease.

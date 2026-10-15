# Interactive routing and atomic simple-chain shove

The Java worker engine supports explicit 45-degree and 90-degree postures, first/last elbow preference, obstacle walk-around and bounded rerouting of obstructing simple copper polylines. A result is a complete proof-backed transaction or contains no geometry. It never publishes a partial shove, moves a component/via, changes an existing track's ID/width/layer/net, or substitutes a global width for the chosen net-class minimum.

## Controller contract

Use a detached canonical `EditorSession.project()` snapshot. `RoutingRequest` is immutable and includes net, active copper layer, width, grid, exact start/end Points, `Posture.FORTY_FIVE/NINETY`, `Elbow.FIRST/LAST` and `Mode.WALK_AROUND/SHOVE`. The convenience constructor generates a fresh track ID; the full constructor accepts a stable draft ID, optional `startTerminal`, and lower resource budgets. Native 45/90 labels map directly to the enums. This API routes a two-endpoint intent; the returned route may contain many generated bends. It does not reinterpret a user-authored many-click waypoint draft.

Resolve a snapped pad using `Connectivity.terminalKeyForPad(project, componentId, authoredPadNumber, physicalCentre, activeLayer)`. The helper selects matching authored number/centre/conductivity, rather than guessing a positional pad. PTH is available on every active layer; SMD only on its actual outer side. Missing/wrong-layer/ambiguous co-located matches fail explicitly. The returned physical ID is opaque to UI code. `viaTerminal(viaId)` and `trackTerminal(trackId, end)` name the other fixed anchors; no synthetic via is created. When a named startTerminal is supplied, its net, position and layer must match the request.

Call `InteractiveRouter.route(snapshot, request)` on the bounded worker. It returns READY, BLOCKED, UNSUPPORTED, CANCELLED, LIMIT or INVALID plus immutable issues and deterministic work counters. Failed results expose no partial tracks. `addedTracks()` and `replacementTracks()` return defensive copies. READY only follows final refill, final candidate guards and exact physical terminal preservation.

The UI should retain one active worker request and one replaceable queued cursor revision. Cancel/discard older generations. Before committing, check the existing editor revision/generation gate, then call `session.edit("Route", result::applyTo)`. applyTo compares the complete original content exactly through ProjectContent; hashes, revision numbers alone and equal ratsnest counts do not establish identity. It checks before applying any replacements/addition. A successful whole shove is one undo/redo action. Dispose source/result references when the gesture ends; do not collect old previews.

## Physical preservation

Connectivity.physicalSnapshot extracts the same exact layer-aware copper graph used by ratsnest, including verified JTS zone islands. Each physical pad instance, via and both endpoints of every pre-existing track receives an immutable stable terminal descriptor. Unassigned pads/copper are represented physically without inventing an empty-name logical ratsnest.

The final graph must contain every old terminal at the exact same position/net/layer/conductivity. Every source connected terminal group must map to a single final group. This comparison is linear in terminal count and stores representatives rather than a quadratic pair matrix. Additional same-net connections are permitted; foreign contacts are forbidden by clearance gates. Missing/stale/failed copper fill and exhausted/cancelled analysis cannot certify a result. Regressions prove that unchanged ratsnest count can conceal a lost interior-pad group, and that a foreign zone cut can sever a previously connected zone neck.

Stable pad IDs use the component ID and immutable footprint physical-pad index; the public lookup helper resolves that index by actual authored number/geometry. Track endpoints retain identity and exact coordinates when the internal polyline is replaced. Imported or edited footprint geometry changes invalidate the frozen result through exact ProjectContent comparison.

## Geometry and rules

Layers supplies the single active layer order and conductivity rules. NetRules supplies the complete explicit policy per net; foreign clearance is max of both net policies. BoardGeometry supplies exact finished-board material, including concave contours, cutouts and circular NPTH walls. Pad/stroke distances are the same rotated rectangular, circular and obround geometry used by existing analysis.

Analytic elbows and endpoint attachments preserve arbitrary exact off-grid coordinates while satisfying the selected posture. The grid supplies bounded A* search states, with a primitive decrease-key heap. No arbitrary angled last segment is appended. Every simplified final segment is checked again. Source copper/terminals remain unchanged in walk-around mode. Final guard validation sees all changed tracks together in the fully assembled candidate and its exact fresh fill.

Foreign filled pours are fixed routing obstacles. A same-net poured attachment to a track selected for shove is ambiguous and is explicitly unsupported. The worker does not silently ignore, flatten or certify failed zone geometry. It does not certify tuned lengths, differential pairs or impedance.

## Supported shove subset

A source shove component must be a simple same-layer, uniform-width, assigned-net chain with two fixed endpoint anchors. Multiple selected tracks are processed deterministically by stable ID. Every individual track ID and both endpoint coordinates remain fixed, including joints between track IDs. The worker reroutes each internal polyline around the new copper and previously accepted atomic peers. This supports single/multiple useful obstacles while making the terminal proof precise.

Branches, interior T contacts, overlaps, cycles, self-intersecting/overlapping polylines, mixed-width joints, interior pad/via attachments and own-pour ambiguity are rejected. Endpoint pads/vias stay fixed; an additional interior contact to the same endpoint anchor is still ambiguous. The algorithm performs one deterministic sequential reroute pass, with bounded analytic alternatives and A*; it does not recursively shove arbitrary branched topology or cascade modifications to unselected chains. If any selected polyline cannot retain both anchors the entire result fails. A blocked route does not auto-change posture, width, net class, layer or mode.

## Resource bounds

Per request: at most 32 displaced tracks, 4096 resulting vertices, 200000 grid cells and explored states, 2000000 charged search/obstacle geometry operations, 50000 indexed obstacle shapes and 200000 index entries. Options may lower these bounds but cannot exceed them. Retained source estimate is capped at 32 MiB. The exact physical graph preflights at most 50000 copper objects before expansion/allocation, independently of model heap: repeated footprints can otherwise expand a small source into a much larger graph. The graph's existing 2000000-operation budget remains enforced. Existing JTS fill and final candidate-guard budgets also apply independently; search counters are not represented as total wall-time or certification limits.

Cancellation is checked in search/index/topology loops and between fill/proof phases. Final guard/graph budget exceptions are non-committable. No global mutable project/fill/JTS cache is introduced. Request-local indexes and frontier arrays die with the worker; the existing exact bounded thread-local contour cache remains unchanged.

Seven checked fixture workloads ranged from 0 to 2485 explored states and 36 to 30995 charged search/obstacle work units. These deterministic counters are regression evidence for those inputs, not a latency promise for arbitrary boards. Core regressions include lower budget exhaustion and low-heap repeated-footprint graph expansion rejection.

## Verification — 2026-10-02

37 new meaningful core regressions plus the exact combined282 baseline: **319 tests PASS**, Java23 `--release11`, JTS1.20.0 and JUnit4.13.2. Regressions cover both postures/elbow flips, off-grid search, one/multiple shoves, source immutability, exact IDs/endpoints, topology rejections, assigned minima/pair maxima, through-layer paths and a 32-layer inner route, NPTH/concave/cutout detours, stale results, detached getters, cancellation/budgets, undo/redo and the physical partition counterexamples.

Independent Gerbonara1.5.0 parsed **65 core manufacturing files** from seven complete fabrication fixtures. It independently checks exact CAM track coordinates, nominal widths/postures, full class gap mathematics, unchanged old terminal anchors, layer roles, through obstacles and finished-board/cutout margins.

Official **KiCad10.0.6** exported all copper/outer masks/Edge.Cuts and ran DRC for all seven fixtures. Native proof requires **zero DRC errors and zero unconnected items**, including both shove postures. Gerbonara independently checked **37 native CAM files** against the same source geometry. Native library-footprint-link warnings are expected for embedded authored footprints outside installed global libraries; one fixed through-via obstacle also produces a native via-dangling warning. They are retained in complete reports and do not conceal errors. Source fixtures are never mutated by native tools: KiCad runs on isolated input copies, including any generated kicad_prl files.

Dated evidence, source/tool SHA-256 and all native command/output hashes are retained in the reports and build manifests. The current fixture source manifest is `build/interactive-routing-validation/checked-c0zh4uc2/source-manifest.json`; native manifest is `build/interactive-routing-native/checked-b5c5wnwf/manifest.json`. Primary native format references remain [KiCad PCB format](https://dev-docs.kicad.org/en/file-formats/sexpr-pcb/) and the [KiCad10 PCB editor manual](https://docs.kicad.org/10.0/en/pcbnew/pcbnew.html); actual CLI parsing, DRC and CAM export provide the checked semantic evidence.

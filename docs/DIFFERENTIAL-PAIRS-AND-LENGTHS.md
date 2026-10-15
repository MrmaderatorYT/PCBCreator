# Differential pairs and measured track lengths

This Java core adds authored differential-pair policies, joint 45°/90° routing, conservative physical centreline measurement and atomic length-tuning previews. It implements a bounded subset of the differential routing and length-tuning gap recorded in the architecture/release documents. It does not qualify impedance, propagation delay or a high-speed interface. The native controller and Android interaction qualification belong to the app integration; the evidence below is for the isolated core and exported geometry.

## Domain and persistence

`Project.differentialPairs` contains stable `DifferentialPair` objects. Each has a unique object `id`, display `name`, `positiveNet`, `negativeNet`, `width`, `gap`, `gapTolerance`, `skewTolerance`, `targetLength`, `lengthTolerance` and `maxFanoutLength`. All geometry and lengths use millimetres. `targetLength == 0` explicitly disables the target; a positive value applies to the complete measured path of **both** polarities. Skew is the absolute difference of those two complete paths. It includes terminal fanouts and any supported via traversal.

Each net belongs to at most one pair; polarity nets must be different, active canonical logical nets. Untapped derived bus members are active too. Local port display names are not substitutes for their canonical nets. An authored polarity cannot merge into an existing logical net. The common `NetRules` remap computes the complete pair remap before publishing any net-class, logical net or copper changes. Renames preserve pair identity; conflicts reject atomically.

Pair width must meet both effective net-class minima. `gap - gapTolerance` must meet the maximum clearance of the two net classes. This supports classes below Default when explicitly assigned. Removing an assignment can invalidate the authored pair; the policy is never silently weakened. The existing local drill and board-edge rules still apply to routing guards.

`Project.coupledRoutes` contains stable `CoupledRoute` objects with `pairId`, the positive/negative track IDs and inclusive vertex ranges `positiveFrom..positiveTo` and `negativeFrom..negativeTo`. Corresponding ranges have equal vertex counts. Segments inside those ranges are declared coupled. The rest of each referenced track is declared uncoupled terminal fanout. Track ownership is unique. The checker rejects routed pair copper without these records. The full-net sum of uncoupled planar length must fit `maxFanoutLength`; splitting it across several records cannot bypass the bound.

The version-1 JSON format accepts optional `differentialPairs` and `coupledRoutes` lists. Legacy projects without them remain valid. New objects have strict field sets and types, global unique object IDs, finite scalar bounds, deep copy, exact content equality and positive conservative serialized/history byte accounting. All authored fields and coupling ranges participate in undo/redo and stale-preview detection. A live policy change may make existing copper fail geometric DRC; it does not invent replacement copper.

## Routing and controller contract

`CoupledRouter.route(Project, PairRoutingRequest)` generates both paths from **one** authored centreline spine. It offsets the spine by `±(width + gap)/2`, intersects adjacent offset lines at mitred corners and analytically attaches the four physical terminals with the selected 45°/90° elbow. Neither net is searched, committed or accepted separately. `CoupledRouter.direct(...)` is a small endpoint convenience: it chooses one analytic midpoint spine and uses the same joint proof pipeline. It is not an obstacle search.

`PairRoutingRequest` is immutable and contains the pair ID, stable copper layer ID, 2..256 copied spine vertices, four opaque physical terminal IDs, `RoutingRequest.Posture`, `RoutingRequest.Elbow` and a side choice. The extended constructor accepts stable positive/negative track IDs and route ID for reproducible requests. The shorter constructor allocates those IDs once. A repeated computation of the same request produces the same geometry; cancellation or failure publishes no track or coupling metadata.

Use the existing `Connectivity.terminalKeyForPad(project, componentId, padNumber, centre, layer)` helper to resolve a clicked physical pad, including duplicate-number pads, rather than guessing a list position or reconstructing an opaque terminal key. Terminal net and layer must match the requested polarity/layer. Through-hole pads can anchor an inner-layer pair. The pair router does not synthesize vias or change layers.

The `positiveLeft` name describes the mathematical offset normal `(-dy, dx)`. Model coordinates have positive Y down: on a horizontal spine from smaller X to larger X, `true` places positive copper at larger Y. A UI should show **Swap sides** and render the actual preview instead of interpreting this boolean as screen-left. `LengthTuningRequest.left` uses the same numeric normal convention for bump direction.

`CopperEditResult` exposes `status`, immutable `issues`, measured `lengths`, optional `coupling`, defensive `addedTracks()`, `replacementTracks()` and `coupledRoutes()`. Only `ready()` results can be applied. `applyTo(Project)` first compares the complete frozen source content with the candidate project, then publishes both copper paths and coupling metadata. Results from any older document revision reject before mutation. Apply through one existing editor transaction:

```java
Project snapshot = editor.project();
// Compute on a worker using the app's bounded analysis/revision gate.
CopperEditResult preview = CoupledRouter.route(snapshot, request);
// Display both defensive track previews and measured lengths together.
if (preview.ready()) {
    editor.edit("Route differential pair", preview::applyTo);
}
```

The controller should expose the pair/polarities, copper layer, 45°/90° posture, elbow, side swap and authored spine or four-terminal intent. It should keep a failed result non-committable and display the reported unsupported topology or violated bound. Cancelling the worker interrupts computation; generation, finite geometry comparisons, connectivity and refill phases observe cancellation. This tranche adds no emulator automation or UI source.

## Exact geometry and atomic safety

Corresponding finite coupled segments must be parallel, point in the same direction, retain one polarity side and have a nonzero parallel overlap. Their edge-to-edge perpendicular gap must lie inside the authored tolerance. Every positive coupled segment is also compared with **every** negative coupled segment by exact finite segment distance and swept stroke width. This covers mitred corners and non-adjacent self-approaches; the guarantee does not rely on sampled points. Same-polarity reversal, collapsed short offsets and swept copper shortcuts reject.

One complete candidate contains both paths before checking either. `CopperEditProof` validates its structure, refills the source and candidate, runs `RoutingGuard` against the assembled candidate with effective `NetRules` and actual `BoardGeometry`, verifies every coupling range and rebuilds the physical graph. Every old pad/via terminal identity, net and previously connected terminal partition must survive. A new requested connection may join old partitions; an old connection may never be removed. The regression with a foreign-net pair cutting an existing poured neck proves this guard rejects despite unchanged logical nets and a valid candidate fill. The preview returns no partial copper.

This initial pair router supports one copper layer, ordinary mitred 45°/90° polylines and analytic terminal fanouts. It rejects reversing/collapsed offsets, unsupported anchor ownership, obstacle collisions, board voids and insufficient clearance. There is no paired shove, automatic obstacle detour, curved/rounded differential corner, paired via synthesis or blind/buried transition. Such requests must be redesigned or reported as unsupported.

## Physical centreline measurement

`TrackLengths.measure(project, startTerminal, endTerminal, currentFill)` returns `net`, terminal IDs, `planarLength`, `viaLength`, total `length`, contributing track IDs and charged work. It constructs the complete same-net graph from track centreline segments and centred pad/via ports. The graph must be one connected, acyclic, unbranched chain between the requested physical terminals. All copper on that net must participate. Extra disconnected tracks, a third branch, loops, overlapping rays, interior/off-centre pad or via contacts, a shortcut between non-adjacent swept strokes or an ambiguous anchor do not receive an invented certified length. Any same-net poured zone makes this conservative metrology unsupported.

Planar length is the Euclidean sum of authored centreline segments, not a Manhattan estimate or shortest path through broad copper. For a through via with exactly two actually used layers, the vertical contribution is the distance between those layers' physical copper centres. `TrackLengths.copperCentreZ(project, layerId)` uses cumulative authored copper/dielectric thickness. A nominal legacy two-layer board uses a 1.6 mm stack and 35 µm copper; its Top-to-Bottom copper-centre contribution is 1.565 mm. Top-to-inner traversal counts only that used distance, even though the barrel physically continues to Bottom. A via with more than two used layer ports, a via transition selected as an ambiguous endpoint, or a PTH pad serving as a layer transition rejects. PTH pads remain supported as ordinary endpoints on one used layer.

This convention excludes die/package/internal-pad delay and any electrical material velocity. It is a physical geometric measurement, with no impedance or timing certification.

## Tuning

`LengthTuner.tune(Project, LengthTuningRequest)` replaces one selected straight segment with one analytic bump. It preserves the original track ID and both segment endpoints. The request names the full-path terminals, selected track/segment, positive target, tolerance, amplitude bound, 45°/90° posture and bump side. A 90° bump adds twice its amplitude. A 45° bump uses analytic diagonal legs, and rejects targets that cannot fit the available straight span. Shortening and automatic multi-bump obstacle fitting are unsupported.

The complete candidate is refilled and checked against board material, all foreign copper, effective rules and every old terminal partition. Its entire unique physical path is then measured again. It becomes committable only when the actual final length is within the requested tolerance. A copper shortcut can keep a ratsnest connected but alter the path; the tuner rejects this case explicitly.

An independent member of a declared coupled span cannot be tuned with the single-track API. `LengthTuner.tunePair(...)` currently accepts one straight complete coupled span with normal-aligned paired endpoints. It builds one common meander and regenerates both offset paths, preserves fanout boundaries and track identities, then requires both complete measured lengths to meet the requested target and authored pair target/skew. Existing unequal fanouts that prevent both targets from being reached reject; the method does not claim skew compensation. Single-track tuning in an explicitly uncoupled fanout updates the persisted ranges and must still satisfy the whole pair policy.

## KiCad and fabrication boundary

Manufacturing export invokes the existing full geometric checker. Routed pair violations block fabrication. The package includes `differential-pairs.json`, authored coupling/fanout ranges and independently recomputed full planar/via lengths and skew. Its metadata states the physical copper-centre convention and native via-length boundary. CAM, SVG and KiCad copper all come from the same persisted track geometry.

Authored native pair policies require the complete `KiCadExporter.pcbDocuments` bundle: `project.kicad_pcb`, `project.kicad_pro` and `project.kicad_dru`. Standalone PCB export rejects loss of these policies. Native recognition requires matching `+/-` or `P/N` suffixes with a common nonempty stem; arbitrary internal pair names remain supported but cannot be silently exported as native recognized pairs. The official [KiCad 10 PCB manual](https://docs.kicad.org/10.0/en/pcbnew/pcbnew.html) describes that recognition, coupled gap checks and net length/skew rules.

Real native groups contain only the declared coupled segment UUIDs. Gap bounds use `A.memberOfGroup(...)`, while exact width, full-net target and skew rules apply to both complete nets. This preserves the intentional distinction between coupled copper and wider terminal fanout. On bundle import every declared segment must still match native net, layer, width and endpoint geometry; native UUIDs must resolve to that geometry; group identities/membership, companion rules and policy metadata must agree. Changed copper, dropped groups or unknown rule edits reject rather than reusing stale provenance. Native editing remains possible, but arbitrary edited differential geometry is not certified for import by this conservative subset. The official [PCB file-format documentation](https://dev-docs.kicad.org/en/file-formats/sexpr-pcb/) specifies native group records.

KiCad's uncoupled scalar counts unmatched parallel projection at mitred bends. PCBCreator's `maxFanoutLength` counts declared uncoupled terminal paths. The native budget therefore adds an explicit geometry-derived `bendProjectionAllowance`, persisted with `nativeMaxUncoupled` and verified on import. It is `max(total positive coupled length, total negative coupled length) - total corresponding finite parallel overlap`, clamped to zero. The core and independent CAM checker still enforce the original full-net fanout bound. A native zero-fanout 90° corner fixture needs 1.2000 mm of this allowance; both 45°/90° zero-fanout cases pass without changing the authored limit. This translation follows the documented native coupling behavior and was checked against the primary [KiCad 10 coupling provider](https://gitlab.com/kicad/code/kicad/-/raw/10.0/pcbnew/drc/drc_test_provider_diff_pair_coupling.cpp).

The native via-length scalar is a separate convention. In the recorded four-layer Top-to-Bottom fixture, independently measured copper-centre length is **26.565000 mm**, while KiCad 10.0.6 DRC reports **26.6000 mm**. Via-bearing authored pair native length/skew policy export therefore rejects explicitly. General single-net via metrology and CAM export remain available. A through-hole pad used only as an inner-layer endpoint is not this ambiguity and is independently qualified. No tolerance is enlarged to conceal the convention difference.

## Bounds and evidence

There are at most 128 authored pairs, 512 coupled route records, 256 vertices per coupled span and 4096 aggregate positive coupled vertices. Complete metrology limits each net to 2048 segments, 4096 physical anchors and 2,000,000 charged operations. Aggregate pair measurement work has the same 2,000,000 bound. Existing physical graph limits are 50,000 copper objects and 2,000,000 operations. Retained source and candidate estimates are limited to 32 MiB each; tuning amplitude is at most 1000 mm. Native grouping recovery limits coordinates/segment matches and all text exports remain bounded. There is no global mutable routing or measurement cache; all proof objects belong to the request. Existing bounded board-contour cache semantics are unchanged.

The isolated baseline is combined core 339. It adds **48 meaningful tests**; the full isolated suite has **387 passing tests** under Java 23 compiling Java 11 bytecode with JTS 1.20.0/JUnit 4.13.2. The tests cover joint offsets, finite corners/shortcuts, fanout accounting, class policy conflicts, strict persistence and undo, stale/cancelled previews, full-path single/joint tuning, board cutouts, old poured partitions, via traversal ambiguity, native grouping/policy protection and fabrication gating. This is not an Android performance claim.

Thirteen fabrication fixtures cover both postures, straight pairs, mitred bends with zero authored fanout, actual terminal fanout, joint/single tuning, a pair below Default using an explicit class, inner-layer PTH endpoints, full and partial through-via traversal. Gerbonara independently parses **123 core CAM files** and **71 native CAM files** without syntax warnings, reconstructs actual exported stroke graphs, computes finite swept spacing and physical lengths, verifies posture/effective rules/stack roles and checks the unchanged terminals. The comparison permits 2 nm coordinate quantization, 1 nm width quantization and 30 nm accumulated numerical comparison tolerance for exported CAM; API target tolerances are separately checked at full precision, including 1 nm request tolerance in fixtures. These export comparison tolerances are not manufacturing precision guarantees.

All 13 native KiCad 10.0.6 fixtures have zero DRC errors and zero unconnected terminals. Four native negative fixtures prove detection of moved coupled gap, skew, target length and exact width violations while retaining group membership. A separate negative length rule records the via-convention difference. The dated core/CAM/native reports and source/fixture/output SHA-256 manifests accompany the tranche. Rerun them after combining with other core changes; this proof does not certify a later integrated APK/AAB.

Reproduction tools are development-only and do not add Python, Gerbonara or KiCad to the Android runtime:

```text
python tools/run-differential-routing-core-validation.py --java-home <JDK>
python tools/run-differential-routing-fixtures.py --java-home <JDK>
python tools/validate-differential-routing.py <generated-fixtures>
python tools/run-differential-routing-native-validation.py --fixtures <generated-fixtures> --kicad-cli <verified-KiCad-10.0.6-CLI>
```

The immutable request/result boundary, shared proof service and single editor transaction keep numerical policy, copper geometry, UI previews and history separate. `PairRules`, `PairCodec`, `PairContent`, `PairAnalysis` and the native adapter each own one part of the contract. This preserves the existing pure-Java core/app split and makes unsupported behavior reviewable before any copper is committed.

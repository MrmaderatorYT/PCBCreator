# Manual copper and mechanical placement guard

`RoutingGuard.validateTrack(Project, Track)`, `validateVia(Project, Via)`, and
`validateHole(Project, Hole)` return candidate-only error diagnostics. Supply a
canonical project snapshot with resolved pin nets. Validation does not mutate the
project, rebuild connectivity, compute a ratsnest, or compare every existing pair.
The existing object with the candidate's ID is excluded, allowing the API to check
either a detached replacement or an object already added to the candidate project.

For a layer transition, add the track and via to the same detached transaction,
validate both against that project, and reject the complete transaction if either
report contains an error. The proposed peers see each other, while their own IDs
remain excluded. UI callers perform routing validation on a worker and accept the
result only if the project revision still matches.

The guard uses actual round-ended track widths, circular via copper, exact
rotated/mirrored rectangular or obround pads, and the same clearance and edge rules
as manufacturing DRC. SMD pads occupy their component side; PTH pads and vias
occupy both layers. Equal nonempty logical nets may share copper. Track width,
logical net, supported two-layer stackup, positive finite geometry, via minimum
drill and 0.10 mm plated annular ring are checked explicitly.

Mechanical `Hole` geometry is a circular NPTH drilled void with no electrical net
or copper annulus. All copper must keep the clearance rule from the physical
drilled wall on either layer, including copper on an otherwise shared net. Hole
placement also checks its drilled-wall margin from the finished board and the
wall spacing to every PTH, via, and other NPTH. Existing holes block manual tracks
and vias on both layers. Mechanical holes do not require an annular ring.

Ordinary unrelated DRC violations remain repairable. Unsupported unfilled zones
block these guards because no verified copper fill exists to test. Manufacturing
still runs the complete DRC/ERC and refuses all critical issues, including
unrouted nets and incomplete checks.

A bounding box discards distant geometry before exact distance calculations.
Existing track segments outside the candidate area are skipped before allocating
shape objects. A sorted x interval index narrows each candidate's comparisons.
All geometry construction and comparisons share a bounded 2,000,000-operation
budget, with cancellation checks throughout and a 1,000-diagnostic cap. Exceeding
a limit or interrupting the worker produces an error; an incomplete check never
returns an unchecked success. Input/output isolation remains the editor
transaction's responsibility.

JUnit regressions exercise candidate-only repairs, same-net overlap, cross-layer
isolation, actual stroke clearance, rotated bottom custom pads, PTH occupancy,
drill-wall spacing, board-edge radius, invalid widths/drills/annular rings, unknown
nets, atomic transition peers, mechanical holes, cancellation, work exhaustion,
and explicit zone rejection.

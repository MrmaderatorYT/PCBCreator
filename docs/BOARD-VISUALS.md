# Board contour projections

`Project.outline` and `Project.cutouts` describe finished laminate material. The outer contour is
arbitrary and may be concave; every cutout is a routed opening. An empty outer contour preserves
the legacy rectangle. `boardWidth` and `boardHeight` retain their role as the document's coordinate
field, so an inset custom contour is fitted using its own extents.

`BoardVisualGeometry` detaches the validated snapshot's contour lists and constructs one cached
Android `Path` with `EVEN_ODD` filling. This projection does not run JTS on Android's main thread.
Authoritative contour validation remains in `BoardGeometry`, the codec and editor transactions.
Immutable model points are safe to share; mutable lists and Android paths belong to the view.

`BoardCanvas` paints material with this path and strokes the same outer and inner boundaries.
Cutouts and concave exterior voids retain the canvas background and coordinate grid. Its fit
operation starts with actual material bounds, then extends to footprints, pads, tracks, vias,
holes, text and zones. Copper outside material remains visible for inspection and repair after a
contour change; checking and fabrication decide whether it is legal.

`BoardPreview3D` builds cached vertical faces with the exact physical stack thickness for every outer and cutout edge. The legacy two-layer document uses nominal 1.6 mm; explicit stacks use the sum of all copper and dielectric thicknesses. It orders
these walls with the orbit, then paints an even-odd near laminate surface. Real routed openings
show their walls and the background beyond them. Both viewing sides use the same physical XY
contours; bottom viewing mirrors the projection. Fitting uses the rotated projected material,
including thickness, rather than an enclosing document rectangle. Surface copper clips to
material while component envelope bodies remain visible above it. A reused surface clipping
path serves tracks, pads, vias and mechanical drilling without rebuilding contour geometry per
footprint. All surface copper is painted before raised component bodies, so pads and vias cannot
paint over a component envelope. Reference text appears when its body reaches a readable 22 dp
size, preventing overlapping labels at the overview scale.

`BoardOutlineCanvasTest` covers six native scenarios: concave/cutout pixels, actual material fit
and visible invalid copper, cached snapshot replacement and legacy compatibility, top and
mirrored bottom projections, and a physical cutout wall. Java 11 source/test compilation has
passed against Android API 37 and the isolated core contour model. Integrated native qualification
on the API 36 emulator passed all six outline scenarios and all 26 existing Canvas, sheet and
thermal regressions (32 total), recorded in
`.pcbcreator-recovery/native-outline-canvas-regression.log`. Pixel assertions use an actual Android
Canvas on the device; they do not certify rendering performance on physical hardware.

These are display tessellations and footprint envelopes. Fabrication continues to use the
model's exact contour coordinates and verified copper geometry; preview pixels are not export
geometry.

The canvas paints copper using the actual physical layer order and a distinct palette for all
32 supported layer identities. Through pads/vias appear on every active layer; SMD appears only
on its authored outer side. Silkscreen labels keep their separate top/bottom role namespace.
Bus and tap hit-testing follows their stable identities and page scope. The native 3D preview
keeps outer surfaces opaque and does not present inner copper as visible through laminate.
Named assembly selection is cached per snapshot: DNP hides component bodies in 3D and marks
2D symbols/footprints while all physical copper and hit targets remain available. See
`NATIVE-BUS-STACK-VISUALS.md` and `NATIVE-ASSEMBLY-VISUALS.md` for source-scoped device proofs.

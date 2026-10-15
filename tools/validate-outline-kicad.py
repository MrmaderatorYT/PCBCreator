#!/usr/bin/env python3
"""Verify native KiCad's mechanical profile/refilled material independently.

Usage: validation-venv/bin/python validate-outline-kicad.py FIXTURE_DIR NATIVE_GERBER_DIR
Only actual Gerber layers are parsed; the .gbrjob metadata is not a Gerber image.
"""
import datetime
import json
import math
from pathlib import Path
import sys
import warnings
from gerbonara import GerberFile
from gerbonara.graphic_objects import Region

warnings.simplefilter("error", SyntaxWarning)
fixture, native_dir = map(Path, sys.argv[1:3])
source = json.loads((fixture / "source.pcbcreator").read_text())
height = source["boardHeight"]
layers = {name: GerberFile.open(native_dir / name) for name in
          ["design-Edge_Cuts.gm1", "design-F_Cu.gtl", "design-B_Cu.gbl"]}
for layer in layers.values():
    assert layer.file_attrs[".GenerationSoftware"] == ("KiCad", "Pcbnew", "10.0.6")
profile = layers["design-Edge_Cuts.gm1"]
assert profile.file_attrs[".FileFunction"] == ("Profile", "NP")
contours = [source["outline"]] + [cutout["points"] for cutout in source["cutouts"]]
edge = lambda a, b: tuple(sorted(((round(a[0], 6), round(-a[1], 6)),
                                 (round(b[0], 6), round(-b[1], 6)))))
expected = [edge(a, b) for ring in contours for a, b in zip(ring, ring[1:] + ring[:1])]
actual = [tuple(sorted(((round(line.x1, 6), round(line.y1, 6)),
                        (round(line.x2, 6), round(line.y2, 6))))) for line in profile.objects]
assert sorted(actual) == sorted(expected) and len(actual) == 13
assert all(math.isclose(line.aperture.diameter, .05) for line in profile.objects)

def inside_ring(ring, x, y):
    inside = False
    for (ax, ay), (bx, by) in zip(ring, ring[1:] + ring[:1]):
        if (ay > y) != (by > y) and x < (bx-ax)*(y-ay)/(by-ay)+ax:
            inside = not inside
    return inside

def copper_at(layer, x, y):
    present = False
    for obj in layer.objects:
        if isinstance(obj, Region):
            hit = inside_ring(obj.outline, x, y)
        elif hasattr(obj, "x"):
            hit = math.hypot(x-obj.x, y-obj.y) <= obj.aperture.diameter/2
        else:
            raise AssertionError("Unexpected native copper primitive")
        if hit:
            present = obj.polarity_dark
    return present

# Compare topology at samples away from the different native/core edge-rule margins.
# Native KiCad defaults refill at 0.5 mm; the authored core rule is 0.3 mm.
checks = [(10, 20, True), (40, 10, True), (30, 30, False), (50, 50, False),
          (10, 35, False), (10, 47, False), (10, 55, False), (.1, 20, False),
          (15.2, 35, False), (15.7, 35, True), (20.1, 19.8, False),
          (20, 19.3, True), (19.3, 30, True), (19.8, 30, False)]
core = GerberFile.open(fixture / "top-copper.gtl")
for x, y, present in checks:
    # The .3 vs .5 mm guard band is deliberately tested separately below.
    if (x, y) != (19.8, 30):
        assert copper_at(core, x, height-y) is present, ("core", x, y, present)
    assert copper_at(layers["design-F_Cu.gtl"], x, -y) is present, ("native", x, y, present)
assert copper_at(core, 19.6, height-30)
assert not copper_at(layers["design-F_Cu.gtl"], 19.6, -30)
assert copper_at(layers["design-B_Cu.gbl"], 40, -10)
assert not copper_at(layers["design-B_Cu.gbl"], 10, -15)
print("Checked UTC: " + datetime.datetime.now(datetime.timezone.utc).isoformat())
print("PASS: official KiCad 10.0.6 parsed the PCB and independently refilled its zone; all 13 exterior/rectangle/triangle milling edges equal the authored coordinates exactly to 1 micrometre; concave exterior, both polygon voids, NPTH and common copper samples preserve topology. Core Gerber uses (x, height-y), native Gerber uses (x, -y). Native default 0.5 mm and authored core 0.3 mm board-edge rules are explicitly distinct; matching copper areas are not claimed. Three native Gerber layers parsed without syntax warnings.")

#!/usr/bin/env python3
"""Parse fixture files with independent Gerbonara; syntax warnings fail validation.

Install Gerbonara only in a test virtualenv, then compile/run
ManufacturingFixtures.java against core's classes and pass its output directory.
This script is validation tooling, never an Android runtime dependency.
"""
import csv
import io
import json
import math
from pathlib import Path
import sys
import warnings
import xml.etree.ElementTree as ET
from gerbonara import GerberFile, ExcellonFile
from gerbonara.graphic_objects import Region

warnings.simplefilter("error", SyntaxWarning)
root = Path(sys.argv[1] if len(sys.argv) > 1 else "/private/tmp/pcbcreator-fabrication-fixtures")
expected = {
    "top-copper.gtl": (("Copper", "L1", "Top"), "Positive"),
    "bottom-copper.gbl": (("Copper", "L2", "Bot"), "Positive"),
    "top-mask.gts": (("Soldermask", "Top"), "Negative"),
    "bottom-mask.gbs": (("Soldermask", "Bot"), "Negative"),
    "top-silk.gto": (("Legend", "Top"), "Positive"),
    "bottom-silk.gbo": (("Legend", "Bot"), "Positive"),
    "board-outline.gm1": (("Profile", "NP"), "Positive"),
}
parsed = {}
file_count = 0
for folder in sorted(root.iterdir()):
    if not folder.is_dir():
        continue
    source = json.loads((folder / "source.pcbcreator").read_text())
    parsed[folder.name] = layers = {}
    for filename, (function, polarity) in expected.items():
        layer = layers[filename] = GerberFile.open(folder / filename)
        assert layer.file_attrs[".FileFunction"] == function
        assert layer.file_attrs[".FilePolarity"] == (polarity,)
        if not source.get("zones") or filename not in ["top-copper.gtl", "bottom-copper.gbl"]:
            assert all(obj.polarity_dark for obj in layer.objects)
        file_count += 1
    for filename, plated in [("plated-drill.drl", True), ("nonplated-drill.drl", False)]:
        layer = layers[filename] = ExcellonFile.open(folder / filename)
        assert all(obj.aperture.plated is plated for obj in layer.objects)
        file_count += 1
    profile = layers["board-outline.gm1"].objects
    width, height = source["boardWidth"], source["boardHeight"]
    contours=[source.get("outline") or [(0,0),(width,0),(width,height),(0,height)]]+[cutout["points"] for cutout in source.get("cutouts",[])]
    expected_edges=[]
    for contour in contours:
        expected_edges.extend(tuple(sorted(((round(a[0],6),round(height-a[1],6)),(round(b[0],6),round(height-b[1],6))))) for a,b in zip(contour,contour[1:]+contour[:1]))
    actual_edges=[tuple(sorted(((round(line.x1,6),round(line.y1,6)),(round(line.x2,6),round(line.y2,6))))) for line in profile]
    assert sorted(actual_edges)==sorted(expected_edges),(folder.name,"Exact milling edges differ")
    assert all(math.isclose(line.aperture.diameter,.05,abs_tol=1e-9) for line in profile)
    json.loads((folder / "netlist.json").read_text())
    for filename in ["schematic.svg", "pcb.svg"]:
        assert ET.parse(folder / filename).getroot().tag.endswith("svg")
    for filename in ["BOM.csv", "placement.csv"]:
        rows = list(csv.reader(io.StringIO((folder / filename).read_text())))
        assert rows and all(len(row) == len(rows[0]) for row in rows)
    print(folder.name + ": " + ", ".join(f"{name}={len(layer.objects)} objects" for name, layer in layers.items()))

# Known engineering fixture coordinates independently assert origin/alignment.
demo = parsed["demo"]
expected_holes = {(12.0, 21.27), (12.0, 18.73), (22.92, 22.0), (33.08, 22.0), (42.73, 20.0), (45.27, 20.0)}
actual_holes = {(round(h.x, 6), round(h.y, 6)) for h in demo["plated-drill.drl"].objects}
assert actual_holes == expected_holes
assert len(demo["top-copper.gtl"].objects) == 13
assert len(demo["bottom-copper.gbl"].objects) == 6
assert len(demo["nonplated-drill.drl"].objects) == 0
via = parsed["via"]
assert len(via["plated-drill.drl"].objects) == 7
assert any(math.isclose(h.x, 20) and math.isclose(h.y, 10) and math.isclose(h.aperture.diameter, .3) for h in via["plated-drill.drl"].objects)
assert len(via["bottom-copper.gbl"].objects) == 7
npth = parsed["npth"]
mechanical_holes = {(round(h.x, 6), round(h.y, 6), round(h.aperture.diameter, 6))
                    for h in npth["nonplated-drill.drl"].objects}
assert mechanical_holes == {(6.0, 34.0, 3.2), (54.0, 6.0, 2.0)}
assert len(npth["plated-drill.drl"].objects) == 6
assert len(npth["top-copper.gtl"].objects) == 13
assert len(npth["bottom-copper.gbl"].objects) == 6
for mask in ["top-mask.gts", "bottom-mask.gbs"]:
    assert len(npth[mask].objects) == 8
    assert any(hasattr(obj, "x") and math.isclose(obj.x, 6) and math.isclose(obj.y, 34) and math.isclose(obj.aperture.diameter, 3.3)
               for obj in npth[mask].objects)
npth_svg = ET.parse(root / "npth" / "pcb.svg")
svg_holes = [(float(node.attrib["cx"]), float(node.attrib["cy"]), float(node.attrib["r"]))
             for node in npth_svg.getroot() if "data-hole-id" in node.attrib]
assert set(svg_holes) == {(6.0, 6.0, 1.6), (54.0, 34.0, 1.0)}

# Interpret parser geometry in plot order, including clear regions and restored
# foreign copper, independently of the Java fill geometry representation.
def inside_ring(points, x, y):
    inside = False
    for (ax, ay), (bx, by) in zip(points, points[1:] + points[:1]):
        if (ay > y) != (by > y) and x < (bx-ax)*(y-ay)/(by-ay)+ax:
            inside = not inside
    return inside

def copper_at(layer, x, y):
    copper = False
    for obj in layer.objects:
        if isinstance(obj, Region):
            hit = inside_ring(obj.outline, x, y)
        elif hasattr(obj, "x"):
            hit = math.hypot(x-obj.x, y-obj.y) <= obj.aperture.diameter/2
        else:
            dx, dy = obj.x2-obj.x1, obj.y2-obj.y1
            t = max(0, min(1, ((x-obj.x1)*dx+(y-obj.y1)*dy)/(dx*dx+dy*dy)))
            hit = math.hypot(x-obj.x1-t*dx, y-obj.y1-t*dy) <= obj.aperture.diameter/2
        if hit:
            copper = obj.polarity_dark
    return copper

zone = parsed["zone"]["bottom-copper.gbl"]
assert any(not obj.polarity_dark for obj in zone.objects)
assert copper_at(zone, 30, 10)                         # solid ground pour
assert not copper_at(zone, 6, 34)                    # real NPTH cutout
assert not copper_at(zone, 13.0, 21.27)               # VCC pad clearance gap
assert copper_at(zone, 12, 21.27)                    # foreign pad restored
assert copper_at(zone, 13.3, 21.27)                  # pour resumes after gap
assert not copper_at(zone, .1, 10)                   # board edge margin
zone_svg = ET.parse(root / "zone" / "pcb.svg")
assert any(node.attrib.get("data-zone-id") == "ground-pour" and node.attrib.get("fill-rule") == "evenodd"
           for node in zone_svg.getroot().iter())

# A separate two-island fixture validates real split copper and the restored
# foreign-net separator using independently parsed plot geometry.
split = parsed["zone-islands"]["top-copper.gtl"]
def region_area(region):
    points = region.outline
    return abs(sum(ax*by-bx*ay for (ax,ay),(bx,by)
                   in zip(points,points[1:]+points[:1]))) / 2
islands = [obj for obj in split.objects if isinstance(obj, Region)
           and obj.polarity_dark and region_area(obj) > 100]
assert len(islands) == 2
assert any(max(x for x,y in region.outline) < 30 for region in islands)
assert any(min(x for x,y in region.outline) > 30 for region in islands)
assert copper_at(split, 20, 10) and copper_at(split, 40, 10)
assert not copper_at(split, 15, 10)                   # NPTH inside left island
assert copper_at(split, 30, 20)                      # foreign separator restored
assert not copper_at(split, 29.35, 20)               # left clearance gap
assert not copper_at(split, 30.65, 20)               # right clearance gap
assert copper_at(split, 29.2, 20) and copper_at(split, 30.8, 20)
assert not copper_at(split, .1, 20)                  # physical board edge margin
assert len(parsed["zone-islands"]["nonplated-drill.drl"].objects) == 1

# Independently derive physical pad geometry and probe each complete thermal arm
# and its adjacent unconnected moat sector; do not use Java's fill representation.
thermal = parsed["thermal"]["top-copper.gtl"]
thermal_source = json.loads((root / "thermal/source.pcbcreator").read_text())
settings = thermal_source["zones"][0]
assert settings["connectionMode"] == "THERMAL" and settings["thermalMinSpokes"] == 4
gap, width = settings["thermalGap"], settings["thermalSpokeWidth"]
part = next(p for p in thermal_source["customParts"] if p["id"] == "custom_thermal_mixed")
component = next(c for c in thermal_source["components"] if c["libraryId"] == part["id"])
rotation = math.radians(component["rotation"])
def pad_boundary(pad, theta):
    dx, dy = math.cos(theta-rotation), math.sin(theta-rotation)
    if not pad["round"]:
        return min(pad["width"]/(2*abs(dx)) if abs(dx)>1e-12 else float("inf"),
                   pad["height"]/(2*abs(dy)) if abs(dy)>1e-12 else float("inf"))
    radius = min(pad["width"],pad["height"])/2
    ex, ey = max(0,(pad["width"]-pad["height"])/2), max(0,(pad["height"]-pad["width"])/2)
    lo, hi = 0, math.hypot(pad["width"],pad["height"])
    for _ in range(60):
        mid = (lo+hi)/2
        distance = math.hypot(max(abs(dx*mid)-ex,0),max(abs(dy*mid)-ey,0))
        if distance > radius: hi=mid
        else: lo=mid
    return (lo+hi)/2
checks = []
for pad in part["pads"]:
    cx = component["x"]+pad["x"]*math.cos(rotation)-pad["y"]*math.sin(rotation)
    cy = component["y"]+pad["x"]*math.sin(rotation)+pad["y"]*math.cos(rotation)
    for arm in range(4):
        theta = math.radians(settings["thermalAngle"]+90*arm)
        radius = pad_boundary(pad,theta)+gap/2
        checks.append((cx+math.cos(theta)*radius,cy+math.sin(theta)*radius,True))
        theta += math.pi/4
        radius = pad_boundary(pad,theta)+gap/2
        checks.append((cx+math.cos(theta)*radius,cy+math.sin(theta)*radius,False))
# Circular via stem: nominal width remains copper, immediately outside it is a real gap.
for center,radius in [((60,30),.35),((40,30),.9)]:
    cx, cy = center
    for arm in range(4):
        theta=math.pi*arm/2;t=radius+gap/2
        for side in [-1,1]:
            checks.append((cx+math.cos(theta)*t-math.sin(theta)*side*(width/2-.001),
                           cy+math.sin(theta)*t+math.cos(theta)*side*(width/2-.001),True))
            checks.append((cx+math.cos(theta)*t-math.sin(theta)*side*(width/2+.02),
                           cy+math.sin(theta)*t+math.cos(theta)*side*(width/2+.02),False))
for x,y,present in checks:
    assert copper_at(thermal,x,thermal_source["boardHeight"]-y) is present,("thermal copper",x,y,present)
assert not copper_at(thermal,60,20)                 # NPTH physical wall remains clear
assert copper_at(thermal,40,12)                     # foreign terminal copper restored
assert not copper_at(thermal,41,12)                # foreign terminal clearance gap
assert not copper_at(thermal,.1,30)                # finished-board copper margin

# Parse native KiCad's cached simple polygons independently and compare the same
# samples. No outline thickness may inflate a triangle or erase a thermal void.
from gerbonara.cad.kicad.pcb import Board
native = Board.open(root / "thermal/design.kicad_pcb")
zone = native.zones[0]
assert zone.connect_pads.type is None
assert zone.filled_areas_thickness is False
assert zone.fill.yes and math.isclose(zone.fill.thermal_gap,gap)
assert math.isclose(zone.fill.thermal_bridge_width,width)
assert len(zone.fill_polygons)>4
def native_zone_at(x,y):
    return any(inside_ring([(p.x,p.y) for p in polygon.pts],x,y) for polygon in zone.fill_polygons)
for x,y,present in checks:
    assert native_zone_at(x,y) is present,("KiCad thermal fill",x,y,present)
assert not native_zone_at(60,40)
assert not native_zone_at(40,48)                    # only the base foreign pad restores copper

# A concave PCB fixture proves the whole material topology independently: the
# outline is thirteen real segments, not its bounding box or drilled cutout dots.
outline=parsed["outline"]
source=json.loads((root/"outline/source.pcbcreator").read_text())
assert len(outline["board-outline.gm1"].objects)==13
material_checks=[(10,20,True),(40,10,True),(30,30,False),(50,50,False),
                 (10,35,False),(10,47,False),(10,55,False),(.1,20,False),
                 (15.2,35,False),(15.4,35,True),(20.1,19.8,False),
                 (20,19.6,True),(19.6,30,True),(19.8,30,False)]
for x,y,present in material_checks:
    assert copper_at(outline["top-copper.gtl"],x,60-y) is present,("concave/cutout copper",x,y,present)
assert len(outline["nonplated-drill.drl"].objects)==1 # Only the circular hole is drilled.
npth=outline["nonplated-drill.drl"].objects[0]
assert math.isclose(npth.x,10) and math.isclose(npth.y,5) and math.isclose(npth.aperture.diameter,2)
svg=ET.parse(root/"outline/pcb.svg").getroot()
board_paths=[p for p in svg.iter() if p.attrib.get("data-board-material")=="true"]
assert len(board_paths)==1 and board_paths[0].attrib["fill-rule"]=="evenodd"
import re
loops=re.findall(r"M([^Z]+)Z",board_paths[0].attrib["d"])
assert len(loops)==3
area=lambda ring:abs(sum(a[0]*b[1]-b[0]*a[1] for a,b in zip(ring,ring[1:]+ring[:1])))/2
rings=[[(float(a),float(b)) for a,b in re.findall(r"(?:^|L)([-0-9.]+) ([-0-9.]+)",loop)] for loop in loops]
assert math.isclose(area(rings[0])-sum(map(area,rings[1:])),1875,abs_tol=1e-6)
assert rings[0]==[tuple(p) for p in source["outline"]]
assert [rings[i+1] for i in range(2)]==[[tuple(p) for p in cutout["points"]] for cutout in source["cutouts"]]

# Rotated bottom SMD pads: absent on top, exact area and mirrored centre on bottom.
rotated = parsed["rotated"]
assert len(rotated["top-copper.gtl"].objects) == 0
regions = rotated["bottom-copper.gbl"].objects
assert len(regions) == 2 and all(isinstance(region, Region) for region in regions)
centres = []
for region in regions:
    points = region.outline[:-1]
    area = abs(sum(x1*y2-x2*y1 for (x1,y1),(x2,y2) in zip(points,points[1:]+points[:1]))) / 2
    assert abs(area-1.5) < 2e-6
    centres.append((sum(x for x,y in points)/4,sum(y for x,y in points)/4))
expected_centre = (20+math.cos(math.radians(37)), 60-math.sin(math.radians(37)))
assert any(math.dist(c,expected_centre) < 1e-6 for c in centres)
assert len(rotated["plated-drill.drl"].objects) == 0
assert len(rotated["bottom-silk.gbo"].objects) > 90
coupons = [name for name in parsed if name == "library" or name.startswith("library-")]
stock = [c["libraryId"] for name in coupons
         for c in json.loads((root / name / "source.pcbcreator").read_text())["components"]]
assert len(set(stock)) == len(stock) == 132
assert sum(len(parsed[name]["plated-drill.drl"].objects) for name in coupons) == 760
print(f"PASS: {file_count} Gerber/Excellon files, X2 roles/polarities, exact exterior and milled-cutout profiles, concave material/cutout copper margins and SVG topology, PTH/NPTH coordinates/plating/diameters, NPTH mask and SVG geometry without copper annuli, solid-zone clear cutouts, independently sampled split islands/clearance gaps and foreign-copper restoration, four thermal spokes/gaps for rotated rect/circle/obround pads and vias, nominal spoke widths, cached KiCad thermal geometry, mirrored rotated SMD pad geometry, via alignment, all 132 nominal footprints, SVG/XML, netlist/JSON and CSV structure. No parser syntax warnings.")

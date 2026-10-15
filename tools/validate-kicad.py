#!/usr/bin/env python3
"""Independent Gerbonara parser checks; never imports or trusts PCBCreator's exporter implementation."""
import csv
import json
import math
import sys
from pathlib import Path
from gerbonara.cad.kicad.pcb import Board
from gerbonara.cad.kicad.schematic import Schematic


def rows(path):
    with path.open(newline="", encoding="utf-8") as source:
        return list(csv.DictReader(source))


def close(actual, expected, label, tolerance=2e-6):
    assert abs(actual - float(expected)) <= tolerance, (label, actual, expected)


def validate(directory):
    board = Board.open(directory / "design.kicad_pcb")
    schematic = Schematic.open(directory / "design.kicad_sch")
    footprints = {next(t.text for t in fp.texts if str(t.type) == "reference"): fp for fp in board.footprints if fp.name != "PCBCreator:NPTH"}
    holes = [fp for fp in board.footprints if fp.name == "PCBCreator:NPTH"]
    source = json.loads((directory / "source.pcbcreator").read_text(encoding="utf-8"))
    assert len(holes) == len(source.get("holes", []))
    for fp, hole in zip(holes, source.get("holes", [])):
        assert len(fp.pads) == 1
        pad = fp.pads[0]
        assert str(pad.type) == "np_thru_hole" and not pad.number and pad.net is None
        close(fp.at.x, hole["x"], "NPTH x"); close(fp.at.y, hole["y"], "NPTH y")
        close(pad.drill.diameter, hole["diameter"], "NPTH drill")
    pad_rows = rows(directory / "expected-pads.csv")
    assert len(pad_rows) == sum(len(fp.pads) for fp in footprints.values())
    for row in pad_rows:
        fp = footprints[row["reference"]]
        pad = next(pad for pad in fp.pads if pad.number == row["number"])
        x, y, rotation, _ = pad.abs_pos
        close(x, row["x"], "pad x"); close(y, row["y"], "pad y"); close(rotation, row["angle"], "pad angle")
        close(pad.size.x, row["width"], "pad width"); close(pad.size.y, row["height"], "pad height")
        assert pad.net.name == row["net"]
        assert fp.layer == ("B.Cu" if row["bottom"] == "true" else "F.Cu")
        if float(row["drill"]) > 0:
            assert str(pad.type) == "thru_hole"
            close(pad.drill.diameter, row["drill"], "plated drill")
            assert "*.Cu" in pad.layers or "F.Cu" in pad.layers and "B.Cu" in pad.layers
        else:
            assert str(pad.type) == "smd" and pad.drill is None
            assert ("B.Cu" if row["bottom"] == "true" else "F.Cu") in pad.layers
    symbols = {symbol.reference: symbol for symbol in schematic.symbols}
    pin_rows = rows(directory / "expected-pins.csv")
    actual_pin_count = 0
    for symbol in schematic.symbols:
        definition = schematic.lookup_symbol(symbol.lib_name, symbol.lib_id)
        actual_pin_count += sum(len(unit.pins) for unit in definition.units if unit.unit_global or unit.unit_index == symbol.unit)
    assert actual_pin_count == len(pin_rows)
    labels = {(round(label.at.x, 4), round(label.at.y, 4)): label.text for label in schematic.global_labels}
    for row in pin_rows:
        symbol = symbols[row["reference"]]
        definition = schematic.lookup_symbol(symbol.lib_name, symbol.lib_id)
        pin = next(pin for unit in definition.units for pin in unit.pins if pin.number.value == row["number"])
        angle = math.radians(symbol.at.rotation)
        x = symbol.at.x + pin.at.x * math.cos(angle) - pin.at.y * math.sin(angle)
        y = symbol.at.y - pin.at.x * math.sin(angle) - pin.at.y * math.cos(angle)
        close(x, row["x"], "schematic pin x", 6e-5); close(y, row["y"], "schematic pin y", 6e-5)
        assert pin.name.value == row["name"] and str(pin.etype) == row["type"]
        if row["net"]:
            assert labels[(round(x, 4), round(y, 4))] == row["net"]
    print(f"PASS {directory.name}: {len(footprints)} embedded footprints, {len(pad_rows)} exact pads, "
          f"{len(symbols)} symbols, {len(pin_rows)} exact pins, {len(schematic.global_labels)} named terminals, {len(holes)} NPTH holes")


if __name__ == "__main__":
    root = Path(sys.argv[1] if len(sys.argv) > 1 else "/private/tmp/pcbcreator-kicad-fixtures")
    directories = [root] if (root / "design.kicad_pcb").exists() else sorted(p for p in root.iterdir() if p.is_dir())
    for directory in directories:
        validate(directory)

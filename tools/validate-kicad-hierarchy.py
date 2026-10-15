#!/usr/bin/env python3
"""Compare electrical partitions reconstructed from Gerbonara geometry and real KiCad netlists.

No PCBCreator implementation is imported. Expected terminals come from persisted fixture CSVs;
all geometric contacts, scoped labels and hierarchy edges are reconstructed independently.
Gerbonara 1.5.0 does not preserve instance-path metadata, so native KiCad XML verifies it separately.
"""
import argparse
import csv
import json
import math
import re
import subprocess
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path
from gerbonara.cad.kicad.schematic import Schematic
from gerbonara.cad.kicad.pcb import Board


class Union:
    def __init__(self):
        self.parent = {}

    def root(self, key):
        self.parent.setdefault(key, key)
        if self.parent[key] != key:
            self.parent[key] = self.root(self.parent[key])
        return self.parent[key]

    def join(self, a, b):
        self.parent[self.root(b)] = self.root(a)


def partitions(mapping):
    groups = defaultdict(set)
    for terminal, group in mapping.items():
        groups[group].add(terminal)
    return {frozenset(terminals) for terminals in groups.values()}


def point_on(p, a, b):
    dx, dy = b[0] - a[0], b[1] - a[1]
    length = dx * dx + dy * dy
    t = max(0, min(1, ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / length)) if length else 0
    return math.hypot(p[0] - a[0] - t * dx, p[1] - a[1] - t * dy) < 0.00006


def parser_graph(directory, expected, source):
    union = Union()
    pages, sheets, coordinates, segments, actual = {}, {"": "project.kicad_sch"}, defaultdict(set), defaultdict(list), {}
    local_names, global_names = {}, {}
    interfaces = []

    def node(file, x, y):
        xy = (round(x, 4), round(y, 4))
        coordinates[file].add(xy)
        key = (file, *xy)
        union.root(key)
        return key

    def labelled(group, name, at):
        if name in group:
            union.join(group[name], at)
        else:
            group[name] = at

    def walk(file, sheet_id):
        assert file not in pages, "Repeated/cyclic file reference"
        page = pages[file] = Schematic.open(directory / file)
        local = local_names.setdefault(file, {})
        for symbol in page.symbols:
            definition = page.lookup_symbol(symbol.lib_name, symbol.lib_id)
            for unit in definition.units:
                if not (unit.unit_global or unit.unit_index == symbol.unit):
                    continue
                for pin in unit.pins:
                    angle = math.radians(symbol.at.rotation)
                    x = symbol.at.x + pin.at.x * math.cos(angle) - pin.at.y * math.sin(angle)
                    y = symbol.at.y - pin.at.x * math.sin(angle) - pin.at.y * math.cos(angle)
                    key = (symbol.reference, pin.number.value)
                    assert key not in actual, "Duplicate symbol reference/pin"
                    actual[key] = node(file, x, y)
        for wire in page.wires:
            a, b = wire.points
            a, b = (a.x, a.y), (b.x, b.y)
            segments[file].append((a, b))
            union.join(node(file, *a), node(file, *b))
        for junction in page.junctions:
            node(file, junction.at.x, junction.at.y)
        for label in [*page.local_labels, *page.hierarchical_labels]:
            labelled(local, label.text, node(file, label.at.x, label.at.y))
        for label in page.global_labels:
            labelled(global_names, label.text, node(file, label.at.x, label.at.y))
            if label.text in local:
                union.join(local[label.text], global_names[label.text])
        for block in page.subsheets:
            child_file = block.file_name.value
            assert Path(child_file).name == child_file and (directory / child_file).is_file()
            child = next(s for s in source.get("sheets", []) if s["parentId"] == sheet_id and s["name"] == block.sheet_name.value)
            sheets[child["id"]] = child_file
            walk(child_file, child["id"])
            for pin in block.pins:
                matching = [label for label in pages[child_file].hierarchical_labels if label.text == pin.name]
                assert len(matching) == 1, "A sheet pin must map exactly one child hierarchical label"
                label = matching[0]
                interfaces.append((node(file, pin.at.x, pin.at.y), node(child_file, label.at.x, label.at.y)))

    walk("project.kicad_sch", "")
    assert len(pages) == len(source.get("sheets", [])) + 1
    assert set(actual) == set(expected)
    for terminal, row in expected.items():
        file, x, y = actual[terminal]
        assert file == sheets[row["sheet"]]
        assert abs(x - float(row["x"])) < 0.00006 and abs(y - float(row["y"])) < 0.00006
    # Contacts include wire endpoints, pins, labels, sheet pins and explicit junctions.
    # A pure interior crossing produces no node and therefore cannot connect separate nets.
    for file, points in coordinates.items():
        for xy in points:
            for a, b in segments[file]:
                if point_on(xy, a, b):
                    union.join((file, *xy), (file, round(a[0], 4), round(a[1], 4)))
    for a, b in interfaces:
        union.join(a, b)
    reconstructed = {terminal: union.root(at) for terminal, at in actual.items()}
    wanted = {terminal: row["net"] for terminal, row in expected.items()}
    assert partitions(reconstructed) == partitions(wanted), ("Parser graph changed", partitions(reconstructed), partitions(wanted))
    # Explicit junction identities must remain in the corresponding pin partition as well.
    junction_groups, junction_expected = {}, {}
    for junction in source.get("junctions", []):
        at = (sheets[junction["sheetId"]], round(junction["x"], 4), round(junction["y"], 4))
        key = ("junction", junction["id"])
        junction_groups[key], junction_expected[key] = union.root(at), junction["net"]
        for terminal, row in expected.items():
            assert (union.root(at) == reconstructed[terminal]) == (junction["net"] == row["net"])
    assert partitions({**reconstructed, **junction_groups}) == partitions({**wanted, **junction_expected})
    for port in source.get("ports", []):
        page = pages[sheets[port.get("sheetId", "")]]
        labels = page.local_labels if port.get("scope", "GLOBAL") == "LOCAL" else page.global_labels
        assert any(label.text == port["name"] for label in labels), "Label scope was changed"
    parser_graph.last_graph = (union, sheets, reconstructed, wanted)
    return len(pages), len(interfaces), len(partitions(reconstructed))


def native_graph(directory, expected, cli, source):
    output = directory / "native-netlist.xml"
    run = subprocess.run([str(cli), "sch", "export", "netlist", "--format", "kicadxml", "--output", str(output), str(directory / "project.kicad_sch")], text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    (directory / "native-netlist.log").write_text(run.stdout, encoding="utf-8")
    assert run.returncode == 0, run.stdout
    tree = ET.parse(output).getroot()
    components = {c.get("ref"): c for c in tree.findall("./components/comp")}
    assert set(components) == {ref for ref, _ in expected}
    actual = {terminal: ("unused", terminal) for terminal in expected}
    for net in tree.findall("./nets/net"):
        for node in net.findall("node"):
            terminal = (node.get("ref"), node.get("pin"))
            assert terminal in actual, terminal
            actual[terminal] = ("net", net.get("code"))
    wanted = {terminal: row["net"] for terminal, row in expected.items()}
    assert partitions(actual) == partitions(wanted), ("Real KiCad connectivity changed", partitions(actual), partitions(wanted))
    assert len(tree.findall("./design/sheet")) == len(source.get("sheets", [])) + 1
    native_names = [net.get("name") for net in tree.findall("./nets/net") if net.findall("node")]
    assert len(set(native_names)) == len(native_names), "Ambiguous native physical net names"
    root_uuid = re.search(r"\(uuid\s+([a-f0-9-]+)\)", (directory / "project.kicad_sch").read_text()).group(1)
    board = Board.open(directory / "board.kicad_pcb")
    footprints = {next(text.text for text in fp.texts if str(text.type) == "reference"): fp for fp in board.footprints if fp.name != "PCBCreator:NPTH"}
    sheet_by_id = {s["id"]: s for s in source.get("sheets", [])}
    for original in source["components"]:
        component = components[original["reference"]]
        path = component.find("sheetpath")
        assert path.get("tstamps"), "Missing native sheet instance path"
        names, cursor = [], original.get("sheetId", "")
        while cursor:
            sheet = sheet_by_id[cursor]; names.insert(0, sheet["name"]); cursor = sheet["parentId"]
        assert path.get("names") == "/" + ("/".join(names) + "/" if names else "")
        full_path = "/" + root_uuid + path.get("tstamps") + component.find("tstamps").text
        assert footprints[original["reference"]].path == full_path, "Schematic and PCB instance paths disagree"
    return len(partitions(actual))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("fixtures", type=Path)
    parser.add_argument("--kicad-cli", type=Path)
    args = parser.parse_args()
    for directory in sorted(p for p in args.fixtures.iterdir() if p.is_dir()):
        with (directory / "expected-pins.csv").open(newline="", encoding="utf-8") as file:
            expected = {(r["reference"], r["pin"]): r for r in csv.DictReader(file)}
        source = json.loads((directory / "source.pcbcreator").read_text(encoding="utf-8"))
        pages, interfaces, groups = parser_graph(directory, expected, source)
        native = f", real KiCad {native_graph(directory, expected, args.kicad_cli, source)} partitions" if args.kicad_cli else ""
        print(f"PASS {directory.name}: {pages} pages, {len(expected)} exact pins, {interfaces} native interfaces, {groups} electrical partitions{native}")


if __name__ == "__main__":
    main()

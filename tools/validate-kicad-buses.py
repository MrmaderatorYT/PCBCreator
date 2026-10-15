#!/usr/bin/env python3
"""Independent scalar + bus-member graph proof, followed by the official KiCad XML netlist.

Gerbonara 1.5.0 has no bus_alias schema. Only this unsupported metadata is removed from its
in-memory schema input, after raw independent parsing verifies every ordered alias definition.
The native CLI consumes the exact original files, including all bus objects and aliases.
"""
import argparse
import csv
import hashlib
import importlib.util
import json
import os
import re
import uuid
from pathlib import Path
from gerbonara.cad.kicad.sexp import parse_sexp, build_sexp
from gerbonara.cad.kicad.schematic import Schematic

spec=importlib.util.spec_from_file_location("hierarchy",Path(__file__).with_name("validate-kicad-hierarchy.py"))
hierarchy=importlib.util.module_from_spec(spec);spec.loader.exec_module(hierarchy)
_original_open=Schematic.open
_raw={}

def open_schema(file):
    text=Path(file).read_text(encoding="utf-8")
    text=re.sub(r"\(uuid\s+([0-9a-f-]{36})\)",r'(uuid "\1")',text)
    raw=parse_sexp(text);_raw[Path(file).name]=raw
    filtered=[raw[0],*[item for item in raw[1:] if not (isinstance(item,list) and str(item[0])=="bus_alias")]]
    return Schematic.load(build_sexp(filtered))
Schematic.open=staticmethod(open_schema)

def children(node,name):return [item for item in node[1:] if isinstance(item,list) and str(item[0])==name]
def field(node,name):return children(node,name)[0]
def stable(value):return str(uuid.UUID(bytes=hashlib.md5(("PCBCreator:"+value).encode()).digest(),version=3))

def buses(directory,source):
    sheets={"":"project.kicad_sch"}
    for sheet in source.get("sheets",[]):sheets[sheet["id"]]="sheet_"+stable("sheet:"+source["id"]+":"+sheet["id"])+".kicad_sch"
    union,graph_sheets,pin_groups,pin_expected=hierarchy.parser_graph.last_graph
    member_groups,member_expected={},{}
    members={};taps=source.get("busTaps",[])
    for bus in source.get("buses",[]):
        raw=_raw[sheets[bus["sheetId"]]];aliases={str(n[1]):[str(v) for v in field(n,"members")[1:]] for n in children(raw,"bus_alias")}
        anchor=bus["points"][0]
        matching=[n for n in children(raw,"label") if abs(float(field(n,"at")[1])-anchor[0])<.00006 and abs(float(field(n,"at")[2])-anchor[1])<.00006 and str(n[1]).startswith("{")]
        assert len(matching)==1,"Bus label is missing or ambiguous"
        alias=str(matching[0][1])[1:-1];assert aliases[alias]==[m["name"] for m in bus["members"]],"Ordered aliases were changed"
        spans=children(raw,"bus")
        for i,(a,b) in enumerate(zip(bus["points"],bus["points"][1:]),1):
            expected=stable("bus:"+bus["id"]+":"+str(i));native=next(n for n in spans if str(field(n,"uuid")[1])==expected)
            actual=field(native,"pts");assert [[float(v) for v in point[1:]] for point in children(actual,"xy")]==[a,b]
        entries=children(raw,"bus_entry")
        for tap in [t for t in taps if t["busId"]==bus["id"]]:
            entry=next(n for n in entries if str(field(n,"uuid")[1])==stable("bus-entry:"+tap["id"]))
            assert [float(v) for v in field(entry,"at")[1:]]==[tap["x"],tap["y"]]
        # Verify each member seed carries the exact scalar label kind and expanded signal name.
        for member in bus["members"]:
            seed_id="KB_"+stable("member-seed:"+member["id"]).replace("-","")
            junction=next(n for n in children(raw,"junction") if str(field(n,"uuid")[1])==stable(seed_id+"junction"))
            at=field(junction,"at")[1:]
            kind="label" if member["scope"]=="LOCAL" else "global_label"
            assert any(str(n[1])==member["name"] and field(n,"at")[1:3]==at for n in children(raw,kind)),"Member scalar scope was changed"
            members[member["id"]]=member["net"]
            key=("bus-member",member["id"])
            member_groups[key]=union.root((sheets[bus["sheetId"]],round(float(at[0]),4),round(float(at[1]),4)))
            member_expected[key]=member["net"]
    assert hierarchy.partitions({**pin_groups,**member_groups})==hierarchy.partitions({**pin_expected,**member_expected}),"Independent member/pin graph changed"
    # Parent/child mappings must have one native scalar pin per pair, never positional bus guesses.
    expected_pairs=sum(len(b["pairs"]) for b in source.get("busBindings",[]))
    actual_pairs=sum(sum(str(pin[1]).startswith("__BM_") for pin in children(sheet,"pin")) for raw in _raw.values() for sheet in children(raw,"sheet"))
    assert actual_pairs==expected_pairs
    return len(members),expected_pairs

def main():
    parser=argparse.ArgumentParser();parser.add_argument("fixtures",type=Path);parser.add_argument("--kicad-cli",type=Path,required=True);args=parser.parse_args()
    config=(args.fixtures.parent/"bus-check"/"kicad-config").resolve();config.mkdir(parents=True,exist_ok=True);os.environ["KICAD_CONFIG_HOME"]=str(config)
    for directory in sorted(p for p in args.fixtures.iterdir() if p.is_dir()):
        _raw.clear()
        with (directory/"expected-pins.csv").open(newline="",encoding="utf-8") as file:expected={(r["reference"],r["pin"]):r for r in csv.DictReader(file)}
        source=json.loads((directory/"source.pcbcreator").read_text(encoding="utf-8"))
        pages,interfaces,groups=hierarchy.parser_graph(directory,expected,source)
        count,pairs=buses(directory,source)
        native=hierarchy.native_graph(directory,expected,args.kicad_cli.resolve(),source)
        print(f"PASS {directory.name}: {pages} pages, {len(expected)} pins, {count} ordered scoped members, {pairs} exact binding pairs, parser/native {groups}/{native} partitions")
if __name__=="__main__":main()

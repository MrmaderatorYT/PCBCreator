#!/usr/bin/env python3
"""Independent CSV/JSON/XML/CAM interpretation of frozen assembly fixtures."""
import csv
import hashlib
import json
import math
from pathlib import Path
import sys
import warnings
import xml.etree.ElementTree as ET
from gerbonara import GerberFile,ExcellonFile

root=Path(sys.argv[1]);count=0
fields={"value":"value","manufacturer":"manufacturer","mpn":"mpn","supplier":"supplier","supplierPartNumber":"supplierPartNumber","notes":"assemblyNotes"}
csv_headers={"value":"Value","manufacturer":"Manufacturer","mpn":"MPN","supplier":"Supplier","supplierPartNumber":"SupplierPartNumber","notes":"Notes"}
def safe(text):
    if text and (text[0] in "=+-@\t\r\n" or text.lstrip() and text.lstrip()[0] in "=+-@"):
        return "'"+text
    return text
for folder in sorted(p for p in root.iterdir() if p.is_dir()):
    source=json.loads((folder/'source.pcbcreator').read_text());selected=(folder/'selection.txt').read_text()
    variant=next((v for v in source.get('assemblyVariants',[]) if v['id']==selected),None)
    assert not selected or variant is not None
    overrides={} if variant is None else variant['overrides'];name='Base assembly' if variant is None else variant['name']
    items={}
    for c in source['components']:
        row=overrides.get(c['id'],{})
        item={key:row.get(key,c.get(base,'')) for key,base in fields.items()}
        item.update(componentId=c['id'],reference=c['reference'],footprint=c['libraryId'],fitted=row.get('fitted',c.get('fitted',True)),x=c['x'],y=c['y'],rotation=c['rotation'],bottom=c['bottom'])
        items[c['reference']]=item
    manifest=json.loads((folder/'assembly-manifest.json').read_text())
    assert manifest['format']=='pcbcreator-assembly' and manifest['version']==1
    assert manifest['projectId']==source['id'] and manifest['variantId']==selected and manifest['variantName']==name
    assert len(manifest['components'])==len(items)
    for actual in manifest['components']:
        expected=items[actual['reference']]
        for key in ['componentId','reference','footprint','fitted',*fields]:assert actual[key]==expected[key],(folder.name,key,actual,expected)
    with (folder/'BOM.csv').open(newline='') as stream:rows=list(csv.DictReader(stream))
    seen=set()
    for row in rows:
        refs=json.loads(row['ReferenceListJSON'])
        assert isinstance(refs,list) and all(isinstance(ref,str) for ref in refs)
        assert row['References']==safe(' '.join(refs)) and int(row['Quantity'])==len(refs)
        for ref in refs:
            assert ref in items and ref not in seen;seen.add(ref);item=items[ref]
            assert row['Footprint']==safe(item['footprint']) and row['Fit']==('FITTED' if item['fitted'] else 'DNP') and row['Variant']==safe(name)
            for key,header in csv_headers.items():assert row[header]==safe(item[key]),(folder.name,ref,key,row[header],item[key])
    assert seen==set(items)
    with (folder/'placement.csv').open(newline='') as stream:placement=list(csv.DictReader(stream))
    assert {r['Reference'] for r in placement}=={safe(ref) for ref,item in items.items() if item['fitted']}
    for row in placement:
        item=items[row['Reference']]
        assert math.isclose(float(row['X_mm']),item['x'],abs_tol=1e-6)
        assert math.isclose(float(row['Y_mm']),source['boardHeight']-item['y'],abs_tol=1e-6)
        assert math.isclose(float(row['Rotation_deg']),(-item['rotation'])%360,abs_tol=1e-6)
        assert row['Side']==('Bottom' if item['bottom'] else 'Top') and row['Value']==safe(item['value']) and row['MPN']==safe(item['mpn']) and row['Variant']==safe(name)
    for bottom,filename in [(False,'assembly-top.svg'),(True,'assembly-bottom.svg')]:
        svg=ET.parse(folder/filename).getroot();assert svg.tag=='{http://www.w3.org/2000/svg}svg'
        groups={g.attrib['data-reference']:g for g in svg if g.tag.endswith('g')}
        assert set(groups)=={ref for ref,item in items.items() if item['bottom']==bottom}
        box=list(map(float,svg.attrib['viewBox'].split()));xmin,ymin=box[:2];xmax,ymax=xmin+box[2],ymin+box[3]
        for ref,group in groups.items():
            item=items[ref];assert group.attrib['data-fit']==('FITTED' if item['fitted'] else 'DNP')
            labels=[node for node in group if node.tag.endswith('text')];assert labels[-1].text==item['value'] or not item['value'] and labels[-1].text is None
            x=(source['boardWidth']-item['x'] if bottom else item['x'])+1
            assert math.isclose(float(labels[0].attrib['x']),x,abs_tol=1e-6)
        for text in svg.iter('{http://www.w3.org/2000/svg}text'):
            x,y=float(text.attrib['x']),float(text.attrib['y']);assert xmin<=x<=xmax and ymin<=y<=ymax
            assert x+float(text.attrib['textLength'])<=xmax+1e-6
        material=next(node for node in svg if node.tag.endswith('path'))
        assert material.attrib['fill-rule']=='evenodd'
    fabrication=folder/'fabrication'
    if fabrication.is_dir():
        for path in fabrication.iterdir():
            if path.suffix in ['.gtl','.gbl','.gts','.gbs','.gto','.gbo','.gm1','.drl']:
                with warnings.catch_warnings(record=True) as caught:
                    warnings.simplefilter('always');layer=(ExcellonFile if path.suffix=='.drl' else GerberFile).open(path)
                assert not caught,(path.name,[str(w.message) for w in caught]);count+=1
        for filename in ['BOM.csv','placement.csv','assembly-manifest.json','assembly-top.svg','assembly-bottom.svg']:
            assert (folder/filename).read_bytes()==(fabrication/filename).read_bytes()
    print(folder.name+': independent fit/procurement/inheritance, CSV quoting, coordinates, side mapping and SVG bounds PASS')
base=root/'demo-base/fabrication';variant=root/'demo-economy/fabrication'
for p in base.iterdir():
    if p.suffix in ['.gtl','.gbl','.gts','.gbs','.gto','.gbo','.gm1','.drl']:
        assert p.read_bytes()==(variant/p.name).read_bytes(),p.name
print(f'PASS: 4 assembly fixtures and {count} independently parsed CAM files; every base/economy CAM byte unchanged')

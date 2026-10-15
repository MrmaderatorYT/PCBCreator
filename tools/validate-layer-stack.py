#!/usr/bin/env python3
"""Independent Gerbonara role/geometry checks; no application geometry code is called."""
import datetime,json,math,sys,warnings
from pathlib import Path
from gerbonara import GerberFile,ExcellonFile
from gerbonara.graphic_objects import Region,Line,Flash
warnings.simplefilter('error',SyntaxWarning)
root=Path(sys.argv[1]);native=Path(sys.argv[2]) if len(sys.argv)>2 else None

def ring_contains(ring,x,y):
    inside=False
    for (ax,ay),(bx,by) in zip(ring,ring[1:]+ring[:1]):
        if (ay>y)!=(by>y) and x<(bx-ax)*(y-ay)/(by-ay)+ax:inside=not inside
    return inside

def distance(x,y,a,b):
    dx,dy=b[0]-a[0],b[1]-a[1];square=dx*dx+dy*dy
    t=max(0,min(1,((x-a[0])*dx+(y-a[1])*dy)/square)) if square else 0
    return math.hypot(x-a[0]-t*dx,y-a[1]-t*dy)

def copper_at(layer,x,y):
    present=False
    for obj in layer.objects:
        if isinstance(obj,Region):hit=ring_contains(obj.outline,x,y)
        elif isinstance(obj,Line):hit=distance(x,y,(obj.x1,obj.y1),(obj.x2,obj.y2))<=obj.aperture.diameter/2+1e-7
        elif isinstance(obj,Flash):
            if hasattr(obj.aperture,'diameter'):hit=math.hypot(x-obj.x,y-obj.y)<=obj.aperture.diameter/2+1e-7
            elif hasattr(obj.aperture,'w'):hit=abs(x-obj.x)<=obj.aperture.w/2 and abs(y-obj.y)<=obj.aperture.h/2
            else:raise AssertionError(('Unknown flash aperture',type(obj.aperture)))
        else:raise AssertionError(('Unknown primitive',type(obj)))
        if hit:present=obj.polarity_dark
    return present

files=0
for count in [4,6,8,32]:
    fixture=root/f'layers-{count}';source=json.loads((fixture/'source.pcbcreator').read_text());assert source['copperLayers']==count
    path=(native/f'layers-{count}'/'gerbers') if native else fixture
    copper={};mask=[]
    for file in path.iterdir():
        if file.suffix.lower() not in ['.gtl','.gbl','.gm1','.gts','.gbs','.gto','.gbo','.gbr'] and not (file.suffix[1:].startswith('g') and file.suffix[2:].isdigit()):continue
        layer=GerberFile.open(file);files+=1;function=layer.file_attrs['.FileFunction']
        if function[0]=='Copper':
            ordinal=int(function[1][1:]);assert ordinal not in copper;copper[ordinal]=layer
            assert function[2]==('Top' if ordinal==1 else 'Bot' if ordinal==count else 'Inr')
        elif function[0]=='Soldermask':mask.append(function[1])
    assert sorted(copper)==list(range(1,count+1)),(count,sorted(copper));assert sorted(mask)==['Bot','Top'],mask
    y=lambda value:-value if native else source['boardHeight']-value
    for ordinal,layer in copper.items():
        # Existing plated header pad and added through-via are present on every physical layer.
        assert copper_at(layer,12,y(18.73)),('PTH',count,ordinal)
        assert copper_at(layer,20,y(30)),('via',count,ordinal)
        # The isolated top SMD terminal must never be invented on an inner/bottom layer.
        assert copper_at(layer,49,y(5)) is (ordinal==1),('SMD',count,ordinal)
        assert not copper_at(layer,5,y(5)),('NPTH',count,ordinal)
        if ordinal==2:assert copper_at(layer,6.4,y(5)),('inner zone around NPTH',count,ordinal)
    if native:
        job=json.loads(next(path.glob('*.gbrjob')).read_text());assert job['GeneralSpecs']['LayerNumber']==count;assert math.isclose(job['GeneralSpecs']['BoardThickness'],1.6,abs_tol=1e-6);assert not job['GeneralSpecs'].get('ImpedanceControlled',False)
        physical=[x for x in job['MaterialStackup'] if x['Type'] in ['Copper','Dielectric']];assert len(physical)==2*count-1;assert [x['Type'] for x in physical]==['Copper' if i%2==0 else 'Dielectric' for i in range(2*count-1)];assert physical[1]['Material']=='Proof FR408'
    if not native:
        stack=json.loads((fixture/'stackup.json').read_text());assert len(stack['physical_order'])==2*count-1
        assert math.isclose(sum(x['thickness_mm'] for x in stack['physical_order']),stack['total_thickness_mm'],abs_tol=1e-9)
        assert all(x['relative_permittivity']>0 for x in stack['physical_order'] if x['kind']!='copper')
        for name in ['plated-drill.drl','nonplated-drill.drl']:ExcellonFile.open(fixture/name);files+=1
    print(f'PASS {"native KiCad" if native else "core"}: {count} copper layers, complete physical ordinals, through PTH/via, top-only SMD, NPTH void and two outer masks')
print('Checked UTC: '+datetime.datetime.now(datetime.timezone.utc).isoformat())
print(f'PASS: {files} independent CAM files parsed without syntax warnings')

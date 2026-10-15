#!/usr/bin/env python3
"""Independent CAM line/posture/width/clearance/material proof; no application geometry imports."""
import datetime,json,math,sys,warnings
from pathlib import Path
from gerbonara import GerberFile,ExcellonFile
from gerbonara.graphic_objects import Line
warnings.simplefilter('error',SyntaxWarning)
root=Path(sys.argv[1]);native=Path(sys.argv[2]) if len(sys.argv)>2 else None

def point_distance(p,a,b):
    dx,dy=b[0]-a[0],b[1]-a[1];square=dx*dx+dy*dy
    t=max(0,min(1,((p[0]-a[0])*dx+(p[1]-a[1])*dy)/square)) if square else 0
    return math.hypot(p[0]-a[0]-t*dx,p[1]-a[1]-t*dy)
def cross(a,b,c):return (b[0]-a[0])*(c[1]-a[1])-(b[1]-a[1])*(c[0]-a[0])
def segment_distance(a,b,c,d):
    if cross(a,b,c)*cross(a,b,d)<=0 and cross(c,d,a)*cross(c,d,b)<=0 and max(min(a[0],b[0]),min(c[0],d[0]))<=min(max(a[0],b[0]),max(c[0],d[0]))+1e-9 and max(min(a[1],b[1]),min(c[1],d[1]))<=min(max(a[1],b[1]),max(c[1],d[1]))+1e-9:return 0
    return min(point_distance(a,c,d),point_distance(b,c,d),point_distance(c,a,b),point_distance(d,a,b))
def segments(ring):return zip(ring,ring[1:]+ring[:1])
def inside(ring,p):
    result=False
    for a,b in segments(ring):
        if (a[1]>p[1])!=(b[1]>p[1]) and p[0]<(b[0]-a[0])*(p[1]-a[1])/(b[1]-a[1])+a[0]:result=not result
    return result
files=0
for fixture in sorted(root.iterdir()):
    source=json.loads((fixture/'source.pcbcreator').read_text());before=json.loads((fixture/'before.pcbcreator').read_text());proof=(fixture/'route-proof.txt').read_text()
    count=source['copperLayers'];order=[0]+list(range(2,count))+[1];classes={c['id']:c['rules'] for c in source['netClasses']}
    def policy(net):return classes[source['netClassAssignments'][net]] if net in source['netClassAssignments'] else source['rules']
    transform=lambda point:(point[0],-point[1] if native else source['boardHeight']-point[1])
    path=native/fixture.name/'gerbers' if native else fixture;copper={};mask=[];edge=None
    for file in sorted(path.iterdir()):
        if file.suffix.lower() in ['.drl']:ExcellonFile.open(file);files+=1;continue
        if file.suffix.lower() not in ['.gtl','.gbl','.gts','.gbs','.gto','.gbo','.gm1','.gbr'] and not (file.suffix[1:].startswith('g') and file.suffix[2:].isdigit()):continue
        layer=GerberFile.open(file);files+=1;role=layer.file_attrs['.FileFunction']
        if role[0]=='Copper':copper[order[int(role[1][1:])-1]]=layer
        elif role[0]=='Soldermask':mask.append(role[1])
        elif role[0]=='Profile':edge=layer
    assert len(copper)==count and sorted(mask)==['Bot','Top']
    assert edge is not None
    cutouts=[c['points'] for c in source.get('cutouts',[])];outer=source.get('outline',[[0,0],[30,0],[30,30],[0,30]])
    assert len([o for o in edge.objects if isinstance(o,Line)])==len(outer)+sum(map(len,cutouts))
    expected={layer:[] for layer in order}
    for track in source['tracks']:
        points=track['points'];rule=policy(track['net']);assert track['width']>=rule['minTrack']-1e-8
        for a,b in zip(points,points[1:]):
            dx,dy=abs(b[0]-a[0]),abs(b[1]-a[1]);assert dx<1e-8 or dy<1e-8 or 'FORTY_FIVE' in proof and abs(dx-dy)<1e-8,(fixture.name,track['id'],a,b)
            expected[track['layer']].append((transform(a),transform(b),track['width']))
            for c,d in segments(outer):assert segment_distance(a,b,c,d)-track['width']/2>=rule['edgeClearance']-1e-7
            assert inside(outer,[(a[0]+b[0])/2,(a[1]+b[1])/2])
            for ring in cutouts:
                assert not inside(ring,[(a[0]+b[0])/2,(a[1]+b[1])/2])
                for c,d in segments(ring):assert segment_distance(a,b,c,d)-track['width']/2>=rule['edgeClearance']-1e-7
            for hole in source.get('holes',[]):assert point_distance((hole['x'],hole['y']),a,b)-(hole['diameter']+track['width'])/2>=max(rule['clearance'],source['rules']['clearance'])-1e-7
            for via in source['vias']:
                if via['net']!=track['net']:assert point_distance((via['x'],via['y']),a,b)-(via['diameter']+track['width'])/2>=max(rule['clearance'],policy(via['net'])['clearance'])-1e-7
            for component in source['components']:
                net=component['pinNets']['1']
                if net!=track['net']:assert point_distance((component['x'],component['y']),a,b)-(.5+track['width']/2)>=max(rule['clearance'],policy(net)['clearance'])-1e-7
    for i,a in enumerate(source['tracks']):
        for b in source['tracks'][i+1:]:
            if a['net']==b['net'] or a['layer']!=b['layer']:continue
            gap=max(policy(a['net'])['clearance'],policy(b['net'])['clearance'])
            for a1,a2 in zip(a['points'],a['points'][1:]):
                for b1,b2 in zip(b['points'],b['points'][1:]):assert segment_distance(a1,a2,b1,b2)-(a['width']+b['width'])/2>=gap-1e-7
    for layer,expected_lines in expected.items():
        actual=[o for o in copper[layer].objects if isinstance(o,Line)];assert len(actual)==len(expected_lines),(fixture.name,layer,len(actual),len(expected_lines))
        for a,b,width in expected_lines:
            matches=[o for o in actual if math.isclose(o.aperture.diameter,width,abs_tol=1e-6) and ((math.dist(a,(o.x1,o.y1))<2e-6 and math.dist(b,(o.x2,o.y2))<2e-6) or (math.dist(a,(o.x2,o.y2))<2e-6 and math.dist(b,(o.x1,o.y1))<2e-6))]
            assert len(matches)==1,(fixture.name,layer,a,b,width)
    original={t['id']:t for t in before['tracks']};committed={t['id']:t for t in source['tracks']}
    for identity,old in original.items():
        new=committed[identity];assert old['net']==new['net'] and old['width']==new['width'] and old['layer']==new['layer'];assert old['points'][0]==new['points'][0] and old['points'][-1]==new['points'][-1]
        if fixture.name.startswith('shove'):assert old['points']!=new['points']
        else:assert old==new
    assert before['components']==source['components'] and before['vias']==source['vias']
    print(f'PASS {"native" if native else "core"} {fixture.name}: exact track strokes/width/posture, pair classes, terminal anchors, layer roles and board/cutout margins')
print('Checked UTC: '+datetime.datetime.now(datetime.timezone.utc).isoformat());print(f'PASS: {files} CAM files parsed without syntax warnings')

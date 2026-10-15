#!/usr/bin/env python3
"""Independent CAM centreline/spacing/length/stack proof: no PCBCreator geometry imports."""
import datetime,json,math,sys,warnings
from pathlib import Path
from gerbonara import GerberFile,ExcellonFile
from gerbonara.graphic_objects import Line
warnings.simplefilter('error',SyntaxWarning)
root=Path(sys.argv[1]);native=Path(sys.argv[2]) if len(sys.argv)>2 else None

def pd(p,a,b):
 dx,dy=b[0]-a[0],b[1]-a[1];sq=dx*dx+dy*dy;t=max(0,min(1,((p[0]-a[0])*dx+(p[1]-a[1])*dy)/sq)) if sq else 0
 return math.hypot(p[0]-a[0]-t*dx,p[1]-a[1]-t*dy)
def cross(a,b,c):return (b[0]-a[0])*(c[1]-a[1])-(b[1]-a[1])*(c[0]-a[0])
def sd(a,b,c,d):
 if cross(a,b,c)*cross(a,b,d)<=0 and cross(c,d,a)*cross(c,d,b)<=0 and max(min(a[0],b[0]),min(c[0],d[0]))<=min(max(a[0],b[0]),max(c[0],d[0]))+1e-10 and max(min(a[1],b[1]),min(c[1],d[1]))<=min(max(a[1],b[1]),max(c[1],d[1]))+1e-10:return 0
 return min(pd(a,c,d),pd(b,c,d),pd(c,a,b),pd(d,a,b))
def length(points):return sum(math.dist(a,b) for a,b in zip(points,points[1:]))
files=0
for fixture in sorted(root.iterdir()):
 source=json.loads((fixture/'source.pcbcreator').read_text());before=json.loads((fixture/'before.pcbcreator').read_text());proof=json.loads((fixture/'length-proof.json').read_text());order=[0]+list(range(2,source['copperLayers']))+[1]
 policies={c['id']:c['rules'] for c in source.get('netClasses',[])}
 def policy(net):return policies[source['netClassAssignments'][net]] if net in source.get('netClassAssignments',{}) else source['rules']
 path=native/fixture.name/'gerbers' if native else fixture;copper={};masks=[];profile=None
 for file in sorted(path.iterdir()):
  if file.suffix=='.drl':ExcellonFile.open(file);files+=1;continue
  if file.suffix not in ['.gtl','.gbl','.gts','.gbs','.gto','.gbo','.gm1','.gbr'] and not (file.suffix[1:].startswith('g') and file.suffix[2:].isdigit()):continue
  layer=GerberFile.open(file);files+=1;role=layer.file_attrs['.FileFunction']
  if role[0]=='Copper':copper[order[int(role[1][1:])-1]]=layer
  elif role[0]=='Soldermask':masks.append(role[1])
  elif role[0]=='Profile':profile=layer
 assert set(copper)==set(order) and sorted(masks)==['Bot','Top'] and profile is not None
 assert len([o for o in profile.objects if isinstance(o,Line)])==4
 transform=lambda point:(point[0],-point[1] if native else source['boardHeight']-point[1])
 inverse=lambda point:(point[0],-point[1] if native else source['boardHeight']-point[1])
 actual_by_layer={layer:[o for o in copper[layer].objects if isinstance(o,Line)] for layer in order};used=set();tracks={}
 for track in source['tracks']:
  assert track['width']>=policy(track['net'])['minTrack']-1e-9
  points=[]
  for a,b in zip(track['points'],track['points'][1:]):
   matches=[]
   for i,o in enumerate(actual_by_layer[track['layer']]):
    if (track['layer'],i) in used or abs(o.aperture.diameter-track['width'])>1e-6:continue
    x,y=(o.x1,o.y1),(o.x2,o.y2)
    if math.dist(transform(a),x)<2e-6 and math.dist(transform(b),y)<2e-6:matches.append((i,x,y))
    elif math.dist(transform(a),y)<2e-6 and math.dist(transform(b),x)<2e-6:matches.append((i,y,x))
   assert len(matches)==1,(fixture.name,track['id'],a,b,matches)
   i,x,y=matches[0];used.add((track['layer'],i));x,y=inverse(x),inverse(y)
   if points:assert math.dist(points[-1],x)<2e-6
   else:points.append(x)
   points.append(y);dx,dy=abs(y[0]-x[0]),abs(y[1]-x[1]);assert dx<2e-6 or dy<2e-6 or proof['posture']=='FORTY_FIVE' and abs(dx-dy)<2e-6
   assert min(x[0],y[0])-track['width']/2>=policy(track['net'])['edgeClearance']-2e-6
   assert max(x[0],y[0])+track['width']/2<=source['boardWidth']-policy(track['net'])['edgeClearance']+2e-6
   assert min(x[1],y[1])-track['width']/2>=policy(track['net'])['edgeClearance']-2e-6
   assert max(x[1],y[1])+track['width']/2<=source['boardHeight']-policy(track['net'])['edgeClearance']+2e-6
  tracks[track['id']]=dict(track,points=points)
 assert len(used)==sum(map(len,actual_by_layer.values()))
 # All finite swept track pairs, including non-adjacent corners, must respect foreign clearance.
 for i,a in enumerate(tracks.values()):
  for b in list(tracks.values())[i+1:]:
   if a['layer']!=b['layer'] or a['net']==b['net']:continue
   for f,t in zip(a['points'],a['points'][1:]):
    for g,u in zip(b['points'],b['points'][1:]):assert sd(f,t,g,u)-(a['width']+b['width'])/2>=max(policy(a['net'])['clearance'],policy(b['net'])['clearance'])-2e-6
 pairs={p['id']:p for p in source.get('differentialPairs',[])}
 for route in source.get('coupledRoutes',[]):
  pair=pairs[route['pairId']];a=tracks[route['positiveTrack']];b=tracks[route['negativeTrack']];x=a['points'][route['positiveFrom']:route['positiveTo']+1];y=b['points'][route['negativeFrom']:route['negativeTo']+1];assert len(x)==len(y)
  for (f,t),(g,u) in zip(zip(x,x[1:]),zip(y,y[1:])):
   l=math.dist(f,t);o=math.dist(g,u);dx,dy=(t[0]-f[0])/l,(t[1]-f[1])/l;ex,ey=(u[0]-g[0])/o,(u[1]-g[1])/o
   assert abs(dx*ey-dy*ex)<2e-6 and dx*ex+dy*ey>1-2e-6
   gap=abs(dx*(g[1]-f[1])-dy*(g[0]-f[0]))-pair['width'];assert abs(gap-pair['gap'])<=pair['gapTolerance']+2e-6
  for f,t in zip(x,x[1:]):
   for g,u in zip(y,y[1:]):assert sd(f,t,g,u)-pair['width']>=pair['gap']-pair['gapTolerance']-2e-6
  assert length(a['points'])-length(x)<=pair['maxFanoutLength']+2e-6;assert length(b['points'])-length(y)<=pair['maxFanoutLength']+2e-6
 # Independently derive the centreline graph from CAM strokes, then attach through-via ports.
 stack=source.get('stackup');z={};height=0
 if stack:
  for i,c in enumerate(stack['copper']):z[c['id']]=height+c['thickness']/2;height+=c['thickness'];height+=stack['dielectric'][i]['thickness'] if i<len(stack['dielectric']) else 0
 else:z={0:.0175,1:1.5825}
 measured={}
 for recorded in proof['lengths']:
  net=recorded['net'];adj={};edges=[];planar=0;vertical=0
  def node(point,layer):return (round(point[0],5),round(point[1],5),layer)
  def edge(a,b,d):adj.setdefault(a,[]).append(b);adj.setdefault(b,[]).append(a);edges.append((a,b));return d
  for t in tracks.values():
   if t['net']!=net:continue
   for a,b in zip(t['points'],t['points'][1:]):planar+=edge(node(a,t['layer']),node(b,t['layer']),math.dist(a,b))
  for v in source['vias']:
   if v['net']!=net:continue
   ports=[n for n in adj if math.dist(n[:2],(v['x'],v['y']))<2e-6];assert len(ports) in [1,2]
   if len(ports)==2:vertical+=edge(ports[0],ports[1],abs(z[ports[0][2]]-z[ports[1][2]]))
  assert sorted(map(len,adj.values())).count(1)==2 and all(len(e) in [1,2] for e in adj.values())
  visited=set();pending=[next(iter(adj))]
  while pending:
   n=pending.pop()
   if n not in visited:visited.add(n);pending.extend(adj[n])
  assert len(visited)==len(adj) and len(edges)==len(adj)-1
  total=planar+vertical;assert abs(total-recorded['length'])<3e-5;assert abs(planar-recorded['planar'])<3e-5;assert abs(vertical-recorded['via'])<1e-8
  if proof['target']:assert abs(total-proof['target'])<3e-5
  measured[net]=total
 native_metrics={m['pairId']:m for m in json.loads((fixture/'project.kicad_pro').read_text()).get('pcbcreator',{}).get('nativeCouplingMetrics',[])}
 for pair in pairs.values():
  pc=nc=overlap=0
  for route in source.get('coupledRoutes',[]):
   if route['pairId']!=pair['id']:continue
   a=tracks[route['positiveTrack']]['points'][route['positiveFrom']:route['positiveTo']+1];b=tracks[route['negativeTrack']]['points'][route['negativeFrom']:route['negativeTo']+1]
   pc+=length(a);nc+=length(b)
   for (f,t),(g,u) in zip(zip(a,a[1:]),zip(b,b[1:])):
    lp=math.dist(f,t);ln=math.dist(g,u);dx,dy=(t[0]-f[0])/lp,(t[1]-f[1])/lp;offset=(g[0]-f[0])*dx+(g[1]-f[1])*dy
    overlap+=max(0,min(lp,offset+ln)-max(0,offset))
  planar_p=next(x['planar'] for x in proof['lengths'] if x['net']==pair['positiveNet']);planar_n=next(x['planar'] for x in proof['lengths'] if x['net']==pair['negativeNet'])
  assert planar_p-pc<=pair['maxFanoutLength']+3e-5 and planar_n-nc<=pair['maxFanoutLength']+3e-5
  allowance=max(0,max(pc,nc)-overlap);metric=native_metrics[pair['id']]
  assert abs(metric['bendProjectionAllowance']-allowance)<3e-5 and abs(metric['nativeMaxUncoupled']-pair['maxFanoutLength']-allowance)<3e-5
  assert abs(measured[pair['positiveNet']]-measured[pair['negativeNet']])<=pair['skewTolerance']+3e-5
  if pair['targetLength']:assert abs(measured[pair['positiveNet']]-pair['targetLength'])<=pair['lengthTolerance']+3e-5 and abs(measured[pair['negativeNet']]-pair['targetLength'])<=pair['lengthTolerance']+3e-5
 original={t['id']:t for t in before['tracks']}
 for identity,old in original.items():
  new=tracks[identity];assert old['net']==new['net'] and old['width']==new['width'] and old['layer']==new['layer'];assert math.dist(old['points'][0],new['points'][0])<2e-6 and math.dist(old['points'][-1],new['points'][-1])<2e-6
 assert before['components']==source['components'] and before['vias']==source['vias']
 print(f'PASS {"native" if native else "core"} {fixture.name}: exact CAM widths/postures, full swept pair gap, independent unique centreline graph/lengths/via height, fixed terminals and layer roles')
print('Checked UTC: '+datetime.datetime.now(datetime.timezone.utc).isoformat());print(f'PASS: {files} CAM files parsed without syntax warnings')
